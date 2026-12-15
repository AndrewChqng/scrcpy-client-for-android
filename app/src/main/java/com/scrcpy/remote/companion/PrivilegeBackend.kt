package com.scrcpy.remote.companion

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.util.Log
import com.scrcpy.remote.BuildConfig
import com.scrcpy.remote.scrcpy.ScrcpyOptions
import com.scrcpy.remote.scrcpy.ScrcpyServerVersion
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import rikka.shizuku.Shizuku
import java.io.File
import java.io.IOException

enum class HostMode(val label: String) {
    AUTO("Auto"),
    SHIZUKU("Shizuku"),
    ROOT("Root"),
}

enum class ActiveBackend(val label: String) {
    SHIZUKU("Shizuku"),
    ROOT("Root"),
}

data class PrivilegeStatus(
    val shizukuRunning: Boolean,
    val shizukuGranted: Boolean,
    val rootAvailable: Boolean,
)

data class StartedBridge(
    val backend: ActiveBackend,
    val port: Int,
    val certFingerprint: String? = null,
)

class PrivilegeBackend(private val context: Context) {
    private val stateLock = Any()
    @Volatile private var rootProcess: Process? = null
    @Volatile private var shizukuService: IScrcpyBridge? = null
    @Volatile private var shizukuConnection: ServiceConnection? = null
    @Volatile private var shizukuArgs: Shizuku.UserServiceArgs? = null

    fun probeStatus(): PrivilegeStatus {
        val shizukuRunning = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        val shizukuGranted = shizukuRunning && runCatching {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
        val pathDirs = System.getenv("PATH")?.split(':').orEmpty()
        val suCandidates = listOf("/system/bin/su", "/system/xbin/su", "/sbin/su", "/su/bin/su") +
            pathDirs.map { "$it/su" }
        val rootAvailable = suCandidates.any { File(it).let { f -> f.exists() && f.canExecute() } }
        return PrivilegeStatus(shizukuRunning, shizukuGranted, rootAvailable)
    }

    suspend fun start(
        mode: HostMode,
        port: Int,
        tlsEnabled: Boolean = false,
        authSecret: String? = null,
        authPin: String? = null,
    ): StartedBridge {
        val status = probeStatus()
        val order = when (mode) {
            HostMode.SHIZUKU -> listOf(ActiveBackend.SHIZUKU)
            HostMode.ROOT -> listOf(ActiveBackend.ROOT)
            HostMode.AUTO -> buildList {
                if (status.shizukuRunning && status.shizukuGranted) add(ActiveBackend.SHIZUKU)
                if (status.rootAvailable) add(ActiveBackend.ROOT)
            }
        }
        if (order.isEmpty()) {
            throw IOException(
                if (status.shizukuRunning && !status.shizukuGranted) {
                    "Grant Shizuku permission or use Root"
                } else {
                    "Neither Shizuku nor Root (su) is available"
                },
            )
        }

        val cachedJar = stageAssetJar()
        var lastError: Throwable? = null
        for (backend in order) {
            try {
                return when (backend) {
                    ActiveBackend.SHIZUKU -> startViaShizuku(cachedJar, port, tlsEnabled, authSecret, authPin)
                    ActiveBackend.ROOT -> startViaRoot(cachedJar, port, tlsEnabled, authSecret, authPin)
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Backend $backend failed", t)
                lastError = t
                stop()
            }
        }
        throw IOException(lastError?.message ?: "Unable to start privileged bridge", lastError)
    }

    fun stop() {
        runCatching {
            rootProcess?.let { proc ->
                runCatching { proc.outputStream.close() }
                proc.destroy()
            }
        }
        rootProcess = null

        val service = shizukuService
        shizukuService = null
        runCatching { service?.stopBridge() }
        runCatching { service?.destroy() }

        val args = shizukuArgs
        val conn = shizukuConnection
        shizukuArgs = null
        shizukuConnection = null
        if (args != null && conn != null) {
            runCatching { Shizuku.unbindUserService(args, conn, true) }
        }
    }

    private fun stageAssetJar(): File {
        val server = ScrcpyServerVersion.DEFAULT
        val outFile = File(context.cacheDir, "${server.assetName}.jar")
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        context.assets.open(server.assetName).use { input ->
            outFile.outputStream().use { output ->
                val buf = ByteArray(8192)
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    digest.update(buf, 0, read)
                    output.write(buf, 0, read)
                }
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        if (!actual.equals(server.sha256, ignoreCase = true)) {
            outFile.delete()
            throw IOException("Bundled scrcpy-server SHA-256 mismatch")
        }
        return outFile
    }

    private suspend fun startViaShizuku(
        cachedJar: File,
        port: Int,
        tlsEnabled: Boolean,
        authSecret: String?,
        authPin: String?,
    ): StartedBridge {
        if (!Shizuku.pingBinder()) throw IOException("Shizuku service is not running")
        if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            throw IOException("Shizuku permission is not granted")
        }

        val bound = CompletableDeferred<IScrcpyBridge>()
        val args = Shizuku.UserServiceArgs(ComponentName(context, ShizukuBridgeService::class.java))
            .daemon(false)
            .processNameSuffix("bridge")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)

        val conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                val stub = IScrcpyBridge.Stub.asInterface(service)
                if (stub != null) bound.complete(stub)
                else bound.completeExceptionally(IOException("Null Shizuku bridge binder"))
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                shizukuService = null
            }
        }
        shizukuArgs = args
        shizukuConnection = conn
        withContext(Dispatchers.Main) {
            Shizuku.bindUserService(args, conn)
        }

