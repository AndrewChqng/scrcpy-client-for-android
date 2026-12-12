package com.scrcpy.remote.adb

import java.security.SecureRandom

data class AdbQrPairing(
    val serviceName: String,
    val password: String,
)

/**
 * Parses and formats Android Wireless Debugging QR payloads of the form:
 * `WIFI:T:ADB;S:<serviceName>;P:<password>;;`
 */
object AdbQrCode {
    private const val ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"
    private val random = SecureRandom()

    fun generate(): AdbQrPairing = AdbQrPairing(
        serviceName = "scrcpy-" + randomString(10),
        password = randomString(12),
    )

    fun format(pairing: AdbQrPairing): String =
        "WIFI:T:ADB;S:${escape(pairing.serviceName)};P:${escape(pairing.password)};;"

    private fun randomString(length: Int): String = buildString(length) {
        repeat(length) { append(ALPHABET[random.nextInt(ALPHABET.length)]) }
    }

    private fun escape(value: String): String = buildString(value.length) {
        for (ch in value) {
            if (ch == '\\' || ch == ';' || ch == ':' || ch == ',') append('\\')
            append(ch)
        }
    }
    fun parse(raw: String?): AdbQrPairing? {
        val text = raw?.trim() ?: return null
        if (!text.startsWith("WIFI:", ignoreCase = false)) return null
        val body = text.removePrefix("WIFI:")

        var type: String? = null
        var serviceName: String? = null
        var password: String? = null

        for (token in splitUnescaped(body)) {
            if (token.isEmpty()) continue
            val sep = token.indexOf(':')
            if (sep <= 0) continue
            val key = token.substring(0, sep)
            val value = unescape(token.substring(sep + 1))
            when (key) {
                "T" -> type = value
                "S" -> serviceName = value
                "P" -> password = value
            }
        }

        if (type != "ADB") return null
        val cleanService = serviceName?.trim().orEmpty()
        val cleanPassword = password.orEmpty()
        if (cleanService.isEmpty() || cleanPassword.isEmpty()) return null
        return AdbQrPairing(serviceName = cleanService, password = cleanPassword)
    }

    private fun splitUnescaped(input: String): List<String> {
        val parts = mutableListOf<String>()
        val current = StringBuilder()
        var escaped = false
        for (ch in input) {
            if (escaped) {
                current.append('\\').append(ch)
                escaped = false
            } else if (ch == '\\') {
                escaped = true
            } else if (ch == ';') {
                parts += current.toString()
                current.setLength(0)
            } else {
                current.append(ch)
            }
        }
        if (escaped) current.append('\\')
        if (current.isNotEmpty()) parts += current.toString()
        return parts
    }

    private fun unescape(value: String): String {
        val out = StringBuilder(value.length)
        var i = 0
        while (i < value.length) {
            val ch = value[i]
            if (ch == '\\' && i + 1 < value.length) {
                val next = value[i + 1]
                if (next == '\\' || next == ';' || next == ':' || next == ',') {
                    out.append(next)
                    i += 2
                    continue
                }
            }
            out.append(ch)
            i++
        }
        return out.toString()
    }
}
