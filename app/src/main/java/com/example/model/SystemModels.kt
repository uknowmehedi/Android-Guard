package com.example.model

enum class TaskActionType(val label: String) {
  RAM_OPTIMIZE("RAM Optimize"),
  CACHE_CLEAN("Clear Cache"),
  RAM_AND_CACHE("Clear Cache → RAM Optimize"),
}

enum class ScheduleRepeatMode(val label: String) {
  DAILY("Daily"),
  EVERY_6_HOURS("Every 6 Hours"),
  ONCE("One-Time"),
}

enum class OptimizationSource {
  MANUAL,
  SCHEDULED,
  GUARD_ALERT,
}

enum class SystemHealthLevel {
  OPTIMAL,
  ELEVATED,
  CRITICAL,
}

data class SystemTelemetry(
  val cpuPercent: Int = 0,
  val cpuCores: Int = 1,
  val cpuFreqMhz: Int = 0,
  val ramUsedMb: Long = 0L,
  val ramTotalMb: Long = 1L,
  val ramPercent: Int = 0,
  val isLowMemory: Boolean = false,
  val batteryPercent: Int = 100,
  val batteryTempCelsius: Float = 30.0f,
  val batteryVoltageMv: Int = 4000,
  val batteryStatusLabel: String = "Discharging",
  val isCharging: Boolean = false,
  val isOverheating: Boolean = false,
  val storageUsedBytes: Long = 0L,
  val storageTotalBytes: Long = 1L,
  val storageFreeBytes: Long = 0L,
  val storagePercent: Int = 0,
  val healthLevel: SystemHealthLevel = SystemHealthLevel.OPTIMAL,
  val timestampMs: Long = System.currentTimeMillis(),
)

data class RunningAppInfo(
  val packageName: String,
  val appName: String,
  val isSystemApp: Boolean = false,
  val estimatedImportance: String = "Background",
  val isSelected: Boolean = true,
  val isIgnored: Boolean = false,
)

data class OptimizationResult(
  val actionType: TaskActionType,
  val source: OptimizationSource,
  val ramFreedMb: Long,
  val cacheFreedBytes: Long,
  val processesStopped: Int,
  val timestampMs: Long = System.currentTimeMillis(),
)

data class GuardSettings(
  val isGuardEnabled: Boolean = true,
  val ramAlertThresholdPercent: Int = 85,
  val batteryTempThresholdCelsius: Float = 42.0f,
)

data class AlertEvaluation(
  val shouldAlertRam: Boolean,
  val shouldAlertThermal: Boolean,
  val ramPercent: Int,
  val batteryTempCelsius: Float,
) {
  val hasAnyAlert: Boolean
    get() = shouldAlertRam || shouldAlertThermal
}

enum class CacheSortMode(val label: String) {
  CACHE_DESC("Size"),
  NAME_ASC("Name"),
}

data class InstalledAppCacheInfo(
  val packageName: String,
  val appName: String,
  val cacheBytes: Long,
  val isSystemApp: Boolean,
  val isSelected: Boolean = true,
)

