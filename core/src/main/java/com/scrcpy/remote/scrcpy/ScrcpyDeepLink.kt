package com.scrcpy.remote.scrcpy

import com.scrcpy.remote.data.SettingsValidation
import java.net.URI
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

data class ScrcpyDeepLink(
    val host: String,
    val port: Int,
    val direct: Boolean,
    val authority: String,
    val parameters: Map<String, String>,
)

object ScrcpyDeepLinks {
    const val DEFAULT_ADB_PORT = 5555

    fun parse(rawUri: String?): ScrcpyDeepLink? {
        if (rawUri.isNullOrBlank()) return null
        val uri = runCatching { URI(rawUri) }.getOrNull() ?: return null
        if (!uri.scheme.equals("scrcpy", ignoreCase = true) ||
            uri.isOpaque || uri.rawUserInfo != null || uri.rawFragment != null ||
            (!uri.rawPath.isNullOrEmpty() && uri.rawPath != "/")
        ) return null

        val authority = uri.rawAuthority ?: return null
        val isConnect = authority.equals("connect", ignoreCase = true)
        val isDirect = authority.equals("direct", ignoreCase = true)
        if (isConnect || isDirect) {
            val parameters = parseQuery(uri.rawQuery ?: return null) ?: return null
            val host = parameters["host"]?.removeSurrounding("[", "]")
                ?.takeIf(::isValidHost) ?: return null
            val defaultPort = if (isDirect) DirectBridgeProtocol.DEFAULT_PORT else DEFAULT_ADB_PORT
            val port = parameters["port"]?.let(::parsePort) ?: if ("port" in parameters) return null else defaultPort
            return ScrcpyDeepLink(host, port, isDirect, authority.lowercase(), parameters)
        }

        if (uri.rawQuery != null) return null
        val host = if (authority.startsWith('[')) {
            val close = authority.indexOf(']')
            if (close <= 1) return null
            authority.substring(1, close)
        } else {
            authority.substringBefore(':')
        }.takeIf(::isValidHost) ?: return null
        val suffix = if (authority.startsWith('[')) {
            authority.substring(authority.indexOf(']') + 1)
        } else {
            authority.substringAfter(':', "").let { if (':' in authority) ":$it" else "" }
        }
        val port = when {
            suffix.isEmpty() -> DEFAULT_ADB_PORT
            suffix.startsWith(':') -> parsePort(suffix.substring(1)) ?: return null
            else -> return null
        }
        return ScrcpyDeepLink(host, port, false, "host", emptyMap())
    }

    private fun parseQuery(query: String): Map<String, String>? {
        val result = linkedMapOf<String, String>()
        for (part in query.split('&')) {
            val separator = part.indexOf('=')
            if (separator <= 0) return null
            val key = decode(part.substring(0, separator)) ?: return null
            val value = decode(part.substring(separator + 1)) ?: return null
            if (result.put(key, value) != null) return null
        }
        return result
    }

    private fun decode(value: String): String? {
        val bytes = ByteArrayOutputStream(value.length)
        var index = 0
        while (index < value.length) {
            when (val char = value[index]) {
                '+' -> { bytes.write(' '.code); index++ }
                '%' -> {
                    if (index + 2 >= value.length) return null
                    val high = Character.digit(value[index + 1], 16)
                    val low = Character.digit(value[index + 2], 16)
                    if (high < 0 || low < 0) return null
                    bytes.write(high * 16 + low)
                    index += 3
                }
                else -> {
                    if (char.isLowSurrogate()) return null
                    if (char.isHighSurrogate() &&
                        !(index + 1 < value.length && value[index + 1].isLowSurrogate())
                    ) return null
                    val end = index + if (char.isHighSurrogate()) 2 else 1
                    bytes.write(value.substring(index, end).toByteArray(Charsets.UTF_8))
                    index = end
                }
            }
        }
        return try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes.toByteArray()))
                .toString()
        } catch (_: CharacterCodingException) {
            null
        }
    }

    private fun parsePort(value: String): Int? =
        value.takeIf { it.isNotEmpty() && it.all(Char::isDigit) }
            ?.toIntOrNull()?.takeIf { it in 1..65535 }

    private fun isValidHost(value: String): Boolean {
        if (value.isBlank() || value.any { it.isWhitespace() || it.isISOControl() || it in "/\\@?#[]" }) return false
        if ('%' in value && ':' !in value) return false
        return SettingsValidation.endpointError(value, DEFAULT_ADB_PORT) == null
    }
}
