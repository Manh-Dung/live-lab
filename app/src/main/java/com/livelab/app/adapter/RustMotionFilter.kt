package com.livelab.app.adapter

import com.livelab.app.application.MotionFilter
import com.livelab.app.domain.WristBatchInput
import com.livelab.app.domain.WristBatchOutput

class RustMotionFilter : MotionFilter {

    override fun smoothBatch(input: WristBatchInput, output: WristBatchOutput): Int {
        return nativeSmoothBatch(
            timestampsMs = input.timestampsMs,
            xs = input.xs,
            ys = input.ys,
            confidences = input.confidences,
            outXs = output.xs,
            outYs = output.ys,
            outValid = output.valid,
            outBreak = output.breakTrail,
        )
    }

    companion object {
        init {
            System.loadLibrary("livelab_motion")
        }

        @JvmStatic
        private external fun nativeSmoothBatch(
            timestampsMs: LongArray,
            xs: FloatArray,
            ys: FloatArray,
            confidences: FloatArray,
            outXs: FloatArray,
            outYs: FloatArray,
            outValid: BooleanArray,
            outBreak: BooleanArray,
        ): Int
    }
}
