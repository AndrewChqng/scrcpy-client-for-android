package com.scrcpy.remote.companion

import android.os.ParcelFileDescriptor
import com.scrcpy.remote.scrcpy.ScrcpyServerVersion
import java.io.File
import java.security.MessageDigest
import kotlin.system.exitProcess

/**
 * Shizuku UserService running with shell (UID 2000) privileges.
 */
class ShizukuBridgeService : IScrcpyBridge.Stub() {
    private val lock = Any()
    private var bridge: ScrcpyTcpBridge? = null

    override fun stageServerJar(source: ParcelFileDescriptor?): Boolean {
        if (source == null) return false
        return try {
            val server = ScrcpyServerVersion.DEFAULT
            val target = File(server.remotePath)
            target.parentFile?.mkdirs()
            ParcelFileDescriptor.AutoCloseInputStream(source).use { input ->
                target.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
            if (!verifySha256(target, server.sha256)) {
                target.delete()
                return false
            }
            target.setReadable(true, false)
            true
        } catch (_: Throwable) {
            false
        }
    }

    override fun startBridge(port: Int, tlsEnabled: Boolean, authSecret: String?, authPin: String?): Int {
        if (port !in 0..65535) return -1
        val server = ScrcpyServerVersion.DEFAULT
        val jarFile = File(server.remotePath)
        if (!verifySha256(jarFile, server.sha256)) return -1
        synchronized(lock) {
            bridge?.stop()
            val instance = ScrcpyTcpBridge(
                serverJarPath = server.remotePath,
                port = port,
                tlsEnabled = tlsEnabled,
                authSecret = authSecret,
                authPin = authPin,
            )
            val boundPort = instance.start()
            bridge = if (boundPort > 0) instance else null
            return boundPort
        }
    }

    override fun getCertFingerprint(): String? = synchronized(lock) {
        bridge?.certFingerprint
    }

    private fun verifySha256(file: File, expectedHex: String): Boolean {
        if (!file.isFile) return false
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(8192)
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                digest.update(buf, 0, read)
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        return actual.equals(expectedHex, ignoreCase = true)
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
