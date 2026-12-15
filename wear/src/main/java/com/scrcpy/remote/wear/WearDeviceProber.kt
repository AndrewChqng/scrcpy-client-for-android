package com.scrcpy.remote.wear

import android.content.Context
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.Wearable
import com.scrcpy.remote.adb.AdbDeviceConnection
import com.scrcpy.remote.scrcpy.DirectBridgeProtocol
import com.scrcpy.remote.scrcpy.DirectBridgeTls
import android.util.Log
import com.scrcpy.remote.scrcpy.DeviceEncoder
import com.scrcpy.remote.scrcpy.DisplayResize
import com.scrcpy.remote.scrcpy.ScrcpySession
import com.scrcpy.remote.scrcpy.ProbeResponse
import com.scrcpy.remote.scrcpy.ScrcpyCodecs
import com.scrcpy.remote.scrcpy.VideoCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit

data class WearConnectRequest(
    val host: String,
    val port: Int,
    val deviceId: String?,
    val deviceName: String,
    val directCompanion: Boolean,
    val wearNodeId: String? = null,
)

data class CodecCapability(
    val codec: VideoCodec,
    val phoneHwEncoder: Boolean,
    val watchHwDecoder: Boolean,
)

data class DeviceProbeResult(
    val deviceName: String,
    val transportLabel: String,
    val phoneWidth: Int,
    val phoneHeight: Int,
    val codecs: List<CodecCapability>,
    val resolvedLanHost: String? = null,
    val resolvedLanPort: Int? = null,
)

