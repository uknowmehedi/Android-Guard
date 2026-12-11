package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.model.AlertEvaluation
import com.example.model.GuardSettings

object GuardNotificationHelper {
  const val ALERT_CHANNEL_ID = "pulsecore_resource_alerts"
  const val SCHEDULE_CHANNEL_ID = "pulsecore_scheduled_tasks"

  const val GUARD_NOTIFICATION_ID = 1001
  const val ALERT_NOTIFICATION_ID = 1002
  const val SCHEDULE_NOTIFICATION_ID = 1003

  const val ACTION_OPTIMIZE_FROM_ALERT = "com.example.action.OPTIMIZE_FROM_ALERT"

  fun ensureChannels(context: Context) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
    val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
      ?: return

    val alertChannel =
      NotificationChannel(
          ALERT_CHANNEL_ID,
          context.getString(R.string.alert_channel_name),
          NotificationManager.IMPORTANCE_HIGH,
        )
        .apply {
          description = context.getString(R.string.alert_channel_desc)
          enableVibration(true)
          enableLights(true)
          lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }

    val scheduleChannel =
      NotificationChannel(
          SCHEDULE_CHANNEL_ID,
          context.getString(R.string.schedule_title),
          NotificationManager.IMPORTANCE_DEFAULT,
        )
        .apply {
          description = context.getString(R.string.schedule_subtitle)
        }

    manager.createNotificationChannel(alertChannel)
    manager.createNotificationChannel(scheduleChannel)
  }

  fun cancelGuardStatusNotification(context: Context) {
    val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
    manager?.cancel(GUARD_NOTIFICATION_ID)
  }

  fun sendHighPriorityAlert(
    context: Context,
    evaluation: AlertEvaluation,
    settings: GuardSettings,
  ) {
    ensureChannels(context)
    val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
      ?: return

    val title: String
    val body: String
    when {
      evaluation.shouldAlertRam && evaluation.shouldAlertThermal -> {
        title = context.getString(R.string.alert_both_title)
        body =
          context.getString(
            R.string.alert_both_body,
            evaluation.ramPercent,
            evaluation.batteryTempCelsius,
          )
      }
      evaluation.shouldAlertRam -> {
        title = context.getString(R.string.alert_ram_title, evaluation.ramPercent)
        body = context.getString(R.string.alert_ram_body, settings.ramAlertThresholdPercent)
      }
      else -> {
        title = context.getString(R.string.alert_temp_title, evaluation.batteryTempCelsius)
        body = context.getString(R.string.alert_temp_body, evaluation.batteryTempCelsius, settings.batteryTempThresholdCelsius)
      }
    }

    val optimizeIntent =
      PendingIntent.getActivity(
        context,
        20,
        Intent(context, MainActivity::class.java).apply {
          action = ACTION_OPTIMIZE_FROM_ALERT
          flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        },
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

    val notification =
      NotificationCompat.Builder(context, ALERT_CHANNEL_ID)
        .setSmallIcon(android.R.drawable.stat_sys_warning)
        .setContentTitle(title)
        .setContentText(body)
        .setStyle(NotificationCompat.BigTextStyle().bigText(body))
        .setPriority(NotificationCompat.PRIORITY_HIGH)
        .setCategory(NotificationCompat.CATEGORY_ALARM)
        .setDefaults(NotificationCompat.DEFAULT_ALL)
        .setAutoCancel(true)
        .setContentIntent(optimizeIntent)
        .addAction(
          android.R.drawable.ic_menu_manage,
          context.getString(R.string.action_optimize_now),
          optimizeIntent,
        )
        .build()

    manager.notify(ALERT_NOTIFICATION_ID, notification)
  }

  fun sendScheduledTaskNotification(
    context: Context,
    taskTitle: String,
    summary: String,
  ) {
    ensureChannels(context)
    val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
      ?: return

    val openIntent =
      PendingIntent.getActivity(
        context,
        30,
        Intent(context, MainActivity::class.java).apply {
          flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        },
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

    val notification =
      NotificationCompat.Builder(context, SCHEDULE_CHANNEL_ID)
        .setSmallIcon(android.R.drawable.ic_menu_recent_history)
        .setContentTitle(taskTitle)
        .setContentText(summary)
        .setAutoCancel(true)
        .setContentIntent(openIntent)
        .setPriority(NotificationCompat.PRIORITY_DEFAULT)
        .build()

    manager.notify(SCHEDULE_NOTIFICATION_ID, notification)
  }
}
