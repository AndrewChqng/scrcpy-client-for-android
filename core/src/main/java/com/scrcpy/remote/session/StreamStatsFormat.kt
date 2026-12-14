package com.scrcpy.remote.session

import java.util.Locale

val STREAM_BITRATE_STEPS_KBPS = listOf(
    50, 100, 200, 300, 500, 750, 1000, 1500, 2000, 3000,
    4000, 6000, 8000, 10000, 12000, 16000, 20000, 24000, 30000,
)

fun formatBitrateKbps(kbps: Int): String = when {
    kbps < 1000 -> "$kbps kbps"
    kbps % 1000 == 0 -> "${kbps / 1000} Mbps"
    else -> String.format(Locale.US, "%.1f Mbps", kbps / 1000f)
}

fun formatLiveStatsSummary(frames: VideoFrameStats?, latency: LatencyStats?): String {
    if (frames == null) return "Waiting for video…"
    val bitrateText = formatBitrateKbps(frames.receivedKbps)
    val latencyText = if (latency?.hasSamples == true) {
        "${latency.medianMillis}ms (p95 ${latency.p95Millis}ms)"
    } else {
        "-- ms"
    }
    return "${frames.surfaceFps} fps · $bitrateText · $latencyText"
}
