package com.scrcpy.remote.companion

import android.media.MediaCodecList
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.Build
import com.scrcpy.remote.scrcpy.DirectBridgeCommand
import com.scrcpy.remote.scrcpy.DirectBridgeProtocol
import com.scrcpy.remote.scrcpy.ProbeResponse
import com.scrcpy.remote.scrcpy.ProbedCodec
import com.scrcpy.remote.scrcpy.ScrcpyCodecs
import com.scrcpy.remote.scrcpy.ScrcpyServerVersion
import com.scrcpy.remote.scrcpy.VideoCodec
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

/**
 * Privileged TCP <-> `localabstract:scrcpy_<scid>` bridge running inside Shizuku (UID 2000) or
 * root (UID 0). Accepts direct connections from the Watch client without ADB pairing.
 */
class ScrcpyTcpBridge(
    private val serverJarPath: String,
    private val port: Int = DirectBridgeProtocol.DEFAULT_PORT,
) {
    private val running = AtomicBoolean(false)
    private val activeClients = AtomicInteger(0)
    private val pending = ConcurrentHashMap<String, PendingSession>()
    private val activeSessions = ConcurrentHashMap.newKeySet<BridgeSession>()
    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var acceptThread: Thread? = null

    private data class PendingSession(
        val process: Process,
        val videoLocal: LocalSocket,
        val controlLocal: LocalSocket,
        val resizedPhysical: Boolean = false,
        val createdAtMs: Long = System.currentTimeMillis(),
    )

    private class BridgeSession(
        private val process: Process,
        private val closeables: List<Closeable>,
        private val onCleanup: () -> Unit = {},
    ) : Closeable {
        private val closed = AtomicBoolean(false)

        override fun close() {
            if (!closed.compareAndSet(false, true)) return
            closeables.forEach { runCatching { it.close() } }
            runCatching { process.destroy() }
            runCatching { onCleanup() }
        }
    }

    fun isRunning(): Boolean = running.get()

    fun activeClientCount(): Int = activeClients.get()

    fun start(): Int {
        if (!running.compareAndSet(false, true)) return serverSocket?.localPort ?: -1
        return try {
            val ss = try {
                ServerSocket().apply {
                    reuseAddress = true
                    bind(java.net.InetSocketAddress(port))
                }
            } catch (_: java.net.BindException) {
                ServerSocket().apply {
                    reuseAddress = true
                    bind(java.net.InetSocketAddress(0))
                }
            }
            serverSocket = ss
            acceptThread = Thread({
                while (running.get() && !ss.isClosed) {
                    try {
                        val client = ss.accept()
                        Thread({ handleClient(client) }, "scrcpy-bridge-client").apply {
                            isDaemon = true
                            start()
                        }
                    } catch (_: IOException) {
                        if (!running.get()) break
                    }
                }
            }, "scrcpy-bridge-accept").apply {
                isDaemon = true
                start()
            }
            ss.localPort
        } catch (t: Throwable) {
            running.set(false)
            runCatching { serverSocket?.close() }
            serverSocket = null
            -1
        }
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        runCatching { serverSocket?.close() }
        serverSocket = null
        pending.values.forEach { entry ->
            runCatching { entry.videoLocal.close() }
            runCatching { entry.controlLocal.close() }
            runCatching { entry.process.destroy() }
        }
        pending.clear()
        activeSessions.forEach { runCatching { it.close() } }
        activeSessions.clear()
        if (activeResizedCount.getAndSet(0) > 0) {
            runWmSize("reset")
        }
    }

    private fun handleClient(tcp: Socket) {
        try {
            tcp.tcpNoDelay = true
            tcp.soTimeout = 15_000
            val line = readLine(tcp.getInputStream())
            when (val cmd = DirectBridgeProtocol.parseLine(line)) {
                is DirectBridgeCommand.Probe -> handleProbe(tcp)
                is DirectBridgeCommand.Video -> handleVideo(tcp, cmd)
                is DirectBridgeCommand.Control -> handleControl(tcp, cmd)
                null -> {
                    writeErr(tcp.getOutputStream(), "Invalid bridge command")
                    runCatching { tcp.close() }
                }
            }
        } catch (_: Throwable) {
            runCatching { tcp.close() }
        }
    }

    private fun handleProbe(tcp: Socket) {
        try {
            val size = readPhysicalSize() ?: (0 to 0)
            val model = Build.MODEL.orEmpty().ifBlank { "Phone" }
            val encoders = runCatching {
                MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { it.isEncoder }
            }.getOrDefault(emptyList())

            val codecs = listOf(VideoCodec.H264, VideoCodec.H265, VideoCodec.VP9, VideoCodec.AV1).mapNotNull { vc ->
                val mime = ScrcpyCodecs.videoMimeType(vc)
                val matching = encoders.filter { info ->
                    info.supportedTypes.any { it.equals(mime, ignoreCase = true) }
                }
                if (matching.isEmpty()) null
                else {
                    val hw = matching.any { info ->
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            info.isHardwareAccelerated
                        } else {
                            !info.name.startsWith("OMX.google.", ignoreCase = true) &&
                                !info.name.startsWith("c2.android.", ignoreCase = true)
                        }
                    }
                    ProbedCodec(vc, hw)
                }
            }

            val reply = DirectBridgeProtocol.formatProbeResponse(
                ProbeResponse(model = model, width = size.first, height = size.second, codecs = codecs),
            )
            tcp.getOutputStream().write((reply + "\n").toByteArray(Charsets.UTF_8))
            tcp.getOutputStream().flush()
        } catch (_: Throwable) {
        } finally {
            runCatching { tcp.close() }
        }
    }

    private val activeResizedCount = AtomicInteger(0)

    private fun handleVideo(videoTcp: Socket, cmd: DirectBridgeCommand.Video) {
        sweepStalePending()
        val scid = "%08x".format(Random.nextInt(1, Int.MAX_VALUE))
        val socketName = "scrcpy_$scid"
        var process: Process? = null
        var videoLocal: LocalSocket? = null
        var controlLocal: LocalSocket? = null
        var resizedPhysical = false

        try {
            val wmSize = cmd.wmSize?.let(::resolveWmSize)
            if (cmd.newDisplay == null && wmSize != null) {
                if (runWmSize(wmSize)) {
                    resizedPhysical = true
                    activeResizedCount.incrementAndGet()
                    Thread.sleep(250)
                }
            }
            val serverVersion = ScrcpyServerVersion.DEFAULT.version
            val serverArgs = buildList {
                add("app_process")
                add("/")
                add("com.genymobile.scrcpy.Server")
                add(serverVersion)
                add("scid=$scid")
                add("log_level=info")
                add("tunnel_forward=true")
                add("video=true")
                add("audio=false")
                add("control=true")
                add("max_size=${cmd.maxSize}")
                add("video_bit_rate=${cmd.bitRate}")
                add("max_fps=${cmd.maxFps}")
                add("video_codec=${cmd.videoCodec.serverValue}")
                cmd.videoCodecOptions?.let { add("video_codec_options=$it") }
                add("keep_active=${cmd.keepActive}")
                add("clipboard_autosync=false")
                if (cmd.newDisplay != null) {
                    add("new_display=${cmd.newDisplay}")
                    add("display_ime_policy=local")
                }
                add("power_off_on_close=false")
                add("stay_awake=false")
                add("cleanup=false")
            }
            val pb = ProcessBuilder(serverArgs).redirectErrorStream(true)
            pb.environment()["CLASSPATH"] = serverJarPath
            val proc = pb.start()
            process = proc
            drainProcessOutput(proc)

            val vLocal = connectLocalAbstract(socketName, proc)
            videoLocal = vLocal
            val cLocal = connectLocalAbstract(socketName, proc)
            controlLocal = cLocal

            pending[cmd.token] = PendingSession(proc, vLocal, cLocal, resizedPhysical = resizedPhysical)
            videoTcp.soTimeout = 0
            videoTcp.getOutputStream().write("OK\n".toByteArray(Charsets.UTF_8))
            videoTcp.getOutputStream().flush()

            val cleanupResize = {
                if (resizedPhysical && activeResizedCount.decrementAndGet() <= 0) {
                    activeResizedCount.set(0)
                    runWmSize("reset")
                }
            }
            val session = BridgeSession(proc, listOf(videoTcp, vLocal, cLocal), cleanupResize)
            activeSessions += session
            activeClients.incrementAndGet()
            try {
                pumpBidirectional(videoTcp, vLocal) {
                    pending.remove(cmd.token)
                    session.close()
                    activeSessions.remove(session)
                }
            } finally {
                activeClients.decrementAndGet()
            }
        } catch (t: Throwable) {
            pending.remove(cmd.token)
            if (resizedPhysical && activeResizedCount.decrementAndGet() <= 0) {
                activeResizedCount.set(0)
                runWmSize("reset")
            }
            runCatching { writeErr(videoTcp.getOutputStream(), t.message ?: "Failed to start scrcpy-server") }
            runCatching { videoLocal?.close() }
            runCatching { controlLocal?.close() }
            runCatching { process?.destroy() }
            runCatching { videoTcp.close() }
        }
    }

    private fun resolveWmSize(spec: String): String? {
        if (spec != "1:1" && spec != "3:4") return spec
        val physical = readPhysicalSize() ?: return null
        val w = minOf(physical.first, physical.second)
        val h = maxOf(physical.first, physical.second)
        val targetH = when (spec) {
            "1:1" -> w
            "3:4" -> (w * 4 / 3).coerceAtMost(h)
            else -> return null
        }
        return "${w}x${targetH}"
    }

    private fun readPhysicalSize(): Pair<Int, Int>? = runCatching {
        val proc = ProcessBuilder("wm", "size").redirectErrorStream(true).start()
        val out = proc.inputStream.bufferedReader().use { it.readText() }
        proc.waitFor(2, java.util.concurrent.TimeUnit.SECONDS)
        val match = Regex("Physical size:\\s*(\\d+)x(\\d+)").find(out) ?: return null
        match.groupValues[1].toInt() to match.groupValues[2].toInt()
    }.getOrNull()

    private fun runWmSize(arg: String): Boolean = runCatching {
        val proc = ProcessBuilder("wm", "size", arg).redirectErrorStream(true).start()
        proc.waitFor(2, java.util.concurrent.TimeUnit.SECONDS) && proc.exitValue() == 0
    }.getOrDefault(false)

    private fun handleControl(controlTcp: Socket, cmd: DirectBridgeCommand.Control) {
        val entry = pending.remove(cmd.token)
        if (entry == null) {
            runCatching { writeErr(controlTcp.getOutputStream(), "Unknown or expired session token") }
            runCatching { controlTcp.close() }
            return
        }
        try {
            controlTcp.soTimeout = 0
            controlTcp.getOutputStream().write("OK\n".toByteArray(Charsets.UTF_8))
            controlTcp.getOutputStream().flush()

            val session = BridgeSession(entry.process, listOf(controlTcp, entry.videoLocal, entry.controlLocal))
            activeSessions += session
            pumpBidirectional(controlTcp, entry.controlLocal) {
                session.close()
                activeSessions.remove(session)
            }
        } catch (_: Throwable) {
            runCatching { entry.videoLocal.close() }
            runCatching { entry.controlLocal.close() }
            runCatching { entry.process.destroy() }
            runCatching { controlTcp.close() }
        }
    }

    private fun connectLocalAbstract(name: String, process: Process): LocalSocket {
        val deadline = System.nanoTime() + 10_000_000_000L
        var lastError: IOException? = null
        while (running.get() && System.nanoTime() < deadline) {
            val socket = LocalSocket()
            try {
                socket.connect(LocalSocketAddress(name, LocalSocketAddress.Namespace.ABSTRACT))
                return socket
            } catch (e: IOException) {
                lastError = e
                runCatching { socket.close() }
            }
            if (!isProcessAlive(process)) {
                throw IOException("scrcpy-server exited early", lastError)
            }
            Thread.sleep(60)
        }
        throw IOException("Timed out connecting to $name", lastError)
    }

    private fun pumpBidirectional(tcp: Socket, local: LocalSocket, onDone: () -> Unit) {
        val tcpIn = tcp.getInputStream()
        val tcpOut = tcp.getOutputStream()
        val localIn = local.inputStream
        val localOut = local.outputStream

        val reverse = Thread({
            try {
                copyStream(tcpIn, localOut)
            } catch (_: Throwable) {
            } finally {
                onDone()
            }
        }, "scrcpy-bridge-up").apply {
            isDaemon = true
            start()
        }

        try {
            copyStream(localIn, tcpOut)
        } catch (_: Throwable) {
        } finally {
            onDone()
            runCatching { reverse.join(300) }
        }
    }

    private fun copyStream(input: InputStream, output: OutputStream) {
        val buffer = ByteArray(32 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            output.write(buffer, 0, read)
            output.flush()
        }
    }

    private fun drainProcessOutput(process: Process) {
        Thread({
            try {
                process.inputStream.bufferedReader().useLines { lines ->
                    lines.forEach { _ -> }
                }
            } catch (_: Throwable) {
            }
        }, "scrcpy-server-drain").apply {
            isDaemon = true
            start()
        }
    }

    private fun sweepStalePending() {
        val cutoff = System.currentTimeMillis() - 15_000L
        pending.entries.removeIf { (_, entry) ->
            if (entry.createdAtMs < cutoff) {
                runCatching { entry.videoLocal.close() }
                runCatching { entry.controlLocal.close() }
                runCatching { entry.process.destroy() }
                true
            } else {
                false
            }
        }
    }

    private fun isProcessAlive(process: Process): Boolean = try {
        process.exitValue()
        false
    } catch (_: IllegalThreadStateException) {
        true
    }

    private fun readLine(input: InputStream): String {
        val bytes = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b == -1) throw IOException("Unexpected EOF")
            if (b == '\n'.code) break
            if (b != '\r'.code) bytes.write(b)
            if (bytes.size() > 1024) throw IOException("Line too long")
        }
        return bytes.toString(Charsets.UTF_8.name())
    }

    private fun writeErr(output: OutputStream, msg: String) {
        val clean = msg.replace('\n', ' ').replace('\r', ' ').take(200)
        output.write("ERR $clean\n".toByteArray(Charsets.UTF_8))
        output.flush()
    }
}
