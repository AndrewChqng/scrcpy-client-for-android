package com.scrcpy.remote.scrcpy

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.URLDecoder
import java.net.URLEncoder

sealed interface DirectBridgeCommand {
    data object Probe : DirectBridgeCommand

    data class Video(
        val token: String,
        val maxSize: Int,
        val bitRate: Int,
        val maxFps: Int,
        val videoCodec: VideoCodec,
        val keepActive: Boolean,
        val wmSize: String? = null,
        val videoCodecOptions: String? = null,
        val stayAwake: Boolean = false,
        val showTouches: Boolean = false,
        val powerOffOnClose: Boolean = false,
        val clipboardAutosync: Boolean = false,
        val control: Boolean = true,
        val videoEncoder: String? = null,
        val captureOrientation: String? = null,
        val crop: String? = null,
        val cameraFacing: String? = null,
    ) : DirectBridgeCommand

    data class Control(val token: String) : DirectBridgeCommand
}

fun DirectBridgeCommand.Video.toScrcpyOptions(scid: Int): ScrcpyOptions = ScrcpyOptions(
    scid = scid,
    video = true,
    audio = false,
    control = control && cameraFacing == null,
    maxSize = maxSize,
    videoBitRate = bitRate,
    maxFps = maxFps,
    videoCodec = videoCodec,
    stayAwake = stayAwake,
    keepActive = keepActive,
    showTouches = showTouches,
    powerOffOnClose = powerOffOnClose,
    clipboardAutosync = clipboardAutosync,
    crop = crop,
    captureOrientation = captureOrientation?.let { v ->
        CaptureOrientation.entries.firstOrNull { it.serverValue == v }
    } ?: CaptureOrientation.FOLLOW_DEVICE,
    videoEncoder = videoEncoder,
    videoCodecOptions = videoCodecOptions,
    camera = cameraFacing?.let { facing ->
        CameraFacing.entries.firstOrNull { it.serverValue == facing }?.let { CameraCapture(facing = it) }
    },
    cleanup = false,
)

data class ProbedCodec(
    val codec: VideoCodec,
    val hardwareEncoder: Boolean,
)

data class ProbeResponse(
    val model: String,
    val width: Int,
    val height: Int,
    val codecs: List<ProbedCodec>,
)

data class ReadyPayload(
    val host: String,
    val port: Int,
    val tlsEnabled: Boolean = false,
    val authSecret: String? = null,
    val certFingerprint: String? = null,
)

object DirectBridgeProtocol {
    const val DEFAULT_PORT = 27183
    const val MDNS_SERVICE_TYPE = "_scrcpy-watch._tcp."

    const val WEAR_PATH_WAKE = "/scrcpy/wake"
    const val WEAR_PATH_READY = "/scrcpy/ready"
    const val WEAR_PATH_VIDEO = "/scrcpy/video"
    const val WEAR_PATH_CONTROL = "/scrcpy/control"

