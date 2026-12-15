package com.scrcpy.remote.scrcpy

import android.content.Context
import android.util.Log
import com.scrcpy.remote.adb.AdbDeviceConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

private const val TAG = "AdbDeviceProber"

data class AdbDeviceProbeResult(
    val deviceModel: String,
    val width: Int,
    val height: Int,
    val encoders: List<DeviceEncoder>,
)

suspend fun probeAdbDevice(
    context: Context,
    host: String,
    port: Int,
    fallbackName: String,
    onStatus: (String) -> Unit = {},
): AdbDeviceProbeResult = withContext(Dispatchers.IO) {
    val appContext = context.applicationContext
    val adb = AdbDeviceConnection.create(appContext)
    val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion {
        runCatching { adb.disconnect() }
    }
    try {
        onStatus("Connecting to $host:$port…")
        if (!adb.connect(host, port)) {
            throw IOException("ADB handshake failed")
        }
        currentCoroutineContext().ensureActive()
        onStatus("Querying display & model…")
        val wmOut = runCatching { adb.runShellCommand("wm size", 4_000) }.getOrDefault("")
        val modelOut = runCatching { adb.runShellCommand("getprop ro.product.model", 3_000) }.getOrDefault("")
        val physical = DisplayResize.parsePhysicalSize(wmOut)
        val width = physical?.first ?: 0
        val height = physical?.second ?: 0
        val model = modelOut.trim().ifBlank { fallbackName }

        onStatus("Querying video encoders…")
        val executor = Executors.newSingleThreadExecutor()
        val encoders = try {
            executor.submit<List<DeviceEncoder>> {
                ScrcpySession.listVideoEncodersOver(appContext, adb)
            }.get(6, TimeUnit.SECONDS)
        } catch (e: Exception) {
            Log.w(TAG, "Encoder query failed, using defaults", e)
            emptyList()
        } finally {
            executor.shutdownNow()
        }

        AdbDeviceProbeResult(
            deviceModel = model,
            width = width,
            height = height,
            encoders = encoders,
        )
    } finally {
        cancelHandle?.dispose()
        runCatching { adb.disconnect() }
    }
}
