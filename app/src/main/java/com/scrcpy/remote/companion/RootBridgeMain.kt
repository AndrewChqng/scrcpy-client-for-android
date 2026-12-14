package com.scrcpy.remote.companion

import com.scrcpy.remote.scrcpy.DirectBridgeProtocol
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
        val tlsEnabled = System.getenv("SCRCPY_TLS") == "1"
        val authSecret = System.getenv("SCRCPY_AUTH_SECRET")?.takeIf { it.isNotBlank() }
        val authPin = System.getenv("SCRCPY_AUTH_PIN")?.takeIf { it.isNotBlank() }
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
}
