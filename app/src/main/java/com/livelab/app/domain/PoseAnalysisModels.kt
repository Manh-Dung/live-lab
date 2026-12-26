package com.livelab.app.domain

import com.livelab.app.application.MotionFilter

data class WristTrailSample(
    val x: Float,
    val y: Float,
    val breakTrail: Boolean,
    val ageFraction: Float,
)

data class PoseTrailSnapshot(
    val sessionId: Long,
    val sourceGeneration: Long,
    val submittedRealtimeNs: Long,
    val inferenceTimeMs: Long,
    val leftTrail: List<WristTrailSample>,
    val rightTrail: List<WristTrailSample>,
) {
    val hasTrail: Boolean
        get() = leftTrail.isNotEmpty() || rightTrail.isNotEmpty()

    fun isCurrentFor(
        activeSessionId: Long,
        activeGeneration: Long,
    ): Boolean = sessionId == activeSessionId && sourceGeneration == activeGeneration

    fun ageMs(nowRealtimeNs: Long): Long =
        ((nowRealtimeNs - submittedRealtimeNs) / 1_000_000L).coerceAtLeast(0L)
}

/**
 * Bounded wrist history that delegates smoothing and gap-breaking to [MotionFilter].
 * Reuses preallocated primitive arrays so updates stay lightweight.
 */
class WristTrailHistory(
    private val filter: MotionFilter,
    private val maxSamples: Int = 24,
    private val maxTrailAgeMs: Long = 900L,
) {
    private val timestamps = LongArray(maxSamples)
    private val rawXs = FloatArray(maxSamples)
    private val rawYs = FloatArray(maxSamples)
    private val rawConfs = FloatArray(maxSamples)

    private var count = 0

    fun clear() {
        count = 0
    }

    fun appendAndSmooth(
        timestampMs: Long,
        x: Float,
        y: Float,
        confidence: Float,
    ): List<WristTrailSample> {
        // Prune expired entries from head.
        val cutoff = timestampMs - maxTrailAgeMs
        var drop = 0
        while (drop < count && timestamps[drop] < cutoff) {
            drop++
        }
        if (drop > 0) {
            val remaining = count - drop
            System.arraycopy(timestamps, drop, timestamps, 0, remaining)
            System.arraycopy(rawXs, drop, rawXs, 0, remaining)
            System.arraycopy(rawYs, drop, rawYs, 0, remaining)
            System.arraycopy(rawConfs, drop, rawConfs, 0, remaining)
            count = remaining
        }

        if (count == maxSamples) {
            val remaining = maxSamples - 1
            System.arraycopy(timestamps, 1, timestamps, 0, remaining)
            System.arraycopy(rawXs, 1, rawXs, 0, remaining)
            System.arraycopy(rawYs, 1, rawYs, 0, remaining)
            System.arraycopy(rawConfs, 1, rawConfs, 0, remaining)
            count = remaining
        }

        timestamps[count] = timestampMs
        rawXs[count] = x
        rawYs[count] = y
        rawConfs[count] = confidence
        count++

        if (count == 0) return emptyList()

        val n = count
        val input = WristBatchInput(
            timestampsMs = timestamps.copyOf(n),
            xs = rawXs.copyOf(n),
            ys = rawYs.copyOf(n),
            confidences = rawConfs.copyOf(n),
        )
        val batchOutXs = FloatArray(n)
        val batchOutYs = FloatArray(n)
        val batchOutValid = BooleanArray(n)
        val batchOutBreak = BooleanArray(n)
        val output = WristBatchOutput(
            xs = batchOutXs,
            ys = batchOutYs,
            valid = batchOutValid,
            breakTrail = batchOutBreak,
        )
        val written = filter.smoothBatch(input, output).coerceIn(0, n)
        val result = ArrayList<WristTrailSample>(written)
        for (i in 0 until written) {
            if (!batchOutValid[i]) continue
            val age = (timestampMs - timestamps[i]).coerceAtLeast(0L)
            val fraction = (1f - age.toFloat() / maxTrailAgeMs.toFloat()).coerceIn(0f, 1f)
            result.add(
                WristTrailSample(
                    x = batchOutXs[i],
                    y = batchOutYs[i],
                    breakTrail = batchOutBreak[i],
                    ageFraction = fraction,
                ),
            )
        }
        return result
    }
}
