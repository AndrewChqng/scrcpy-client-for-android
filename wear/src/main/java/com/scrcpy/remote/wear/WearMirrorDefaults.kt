package com.scrcpy.remote.wear

import android.media.MediaCodecList
import android.net.Uri
import com.scrcpy.remote.data.MirrorSettings
import com.scrcpy.remote.data.PlaybackSyncMode
import com.scrcpy.remote.scrcpy.DirectBridgeProtocol
import com.scrcpy.remote.scrcpy.ScrcpyCodecs
import com.scrcpy.remote.scrcpy.VideoCodec
import java.net.URI
import java.net.URLDecoder

data class WearConnectTarget(
    val host: String,
    val port: Int,
    val directCompanion: Boolean,
)

enum class WearDisplayMode(
    val label: String,
    val physicalResize: String?,
) {
    NATIVE("Native Phone", physicalResize = null),
    SQUARE("Square 1:1", physicalResize = "1:1"),
    COMPACT("3:4 Compact", physicalResize = "3:4"),
    ;

    fun next(): WearDisplayMode = entries[(ordinal + 1) % entries.size]
}

data class WearStreamConfig(
    val maxSize: Int = DEFAULT_MAX_SIZE,
    val bitRateKbps: Int = DEFAULT_BITRATE_KBPS,
    val maxFps: Int = DEFAULT_MAX_FPS,
    val videoCodec: VideoCodec = DEFAULT_VIDEO_CODEC,
    val displayMode: WearDisplayMode = WearDisplayMode.NATIVE,
    val lowBandwidthMode: Boolean = false,
) {
    val videoCodecOptions: String?
        get() = if (lowBandwidthMode) BLUETOOTH_CODEC_OPTIONS else null

    val summary: String
        get() = buildString {
            append("${maxSize}p · ${formatBitrateKbps(bitRateKbps)} · ${maxFps}fps · ${videoCodec.label}")
            if (lowBandwidthMode) append(" · BT")
        }

    fun nextResolution(): WearStreamConfig = copy(maxSize = cycleNext(RESOLUTION_OPTIONS, maxSize))
    fun nextBitrate(): WearStreamConfig = copy(bitRateKbps = cycleNext(BITRATE_KBPS_OPTIONS, bitRateKbps))
    fun nextFps(): WearStreamConfig = copy(maxFps = cycleNext(FPS_OPTIONS, maxFps))
    fun nextCodec(): WearStreamConfig = copy(videoCodec = cycleNext(CODEC_OPTIONS, videoCodec))
    fun nextDisplayMode(): WearStreamConfig = copy(displayMode = displayMode.next())
    fun toggleLowBandwidthMode(): WearStreamConfig = copy(lowBandwidthMode = !lowBandwidthMode)

    fun withBluetoothPreset(preferredCodec: VideoCodec): WearStreamConfig = copy(
        maxSize = 640,
        bitRateKbps = 600,
        maxFps = 20,
        videoCodec = preferredCodec,
        lowBandwidthMode = true,
    )

    companion object {
        const val DEFAULT_MAX_SIZE = 720
        const val DEFAULT_BITRATE_KBPS = 2000
        const val DEFAULT_MAX_FPS = 30
        val DEFAULT_VIDEO_CODEC = VideoCodec.H264
        const val BLUETOOTH_CODEC_OPTIONS = "bitrate-mode=2,i-frame-interval=10,max-bframes=0,low-latency=1,priority=0"

        val RESOLUTION_OPTIONS = listOf(640, 720, 960, 1080, 1280, 1600)
        val BITRATE_KBPS_OPTIONS = listOf(250, 500, 750, 1000, 2000, 4000, 8000, 12000, 16000)
        val FPS_OPTIONS = listOf(15, 24, 30, 45, 60)
        val CODEC_OPTIONS = listOf(VideoCodec.H264, VideoCodec.H265, VideoCodec.VP9, VideoCodec.AV1)

        val RESOLUTION_SLIDER_STEPS = (640..1600 step 40).toList()
        val BITRATE_SLIDER_STEPS = listOf(
            100, 200, 300, 400, 500, 600, 700, 800, 900,
            1000, 1250, 1500, 1750, 2000, 2500, 3000, 3500, 4000,
            5000, 6000, 8000, 10000, 12000, 16000,
        )
        val FPS_SLIDER_STEPS = listOf(15, 20, 24, 25, 30, 35, 40, 45, 50, 55, 60)

        fun formatBitrateKbps(kbps: Int): String = when {
            kbps < 1000 -> "$kbps kbps"
            kbps % 1000 == 0 -> "${kbps / 1000} Mbps"
            kbps % 100 == 0 -> "${kbps / 1000}.${(kbps % 1000) / 100} Mbps"
            else -> String.format("%.2f Mbps", kbps / 1000f)
        }

        private fun cycleNext(options: List<Int>, current: Int): Int {
            val next = options.firstOrNull { it > current }
            return next ?: options.first()
        }

        private fun <T> cycleNext(options: List<T>, current: T): T {
            val idx = options.indexOf(current)
            return if (idx < 0) options.first() else options[(idx + 1) % options.size]
        }
    }
}

