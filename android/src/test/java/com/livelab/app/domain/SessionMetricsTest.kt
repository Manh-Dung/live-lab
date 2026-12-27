package com.livelab.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SessionMetricsTest {

    @Test
    fun computeBitrateKbps_returnsNullWhenMissingOrReset() {
        val (first, b1) = computeBitrateKbps(prev = null, bytes = 1_000L, nowMs = 1_000L, ssrc = "s1")
        assertNull(first)

        // 125_000 bytes in 1_000 ms == 1_000.0 kbps.
        val (rate, b2) = computeBitrateKbps(prev = b1, bytes = 126_000L, nowMs = 2_000L, ssrc = "s1")
        assertEquals(1_000.0, rate!!, 0.001)

        // SSRC change resets baseline without reporting fake 0.
        val (afterSsrc, b3) = computeBitrateKbps(prev = b2, bytes = 50_000L, nowMs = 3_000L, ssrc = "s2")
        assertNull(afterSsrc)

        // Counter decrease resets baseline.
        val (afterReset, b4) = computeBitrateKbps(prev = b3, bytes = 10_000L, nowMs = 4_000L, ssrc = "s2")
        assertNull(afterReset)

        // Non-positive elapsed time returns null.
        val (sameTime, _) = computeBitrateKbps(prev = b4, bytes = 20_000L, nowMs = 4_000L, ssrc = "s2")
        assertNull(sameTime)
    }

    @Test
    fun parseRtcStatsSample_hostExtractsOutboundMetricsAndKeepsMissingNull() {
        val entries = listOf(
            RtcStatEntry(
                id = "codec1",
                type = "codec",
                members = mapOf("mimeType" to "video/VP8"),
            ),
            RtcStatEntry(
                id = "out1",
                type = "outbound-rtp",
                members = mapOf(
                    "kind" to "video",
                    "codecId" to "codec1",
                    "ssrc" to "1001",
                    "frameWidth" to 720L,
                    "frameHeight" to 1280L,
                    "framesPerSecond" to 30.0,
                    "bytesSent" to 10_000L,
                ),
            ),
            RtcStatEntry(
                id = "rin1",
                type = "remote-inbound-rtp",
                members = mapOf(
                    "ssrc" to "1001",
                    "kind" to "video",
                    "jitter" to 0.008,
                    "roundTripTime" to 0.055,
                    "packetsLost" to 2L,
                ),
            ),
        )

        val (first, b1) = parseRtcStatsSample(
            entries = entries,
            prevBaseline = null,
            nowMs = 1_000L,
            source = MetricSource.HOST_LOCAL,
            thermalLevel = ThermalLevel.NORMAL,
            thermalTimestampMs = 950L,
        )
        assertEquals(MetricSource.HOST_LOCAL, first.source)
        assertEquals("video/VP8", first.codec.value)
        assertEquals("720×1280", first.resolution.value)
        assertEquals(30.0, first.fps.value!!, 0.001)
        assertNull(first.bitrateKbps.value)
        assertEquals(8.0, first.jitterMs.value!!, 0.001)
        assertEquals(55.0, first.rttMs.value!!, 0.001)
        assertEquals(2L, first.packetsLost.value)
        assertNull(first.framesDropped.value)
        assertEquals(ThermalLevel.NORMAL, first.thermalLevel.value)
        assertEquals(950L, first.thermalLevel.timestampMs)

        val secondEntries = entries.map { entry ->
            if (entry.id == "out1") {
                entry.copy(members = entry.members + ("bytesSent" to 260_000L))
            } else {
                entry
            }
        }
        val (second, _) = parseRtcStatsSample(
            entries = secondEntries,
            prevBaseline = b1,
            nowMs = 2_000L,
            source = MetricSource.HOST_LOCAL,
        )
        assertEquals(2_000.0, second.bitrateKbps.value!!, 0.001)
        assertNull(second.thermalLevel.value)
    }

    @Test
    fun parseRtcStatsSample_viewerExtractsInboundMetricsAndCandidatePairRtt() {
        val entries = listOf(
            RtcStatEntry(
                id = "codecH264",
                type = "codec",
                members = mapOf("mimeType" to "video/H264"),
            ),
            RtcStatEntry(
                id = "in1",
                type = "inbound-rtp",
                members = mapOf(
                    "kind" to "video",
                    "codecId" to "codecH264",
                    "ssrc" to "2002",
                    "frameWidth" to 720L,
                    "frameHeight" to 1280L,
                    "framesPerSecond" to 29.8,
                    "bytesReceived" to 5_000L,
                    "jitter" to 0.006,
                    "packetsLost" to 0L,
                    "framesDropped" to 1L,
                ),
            ),
            RtcStatEntry(
                id = "pair1",
                type = "candidate-pair",
                members = mapOf(
                    "state" to "succeeded",
                    "currentRoundTripTime" to 0.042,
                ),
            ),
        )

        val (sample, _) = parseRtcStatsSample(
            entries = entries,
            prevBaseline = null,
            nowMs = 5_000L,
            source = MetricSource.VIEWER_WEBRTC,
        )
        assertEquals(MetricSource.VIEWER_WEBRTC, sample.source)
        assertEquals("video/H264", sample.codec.value)
        assertEquals("720×1280", sample.resolution.value)
        assertEquals(29.8, sample.fps.value!!, 0.001)
        assertEquals(6.0, sample.jitterMs.value!!, 0.001)
        assertEquals(42.0, sample.rttMs.value!!, 0.001)
        assertEquals(0L, sample.packetsLost.value)
        assertEquals(1L, sample.framesDropped.value)
    }

    @Test
    fun parseRtcStatsSample_emptyReportPreservesNullInsteadOfZero() {
        val (sample, baseline) = parseRtcStatsSample(
            entries = emptyList(),
            prevBaseline = null,
            nowMs = 1_000L,
            source = MetricSource.VIEWER_WEBRTC,
        )
        assertNull(baseline)
        assertNull(sample.codec.value)
        assertNull(sample.resolution.value)
        assertNull(sample.fps.value)
        assertNull(sample.bitrateKbps.value)
        assertNull(sample.jitterMs.value)
        assertNull(sample.rttMs.value)
        assertNull(sample.packetsLost.value)
        assertNull(sample.framesDropped.value)
        assertNull(sample.thermalLevel.value)
    }

    @Test
    fun parseRtcStatsSample_simulcastPicksHighestResolutionThenBytesSent() {
        val entries = listOf(
            RtcStatEntry(
                id = "codec1",
                type = "codec",
                members = mapOf("mimeType" to "video/VP8"),
            ),
            RtcStatEntry(
                id = "low",
                type = "outbound-rtp",
                members = mapOf(
                    "kind" to "video",
                    "codecId" to "codec1",
                    "ssrc" to "111",
                    "frameWidth" to 180L,
                    "frameHeight" to 320L,
                    "framesPerSecond" to 15.0,
                    "bytesSent" to 20_000L,
                ),
            ),
            RtcStatEntry(
                id = "high_smaller_bytes",
                type = "outbound-rtp",
                members = mapOf(
                    "kind" to "video",
                    "codecId" to "codec1",
                    "ssrc" to "222",
                    "frameWidth" to 720L,
                    "frameHeight" to 1280L,
                    "framesPerSecond" to 30.0,
                    "bytesSent" to 50_000L,
                ),
            ),
            RtcStatEntry(
                id = "high_larger_bytes",
                type = "outbound-rtp",
                members = mapOf(
                    "kind" to "video",
                    "codecId" to "codec1",
                    "ssrc" to "333",
                    "frameWidth" to 720L,
                    "frameHeight" to 1280L,
                    "framesPerSecond" to 30.0,
                    "bytesSent" to 180_000L,
                ),
            ),
        )

        val (sample, baseline) = parseRtcStatsSample(
            entries = entries,
            prevBaseline = null,
            nowMs = 2_000L,
            source = MetricSource.HOST_LOCAL,
        )
        assertEquals("720×1280", sample.resolution.value)
        assertEquals(30.0, sample.fps.value!!, 0.001)
        assertEquals("333", baseline?.ssrc)
        assertEquals(180_000L, baseline?.bytes)
    }
}
