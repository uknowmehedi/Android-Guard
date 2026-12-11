package com.example.scheduler

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.example.data.ScheduledTaskEntity
import com.example.model.ScheduleRepeatMode
import java.util.Calendar

class TaskScheduler(private val context: Context) {

  private val alarmManager: AlarmManager?
    get() = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager

  fun canScheduleExactAlarms(): Boolean {
    val am = alarmManager ?: return false
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
      am.canScheduleExactAlarms()
    } else {
      true
    }
  }

  fun scheduleTask(
    task: ScheduledTaskEntity,
    nowMs: Long = System.currentTimeMillis(),
    isRescheduleAfterRun: Boolean = false,
  ): Long {
    if (!task.isEnabled) {
      cancelTask(task.id)
      return -1L
    }

    val triggerAtMillis =
      computeNextTriggerMillis(
        hour = task.hour,
        minute = task.minute,
        repeatMode = task.resolvedRepeatMode(),
        nowMs = nowMs,
        isRescheduleAfterRun = isRescheduleAfterRun,
      )
    val pendingIntent = buildPendingIntent(task.id)
    val am = alarmManager ?: return triggerAtMillis

    if (canScheduleExactAlarms()) {
      try {
        am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent)
      } catch (_: SecurityException) {
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent)
      }
    } else {
      am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent)
    }
    return triggerAtMillis
  }

  fun scheduleFollowUpRamOptimize(
    taskId: Long,
    taskTitle: String,
    delayMs: Long = FOLLOW_UP_DELAY_MS,
    nowMs: Long = System.currentTimeMillis(),
  ): Long {
    val triggerAtMillis = nowMs + delayMs.coerceAtLeast(1_000L)
    val pendingIntent = buildFollowUpRamPendingIntent(taskId, taskTitle)
    val am = alarmManager ?: return triggerAtMillis

    if (canScheduleExactAlarms()) {
      try {
        am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent)
      } catch (_: SecurityException) {
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent)
      }
    } else {
      am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent)
    }
    return triggerAtMillis
  }

  fun cancelTask(taskId: Long) {
    val pendingIntent = buildPendingIntent(taskId)
    alarmManager?.cancel(pendingIntent)
    alarmManager?.cancel(buildFollowUpRamPendingIntent(taskId, ""))
  }

  private fun buildPendingIntent(taskId: Long): PendingIntent {
    val intent =
      Intent(context, ScheduledTaskReceiver::class.java).apply {
        action = ACTION_RUN_SCHEDULED_TASK
        putExtra(EXTRA_TASK_ID, taskId)
      }
    return PendingIntent.getBroadcast(
      context,
      taskId.toInt(),
      intent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
  }

  private fun buildFollowUpRamPendingIntent(taskId: Long, taskTitle: String): PendingIntent {
    val intent =
      Intent(context, ScheduledTaskReceiver::class.java).apply {
        action = ACTION_RUN_FOLLOW_UP_RAM
        putExtra(EXTRA_TASK_ID, taskId)
        putExtra(EXTRA_TASK_TITLE, taskTitle)
      }
    return PendingIntent.getBroadcast(
      context,
      FOLLOW_UP_REQUEST_CODE_OFFSET + taskId.toInt(),
      intent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
  }

  companion object {
    const val ACTION_RUN_SCHEDULED_TASK = "com.example.action.RUN_SCHEDULED_TASK"
    const val ACTION_RUN_FOLLOW_UP_RAM = "com.example.action.RUN_FOLLOW_UP_RAM"
    const val EXTRA_TASK_ID = "extra_task_id"
    const val EXTRA_TASK_TITLE = "extra_task_title"
    const val FOLLOW_UP_DELAY_MS = 10_000L
    const val EVERY_6_HOURS_INTERVAL_MS = 6L * 60L * 60L * 1000L
    private const val FOLLOW_UP_REQUEST_CODE_OFFSET = 100_000

    fun computeNextTriggerMillis(
      hour: Int,
      minute: Int,
      repeatMode: ScheduleRepeatMode = ScheduleRepeatMode.DAILY,
      nowMs: Long = System.currentTimeMillis(),
      isRescheduleAfterRun: Boolean = false,
    ): Long {
      if (repeatMode == ScheduleRepeatMode.EVERY_6_HOURS) {
        if (isRescheduleAfterRun) {
          return nowMs + EVERY_6_HOURS_INTERVAL_MS
        }
        val cal =
          Calendar.getInstance().apply {
            timeInMillis = nowMs
            set(Calendar.HOUR_OF_DAY, hour.coerceIn(0, 23))
            set(Calendar.MINUTE, minute.coerceIn(0, 59))
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
          }
        while (cal.timeInMillis <= nowMs) {
          cal.add(Calendar.HOUR_OF_DAY, 6)
        }
        return cal.timeInMillis
      }

      val cal =
        Calendar.getInstance().apply {
          timeInMillis = nowMs
          set(Calendar.HOUR_OF_DAY, hour.coerceIn(0, 23))
          set(Calendar.MINUTE, minute.coerceIn(0, 59))
          set(Calendar.SECOND, 0)
          set(Calendar.MILLISECOND, 0)
        }
      if (cal.timeInMillis <= nowMs) {
        cal.add(Calendar.DAY_OF_YEAR, 1)
      }
      return cal.timeInMillis
    }
  }
}