    fun readUtf8Line(input: InputStream): String {
        val bytes = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b == -1) throw EOFException("Stream closed during handshake")
            if (b == '\n'.code) break
            if (b != '\r'.code) bytes.write(b)
            if (bytes.size() > 1024) throw IOException("Handshake line too long")
        }
        return bytes.toString(Charsets.UTF_8.name())
    }

    fun performAuthHandshake(input: InputStream, output: OutputStream, secret: String) {
        output.write("AUTH $secret\n".toByteArray(Charsets.UTF_8))
        output.flush()
        val reply = readUtf8Line(input)
        if (reply != "OK") {
            throw IOException(reply.removePrefix("ERR ").ifBlank { "Watch Host authentication failed" })
        }
    }

    fun formatReadyPayload(
        host: String,
        port: Int,
        tlsEnabled: Boolean = false,
        authSecret: String? = null,
        certFingerprint: String? = null,
    ): String = buildString {
        append(host).append(':').append(port)
        if (tlsEnabled) append(" tls=1")
        if (!authSecret.isNullOrBlank()) append(" secret=").append(authSecret)
        if (!certFingerprint.isNullOrBlank()) append(" fp=").append(certFingerprint)
    }

    fun parseReadyPayload(raw: String?): ReadyPayload? {
        if (raw.isNullOrBlank()) return null
        val parts = raw.trim().split(' ').filter { it.isNotEmpty() }
        val endpoint = parts.firstOrNull() ?: return null
        val idx = endpoint.lastIndexOf(':')
        if (idx <= 0) return null
        val host = endpoint.substring(0, idx).trim()
        val port = endpoint.substring(idx + 1).trim().toIntOrNull() ?: return null
        if (host.isEmpty() || port !in 1..65535) return null
        var tlsEnabled = false
        var authSecret: String? = null
        var certFingerprint: String? = null
        for (part in parts.drop(1)) {
            val eq = part.indexOf('=')
            if (eq <= 0) continue
            val k = part.substring(0, eq)
            val v = part.substring(eq + 1)
            when (k) {
                "tls" -> tlsEnabled = v == "1" || v.equals("true", ignoreCase = true)
                "secret" -> authSecret = v.takeIf { it.isNotBlank() }
                "fp" -> certFingerprint = v.takeIf { it.isNotBlank() }
            }
        }
        return ReadyPayload(host, port, tlsEnabled, authSecret, certFingerprint)
    }

    fun formatProbeLine(): String = "PROBE"

    fun formatProbeResponse(response: ProbeResponse): String {
        val encodedModel = URLEncoder.encode(response.model.ifBlank { "Phone" }, "UTF-8")
        val codecsStr = response.codecs.joinToString(",") {
            "${it.codec.serverValue}:${if (it.hardwareEncoder) "hw" else "sw"}"
        }
        return "OK model=$encodedModel size=${response.width}x${response.height} codecs=$codecsStr"
    }

    fun parseProbeResponse(line: String): ProbeResponse? {
        val trimmed = line.trim()
        if (!trimmed.startsWith("OK")) return null
        val parts = trimmed.split(' ').drop(1).filter { it.isNotEmpty() }
        var model = "Phone"
        var width = 0
        var height = 0
        val codecs = mutableListOf<ProbedCodec>()
        for (part in parts) {
            val eq = part.indexOf('=')
            if (eq <= 0) continue
            val key = part.substring(0, eq)
            val value = part.substring(eq + 1)
            when (key) {
                "model" -> model = runCatching { URLDecoder.decode(value, "UTF-8") }.getOrDefault("Phone")
                "size" -> {
                    val dims = value.split('x')
                    if (dims.size == 2) {
                        width = dims[0].toIntOrNull()?.coerceAtLeast(0) ?: 0
                        height = dims[1].toIntOrNull()?.coerceAtLeast(0) ?: 0
                    }
                }
                "codecs" -> {
                    value.split(',').filter { it.isNotEmpty() }.forEach { item ->
                        val cParts = item.split(':')
                        val codec = VideoCodec.entries.firstOrNull { it.serverValue == cParts.getOrNull(0) }
                        if (codec != null) {
                            codecs += ProbedCodec(codec, cParts.getOrNull(1) == "hw")
                        }
                    }
                }
            }
        }
        return ProbeResponse(model, width, height, codecs)
    }

    fun formatVideoLine(
        token: String,
        options: ScrcpyOptions,
        wmSize: String? = null,
    ): String = buildString {
        append("VIDEO ")
        append(token)
        append(" max_size=").append(options.maxSize)
        append(" video_bit_rate=").append(options.videoBitRate)
        append(" max_fps=").append(options.maxFps)
        append(" video_codec=").append(options.videoCodec.serverValue)
        append(" keep_active=").append(options.keepActive)
        wmSize?.takeIf { WM_SIZE_REGEX.matches(it) }?.let {
            append(" wm_size=").append(it)
        }
        options.videoCodecOptions?.takeIf { CODEC_OPTIONS_REGEX.matches(it) }?.let {
            append(" video_codec_options=").append(it)
        }
        if (options.stayAwake) append(" stay_awake=true")
        if (options.showTouches) append(" show_touches=true")
        if (options.powerOffOnClose) append(" power_off_on_close=true")
        if (options.clipboardAutosync) append(" clipboard_autosync=true")
        if (!options.control) append(" control=false")
        options.videoEncoder?.takeIf { EncoderName.isUsable(it) }?.let {
            append(" video_encoder=").append(it)
        }
        if (options.captureOrientation != CaptureOrientation.FOLLOW_DEVICE) {
            append(" capture_orientation=").append(options.captureOrientation.serverValue)
        }
        options.crop?.takeIf { CROP_REGEX.matches(it) }?.let {
            append(" crop=").append(it)
        }
        options.camera?.facing?.let {
            append(" camera_facing=").append(it.serverValue)
        }
    }

    fun formatControlLine(token: String): String = "CONTROL $token"

    fun performVideoHandshake(
        input: InputStream,
        output: OutputStream,
        token: String,
        options: ScrcpyOptions,
        wmSize: String? = null,
        errorFallback: String = "Bridge refused video stream",
    ) {
        output.write((formatVideoLine(token, options, wmSize = wmSize) + "\n").toByteArray(Charsets.UTF_8))
        output.flush()
        val reply = readUtf8Line(input)
        if (reply != "OK") {
            throw IOException(reply.removePrefix("ERR ").ifBlank { errorFallback })
        }
    }

    fun performControlHandshake(
        input: InputStream,
        output: OutputStream,
        token: String,
        errorFallback: String = "Bridge refused control stream",
    ) {
        output.write((formatControlLine(token) + "\n").toByteArray(Charsets.UTF_8))
        output.flush()
        val reply = readUtf8Line(input)
        if (reply != "OK") {
            throw IOException(reply.removePrefix("ERR ").ifBlank { errorFallback })
        }
    }

    fun parseLine(line: String): DirectBridgeCommand? {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) return null
        val parts = trimmed.split(' ').filter { it.isNotEmpty() }
        if (parts[0] == "PROBE" && parts.size == 1) return DirectBridgeCommand.Probe
        if (parts.size < 2) return null
        val token = parts[1]
        if (!token.matches(TOKEN_REGEX)) return null

        return when (parts[0]) {
            "CONTROL" -> if (parts.size == 2) DirectBridgeCommand.Control(token) else null
            "VIDEO" -> parseVideoArgs(token, parts.drop(2))
            else -> null
        }
    }

    private fun parseVideoArgs(token: String, args: List<String>): DirectBridgeCommand.Video? {
        var maxSize = 720
        var bitRate = 2_000_000
        var maxFps = 30
        var codec = VideoCodec.H264
        var keepActive = true
        var wmSize: String? = null
        var videoCodecOptions: String? = null
        var stayAwake = false
        var showTouches = false
        var powerOffOnClose = false
        var clipboardAutosync = false
        var control = true
        var videoEncoder: String? = null
        var captureOrientation: String? = null
        var crop: String? = null
        var cameraFacing: String? = null

        for (arg in args) {
            val eq = arg.indexOf('=')
            if (eq <= 0) return null
            val key = arg.substring(0, eq)
            val value = arg.substring(eq + 1)
            when (key) {
                "max_size" -> maxSize = value.toIntOrNull()?.coerceIn(0, 4096) ?: return null
                "video_bit_rate" -> bitRate = value.toIntOrNull()?.coerceIn(50_000, 50_000_000) ?: return null
                "max_fps" -> maxFps = value.toIntOrNull()?.coerceIn(1, 120) ?: return null
                "video_codec" -> codec = VideoCodec.entries.firstOrNull { it.serverValue == value } ?: return null
                "keep_active" -> keepActive = value.toBooleanStrictOrNull() ?: return null
                "wm_size" -> {
                    if (!WM_SIZE_REGEX.matches(value)) return null
                    wmSize = value
                }
                "video_codec_options" -> {
                    if (!CODEC_OPTIONS_REGEX.matches(value)) return null
                    videoCodecOptions = value
                }
                "stay_awake" -> stayAwake = value.toBooleanStrictOrNull() ?: return null
                "show_touches" -> showTouches = value.toBooleanStrictOrNull() ?: return null
                "power_off_on_close" -> powerOffOnClose = value.toBooleanStrictOrNull() ?: return null
                "clipboard_autosync" -> clipboardAutosync = value.toBooleanStrictOrNull() ?: return null
                "control" -> control = value.toBooleanStrictOrNull() ?: return null
                "video_encoder" -> if (EncoderName.isUsable(value)) videoEncoder = value else return null
                "capture_orientation" -> {
                    if (value !in ALLOWED_ORIENTATIONS) return null
                    captureOrientation = value
                }
                "crop" -> if (CROP_REGEX.matches(value)) crop = value else return null
                "camera_facing" -> {
                    if (value !in ALLOWED_CAMERA_FACINGS) return null
                    cameraFacing = value
                }
                else -> return null
            }
        }
        return DirectBridgeCommand.Video(
            token = token,
            maxSize = maxSize,
            bitRate = bitRate,
            maxFps = maxFps,
            videoCodec = codec,
            keepActive = keepActive,
            wmSize = wmSize,
            videoCodecOptions = videoCodecOptions,
            stayAwake = stayAwake,
            showTouches = showTouches,
            powerOffOnClose = powerOffOnClose,
            clipboardAutosync = clipboardAutosync,
            control = control,
            videoEncoder = videoEncoder,
            captureOrientation = captureOrientation,
            crop = crop,
            cameraFacing = cameraFacing,
        )
    }

    private val TOKEN_REGEX = Regex("^[A-Za-z0-9_-]{4,64}$")
    private val WM_SIZE_REGEX = Regex("^(?:1:1|3:4|\\d{3,4}x\\d{3,4})$")
    private val CODEC_OPTIONS_REGEX = Regex("^[A-Za-z0-9_=.,:-]{1,256}$")
    private val CROP_REGEX = Regex("^\\d{1,5}:\\d{1,5}:\\d{1,5}:\\d{1,5}$")
    private val ALLOWED_ORIENTATIONS = setOf(
        "@0", "@90", "@180", "@270",
        "flip0", "flip90", "flip180", "flip270",
        "0", "90", "180", "270",
    )
    private val ALLOWED_CAMERA_FACINGS = setOf("front", "back", "external")
}