object WearMirrorDefaults {
    const val DEFAULT_ADB_PORT = 5555

    fun hasHardwareDecoder(codec: VideoCodec): Boolean {
        val mime = ScrcpyCodecs.videoMimeType(codec)
        return runCatching {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { info ->
                !info.isEncoder &&
                    info.isHardwareAccelerated &&
                    info.supportedTypes.any { it.equals(mime, ignoreCase = true) }
            }
        }.getOrDefault(false)
    }

    fun toMirrorSettings(config: WearStreamConfig = WearStreamConfig()): MirrorSettings = MirrorSettings(
        maxSize = config.maxSize,
        videoBitRateMbps = (config.bitRateKbps / 1000).coerceIn(1, 30),
        maxFps = config.maxFps,
        videoCodec = config.videoCodec,
        audioEnabled = false,
        syncMode = PlaybackSyncMode.LOW_LATENCY,
        keepActive = true,
        clipboardAutosync = false,
        captureEdgeGestures = true,
    )

    fun toScrcpyOptions(config: WearStreamConfig = WearStreamConfig()): com.scrcpy.remote.scrcpy.ScrcpyOptions =
        toMirrorSettings(config).toOptions().copy(
            videoBitRate = config.bitRateKbps * 1_000,
            videoCodecOptions = config.videoCodecOptions,
        )

    /**
     * Parses `scrcpy://connect?host=...&port=...` or `scrcpy://direct?host=...&port=...`.
     */
    fun parseConnectDeepLink(uri: Uri?): WearConnectTarget? = parseConnectDeepLink(uri?.toString())

    fun parseConnectDeepLink(rawUri: String?): WearConnectTarget? {
        if (rawUri.isNullOrBlank()) return null
        val parsed = runCatching { URI(rawUri) }.getOrNull() ?: return null
        if (!parsed.scheme.equals("scrcpy", ignoreCase = true)) return null
        val direct = parsed.host.equals("direct", ignoreCase = true)
        val params = parsed.rawQuery.orEmpty().split('&')
            .mapNotNull { pair ->
                val idx = pair.indexOf('=')
                if (idx <= 0) null
                else URLDecoder.decode(pair.substring(0, idx), "UTF-8") to
                    URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
            }
            .toMap()
        val hostParam = params["host"]?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val portParam = params["port"]?.trim()
        val defaultPort = if (direct) DirectBridgeProtocol.DEFAULT_PORT else DEFAULT_ADB_PORT
        val port = if (portParam.isNullOrEmpty()) {
            defaultPort
        } else {
            portParam.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
        }
        return WearConnectTarget(hostParam, port, directCompanion = direct)
    }
}
