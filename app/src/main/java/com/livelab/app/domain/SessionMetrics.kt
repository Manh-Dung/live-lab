package com.livelab.app.domain

enum class MetricSource {
    HOST_LOCAL,
    VIEWER_WEBRTC,
    THERMAL_API,
}

/** Keeps missing values explicitly null instead of substituting 0. */
data class MetricValue<T>(
    val value: T?,
    val unit: String,
    val source: MetricSource,
    val timestampMs: Long,
)

data class BitrateBaseline(
    val bytes: Long,
    val timestampMs: Long,
    val ssrc: String,
)

/** Computes kbps from byte counter delta; resets on SSRC change or counter reset. */
fun computeBitrateKbps(
    prev: BitrateBaseline?,
    bytes: Long,
    nowMs: Long,
    ssrc: String,
): Pair<Double?, BitrateBaseline> {
    val next = BitrateBaseline(bytes = bytes, timestampMs = nowMs, ssrc = ssrc)
    if (prev == null || prev.ssrc != ssrc || bytes < prev.bytes || nowMs <= prev.timestampMs) {
        return null to next
    }
    val deltaBytes = bytes - prev.bytes
    val elapsedMs = nowMs - prev.timestampMs
    val kbps = (deltaBytes * 8.0) / elapsedMs.toDouble()
    return kbps to next
}
