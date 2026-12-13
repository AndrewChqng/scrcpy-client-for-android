package com.scrcpy.remote.scrcpy

/** Helpers for `wm size` based phone display resizing (watch-friendly aspect ratios). */
object DisplayResize {
    private val PHYSICAL = Regex("Physical size:\\s*(\\d+)x(\\d+)")

    /** Parses the output of `wm size` into (width, height), or null when absent. */
    fun parsePhysicalSize(wmOutput: String): Pair<Int, Int>? {
        val m = PHYSICAL.find(wmOutput) ?: return null
        val w = m.groupValues[1].toIntOrNull() ?: return null
        val h = m.groupValues[2].toIntOrNull() ?: return null
        return w to h
    }

    /** Turns a "1:1" / "3:4" spec into "WxH" for [physical]; any other spec is passed through. */
    fun resolve(spec: String, physical: Pair<Int, Int>?): String? {
        if (spec != "1:1" && spec != "3:4") return spec
        val (a, b) = physical ?: return null
        val w = minOf(a, b)
        val h = maxOf(a, b)
        val targetH = if (spec == "1:1") w else (w * 4 / 3).coerceAtMost(h)
        return "${w}x$targetH"
    }
}
