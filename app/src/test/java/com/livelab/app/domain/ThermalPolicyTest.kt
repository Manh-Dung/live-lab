package com.livelab.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThermalPolicyTest {

    @Test
    fun downgradesImmediatelyOnThermalSpike() {
        val policy = ThermalPolicy(recoveryHoldMs = 10_000L)
        val mod = policy.evaluate(ThermalPolicy.STATUS_MODERATE, nowMs = 1_000L)
        assertEquals(ThermalLevel.MODERATE, mod.level)
        assertEquals(250L, mod.faceAiIntervalMs)
        assertEquals(150L, mod.segmenterAiIntervalMs)
        assertTrue(mod.allowDecorativeAi)

        val sev = policy.evaluate(ThermalPolicy.STATUS_SEVERE, nowMs = 1_500L)
        assertEquals(ThermalLevel.SEVERE, sev.level)
        assertEquals(500L, sev.segmenterAiIntervalMs)
        assertFalse(sev.allowDecorativeAi)
    }

    @Test
    fun waitsForCooldownBeforeRecovering() {
        val policy = ThermalPolicy(recoveryHoldMs = 10_000L)
        policy.evaluate(ThermalPolicy.STATUS_SEVERE, nowMs = 0L)

        // Too soon: must stay SEVERE.
        val stillSevere = policy.evaluate(ThermalPolicy.STATUS_NONE, nowMs = 5_000L)
        assertEquals(ThermalLevel.SEVERE, stillSevere.level)
        assertFalse(stillSevere.allowDecorativeAi)

        // Still inside 10s hold window.
        val almost = policy.evaluate(ThermalPolicy.STATUS_NONE, nowMs = 14_999L)
        assertEquals(ThermalLevel.SEVERE, almost.level)

        // After 10s sustained cool reading: recovers cleanly.
        val recovered = policy.evaluate(ThermalPolicy.STATUS_NONE, nowMs = 15_000L)
        assertEquals(ThermalLevel.NORMAL, recovered.level)
        assertEquals(50L, recovered.segmenterAiIntervalMs)
        assertTrue(recovered.allowDecorativeAi)
    }

    @Test
    fun resetsCooldownOnReSpike() {
        val policy = ThermalPolicy(recoveryHoldMs = 10_000L)
        policy.evaluate(ThermalPolicy.STATUS_MODERATE, nowMs = 0L)
        policy.evaluate(ThermalPolicy.STATUS_NONE, nowMs = 5_000L)
        // Re-spike cancels pending recovery.
        val backUp = policy.evaluate(ThermalPolicy.STATUS_MODERATE, nowMs = 8_000L)
        assertEquals(ThermalLevel.MODERATE, backUp.level)
        val stillMod = policy.evaluate(ThermalPolicy.STATUS_NONE, nowMs = 12_000L)
        assertEquals(ThermalLevel.MODERATE, stillMod.level)
    }

    @Test
    fun pendingRecoveryDelayMs_schedulesExactCooldownAndClearsOnSpike() {
        val policy = ThermalPolicy(recoveryHoldMs = 10_000L)
        assertEquals(null, policy.pendingRecoveryDelayMs(nowMs = 0L))

        policy.evaluate(ThermalPolicy.STATUS_SEVERE, nowMs = 1_000L)
        assertEquals(null, policy.pendingRecoveryDelayMs(nowMs = 1_000L))

        policy.evaluate(ThermalPolicy.STATUS_NONE, nowMs = 2_000L)
        assertEquals(10_000L, policy.pendingRecoveryDelayMs(nowMs = 2_000L))
        assertEquals(4_000L, policy.pendingRecoveryDelayMs(nowMs = 8_000L))
        assertEquals(0L, policy.pendingRecoveryDelayMs(nowMs = 12_500L))

        policy.evaluate(ThermalPolicy.STATUS_SEVERE, nowMs = 10_000L)
        assertEquals(null, policy.pendingRecoveryDelayMs(nowMs = 10_000L))
    }
}
