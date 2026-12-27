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

data class RtcStatEntry(
    val id: String,
    val type: String,
    val members: Map<String, Any?>,
)

data class SessionStatsSnapshot(
    val source: MetricSource,
    val capturedAtMs: Long,
    val codec: MetricValue<String>,
    val resolution: MetricValue<String>,
    val fps: MetricValue<Double>,
    val bitrateKbps: MetricValue<Double>,
    val jitterMs: MetricValue<Double>,
    val rttMs: MetricValue<Double>,
    val packetsLost: MetricValue<Long>,
    val framesDropped: MetricValue<Long>,
    val thermalLevel: MetricValue<ThermalLevel>,
)

private fun Map<String, Any?>.stringMember(key: String): String? =
    this[key]?.toString()?.takeIf { it.isNotBlank() }

private fun Map<String, Any?>.doubleMember(key: String): Double? = when (val raw = this[key]) {
    is Number -> raw.toDouble().takeIf { it.isFinite() }
    is String -> raw.toDoubleOrNull()?.takeIf { it.isFinite() }
    else -> null
}

private fun Map<String, Any?>.longMember(key: String): Long? = when (val raw = this[key]) {
    is Number -> raw.toLong()
    is String -> raw.toLongOrNull()
    else -> null
}

/**
 * Parses WebRTC RTCStatsReport entries into a typed [SessionStatsSnapshot].
 * Keeps missing fields null rather than substituting 0.
 */
fun parseRtcStatsSample(
    entries: List<RtcStatEntry>,
    prevBaseline: BitrateBaseline?,
    nowMs: Long,
    source: MetricSource,
    thermalLevel: ThermalLevel? = null,
    thermalTimestampMs: Long? = null,
): Pair<SessionStatsSnapshot, BitrateBaseline?> {
    val byId = entries.associateBy { it.id }
    val targetType = if (source == MetricSource.HOST_LOCAL) "outbound-rtp" else "inbound-rtp"
    val bytesKey = if (source == MetricSource.HOST_LOCAL) "bytesSent" else "bytesReceived"
    val videoRtp = entries
        .filter { entry ->
            entry.type == targetType &&
                (entry.members.stringMember("kind") == "video" || entry.members.stringMember("mediaType") == "video")
        }
        .maxWithOrNull(
            compareBy<RtcStatEntry>(
                { entry ->
                    val w = entry.members.longMember("frameWidth") ?: 0L
                    val h = entry.members.longMember("frameHeight") ?: 0L
                    if (w > 0L && h > 0L) w * h else 0L
                },
                { entry -> entry.members.longMember(bytesKey) ?: 0L },
            ),
        )

    val codecMime = videoRtp?.members?.stringMember("codecId")?.let { codecId ->
        byId[codecId]?.members?.stringMember("mimeType")
    }
    val width = videoRtp?.members?.longMember("frameWidth")
    val height = videoRtp?.members?.longMember("frameHeight")
    val resolutionText = if (width != null && height != null && width > 0 && height > 0) {
        "${width}×${height}"
    } else {
        null
    }
    val fps = videoRtp?.members?.doubleMember("framesPerSecond")

    val ssrc = videoRtp?.members?.stringMember("ssrc")
    val bytes = videoRtp?.members?.longMember(bytesKey)
    val (bitrateKbps, nextBaseline) = if (ssrc != null && bytes != null) {
        computeBitrateKbps(prevBaseline, bytes, nowMs, ssrc)
    } else {
        null to prevBaseline
    }

    val remoteInbound = if (source == MetricSource.HOST_LOCAL && ssrc != null) {
        entries.firstOrNull { entry ->
            entry.type == "remote-inbound-rtp" &&
                entry.members.stringMember("ssrc") == ssrc
        } ?: entries.firstOrNull { entry ->
            entry.type == "remote-inbound-rtp" &&
                entry.members.stringMember("kind") == "video"
        }
    } else {
        null
    }

    val jitterSec = if (source == MetricSource.HOST_LOCAL) {
        remoteInbound?.members?.doubleMember("jitter")
    } else {
        videoRtp?.members?.doubleMember("jitter")
    }
    val jitterMs = jitterSec?.times(1000.0)

    val candidatePairRttSec = entries.firstOrNull { entry ->
        entry.type == "candidate-pair" && entry.members.stringMember("state") == "succeeded"
    }?.members?.doubleMember("currentRoundTripTime")
    val rttSec = remoteInbound?.members?.doubleMember("roundTripTime") ?: candidatePairRttSec
    val rttMs = rttSec?.times(1000.0)

    val packetsLost = if (source == MetricSource.HOST_LOCAL) {
        remoteInbound?.members?.longMember("packetsLost")
    } else {
        videoRtp?.members?.longMember("packetsLost")
    }
    val framesDropped = if (source == MetricSource.VIEWER_WEBRTC) {
        videoRtp?.members?.longMember("framesDropped")
    } else {
        null
    }

    val snapshot = SessionStatsSnapshot(
        source = source,
        capturedAtMs = nowMs,
        codec = MetricValue(codecMime, "", source, nowMs),
        resolution = MetricValue(resolutionText, "px", source, nowMs),
        fps = MetricValue(fps, "fps", source, nowMs),
        bitrateKbps = MetricValue(bitrateKbps, "kbps", source, nowMs),
        jitterMs = MetricValue(jitterMs, "ms", source, nowMs),
        rttMs = MetricValue(rttMs, "ms", source, nowMs),
        packetsLost = MetricValue(packetsLost, "pkts", source, nowMs),
        framesDropped = MetricValue(framesDropped, "frames", source, nowMs),
        thermalLevel = MetricValue(
            value = thermalLevel,
            unit = "",
            source = MetricSource.THERMAL_API,
            timestampMs = thermalTimestampMs ?: nowMs,
        ),
    )
    return snapshot to nextBaseline
}
