package com.livelab.app.adapter

import com.livelab.app.application.MotionFilter
import com.livelab.app.domain.WristBatchInput
import com.livelab.app.domain.WristBatchOutput
import com.livelab.app.domain.WristFilterConfig
import kotlin.math.sqrt

class KotlinMotionFilter(
    private val config: WristFilterConfig = WristFilterConfig(),
) : MotionFilter {

    override fun smoothBatch(input: WristBatchInput, output: WristBatchOutput): Int {
        val n = input.timestampsMs.size
        if (input.xs.size != n ||
            input.ys.size != n ||
            input.confidences.size != n ||
            output.xs.size != n ||
            output.ys.size != n ||
            output.valid.size != n ||
            output.breakTrail.size != n
        ) {
            return ERR_LENGTH_MISMATCH
        }

        var hasPrev = false
        var prevTsMs = 0L
        var prevX = 0f
        var prevY = 0f

        for (i in 0 until n) {
            val ts = input.timestampsMs[i]
            val x = input.xs[i]
            val y = input.ys[i]
            val conf = input.confidences[i]

            if (!x.isFinite() || !y.isFinite() || !conf.isFinite() || conf < config.minConfidence) {
                hasPrev = false
                prevTsMs = 0L
                prevX = 0f
                prevY = 0f
                output.xs[i] = 0f
                output.ys[i] = 0f
                output.valid[i] = false
                output.breakTrail[i] = true
                continue
            }

            if (!hasPrev) {
                hasPrev = true
                prevTsMs = ts
                prevX = x
                prevY = y
                output.xs[i] = x
                output.ys[i] = y
                output.valid[i] = true
                output.breakTrail[i] = true
                continue
            }

            val dtMs = ts - prevTsMs
            if (dtMs <= 0L) {
                output.xs[i] = prevX
                output.ys[i] = prevY
                output.valid[i] = true
                output.breakTrail[i] = false
                continue
            }

            if (dtMs > config.maxGapMs) {
                prevTsMs = ts
                prevX = x
                prevY = y
                output.xs[i] = x
                output.ys[i] = y
                output.valid[i] = true
                output.breakTrail[i] = true
                continue
            }

            val dtSec = dtMs.toFloat() / 1000f
            val dx = x - prevX
            val dy = y - prevY
            val speed = sqrt(dx * dx + dy * dy) / dtSec
            val alpha = (config.baseAlpha + speed * config.speedGain)
                .coerceIn(config.baseAlpha, 0.95f)

            val nx = prevX + alpha * dx
            val ny = prevY + alpha * dy
            prevTsMs = ts
            prevX = nx
            prevY = ny

            output.xs[i] = nx
            output.ys[i] = ny
            output.valid[i] = true
            output.breakTrail[i] = false
        }
        return n
    }

    companion object {
        const val ERR_LENGTH_MISMATCH = -1
    }
}
