package com.scrcpy.remote.wear

import android.content.Context
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.Wearable
import com.scrcpy.remote.adb.AdbDeviceConnection
import com.scrcpy.remote.scrcpy.DirectBridgeProtocol
import com.scrcpy.remote.scrcpy.ProbeResponse
import com.scrcpy.remote.scrcpy.ScrcpyCodecs
import com.scrcpy.remote.scrcpy.VideoCodec
import kotlinx.coroutines.Dispatchers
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

    private fun probeDataLayer(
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

        val lan = WearDataLayerTransport.parseEndpoint(reply)
        if (lan != null) {
            onStatus("Checking Wi-Fi ${lan.first}:${lan.second}…")
            val tcpProbe = runCatching {
                probeTcpSocket(lan.first, lan.second, connectTimeoutMs = 1_500)
            }.getOrNull()
            if (tcpProbe != null) {
                return buildResult(
                    response = tcpProbe,
                    fallbackName = request.deviceName,
                    transportLabel = "Wi-Fi",
                    resolvedLanHost = lan.first,
                    resolvedLanPort = lan.second,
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

    private fun probeDirectTcp(
        host: String,
        port: Int,
        transportLabel: String,
        onStatus: (String) -> Unit,
    ): DeviceProbeResult {
        onStatus("Checking $host:$port…")
        val response = probeTcpSocket(host, port, connectTimeoutMs = 3_000)
        return buildResult(response, host, transportLabel, host, port)
    }

    private fun probeTcpSocket(host: String, port: Int, connectTimeoutMs: Int): ProbeResponse {
        Socket().use { socket ->
            socket.tcpNoDelay = true
            socket.soTimeout = 4_000
            socket.connect(InetSocketAddress(host, port), connectTimeoutMs)
            val out = socket.getOutputStream()
            out.write((DirectBridgeProtocol.formatProbeLine() + "\n").toByteArray(Charsets.UTF_8))
            out.flush()
            val line = DirectBridgeProtocol.readUtf8Line(socket.getInputStream())
            return DirectBridgeProtocol.parseProbeResponse(line)
                ?: throw IOException(line.removePrefix("ERR ").ifBlank { "Device probe failed" })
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
            val match = Regex("Physical size:\\s*(\\d+)x(\\d+)").find(wmOut)
            val width = match?.groupValues?.get(1)?.toIntOrNull() ?: 0
            val height = match?.groupValues?.get(2)?.toIntOrNull() ?: 0
            val model = modelOut.trim().ifBlank { request.deviceName }
            val watchDecoders = VideoCodec.supported().toSet()
            val codecs = WearStreamConfig.CODEC_OPTIONS
                .filter { it in watchDecoders }
                .map { codec ->
                    CodecCapability(
                        codec = codec,
                        phoneHwEncoder = codec == VideoCodec.H264 || codec == VideoCodec.H265,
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
