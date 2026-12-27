package com.livelab.app.adapter

import android.util.Log
import com.livelab.app.domain.WristBatchInput
import com.livelab.app.domain.WristBatchOutput
import kotlin.math.abs
import kotlin.math.sin

object MotionBenchmark {
    private const val TAG = "LiveLabBench"

    fun runAndLog() {
        val kotlinFilter = KotlinMotionFilter()
        val rustFilter = try {
            RustMotionFilter()
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to load RustMotionFilter", t)
            return
        }

        val sizes = intArrayOf(64, 1024)
        for (n in sizes) {
            val input = buildSyntheticBatch(n)
            val kOut = alloc(n)
            val rOut = alloc(n)

            val kRes = kotlinFilter.smoothBatch(input, kOut)
            val rRes = rustFilter.smoothBatch(input, rOut)
            var maxErr = 0f
            var mismatchFlags = 0
            if (kRes == rRes && kRes == n) {
                for (i in 0 until n) {
                    maxErr = maxOf(maxErr, abs(kOut.xs[i] - rOut.xs[i]), abs(kOut.ys[i] - rOut.ys[i]))
                    if (kOut.valid[i] != rOut.valid[i] || kOut.breakTrail[i] != rOut.breakTrail[i]) {
                        mismatchFlags++
                    }
                }
            } else {
                mismatchFlags = -1
            }

            // Warmup
            repeat(50) {
                kotlinFilter.smoothBatch(input, kOut)
                rustFilter.smoothBatch(input, rOut)
            }

            val iters = 500
            val kTimes = LongArray(iters)
            val rTimes = LongArray(iters)
            for (i in 0 until iters) {
                val t0 = System.nanoTime()
                kotlinFilter.smoothBatch(input, kOut)
                val t1 = System.nanoTime()
                rustFilter.smoothBatch(input, rOut)
                val t2 = System.nanoTime()
                kTimes[i] = t1 - t0
                rTimes[i] = t2 - t1
            }
            kTimes.sort()
            rTimes.sort()

            val kp50Us = kTimes[iters / 2] / 1000.0
            val kp95Us = kTimes[(iters * 95) / 100] / 1000.0
            val rp50Us = rTimes[iters / 2] / 1000.0
            val rp95Us = rTimes[(iters * 95) / 100] / 1000.0

            Log.i(
                TAG,
                "n=$n maxErr=$maxErr mismatchFlags=$mismatchFlags " +
                    "kotlin(p50=${"%.2f".format(kp50Us)}us p95=${"%.2f".format(kp95Us)}us) " +
                    "rustJni(p50=${"%.2f".format(rp50Us)}us p95=${"%.2f".format(rp95Us)}us)",
            )
        }
    }

    private fun buildSyntheticBatch(n: Int): WristBatchInput {
        val ts = LongArray(n)
        val xs = FloatArray(n)
        val ys = FloatArray(n)
        val conf = FloatArray(n)
        var t = 0L
        for (i in 0 until n) {
            t += when {
                i % 73 == 0 && i > 0 -> 250L
                i % 41 == 0 && i > 0 -> 0L
                else -> 33L
            }
            ts[i] = t
            xs[i] = (0.5f + 0.35f * sin(i * 0.25).toFloat()).coerceIn(0f, 1f)
            ys[i] = (0.5f + 0.25f * sin(i * 0.17 + 0.9).toFloat()).coerceIn(0f, 1f)
            conf[i] = if (i % 59 == 0 && i > 0) 0.2f else 0.92f
        }
        return WristBatchInput(ts, xs, ys, conf)
    }

    private fun alloc(n: Int) = WristBatchOutput(
        xs = FloatArray(n),
        ys = FloatArray(n),
        valid = BooleanArray(n),
        breakTrail = BooleanArray(n),
    )
}
