package com.livelab.app.domain

data class WristFilterConfig(
    val minConfidence: Float = 0.5f,
    val maxGapMs: Long = 260L,
    val baseAlpha: Float = 0.25f,
    val speedGain: Float = 0.15f,
)

data class WristBatchInput(
    val timestampsMs: LongArray,
    val xs: FloatArray,
    val ys: FloatArray,
    val confidences: FloatArray,
)

data class WristBatchOutput(
    val xs: FloatArray,
    val ys: FloatArray,
    val valid: BooleanArray,
    val breakTrail: BooleanArray,
)
