package com.scrcpy.remote.wear

import com.scrcpy.remote.data.MirrorSettings
import com.scrcpy.remote.data.PlaybackSyncMode
import com.scrcpy.remote.scrcpy.CameraCapture
import com.scrcpy.remote.scrcpy.CameraFacing
import com.scrcpy.remote.scrcpy.CaptureOrientation
import com.scrcpy.remote.scrcpy.ScrcpyOptions
import com.scrcpy.remote.scrcpy.VideoCodec
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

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

enum class WearOrientationLock(
    val label: String,
    val orientation: CaptureOrientation,
) {
    AUTO("Auto", CaptureOrientation.FOLLOW_DEVICE),
    PORTRAIT("Portrait (0°)", CaptureOrientation.LOCK_0),
    LANDSCAPE("Landscape (90°)", CaptureOrientation.LOCK_90),
    ROTATE_180("180°", CaptureOrientation.LOCK_180),
    ROTATE_270("270°", CaptureOrientation.LOCK_270),
    ;

    fun next(): WearOrientationLock = entries[(ordinal + 1) % entries.size]
}

enum class WearCropMode(val label: String) {
    NONE("None"),
    CENTER_SQUARE("Center 1:1"),
    ;

    fun next(): WearCropMode = entries[(ordinal + 1) % entries.size]

    fun toCropSpec(phoneWidth: Int, phoneHeight: Int): String? {
        if (this != CENTER_SQUARE || phoneWidth <= 0 || phoneHeight <= 0) return null
        val side = minOf(phoneWidth, phoneHeight)
        val x = (phoneWidth - side) / 2
        val y = (phoneHeight - side) / 2
        return "$side:$side:$x:$y"
    }
}

enum class WearTransportMode(val label: String) {
    AUTO("Auto (Wi-Fi → BT)"),
    WIFI_ONLY("Wi-Fi only"),
    BT_ONLY("Bluetooth only"),
    ;

    fun next(): WearTransportMode = entries[(ordinal + 1) % entries.size]
}

enum class WearCameraMode(
    val label: String,
    val facing: CameraFacing?,
) {
    SCREEN("Phone Screen", null),
    BACK("Back Camera", CameraFacing.BACK),
    FRONT("Front Camera", CameraFacing.FRONT),
    ;

    fun next(): WearCameraMode = entries[(ordinal + 1) % entries.size]
}

