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
}
