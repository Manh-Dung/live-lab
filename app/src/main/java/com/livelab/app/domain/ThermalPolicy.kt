package com.livelab.app.domain

enum class ThermalLevel {
    NORMAL,
    MODERATE,
    SEVERE,
}

data class ThermalDegradationPlan(
    val level: ThermalLevel,
    val faceAiIntervalMs: Long,
    val poseAiIntervalMs: Long,
    val segmenterAiIntervalMs: Long = poseAiIntervalMs,
    val allowDecorativeAi: Boolean,
)

/**
 * Pure thermal degradation policy with hysteresis cooldown to avoid oscillation.
 * Downgrades immediately on heat spikes; waits [recoveryHoldMs] before restoring quality.
 * Audio and privacy controls are never degraded by this policy.
 */
class ThermalPolicy(
    private val recoveryHoldMs: Long = 10_000L,
) {
    private var currentLevel: ThermalLevel = ThermalLevel.NORMAL
    private var pendingCoolerLevel: ThermalLevel? = null
    private var pendingCoolerSinceMs: Long = 0L

    fun evaluate(androidThermalStatus: Int, nowMs: Long): ThermalDegradationPlan {
        val target = mapStatus(androidThermalStatus)
        if (target.ordinal > currentLevel.ordinal) {
            // Downgrade immediately on hotter reading.
            currentLevel = target
            pendingCoolerLevel = null
        } else if (target.ordinal < currentLevel.ordinal) {
            // Require sustained cooler readings before upgrading back.
            if (pendingCoolerLevel != target) {
                pendingCoolerLevel = target
                pendingCoolerSinceMs = nowMs
            } else if (nowMs - pendingCoolerSinceMs >= recoveryHoldMs) {
                currentLevel = target
                pendingCoolerLevel = null
            }
        } else {
            pendingCoolerLevel = null
        }

        return planFor(currentLevel)
    }

    fun pendingRecoveryDelayMs(nowMs: Long): Long? {
        if (pendingCoolerLevel == null) return null
        return (pendingCoolerSinceMs + recoveryHoldMs - nowMs).coerceAtLeast(0L)
    }

    fun reset() {
        currentLevel = ThermalLevel.NORMAL
        pendingCoolerLevel = null
        pendingCoolerSinceMs = 0L
    }

    companion object {
        // Mirrors Android PowerManager.THERMAL_STATUS_* constants without Android dependency.
        const val STATUS_NONE = 0
        const val STATUS_LIGHT = 1
        const val STATUS_MODERATE = 2
        const val STATUS_SEVERE = 3

        fun mapStatus(status: Int): ThermalLevel = when {
            status >= STATUS_SEVERE -> ThermalLevel.SEVERE
            status >= STATUS_MODERATE -> ThermalLevel.MODERATE
            else -> ThermalLevel.NORMAL
        }

        fun planFor(level: ThermalLevel): ThermalDegradationPlan = when (level) {
            ThermalLevel.NORMAL -> ThermalDegradationPlan(
                level = ThermalLevel.NORMAL,
                faceAiIntervalMs = 100L,
                poseAiIntervalMs = 110L,
                segmenterAiIntervalMs = 50L,
                allowDecorativeAi = true,
            )

            ThermalLevel.MODERATE -> ThermalDegradationPlan(
                level = ThermalLevel.MODERATE,
                faceAiIntervalMs = 250L,
                poseAiIntervalMs = 250L,
                segmenterAiIntervalMs = 150L,
                allowDecorativeAi = true,
            )

            ThermalLevel.SEVERE -> ThermalDegradationPlan(
                level = ThermalLevel.SEVERE,
                faceAiIntervalMs = 500L,
                poseAiIntervalMs = 500L,
                segmenterAiIntervalMs = 500L,
                allowDecorativeAi = false,
            )
        }
    }
}