data class WearStreamConfig(
    val maxSize: Int = DEFAULT_MAX_SIZE,
    val bitRateKbps: Int = DEFAULT_BITRATE_KBPS,
    val maxFps: Int = DEFAULT_MAX_FPS,
    val videoCodec: VideoCodec = DEFAULT_VIDEO_CODEC,
    val displayMode: WearDisplayMode = WearDisplayMode.NATIVE,
    val lowBandwidthMode: Boolean = false,
    val turnScreenOff: Boolean = false,
    val powerOffOnClose: Boolean = false,
    val stayAwake: Boolean = false,
    val keepActive: Boolean = false,
    val showTouches: Boolean = false,
    val audioEnabled: Boolean = false,
    val viewOnly: Boolean = false,
    val clipboardAutosync: Boolean = false,
    val orientationLock: WearOrientationLock = WearOrientationLock.AUTO,
    val cropMode: WearCropMode = WearCropMode.NONE,
    val cameraMode: WearCameraMode = WearCameraMode.SCREEN,
    val videoEncoder: String? = null,
    val iFrameIntervalSec: Int = DEFAULT_IFRAME_INTERVAL_SEC,
    val cbrMode: Boolean = false,
    val adaptiveBitrate: Boolean = false,
    val transportMode: WearTransportMode = WearTransportMode.AUTO,
) {
    val videoCodecOptions: String?
        get() = if (cbrMode || lowBandwidthMode) {
            "bitrate-mode=2,i-frame-interval=$iFrameIntervalSec,max-bframes=0,low-latency=1,priority=0"
        } else if (iFrameIntervalSec != DEFAULT_IFRAME_INTERVAL_SEC) {
            "i-frame-interval=$iFrameIntervalSec"
        } else {
            null
        }

    val summary: String
        get() = buildString {
            append("${formatResolution(maxSize)} · ${formatBitrateKbps(bitRateKbps)} · ${maxFps}fps · ${videoCodec.label}")
            if (lowBandwidthMode || cbrMode) append(" · BT")
        }

    fun nextResolution(): WearStreamConfig = copy(maxSize = cycleNext(RESOLUTION_OPTIONS, maxSize))
    fun nextBitrate(): WearStreamConfig = copy(bitRateKbps = cycleNext(BITRATE_KBPS_OPTIONS, bitRateKbps))
    fun nextFps(): WearStreamConfig = copy(maxFps = cycleNext(FPS_OPTIONS, maxFps))
    fun nextCodec(): WearStreamConfig = copy(videoCodec = cycleNext(CODEC_OPTIONS, videoCodec))
    fun nextDisplayMode(): WearStreamConfig = copy(displayMode = displayMode.next())
    fun nextOrientationLock(): WearStreamConfig = copy(orientationLock = orientationLock.next())
    fun nextCropMode(): WearStreamConfig = copy(cropMode = cropMode.next())
    fun nextCameraMode(): WearStreamConfig = copy(cameraMode = cameraMode.next())
    fun nextTransportMode(): WearStreamConfig = copy(transportMode = transportMode.next())
    fun nextIFrameInterval(): WearStreamConfig = copy(iFrameIntervalSec = cycleNext(IFRAME_OPTIONS, iFrameIntervalSec))
    fun toggleLowBandwidthMode(): WearStreamConfig = copy(
        lowBandwidthMode = !lowBandwidthMode,
        cbrMode = !lowBandwidthMode,
        adaptiveBitrate = !lowBandwidthMode,
    )

    fun withBluetoothPreset(preferredCodec: VideoCodec): WearStreamConfig = copy(
        maxSize = 480,
        bitRateKbps = 600,
        maxFps = 20,
        videoCodec = preferredCodec,
        lowBandwidthMode = true,
        cbrMode = true,
        adaptiveBitrate = true,
        iFrameIntervalSec = 10,
    )

    companion object {
        const val DEFAULT_MAX_SIZE = 720
        const val DEFAULT_BITRATE_KBPS = 2000
        const val DEFAULT_MAX_FPS = 30
        const val DEFAULT_IFRAME_INTERVAL_SEC = 10
        val DEFAULT_VIDEO_CODEC = VideoCodec.H264
        const val BLUETOOTH_CODEC_OPTIONS = "bitrate-mode=2,i-frame-interval=10,max-bframes=0,low-latency=1,priority=0"

        val RESOLUTION_OPTIONS = listOf(0, 240, 320, 480, 640, 720, 960, 1080, 1280, 1600, 1920, 2560)
        val BITRATE_KBPS_OPTIONS = listOf(50, 100, 250, 500, 750, 1000, 2000, 4000, 8000, 12000, 16000, 24000, 30000)
        val FPS_OPTIONS = listOf(5, 10, 15, 24, 30, 45, 60, 90, 120)
        val CODEC_OPTIONS = listOf(VideoCodec.H264, VideoCodec.H265, VideoCodec.VP9, VideoCodec.AV1)
        val IFRAME_OPTIONS = listOf(1, 2, 5, 10, 20)

        val RESOLUTION_SLIDER_STEPS = listOf(0) + (240..2560 step 40).toList()
        val BITRATE_SLIDER_STEPS = listOf(
            50, 100, 150, 200, 300, 400, 500, 600, 700, 800, 900,
            1000, 1250, 1500, 1750, 2000, 2500, 3000, 3500, 4000,
            5000, 6000, 8000, 10000, 12000, 16000, 20000, 24000, 30000,
        )
        val FPS_SLIDER_STEPS = listOf(5, 10, 15, 20, 24, 25, 30, 35, 40, 45, 50, 55, 60, 90, 120)

        fun formatResolution(maxSize: Int): String = if (maxSize == 0) "Native" else "${maxSize}p"

        fun formatBitrateKbps(kbps: Int): String = when {
            kbps < 1000 -> "$kbps kbps"
            kbps % 1000 == 0 -> "${kbps / 1000} Mbps"
            kbps % 100 == 0 -> "${kbps / 1000}.${(kbps % 1000) / 100} Mbps"
            else -> String.format(java.util.Locale.US, "%.2f Mbps", kbps / 1000f)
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

    fun toMirrorSettings(config: WearStreamConfig = WearStreamConfig()): MirrorSettings = MirrorSettings(
        maxSize = config.maxSize,
        videoBitRateMbps = (config.bitRateKbps / 1000).coerceIn(1, 30),
        videoBitRateKbps = config.bitRateKbps,
        maxFps = config.maxFps,
        videoCodec = config.videoCodec,
        viewOnly = config.viewOnly,
        cbrMode = config.cbrMode || config.lowBandwidthMode,
        iFrameIntervalSec = config.iFrameIntervalSec,
        keepActive = config.keepActive,
        audioEnabled = config.audioEnabled,
        syncMode = PlaybackSyncMode.LOW_LATENCY,
        stayAwake = config.stayAwake,
        showTouches = config.showTouches,
        turnScreenOff = config.turnScreenOff,
        powerOffOnClose = config.powerOffOnClose,
        clipboardAutosync = config.clipboardAutosync,
        captureEdgeGestures = true,
        autoReconnect = true,
        captureOrientation = config.orientationLock.orientation,
        videoEncoder = config.videoEncoder,
        camera = config.cameraMode.facing?.let { CameraCapture(facing = it) },
    )

    fun toScrcpyOptions(
        config: WearStreamConfig = WearStreamConfig(),
        phoneWidth: Int = 0,
        phoneHeight: Int = 0,
    ): ScrcpyOptions = toMirrorSettings(config).toOptions().copy(
        control = !config.viewOnly && config.cameraMode == WearCameraMode.SCREEN,
        videoBitRate = config.bitRateKbps * 1_000,
        videoCodecOptions = config.videoCodecOptions,
        crop = config.cropMode.toCropSpec(phoneWidth, phoneHeight),
        camera = config.cameraMode.facing?.let { CameraCapture(facing = it) },
    )
}

@Serializable
private data class WearStreamConfigDto(
    val maxSize: Int = WearStreamConfig.DEFAULT_MAX_SIZE,
    val bitRateKbps: Int = WearStreamConfig.DEFAULT_BITRATE_KBPS,
    val maxFps: Int = WearStreamConfig.DEFAULT_MAX_FPS,
    val videoCodec: String = WearStreamConfig.DEFAULT_VIDEO_CODEC.name,
    val displayMode: String = WearDisplayMode.NATIVE.name,
    val lowBandwidthMode: Boolean = false,
    val turnScreenOff: Boolean = false,
    val powerOffOnClose: Boolean = false,
    val stayAwake: Boolean = false,
    val keepActive: Boolean = false,
    val showTouches: Boolean = false,
    val audioEnabled: Boolean = false,
    val viewOnly: Boolean = false,
    val clipboardAutosync: Boolean = false,
    val orientationLock: String = WearOrientationLock.AUTO.name,
    val cropMode: String = WearCropMode.NONE.name,
    val cameraMode: String = WearCameraMode.SCREEN.name,
    val videoEncoder: String? = null,
    val iFrameIntervalSec: Int = WearStreamConfig.DEFAULT_IFRAME_INTERVAL_SEC,
    val cbrMode: Boolean = false,
    val adaptiveBitrate: Boolean = false,
    val transportMode: String = WearTransportMode.AUTO.name,
)

private val streamConfigJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

/** Serializes this config as one JSON document for persistence and intent passing. */
fun WearStreamConfig.toJson(): String = streamConfigJson.encodeToString(
    WearStreamConfigDto.serializer(),
    WearStreamConfigDto(
        maxSize = maxSize,
        bitRateKbps = bitRateKbps,
        maxFps = maxFps,
        videoCodec = videoCodec.name,
        displayMode = displayMode.name,
        lowBandwidthMode = lowBandwidthMode,
        turnScreenOff = turnScreenOff,
        powerOffOnClose = powerOffOnClose,
        stayAwake = stayAwake,
        keepActive = keepActive,
        showTouches = showTouches,
        audioEnabled = audioEnabled,
        viewOnly = viewOnly,
        clipboardAutosync = clipboardAutosync,
        orientationLock = orientationLock.name,
        cropMode = cropMode.name,
        cameraMode = cameraMode.name,
        videoEncoder = videoEncoder,
        iFrameIntervalSec = iFrameIntervalSec,
        cbrMode = cbrMode,
        adaptiveBitrate = adaptiveBitrate,
        transportMode = transportMode.name,
    ),
)

/** Parses [json] produced by [toJson]; invalid values fall back to defaults. Returns null if unparsable. */
fun parseWearStreamConfig(json: String): WearStreamConfig? = runCatching {
    val dto = streamConfigJson.decodeFromString(WearStreamConfigDto.serializer(), json)
    WearStreamConfig(
        maxSize = dto.maxSize.takeIf { it == 0 || it in 240..2560 } ?: WearStreamConfig.DEFAULT_MAX_SIZE,
        bitRateKbps = dto.bitRateKbps.takeIf { it in 50..30_000 } ?: WearStreamConfig.DEFAULT_BITRATE_KBPS,
        maxFps = dto.maxFps.takeIf { it in 5..120 } ?: WearStreamConfig.DEFAULT_MAX_FPS,
        videoCodec = WearStreamConfig.CODEC_OPTIONS.firstOrNull { it.name == dto.videoCodec }
            ?: WearStreamConfig.DEFAULT_VIDEO_CODEC,
        displayMode = WearDisplayMode.entries.firstOrNull { it.name == dto.displayMode } ?: WearDisplayMode.NATIVE,
        lowBandwidthMode = dto.lowBandwidthMode,
        turnScreenOff = dto.turnScreenOff,
        powerOffOnClose = dto.powerOffOnClose,
        stayAwake = dto.stayAwake,
        keepActive = dto.keepActive,
        showTouches = dto.showTouches,
        audioEnabled = dto.audioEnabled,
        viewOnly = dto.viewOnly,
        clipboardAutosync = dto.clipboardAutosync,
        orientationLock = WearOrientationLock.entries.firstOrNull { it.name == dto.orientationLock }
            ?: WearOrientationLock.AUTO,
        cropMode = WearCropMode.entries.firstOrNull { it.name == dto.cropMode } ?: WearCropMode.NONE,
        cameraMode = WearCameraMode.entries.firstOrNull { it.name == dto.cameraMode } ?: WearCameraMode.SCREEN,
        videoEncoder = dto.videoEncoder?.takeIf { it.isNotBlank() },
        iFrameIntervalSec = dto.iFrameIntervalSec.takeIf { it in 1..60 }
            ?: WearStreamConfig.DEFAULT_IFRAME_INTERVAL_SEC,
        cbrMode = dto.cbrMode,
        adaptiveBitrate = dto.adaptiveBitrate,
        transportMode = WearTransportMode.entries.firstOrNull { it.name == dto.transportMode }
            ?: WearTransportMode.AUTO,
    )
}.getOrNull()