        val bridge = withTimeout(10_000) { bound.await() }
        shizukuService = bridge

        val pfd = ParcelFileDescriptor.open(cachedJar, ParcelFileDescriptor.MODE_READ_ONLY)
        val staged = pfd.use { bridge.stageServerJar(it) }
        if (!staged) throw IOException("Shizuku failed to stage scrcpy-server jar")
        val boundPort = bridge.startBridge(port, tlsEnabled, authSecret, authPin)
        if (boundPort <= 0) {
            throw IOException("Shizuku bridge failed to bind port $port")
        }
        return StartedBridge(ActiveBackend.SHIZUKU, boundPort, bridge.certFingerprint?.takeIf { it.isNotBlank() })
    }

    private suspend fun startViaRoot(
        cachedJar: File,
        port: Int,
        tlsEnabled: Boolean,
        authSecret: String?,
        authPin: String?,
    ): StartedBridge {
        val apkPath = context.applicationInfo.sourceDir
        val remoteJar = ScrcpyServerVersion.DEFAULT.remotePath
        val stageCmd = "cp ${ScrcpyOptions.shellQuote(cachedJar.absolutePath)} $remoteJar && chmod 644 $remoteJar"
        val stageProc = ProcessBuilder("su", "-c", stageCmd).redirectErrorStream(true).start()
        if (!stageProc.waitFor(5, java.util.concurrent.TimeUnit.SECONDS) || stageProc.exitValue() != 0) {
            runCatching { stageProc.destroy() }
            throw IOException("Root failed to stage scrcpy-server jar")
        }

        val launchCmd = buildString {
            append("CLASSPATH=").append(ScrcpyOptions.shellQuote(apkPath))
            append(" exec app_process / com.scrcpy.remote.companion.RootBridgeMain ")
            append(remoteJar).append(' ').append(port)
        }
        return try {
            launchRootBridgeProcess(listOf("su", "2000", "-c", launchCmd), port, tlsEnabled, authSecret, authPin)
        } catch (_: Throwable) {
            stop()
            launchRootBridgeProcess(listOf("su", "-c", launchCmd), port, tlsEnabled, authSecret, authPin)
        }
    }

    private suspend fun launchRootBridgeProcess(
        command: List<String>,
        port: Int,
        tlsEnabled: Boolean,
        authSecret: String?,
        authPin: String?,
    ): StartedBridge {
        val pb = ProcessBuilder(command).redirectErrorStream(true)
        val proc = pb.start()
        synchronized(stateLock) { rootProcess = proc }
        val configLine = buildString {
            append("tls=").append(if (tlsEnabled) "1" else "0")
            if (!authSecret.isNullOrBlank()) append(" secret=").append(authSecret)
            if (!authPin.isNullOrBlank()) append(" pin=").append(authPin)
        }
        proc.outputStream.write((configLine + "\n").toByteArray(Charsets.UTF_8))
        proc.outputStream.flush()

        val ready = CompletableDeferred<StartedBridge>()
        val output = StringBuilder()
        val readerThread = Thread({
            try {
                val reader = proc.inputStream.bufferedReader()
                while (true) {
                    val line = reader.readLine() ?: break
                    synchronized(output) { output.appendLine(line) }
                    val trimmed = line.trim()
                    if (trimmed.startsWith("SCRCPY_BRIDGE_READY:")) {
                        val parts = trimmed.removePrefix("SCRCPY_BRIDGE_READY:").split(':')
                        val boundPort = parts.getOrNull(0)?.toIntOrNull() ?: port
                        val fp = parts.getOrNull(1)?.takeIf { it.isNotBlank() }
                        ready.complete(StartedBridge(ActiveBackend.ROOT, boundPort, fp))
                        while (reader.readLine() != null) {}
                        return@Thread
                    }
                    if (line.contains("SCRCPY_BRIDGE_FAILED")) break
                }
                if (!ready.isCompleted) {
                    val msg = synchronized(output) { output.toString().trim() }
                    ready.completeExceptionally(IOException(msg.ifEmpty { "Root bridge failed to start" }))
                }
            } catch (t: Throwable) {
                if (!ready.isCompleted) ready.completeExceptionally(t)
            }
        }, "root-bridge-reader").apply {
            isDaemon = true
            start()
        }

        return try {
            withTimeout(10_000L) { ready.await() }
        } catch (t: Throwable) {
            runCatching { proc.destroy() }
            readerThread.interrupt()
            throw t
        }
    }


    fun resetDisplaySize(): Boolean {
        return runCatching {
            val proc = ProcessBuilder("su", "-c", "wm size reset").redirectErrorStream(true).start()
            proc.waitFor(3, java.util.concurrent.TimeUnit.SECONDS) && proc.exitValue() == 0
        }.getOrDefault(false)
    }

    companion object {
        private const val TAG = "PrivilegeBackend"
    }
}
