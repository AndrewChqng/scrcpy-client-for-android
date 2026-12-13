package com.scrcpy.remote.companion

import android.os.ParcelFileDescriptor
import java.io.File
import kotlin.system.exitProcess

/**
 * Shizuku UserService running with shell (UID 2000) privileges.
 */
class ShizukuBridgeService : IScrcpyBridge.Stub() {
    private val lock = Any()
    private var bridge: ScrcpyTcpBridge? = null

    override fun stageServerJar(source: ParcelFileDescriptor?, destPath: String?): Boolean {
        if (source == null || destPath.isNullOrBlank()) return false
        return try {
            val target = File(destPath)
            target.parentFile?.mkdirs()
            ParcelFileDescriptor.AutoCloseInputStream(source).use { input ->
                target.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
            target.setReadable(true, false)
            true
        } catch (_: Throwable) {
            false
        }
    }

    override fun startBridge(serverJarPath: String?, port: Int): Int {
        if (serverJarPath.isNullOrBlank() || port !in 0..65535) return -1
        synchronized(lock) {
            bridge?.stop()
            val instance = ScrcpyTcpBridge(serverJarPath, port)
            val boundPort = instance.start()
            bridge = if (boundPort > 0) instance else null
            return boundPort
        }
    }

    override fun stopBridge() {
        synchronized(lock) {
            bridge?.stop()
            bridge = null
        }
    }

    override fun isRunning(): Boolean = synchronized(lock) {
        bridge?.isRunning() == true
    }

    override fun getActiveClients(): Int = synchronized(lock) {
        bridge?.activeClientCount() ?: 0
    }

    override fun destroy() {
        stopBridge()
        exitProcess(0)
    }
}
