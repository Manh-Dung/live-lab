package com.livelab.app.domain

data class NormalizedLandmarkPoint(
    val x: Float,
    val y: Float,
    val z: Float = 0f,
)

data class FaceLandmarkSnapshot(
    val sessionId: Long,
    val sourceGeneration: Long,
    val frameTimestampNs: Long,
    val submittedRealtimeNs: Long,
    val inferenceTimeMs: Long,
    val landmarks: List<NormalizedLandmarkPoint>,
) {
    val hasFace: Boolean
        get() = landmarks.isNotEmpty()

    fun isCurrentFor(
        activeSessionId: Long,
        activeGeneration: Long,
    ): Boolean = sessionId == activeSessionId && sourceGeneration == activeGeneration

    fun ageMs(nowRealtimeNs: Long): Long =
        ((nowRealtimeNs - submittedRealtimeNs) / 1_000_000L).coerceAtLeast(0L)
}

data class FaceAnalysisStats(
    val hasFace: Boolean = false,
    val landmarkCount: Int = 0,
    val inferenceMs: Long = 0L,
    val ageMs: Long = 0L,
    val droppedFrames: Long = 0L,
    val sourceGeneration: Long = 0L,
)

object FaceAnalysisMath {
    /**
     * Computes a downscaled size whose longest side does not exceed [maxEdge].
     * Always returns even dimensions >= 2 when input is valid.
     */
    fun downscaledSize(
        width: Int,
        height: Int,
        maxEdge: Int = 256,
    ): Pair<Int, Int> {
        if (width <= 0 || height <= 0 || maxEdge <= 0) {
            return 2 to 2
        }
        val longest = maxOf(width, height)
        if (longest <= maxEdge) {
            return width to height
        }
        val scale = maxEdge.toFloat() / longest.toFloat()
        val outW = ((width * scale).toInt() and 1.inv()).coerceAtLeast(2)
        val outH = ((height * scale).toInt() and 1.inv()).coerceAtLeast(2)
        return outW to outH
    }
}
