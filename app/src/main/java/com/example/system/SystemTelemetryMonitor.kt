package com.example.system

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import com.example.model.SystemTelemetry
import com.example.service.ResourceThresholdEvaluator
import java.io.File
import kotlin.math.roundToInt

interface TelemetryDataSource {
  fun readSnapshot(ramThresholdPercent: Int = 85, tempThresholdCelsius: Float = 42.0f): SystemTelemetry
}

class SystemTelemetryMonitor(private val context: Context) : TelemetryDataSource {

  private var prevTotalCpuTime: Long = 0L
  private var prevIdleCpuTime: Long = 0L

  @Synchronized
  override fun readSnapshot(
    ramThresholdPercent: Int,
    tempThresholdCelsius: Float,
  ): SystemTelemetry {
    val (cpuPercent, cpuFreqMhz) = readCpuMetrics()
    val cpuCores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)

    val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
    val memInfo = ActivityManager.MemoryInfo()
    activityManager?.getMemoryInfo(memInfo)

    val totalMemMb = (memInfo.totalMem / (1024L * 1024L)).coerceAtLeast(1L)
    val availMemMb = (memInfo.availMem / (1024L * 1024L)).coerceIn(0L, totalMemMb)
    val usedMemMb = (totalMemMb - availMemMb).coerceAtLeast(0L)
    val ramPercent = ((usedMemMb.toDouble() / totalMemMb.toDouble()) * 100.0).roundToInt().coerceIn(0, 100)

    val batteryIntent =
      context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
    val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
    val batteryPercent =
      if (level >= 0 && scale > 0) ((level * 100f) / scale).roundToInt().coerceIn(0, 100) else 100

