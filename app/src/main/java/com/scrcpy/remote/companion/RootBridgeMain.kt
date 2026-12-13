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
        val bridge = ScrcpyTcpBridge(jarPath, port)
        val boundPort = bridge.start()
        if (boundPort <= 0) {
            System.err.println("SCRCPY_BRIDGE_FAILED")
            exitProcess(1)
        }
        println("SCRCPY_BRIDGE_READY:$boundPort")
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
