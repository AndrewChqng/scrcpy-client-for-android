package com.scrcpy.remote.companion

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.util.Log
import com.scrcpy.remote.BuildConfig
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
)

class PrivilegeBackend(private val context: Context) {
    private var rootProcess: Process? = null
    private var shizukuService: IScrcpyBridge? = null
    private var shizukuConnection: ServiceConnection? = null
    private var shizukuArgs: Shizuku.UserServiceArgs? = null

    fun probeStatus(): PrivilegeStatus {
        val shizukuRunning = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        val shizukuGranted = shizukuRunning && runCatching {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
        val pathDirs = System.getenv("PATH")?.split(':').orEmpty()
        val suCandidates = listOf("/system/bin/su", "/system/xbin/su", "/sbin/su", "/su/bin/su") +
            pathDirs.map { "$it/su" }
        val rootAvailable = suCandidates.any { File(it).exists() }
        return PrivilegeStatus(shizukuRunning, shizukuGranted, rootAvailable)
    }

    suspend fun start(mode: HostMode, port: Int): StartedBridge {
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
                val boundPort = when (backend) {
                    ActiveBackend.SHIZUKU -> startViaShizuku(cachedJar, port)
                    ActiveBackend.ROOT -> startViaRoot(cachedJar, port)
                }
                return StartedBridge(backend, boundPort)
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
        context.assets.open(server.assetName).use { input ->
            outFile.outputStream().use { output ->
                input.copyTo(output)
            }
        }
        return outFile
    }

    private suspend fun startViaShizuku(cachedJar: File, port: Int): Int {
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
        val staged = pfd.use { bridge.stageServerJar(it, REMOTE_SERVER_JAR) }
        if (!staged) throw IOException("Shizuku failed to stage scrcpy-server jar")
        val boundPort = bridge.startBridge(REMOTE_SERVER_JAR, port)
        if (boundPort <= 0) {
            throw IOException("Shizuku bridge failed to bind port $port")
        }
        return boundPort
    }

    private fun startViaRoot(cachedJar: File, port: Int): Int {
        val apkPath = context.applicationInfo.sourceDir
        val cmd = buildString {
            append("cp ").append(shellQuote(cachedJar.absolutePath)).append(' ').append(REMOTE_SERVER_JAR)
            append(" && chmod 644 ").append(REMOTE_SERVER_JAR)
            append(" && CLASSPATH=").append(shellQuote(apkPath))
            append(" exec app_process / com.scrcpy.remote.companion.RootBridgeMain ")
            append(REMOTE_SERVER_JAR).append(' ').append(port)
        }
        val proc = ProcessBuilder("su", "-c", cmd)
            .redirectErrorStream(true)
            .start()
        rootProcess = proc

        val reader = proc.inputStream.bufferedReader()
        val deadline = System.currentTimeMillis() + 10_000L
        val output = StringBuilder()
        while (System.currentTimeMillis() < deadline) {
            val line = reader.readLine() ?: break
            output.appendLine(line)
            val trimmed = line.trim()
            if (trimmed.startsWith("SCRCPY_BRIDGE_READY:")) {
                val boundPort = trimmed.substringAfter(':').toIntOrNull() ?: port
                Thread({
                    runCatching { while (reader.readLine() != null) {} }
                }, "root-bridge-drain").apply {
                    isDaemon = true
                    start()
                }
                return boundPort
            }
            if (line.contains("SCRCPY_BRIDGE_FAILED")) break
        }
        throw IOException(output.toString().trim().ifEmpty { "Root bridge failed to start" })
    }

    private fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    companion object {
        private const val TAG = "PrivilegeBackend"
        private const val REMOTE_SERVER_JAR = "/data/local/tmp/scrcpy-watch-server-v5.1.jar"
    }
}
