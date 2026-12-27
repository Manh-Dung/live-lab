package com.livelab.app.adapter

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import com.livelab.app.domain.ThermalDegradationPlan
import com.livelab.app.domain.ThermalLevel
import com.livelab.app.domain.ThermalPolicy

/**
 * Listens to Android Thermal API (API 29+) and emits debounced [ThermalDegradationPlan] updates.
 * Schedules a follow-up check after cooldown so recovery happens even without a new OS callback.
 */
class AndroidThermalMonitor(
    context: Context,
    private val onPlanChanged: (ThermalDegradationPlan) -> Unit,
) {
    private val powerManager = context.applicationContext.getSystemService(PowerManager::class.java)
    private val policy = ThermalPolicy()
    private val handler = Handler(Looper.getMainLooper())
    private var lastEmittedLevel: ThermalLevel? = null
    private var registered = false

    private val recoveryRunnable = Runnable {
        if (!registered || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return@Runnable
        val pm = powerManager ?: return@Runnable
        evaluateStatus(pm.currentThermalStatus)
    }

    private val listener: PowerManager.OnThermalStatusChangedListener? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            PowerManager.OnThermalStatusChangedListener { status ->
                evaluateStatus(status)
            }
        } else {
            null
        }

    private fun evaluateStatus(status: Int) {
        handler.removeCallbacks(recoveryRunnable)
        val nowMs = SystemClock.elapsedRealtime()
        val plan = policy.evaluate(status, nowMs)
        if (plan.level != lastEmittedLevel) {
            lastEmittedLevel = plan.level
            Log.i(
                TAG,
                "status=$status level=${plan.level} " +
                    "faceMs=${plan.faceAiIntervalMs} poseMs=${plan.poseAiIntervalMs} " +
                    "allowAi=${plan.allowDecorativeAi}",
            )
            onPlanChanged(plan)
        }
        val delayMs = policy.pendingRecoveryDelayMs(nowMs)
        if (registered && delayMs != null) {
            handler.postDelayed(recoveryRunnable, delayMs)
        }
    }

    fun start() {
        if (registered || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val pm = powerManager ?: return
        val l = listener ?: return
        try {
            pm.addThermalStatusListener(l)
            registered = true
            evaluateStatus(pm.currentThermalStatus)
        } catch (t: Throwable) {
            Log.w(TAG, "Thermal listener unavailable", t)
        }
    }

    fun stop() {
        handler.removeCallbacks(recoveryRunnable)
        if (!registered || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val pm = powerManager ?: return
        val l = listener ?: return
        try {
            pm.removeThermalStatusListener(l)
        } catch (_: Throwable) {
        }
        registered = false
        policy.reset()
        lastEmittedLevel = null
    }

    companion object {
        private const val TAG = "LiveLabThermal"
    }
}
