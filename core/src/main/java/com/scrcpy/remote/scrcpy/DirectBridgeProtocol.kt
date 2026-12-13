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
    ) : DirectBridgeCommand

    data class Control(val token: String) : DirectBridgeCommand
}

fun DirectBridgeCommand.Video.toScrcpyOptions(scid: Int): ScrcpyOptions = ScrcpyOptions(
    scid = scid,
    video = true,
    audio = false,
    control = true,
    maxSize = maxSize,
    videoBitRate = bitRate,
    maxFps = maxFps,
    videoCodec = videoCodec,
    keepActive = keepActive,
    clipboardAutosync = false,
    videoCodecOptions = videoCodecOptions,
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

        for (arg in args) {
            val eq = arg.indexOf('=')
            if (eq <= 0) return null
            val key = arg.substring(0, eq)
            val value = arg.substring(eq + 1)
            when (key) {
                "max_size" -> maxSize = value.toIntOrNull()?.coerceIn(0, 4096) ?: return null
                "video_bit_rate" -> bitRate = value.toIntOrNull()?.coerceIn(100_000, 50_000_000) ?: return null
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
            }
        }
        return DirectBridgeCommand.Video(token, maxSize, bitRate, maxFps, codec, keepActive, wmSize, videoCodecOptions)
    }

    private val TOKEN_REGEX = Regex("^[A-Za-z0-9_-]{4,64}$")
    private val WM_SIZE_REGEX = Regex("^(?:1:1|3:4|\\d{3,4}x\\d{3,4})$")
    private val CODEC_OPTIONS_REGEX = Regex("^[A-Za-z0-9_=.,:-]{1,256}$")
}
