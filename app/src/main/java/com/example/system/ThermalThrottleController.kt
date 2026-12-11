package com.example.system

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import androidx.annotation.RequiresApi
import java.io.Closeable
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class ThermalThrottleController(context: Context) : Closeable {
  private val appContext: Context = context.applicationContext ?: context
  private val powerManager: PowerManager? =
    appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager

  private val latestThermalStatus = AtomicInteger(readCurrentThermalStatusInternal())
  private val listenerRegistered = AtomicBoolean(false)
  private var platformListener: Any? = null

  fun registerListener(executor: Executor? = null) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
    if (!listenerRegistered.compareAndSet(false, true)) return
    val pm = powerManager ?: return
    latestThermalStatus.set(readCurrentThermalStatusInternal())
    registerApi29Listener(pm, executor)
  }

  @RequiresApi(Build.VERSION_CODES.Q)
  private fun registerApi29Listener(pm: PowerManager, executor: Executor?) {
    val listener =
      PowerManager.OnThermalStatusChangedListener { status ->
        latestThermalStatus.set(status)
      }
    platformListener = listener
    runCatching {
      if (executor != null) {
        pm.addThermalStatusListener(executor, listener)
      } else {
        pm.addThermalStatusListener(listener)
      }
    }
  }

  override fun close() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && listenerRegistered.getAndSet(false)) {
      val pm = powerManager
      val listener = platformListener as? PowerManager.OnThermalStatusChangedListener
      if (pm != null && listener != null) {
        runCatching { pm.removeThermalStatusListener(listener) }
      }
      platformListener = null
    }
  }

  fun currentThermalStatus(): Int {
    val live = readCurrentThermalStatusInternal()
    latestThermalStatus.set(live)
    return live
  }

  fun readBatteryTempCelsius(): Float {
    val batteryIntent =
      appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    val tempTenths = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 300) ?: 300
    return tempTenths / 10.0f
  }

  fun shouldPauseForThermalSafety(): Boolean {
    return shouldPauseForThermalSafety(
      thermalStatus = currentThermalStatus(),
      batteryTempCelsius = readBatteryTempCelsius(),
    )
  }

  fun recommendedStepDelayMs(): Long {
    return computeThrottleDelayMs(
      thermalStatus = currentThermalStatus(),
      batteryTempCelsius = readBatteryTempCelsius(),
    )
  }

  private fun readCurrentThermalStatusInternal(): Int {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      return runCatching { powerManager?.currentThermalStatus ?: 0 }.getOrDefault(0)
    }
    return 0
  }

  companion object {
    const val CRITICAL_BATTERY_TEMP_CELSIUS = 43.0f
    const val MODERATE_BATTERY_TEMP_CELSIUS = 39.5f

    fun shouldPauseForThermalSafety(thermalStatus: Int, batteryTempCelsius: Float): Boolean {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        if (thermalStatus >= PowerManager.THERMAL_STATUS_SEVERE) return true
      }
      return batteryTempCelsius >= CRITICAL_BATTERY_TEMP_CELSIUS
    }

    fun computeThrottleDelayMs(thermalStatus: Int, batteryTempCelsius: Float): Long {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        when {
          thermalStatus >= PowerManager.THERMAL_STATUS_SEVERE -> return -1L
          thermalStatus == PowerManager.THERMAL_STATUS_MODERATE -> return 250L
          thermalStatus == PowerManager.THERMAL_STATUS_LIGHT -> return 80L
        }
      }
      return when {
        batteryTempCelsius >= CRITICAL_BATTERY_TEMP_CELSIUS -> -1L
        batteryTempCelsius >= MODERATE_BATTERY_TEMP_CELSIUS -> 200L
        else -> 0L
      }
    }
  }
}
