package com.livelab.app.adapter

import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import com.livelab.app.domain.ThermalDegradationPlan
import com.livelab.app.domain.ThermalLevel
import com.livelab.app.domain.ThermalPolicy

/**
 * Listens to Android Thermal API (API 29+) and emits debounced [ThermalDegradationPlan] updates.
 */
class AndroidThermalMonitor(
    context: Context,
    private val onPlanChanged: (ThermalDegradationPlan) -> Unit,
) {
    private val powerManager = context.applicationContext.getSystemService(PowerManager::class.java)
    private val policy = ThermalPolicy()
    private var lastEmittedLevel: ThermalLevel? = null
    private var registered = false

    private val listener: PowerManager.OnThermalStatusChangedListener? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            PowerManager.OnThermalStatusChangedListener { status ->
                val plan = policy.evaluate(status, SystemClock.elapsedRealtime())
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
            }
        } else {
            null
        }

    fun start() {
        if (registered || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val pm = powerManager ?: return
        val l = listener ?: return
        try {
            pm.addThermalStatusListener(l)
            registered = true
            val initial = policy.evaluate(pm.currentThermalStatus, SystemClock.elapsedRealtime())
            lastEmittedLevel = initial.level
            onPlanChanged(initial)
        } catch (t: Throwable) {
            Log.w(TAG, "Thermal listener unavailable", t)
        }
    }

    fun stop() {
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
