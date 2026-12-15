package com.scrcpy.remote.companion

import com.scrcpy.remote.scrcpy.DirectBridgeProtocol
import com.scrcpy.remote.scrcpy.ScrcpyServerVersion
import java.io.File
import java.security.MessageDigest
import kotlin.system.exitProcess

/**
 * Entry point launched via `su -c "CLASSPATH=<apk> app_process / com.scrcpy.remote.companion.RootBridgeMain <jar> <port>"`.
 */
object RootBridgeMain {
    @JvmStatic
    fun main(args: Array<String>) {
        if (args.isEmpty()) {
            System.err.println("Usage: RootBridgeMain <serverJarPath> [port]")
            exitProcess(2)
        }
        val jarPath = args[0]
        val port = args.getOrNull(1)?.toIntOrNull() ?: DirectBridgeProtocol.DEFAULT_PORT
        if (!verifySha256(File(jarPath), ScrcpyServerVersion.DEFAULT.sha256)) {
            System.err.println("SCRCPY_BRIDGE_FAILED: server jar sha256 mismatch")
            exitProcess(1)
        }

        val configLine = readLineFromStdin()
        var tlsEnabled = false
        var authSecret: String? = null
        var authPin: String? = null
        configLine.split(' ').forEach { token ->
            val eq = token.indexOf('=')
            if (eq > 0) {
                val k = token.substring(0, eq)
                val v = token.substring(eq + 1)
                when (k) {
                    "tls" -> tlsEnabled = v == "1"
                    "secret" -> authSecret = v.takeIf { it.isNotBlank() }
                    "pin" -> authPin = v.takeIf { it.isNotBlank() }
                }
            }
        }
        val bridge = ScrcpyTcpBridge(
            serverJarPath = jarPath,
            port = port,
            tlsEnabled = tlsEnabled,
            authSecret = authSecret,
            authPin = authPin,
        )
        val boundPort = bridge.start()
        if (boundPort <= 0) {
            System.err.println("SCRCPY_BRIDGE_FAILED")
            exitProcess(1)
        }
        println("SCRCPY_BRIDGE_READY:$boundPort:${bridge.certFingerprint.orEmpty()}")
        System.out.flush()

        Runtime.getRuntime().addShutdownHook(Thread { bridge.stop() })
        try {
            while (System.`in`.read() != -1) {
                // Keep alive until parent closes stdin.
            }
        } catch (_: Throwable) {
        } finally {
            bridge.stop()
        }
    }

    private fun readLineFromStdin(): String {
        val sb = StringBuilder()
        while (true) {
            val b = System.`in`.read()
            if (b == -1 || b == '\n'.code) break
            if (b != '\r'.code) sb.append(b.toChar())
        }
        return sb.toString().trim()
    }

    private fun verifySha256(file: File, expectedHex: String): Boolean {
        if (!file.isFile) return false
        return runCatching {
            val md = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    md.update(buf, 0, read)
                }
            }
            val actual = md.digest().joinToString("") { "%02x".format(it) }
            actual.equals(expectedHex, ignoreCase = true)
        }.getOrDefault(false)
    }
}
