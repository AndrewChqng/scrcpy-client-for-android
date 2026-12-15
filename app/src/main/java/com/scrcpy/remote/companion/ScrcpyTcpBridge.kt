package com.scrcpy.remote.companion

import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.Build
import com.scrcpy.remote.scrcpy.DirectBridgeCommand
import com.scrcpy.remote.scrcpy.DirectBridgeProtocol
import com.scrcpy.remote.scrcpy.ProbeResponse
import com.scrcpy.remote.scrcpy.DisplayResize
import com.scrcpy.remote.scrcpy.ScrcpyCodecs
import com.scrcpy.remote.scrcpy.copyFlushing
import com.scrcpy.remote.scrcpy.toScrcpyOptions
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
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
    private val tlsEnabled: Boolean = false,
    private val authSecret: String? = null,
    private val authPin: String? = null,
) {
    @Volatile var certFingerprint: String? = null
        private set
    private val running = AtomicBoolean(false)
    private val activeClients = AtomicInteger(0)
    private val pending = ConcurrentHashMap<String, PendingSession>()
    private val activeSessions = ConcurrentHashMap.newKeySet<BridgeSession>()
    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var acceptThread: Thread? = null
    @Volatile private var workers = newWorkerPool()
    private val failedAuthCount = AtomicInteger(0)
    private val authLockoutUntilMs = java.util.concurrent.atomic.AtomicLong(0L)

    private data class PendingSession(
        val process: Process,
        val videoLocal: LocalSocket,
        val controlLocal: LocalSocket?,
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
        if (workers.isShutdown) workers = newWorkerPool()
        // A previous bridge process may have died while the phone display was resized.
        if (File(RESIZE_MARKER).exists()) resetWmSize()
        return try {
            val identity = if (tlsEnabled) com.scrcpy.remote.scrcpy.DirectBridgeTls.generateServerIdentity() else null
            certFingerprint = identity?.certFingerprintSha256
            fun createServerSocket(bindPort: Int): ServerSocket {
                val ss = if (identity != null) {
                    identity.sslContext.serverSocketFactory.createServerSocket()
                } else {
                    ServerSocket()
                }
                ss.reuseAddress = true
                ss.bind(java.net.InetSocketAddress(bindPort))
                return ss
            }
            val ss = try {
                createServerSocket(port)
            } catch (_: java.net.BindException) {
                createServerSocket(0)
            }
            serverSocket = ss
            acceptThread = Thread({
                while (running.get() && !ss.isClosed) {
                    try {
                        val client = ss.accept()
                        try {
                            workers.execute { handleClient(client) }
                        } catch (_: java.util.concurrent.RejectedExecutionException) {
                            runCatching { client.close() }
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
            runCatching { entry.controlLocal?.close() }
            runCatching { entry.process.destroy() }
        }
        pending.clear()
        workers.shutdownNow()
        activeSessions.forEach { runCatching { it.close() } }
        activeSessions.clear()
        if (activeResizedCount.getAndSet(0) > 0) {
            resetWmSize()
        }
    }

    private fun handleClient(tcp: Socket) {
        try {
            tcp.tcpNoDelay = true
            tcp.soTimeout = 15_000
            if (tcp is javax.net.ssl.SSLSocket) {
                tcp.startHandshake()
            }
            val input = tcp.getInputStream()
            val output = tcp.getOutputStream()
            if (!authSecret.isNullOrBlank() || !authPin.isNullOrBlank()) {
                val now = System.currentTimeMillis()
                if (now < authLockoutUntilMs.get()) {
                    writeErr(output, "Too many attempts")
                    runCatching { tcp.close() }
                    return
                }
                val authLine = readLine(input)
                val provided = if (authLine.startsWith("AUTH ")) authLine.removePrefix("AUTH ") else ""
                val ok = matchesConstantTime(provided, authSecret) || matchesConstantTime(provided, authPin)
                if (!ok) {
                    val count = failedAuthCount.incrementAndGet()
                    val backoffMs = minOf(30_000L, 1_000L shl minOf(count - 1, 5))
                    authLockoutUntilMs.set(System.currentTimeMillis() + backoffMs)
                    writeErr(output, "Unauthorized")
                    runCatching { tcp.close() }
                    return
                }
                failedAuthCount.set(0)
                authLockoutUntilMs.set(0L)
                output.write("OK\n".toByteArray(Charsets.UTF_8))
                output.flush()
            }
            val line = readLine(input)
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
            val codecs = ScrcpyCodecs.probeVideoEncoders()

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
        val resizeReleased = AtomicBoolean(false)
        val cleanupResize = {
            if (resizedPhysical && resizeReleased.compareAndSet(false, true) &&
                activeResizedCount.updateAndGet { (it - 1).coerceAtLeast(0) } == 0
            ) {
                resetWmSize()
            }
        }

        try {
            val wmSize = cmd.wmSize?.let(::resolveWmSize)
            if (wmSize != null) {
                if (runWmSize(wmSize)) {
                    runCatching { File(RESIZE_MARKER).writeText("1") }
                    resizedPhysical = true
                    activeResizedCount.incrementAndGet()
                    Thread.sleep(250)
                }
            }
            val options = cmd.toScrcpyOptions(scid.toLong(16).toInt())
            val serverArgs = listOf("app_process", "/", "com.genymobile.scrcpy.Server") +
                options.toServerArgs()
            val pb = ProcessBuilder(serverArgs).redirectErrorStream(true)
            pb.environment()["CLASSPATH"] = serverJarPath
            val proc = pb.start()
            process = proc
            drainProcessOutput(proc)

            val vLocal = connectLocalAbstract(socketName, proc)
            videoLocal = vLocal
            val cLocal = if (options.control) connectLocalAbstract(socketName, proc) else null
            controlLocal = cLocal

            pending[cmd.token] = PendingSession(proc, vLocal, cLocal)
            videoTcp.soTimeout = 0
            videoTcp.getOutputStream().write("OK\n".toByteArray(Charsets.UTF_8))
            videoTcp.getOutputStream().flush()

            val session = BridgeSession(proc, listOfNotNull(videoTcp, vLocal, cLocal), cleanupResize)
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
            cleanupResize()
            runCatching { writeErr(videoTcp.getOutputStream(), t.message ?: "Failed to start scrcpy-server") }
            runCatching { videoLocal?.close() }
            runCatching { controlLocal?.close() }
            runCatching { process?.destroy() }
            runCatching { videoTcp.close() }
        }
    }

    private fun resolveWmSize(spec: String): String? =
        DisplayResize.resolve(spec, if (spec == "1:1" || spec == "3:4") readPhysicalSize() else null)

    private fun readPhysicalSize(): Pair<Int, Int>? = runCatching {
        val proc = ProcessBuilder("wm", "size").redirectErrorStream(true).start()
        val out = proc.inputStream.bufferedReader().use { it.readText() }
        proc.waitFor(2, java.util.concurrent.TimeUnit.SECONDS)
        DisplayResize.parsePhysicalSize(out)
    }.getOrNull()

    private fun resetWmSize(): Boolean {
        val ok = runWmSize("reset")
        if (ok) runCatching { File(RESIZE_MARKER).delete() }
        return ok
    }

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

            val session = BridgeSession(entry.process, listOfNotNull(controlTcp, entry.videoLocal, entry.controlLocal))
            activeSessions += session
            val cLocal = entry.controlLocal
            if (cLocal != null) {
                pumpBidirectional(controlTcp, cLocal) {
                    session.close()
                    activeSessions.remove(session)
                }
            } else {
                // Camera / view-only session: no control socket on server, just hold TCP open until EOF.
                try {
                    val input = controlTcp.getInputStream()
                    while (running.get() && isProcessAlive(entry.process) && input.read() != -1) {
                        // Drain any unexpected bytes
                    }
                } finally {
                    session.close()
                    activeSessions.remove(session)
                }
            }
        } catch (_: Throwable) {
            runCatching { entry.videoLocal.close() }
            runCatching { entry.controlLocal?.close() }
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
                copyFlushing(tcpIn, localOut)
            } catch (_: Throwable) {
            } finally {
                onDone()
            }
        }, "scrcpy-bridge-up").apply {
            isDaemon = true
            start()
        }

        try {
            copyFlushing(localIn, tcpOut)
        } catch (_: Throwable) {
        } finally {
            onDone()
            runCatching { reverse.join(300) }
        }
    }

    private fun drainProcessOutput(process: Process) {
        workers.execute {
            try {
                process.inputStream.bufferedReader().useLines { lines ->
                    lines.forEach { _ -> }
                }
            } catch (_: Throwable) {
            }
        }
    }

    private fun sweepStalePending() {
        val cutoff = System.currentTimeMillis() - 15_000L
        pending.entries.removeIf { (_, entry) ->
            if (entry.createdAtMs < cutoff) {
                if (entry.controlLocal != null) {
                    runCatching { entry.videoLocal.close() }
                    runCatching { entry.controlLocal.close() }
                    runCatching { entry.process.destroy() }
                }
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

    private fun matchesConstantTime(provided: String, expected: String?): Boolean {
        if (expected.isNullOrBlank() || provided.isEmpty()) return false
        return java.security.MessageDigest.isEqual(
            provided.toByteArray(Charsets.UTF_8),
            expected.toByteArray(Charsets.UTF_8),
        )
    }

    private fun readLine(input: InputStream): String = DirectBridgeProtocol.readUtf8Line(input)

    private fun writeErr(output: OutputStream, msg: String) {
        val clean = msg.replace('\n', ' ').replace('\r', ' ').take(200)
        output.write("ERR $clean\n".toByteArray(Charsets.UTF_8))
        output.flush()
    }

    private companion object {
        fun newWorkerPool(): java.util.concurrent.ExecutorService =
            java.util.concurrent.ThreadPoolExecutor(
                4,
                32,
                60L,
                java.util.concurrent.TimeUnit.SECONDS,
                java.util.concurrent.SynchronousQueue(),
                { r -> Thread(r, "scrcpy-bridge-worker").apply { isDaemon = true } },
            )

        const val RESIZE_MARKER = "/data/local/tmp/scrcpy_wm_resized"
    }
}
