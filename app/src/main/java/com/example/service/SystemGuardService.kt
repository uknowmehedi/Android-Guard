package com.example.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.data.GuardPreferences
import com.example.system.SystemTelemetryMonitor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Silent background guard coordinator backed by AlarmManager + GuardMonitorReceiver so Android Guard
 * stays active in the background without posting a persistent "Android Guard Active" status bar
 * notification. High-priority notifications are sent only when RAM or thermal thresholds trigger.
 */
object SystemGuardService {
  const val ACTION_CHECK_GUARD = "com.example.action.CHECK_GUARD"
  const val POLL_INTERVAL_MS = 180_000L
  private const val GUARD_REQUEST_CODE = 7001

  private val backgroundScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  private val _isRunning = MutableStateFlow(false)
  val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

  fun start(context: Context) {
    val appContext = context.applicationContext
    GuardNotificationHelper.cancelGuardStatusNotification(appContext)
    GuardPreferences(appContext).setGuardEnabled(true)
    _isRunning.value = true
    scheduleNextCheck(appContext)
    backgroundScope.launch { evaluateAndAlertIfNeeded(appContext) }
  }

  fun stop(context: Context) {
    val appContext = context.applicationContext
    GuardPreferences(appContext).setGuardEnabled(false)
    val alarmManager = appContext.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
    alarmManager?.cancel(buildCheckPendingIntent(appContext))
    GuardNotificationHelper.cancelGuardStatusNotification(appContext)
    _isRunning.value = false
  }

  fun syncState(enabled: Boolean) {
    _isRunning.value = enabled
  }

  fun scheduleNextCheck(context: Context, nowMs: Long = System.currentTimeMillis()) {
    val appContext = context.applicationContext
    val alarmManager = appContext.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
    val triggerAtMs = nowMs + POLL_INTERVAL_MS
    val pendingIntent = buildCheckPendingIntent(appContext)
    runCatching { alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pendingIntent) }
  }

  fun evaluateAndAlertIfNeeded(context: Context, nowMs: Long = System.currentTimeMillis()) {
    val appContext = context.applicationContext
    val prefs = GuardPreferences(appContext)
    val settings = prefs.readSettings()
    if (!settings.isGuardEnabled) {
      _isRunning.value = false
      return
    }

    val telemetry =
      SystemTelemetryMonitor(appContext)
        .readSnapshot(
          ramThresholdPercent = settings.ramAlertThresholdPercent,
          tempThresholdCelsius = settings.batteryTempThresholdCelsius,
        )
    val evaluation = ResourceThresholdEvaluator.evaluateAlertCondition(telemetry, settings)
    var lastRamAlertAtMs = prefs.getLastRamAlertAtMs()
    var lastTempAlertAtMs = prefs.getLastTempAlertAtMs()

    if (!evaluation.shouldAlertRam && lastRamAlertAtMs != 0L) {
      lastRamAlertAtMs = 0L
      prefs.setLastRamAlertAtMs(0L)
    }
    if (!evaluation.shouldAlertThermal && lastTempAlertAtMs != 0L) {
      lastTempAlertAtMs = 0L
      prefs.setLastTempAlertAtMs(0L)
    }

    if (
      ResourceThresholdEvaluator.shouldTriggerNotification(
        evaluation = evaluation,
        lastRamAlertAtMs = lastRamAlertAtMs,
        lastTempAlertAtMs = lastTempAlertAtMs,
        nowMs = nowMs,
      )
    ) {
      GuardNotificationHelper.sendHighPriorityAlert(
        context = appContext,
        evaluation = evaluation,
        settings = settings,
      )
      if (evaluation.shouldAlertRam) prefs.setLastRamAlertAtMs(nowMs)
      if (evaluation.shouldAlertThermal) prefs.setLastTempAlertAtMs(nowMs)
    }
  }

  private fun buildCheckPendingIntent(context: Context): PendingIntent {
    val intent = Intent(context, GuardMonitorReceiver::class.java).apply { action = ACTION_CHECK_GUARD }
    return PendingIntent.getBroadcast(
      context,
      GUARD_REQUEST_CODE,
      intent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
  }
}

class GuardMonitorReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    if (intent.action != SystemGuardService.ACTION_CHECK_GUARD) return
    val pendingResult = goAsync()
    CoroutineScope(Dispatchers.IO).launch {
      try {
        val appContext = context.applicationContext
        val settings = GuardPreferences(appContext).readSettings()
        if (settings.isGuardEnabled) {
          SystemGuardService.syncState(true)
          SystemGuardService.evaluateAndAlertIfNeeded(appContext)
          SystemGuardService.scheduleNextCheck(appContext)
        } else {
          SystemGuardService.syncState(false)
        }
      } finally {
        pendingResult.finish()
      }
    }
  }
}