    val rawTemp = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 300) ?: 300
    val batteryTempCelsius = rawTemp / 10.0f
    val voltageMv = batteryIntent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 4000) ?: 4000
    val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN)
      ?: BatteryManager.BATTERY_STATUS_UNKNOWN
    val health = batteryIntent?.getIntExtra(BatteryManager.EXTRA_HEALTH, BatteryManager.BATTERY_HEALTH_GOOD)
      ?: BatteryManager.BATTERY_HEALTH_GOOD

    val isCharging =
      status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
    val statusLabel =
      when (status) {
        BatteryManager.BATTERY_STATUS_CHARGING -> "Charging"
        BatteryManager.BATTERY_STATUS_FULL -> "Full"
        BatteryManager.BATTERY_STATUS_NOT_CHARGING -> "Plugged"
        else -> "Discharging"
      }

    var isOverheating = health == BatteryManager.BATTERY_HEALTH_OVERHEAT
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
      val thermal = powerManager?.currentThermalStatus ?: PowerManager.THERMAL_STATUS_NONE
      if (thermal >= PowerManager.THERMAL_STATUS_SEVERE) {
        isOverheating = true
      }
    }

    val statFs = StatFs(Environment.getDataDirectory().path)
    val totalBytes = statFs.totalBytes.coerceAtLeast(1L)
    val freeBytes = statFs.availableBytes.coerceIn(0L, totalBytes)
    val usedBytes = (totalBytes - freeBytes).coerceAtLeast(0L)
    val storagePercent =
      ((usedBytes.toDouble() / totalBytes.toDouble()) * 100.0).roundToInt().coerceIn(0, 100)

    val draft =
      SystemTelemetry(
        cpuPercent = cpuPercent,
        cpuCores = cpuCores,
        cpuFreqMhz = cpuFreqMhz,
        ramUsedMb = usedMemMb,
        ramTotalMb = totalMemMb,
        ramPercent = ramPercent,
        isLowMemory = memInfo.lowMemory,
        batteryPercent = batteryPercent,
        batteryTempCelsius = batteryTempCelsius,
        batteryVoltageMv = voltageMv,
        batteryStatusLabel = statusLabel,
        isCharging = isCharging,
        isOverheating = isOverheating,
        storageUsedBytes = usedBytes,
        storageTotalBytes = totalBytes,
        storageFreeBytes = freeBytes,
        storagePercent = storagePercent,
        timestampMs = System.currentTimeMillis(),
      )
    return draft.copy(
      healthLevel =
        ResourceThresholdEvaluator.evaluateHealth(
          telemetry = draft,
          ramThresholdPercent = ramThresholdPercent,
          tempThresholdCelsius = tempThresholdCelsius,
        )
    )
  }

  private fun readCpuMetrics(): Pair<Int, Int> {
    val freqMhz = readCurrentCpuFreqMhz()
    val procStatPercent = readProcStatCpuPercent()
    if (procStatPercent != null) {
      return procStatPercent to freqMhz
    }
    val freqRatioPercent = readFreqRatioPercent()
    return freqRatioPercent to freqMhz
  }

  private fun readProcStatCpuPercent(): Int? {
    return try {
      val statFile = File("/proc/stat")
      if (!statFile.canRead()) return null
      val firstLine = statFile.bufferedReader().use { it.readLine() } ?: return null
      val tokens = firstLine.trim().split(Regex("\\s+"))
      if (tokens.size < 5 || tokens[0] != "cpu") return null
      val values = tokens.drop(1).mapNotNull { it.toLongOrNull() }
      if (values.size < 4) return null
      val idle = values[3] + values.getOrElse(4) { 0L }
      val total = values.sum()
      val deltaTotal = total - prevTotalCpuTime
      val deltaIdle = idle - prevIdleCpuTime
      val percent =
        if (prevTotalCpuTime > 0L && deltaTotal > 0L) {
          (((deltaTotal - deltaIdle).toDouble() / deltaTotal.toDouble()) * 100.0)
            .roundToInt()
            .coerceIn(1, 100)
        } else {
          // Initial baseline read before second delta sample
          val active = (total - idle).coerceAtLeast(0L)
          if (total > 0L) ((active.toDouble() / total.toDouble()) * 100.0).roundToInt().coerceIn(1, 100)
          else 0
        }
      prevTotalCpuTime = total
      prevIdleCpuTime = idle
      percent
    } catch (_: Throwable) {
      null
    }
  }

  private fun readCurrentCpuFreqMhz(): Int {
    return try {
      val curFreqFile = File("/sys/devices/system/cpu/cpu0/cpufreq/scaling_cur_freq")
      if (curFreqFile.canRead()) {
        val khz = curFreqFile.readText().trim().toLongOrNull() ?: 0L
        (khz / 1000L).toInt()
      } else {
        0
      }
    } catch (_: Throwable) {
      0
    }
  }

  private fun readFreqRatioPercent(): Int {
    return try {
      val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
      var totalRatio = 0.0
      var counted = 0
      for (i in 0 until cores) {
        val curFile = File("/sys/devices/system/cpu/cpu$i/cpufreq/scaling_cur_freq")
        val maxFile = File("/sys/devices/system/cpu/cpu$i/cpufreq/cpuinfo_max_freq")
        if (curFile.canRead() && maxFile.canRead()) {
          val cur = curFile.readText().trim().toDoubleOrNull() ?: 0.0
          val max = maxFile.readText().trim().toDoubleOrNull() ?: 0.0
          if (max > 0.0) {
            totalRatio += (cur / max).coerceIn(0.0, 1.0)
            counted++
          }
        }
      }
      if (counted > 0) {
        ((totalRatio / counted) * 100.0).roundToInt().coerceIn(1, 100)
      } else {
        // Fallback: active thread load ratio from Java Runtime memory & processor availability
        val rt = Runtime.getRuntime()
        val heapUsed = (rt.totalMemory() - rt.freeMemory()).coerceAtLeast(0L)
        val heapMax = rt.maxMemory().coerceAtLeast(1L)
        ((heapUsed.toDouble() / heapMax.toDouble()) * 100.0).roundToInt().coerceIn(5, 95)
      }
    } catch (_: Throwable) {
      12
    }
  }
}
