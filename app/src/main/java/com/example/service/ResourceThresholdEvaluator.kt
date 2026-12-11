package com.example.service

import com.example.model.AlertEvaluation
import com.example.model.GuardSettings
import com.example.model.SystemHealthLevel
import com.example.model.SystemTelemetry

object ResourceThresholdEvaluator {
  const val DEFAULT_RAM_THRESHOLD_PERCENT = 85
  const val DEFAULT_TEMP_THRESHOLD_CELSIUS = 42.0f
  const val DEFAULT_COOLDOWN_MS = 5 * 60 * 1000L

  fun evaluateHealth(
    telemetry: SystemTelemetry,
    ramThresholdPercent: Int = DEFAULT_RAM_THRESHOLD_PERCENT,
    tempThresholdCelsius: Float = DEFAULT_TEMP_THRESHOLD_CELSIUS,
  ): SystemHealthLevel {
    val isRamCritical = telemetry.ramPercent > ramThresholdPercent
    val isTempCritical =
      telemetry.isOverheating || telemetry.batteryTempCelsius >= tempThresholdCelsius
    if (isRamCritical || isTempCritical) {
      return SystemHealthLevel.CRITICAL
    }

    val isElevated =
      telemetry.ramPercent >= (ramThresholdPercent - 12) ||
        telemetry.cpuPercent >= 80 ||
        telemetry.batteryTempCelsius >= (tempThresholdCelsius - 4.0f) ||
        telemetry.storagePercent >= 90
    return if (isElevated) SystemHealthLevel.ELEVATED else SystemHealthLevel.OPTIMAL
  }

  fun evaluateAlertCondition(
    telemetry: SystemTelemetry,
    settings: GuardSettings,
  ): AlertEvaluation {
    val ramExceeded = telemetry.ramPercent > settings.ramAlertThresholdPercent
    val tempExceeded =
      telemetry.isOverheating || telemetry.batteryTempCelsius >= settings.batteryTempThresholdCelsius
    return AlertEvaluation(
      shouldAlertRam = ramExceeded,
      shouldAlertThermal = tempExceeded,
      ramPercent = telemetry.ramPercent,
      batteryTempCelsius = telemetry.batteryTempCelsius,
    )
  }

  fun shouldTriggerNotification(
    evaluation: AlertEvaluation,
    lastRamAlertAtMs: Long,
    lastTempAlertAtMs: Long,
    nowMs: Long,
    cooldownMs: Long = DEFAULT_COOLDOWN_MS,
  ): Boolean {
    if (!evaluation.hasAnyAlert) return false
    val ramReady = evaluation.shouldAlertRam && (nowMs - lastRamAlertAtMs >= cooldownMs)
    val tempReady = evaluation.shouldAlertThermal && (nowMs - lastTempAlertAtMs >= cooldownMs)
    return ramReady || tempReady
  }
}
