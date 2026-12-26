package com.livelab.app.application

import com.livelab.app.domain.WristBatchInput
import com.livelab.app.domain.WristBatchOutput

interface MotionFilter {
    fun smoothBatch(input: WristBatchInput, output: WristBatchOutput): Int
}