object WearDeviceProber {
    private const val TAG = "WearDeviceProber"
    suspend fun probe(
        context: Context,
        request: WearConnectRequest,
        onStatus: (String) -> Unit,
    ): DeviceProbeResult = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        when {
            request.wearNodeId != null -> probeDataLayer(appContext, request, onStatus)
            request.directCompanion -> probeDirectTcp(request.host, request.port, "LAN", onStatus)
            else -> probeAdb(appContext, request, onStatus)
        }
    }

    private suspend fun probeDataLayer(
        context: Context,
        request: WearConnectRequest,
        onStatus: (String) -> Unit,
    ): DeviceProbeResult {
        val nodeId = request.wearNodeId!!
        onStatus("Waking ${request.deviceName}…")
        val reply = WearDataLayerTransport.wakePhoneCompanion(context, nodeId)
        if (reply != null && reply.startsWith("ERR:")) {
            throw IOException(reply.removePrefix("ERR:").ifBlank { "Phone companion failed to start" })
        }

        val ready = DirectBridgeProtocol.parseReadyPayload(reply)
        if (ready != null) {
            onStatus("Checking Wi-Fi ${ready.host}:${ready.port}…")
            val tcpProbe = runCatching {
                probeTcpSocket(
                    host = ready.host,
                    port = ready.port,
                    connectTimeoutMs = 1_500,
                    tlsEnabled = ready.tlsEnabled,
                    authSecret = ready.authSecret,
                    certFingerprint = ready.certFingerprint,
                )
            }.getOrNull()
            if (tcpProbe != null) {
                return buildResult(
                    response = tcpProbe,
                    fallbackName = request.deviceName,
                    transportLabel = "Wi-Fi",
                    resolvedLanHost = ready.host,
                    resolvedLanPort = ready.port,
                )
            }
        }

        onStatus("Checking Bluetooth Data Layer…")
        val channelClient = Wearable.getChannelClient(context)
        val channel = Tasks.await(
            channelClient.openChannel(nodeId, DirectBridgeProtocol.WEAR_PATH_VIDEO),
            10,
            TimeUnit.SECONDS,
        )
        try {
            val out = Tasks.await(channelClient.getOutputStream(channel), 5, TimeUnit.SECONDS)
            val input = Tasks.await(channelClient.getInputStream(channel), 5, TimeUnit.SECONDS)
            out.write((DirectBridgeProtocol.formatProbeLine() + "\n").toByteArray(Charsets.UTF_8))
            out.flush()
            val line = DirectBridgeProtocol.readUtf8Line(input)
            val parsed = DirectBridgeProtocol.parseProbeResponse(line)
                ?: throw IOException(line.removePrefix("ERR ").ifBlank { "Phone probe failed" })
            return buildResult(parsed, request.deviceName, "BT")
        } finally {
            runCatching { Tasks.await(channelClient.close(channel), 2, TimeUnit.SECONDS) }
        }
    }

    private suspend fun probeDirectTcp(
        host: String,
        port: Int,
        transportLabel: String,
        onStatus: (String) -> Unit,
    ): DeviceProbeResult {
        onStatus("Checking $host:$port…")
        val response = probeTcpSocket(host, port, connectTimeoutMs = 3_000)
        return buildResult(response, host, transportLabel, host, port)
    }

    private suspend fun probeTcpSocket(
        host: String,
        port: Int,
        connectTimeoutMs: Int,
        tlsEnabled: Boolean = false,
        authSecret: String? = null,
        certFingerprint: String? = null,
    ): ProbeResponse {
        val socket = if (tlsEnabled) {
            DirectBridgeTls.createClientSslContext(certFingerprint).socketFactory.createSocket()
        } else {
            Socket()
        }
        val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion {
            runCatching { socket.close() }
        }
        try {
            socket.use { s ->
                s.tcpNoDelay = true
                s.soTimeout = 4_000
                s.connect(InetSocketAddress(host, port), connectTimeoutMs)
                if (s is javax.net.ssl.SSLSocket) {
                    s.startHandshake()
                }
                val out = s.getOutputStream()
                val input = s.getInputStream()
                if (!authSecret.isNullOrBlank()) {
                    DirectBridgeProtocol.performAuthHandshake(input, out, authSecret)
                }
                out.write((DirectBridgeProtocol.formatProbeLine() + "\n").toByteArray(Charsets.UTF_8))
                out.flush()
                val line = DirectBridgeProtocol.readUtf8Line(input)
                return DirectBridgeProtocol.parseProbeResponse(line)
                    ?: throw IOException(line.removePrefix("ERR ").ifBlank { "Device probe failed" })
            }
        } finally {
            cancelHandle?.dispose()
        }
    }

    private fun probeAdb(
        context: Context,
        request: WearConnectRequest,
        onStatus: (String) -> Unit,
    ): DeviceProbeResult {
        onStatus("Connecting ADB ${request.host}:${request.port}…")
        val adb = AdbDeviceConnection.create(context)
        try {
            if (!adb.connect(request.host, request.port)) {
                throw IOException("ADB handshake failed")
            }
            onStatus("Querying display & codecs…")
            val wmOut = runCatching { adb.runShellCommand("wm size", 4_000) }.getOrDefault("")
            val modelOut = runCatching { adb.runShellCommand("getprop ro.product.model", 3_000) }.getOrDefault("")
            val physical = DisplayResize.parsePhysicalSize(wmOut)
            val width = physical?.first ?: 0
            val height = physical?.second ?: 0
            val model = modelOut.trim().ifBlank { request.deviceName }
            val watchDecoders = VideoCodec.supported().toSet()
            onStatus("Querying phone encoders…")
            val phoneHw = queryPhoneHardwareEncoders(context, adb)
            val codecs = WearStreamConfig.CODEC_OPTIONS
                .filter { it in watchDecoders }
                .map { codec ->
                    CodecCapability(
                        codec = codec,
                        phoneHwEncoder = phoneHw?.contains(codec) ?: (codec == VideoCodec.H264 || codec == VideoCodec.H265),
                        watchHwDecoder = ScrcpyCodecs.hasHardwareDecoder(codec),
                    )
                }
            return DeviceProbeResult(
                deviceName = model,
                transportLabel = "ADB",
                phoneWidth = width,
                phoneHeight = height,
                codecs = codecs,
            )
        } finally {
            runCatching { adb.disconnect() }
        }
    }

    /** Codecs the phone encodes in hardware, or null if the device could not be asked in time. */
    private fun queryPhoneHardwareEncoders(context: Context, adb: AdbDeviceConnection): Set<VideoCodec>? {
        val executor = java.util.concurrent.Executors.newSingleThreadExecutor()
        return try {
            val encoders = executor.submit<List<DeviceEncoder>> {
                ScrcpySession.listVideoEncodersOver(context, adb)
            }.get(6, java.util.concurrent.TimeUnit.SECONDS)
            encoders.filter { it.isHardware() }.mapNotNull { enc ->
                when (enc.codec.lowercase()) {
                    "h264" -> VideoCodec.H264
                    "h265" -> VideoCodec.H265
                    "vp9" -> VideoCodec.VP9
                    "av1" -> VideoCodec.AV1
                    else -> null
                }
            }.toSet()
        } catch (e: Exception) {
            Log.w(TAG, "Encoder query failed, assuming defaults", e)
            null
        } finally {
            executor.shutdownNow()
        }
    }

    private fun DeviceEncoder.isHardware(): Boolean = when (acceleration) {
        "hw", "hybrid" -> true
        "sw" -> false
        else -> !name.startsWith("c2.android.", true) && !name.startsWith("OMX.google.", true)
    }

    private fun buildResult(
        response: ProbeResponse,
        fallbackName: String,
        transportLabel: String,
        resolvedLanHost: String? = null,
        resolvedLanPort: Int? = null,
    ): DeviceProbeResult {
        val watchSupported = VideoCodec.supported().toSet()
        val capabilities = response.codecs
            .filter { it.codec in watchSupported }
            .map { probed ->
                CodecCapability(
                    codec = probed.codec,
                    phoneHwEncoder = probed.hardwareEncoder,
                    watchHwDecoder = ScrcpyCodecs.hasHardwareDecoder(probed.codec),
                )
            }
            .ifEmpty {
                listOf(
                    CodecCapability(
                        codec = VideoCodec.H264,
                        phoneHwEncoder = true,
                        watchHwDecoder = ScrcpyCodecs.hasHardwareDecoder(VideoCodec.H264),
                    ),
                )
            }
        return DeviceProbeResult(
            deviceName = response.model.ifBlank { fallbackName },
            transportLabel = transportLabel,
            phoneWidth = response.width,
            phoneHeight = response.height,
            codecs = capabilities,
            resolvedLanHost = resolvedLanHost,
            resolvedLanPort = resolvedLanPort,
        )
    }
}
