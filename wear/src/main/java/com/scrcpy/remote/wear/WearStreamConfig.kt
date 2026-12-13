package com.scrcpy.remote.wear

import com.scrcpy.remote.data.MirrorSettings
import com.scrcpy.remote.data.PlaybackSyncMode
import com.scrcpy.remote.scrcpy.ScrcpyDeepLinks
import com.scrcpy.remote.scrcpy.VideoCodec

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
    const val DEFAULT_ADB_PORT = ScrcpyDeepLinks.DEFAULT_ADB_PORT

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
        autoReconnect = true,
    )

    fun toScrcpyOptions(config: WearStreamConfig = WearStreamConfig()): com.scrcpy.remote.scrcpy.ScrcpyOptions =
        toMirrorSettings(config).toOptions().copy(
            videoBitRate = config.bitRateKbps * 1_000,
            videoCodecOptions = config.videoCodecOptions,
        )
}

@kotlinx.serialization.Serializable
private data class WearStreamConfigDto(
    val maxSize: Int = WearStreamConfig.DEFAULT_MAX_SIZE,
    val bitRateKbps: Int = WearStreamConfig.DEFAULT_BITRATE_KBPS,
    val maxFps: Int = WearStreamConfig.DEFAULT_MAX_FPS,
    val videoCodec: String = WearStreamConfig.DEFAULT_VIDEO_CODEC.name,
    val displayMode: String = WearDisplayMode.NATIVE.name,
    val lowBandwidthMode: Boolean = false,
)

private val streamConfigJson = kotlinx.serialization.json.Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

/** Serializes this config as one JSON document for persistence. */
fun WearStreamConfig.toJson(): String = streamConfigJson.encodeToString(
    WearStreamConfigDto.serializer(),
    WearStreamConfigDto(maxSize, bitRateKbps, maxFps, videoCodec.name, displayMode.name, lowBandwidthMode),
)

/** Parses [json] produced by [toJson]; invalid values fall back to defaults. Returns null if unparsable. */
fun parseWearStreamConfig(json: String): WearStreamConfig? = runCatching {
    val dto = streamConfigJson.decodeFromString(WearStreamConfigDto.serializer(), json)
    WearStreamConfig(
        maxSize = dto.maxSize.takeIf { it in 640..1600 } ?: WearStreamConfig.DEFAULT_MAX_SIZE,
        bitRateKbps = dto.bitRateKbps.takeIf { it in 100..16_000 } ?: WearStreamConfig.DEFAULT_BITRATE_KBPS,
        maxFps = dto.maxFps.takeIf { it in 15..60 } ?: WearStreamConfig.DEFAULT_MAX_FPS,
        videoCodec = WearStreamConfig.CODEC_OPTIONS.firstOrNull { it.name == dto.videoCodec }
            ?: WearStreamConfig.DEFAULT_VIDEO_CODEC,
        displayMode = WearDisplayMode.entries.firstOrNull { it.name == dto.displayMode } ?: WearDisplayMode.NATIVE,
        lowBandwidthMode = dto.lowBandwidthMode,
    )
}.getOrNull()
