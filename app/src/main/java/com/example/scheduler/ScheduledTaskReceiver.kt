package com.example.scheduler

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.accessibility.PulseCoreAccessibilityService
import com.example.data.AppDatabase
import com.example.data.GuardPreferences
import com.example.data.PulseCoreRepository
import com.example.model.OptimizationSource
import com.example.model.ScheduleRepeatMode
import com.example.model.TaskActionType
import com.example.service.GuardNotificationHelper
import com.example.service.SystemGuardService
import com.example.system.SystemOptimizer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class ScheduledTaskReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    val action = intent.action ?: return
    if (
      action != TaskScheduler.ACTION_RUN_SCHEDULED_TASK &&
        action != TaskScheduler.ACTION_RUN_FOLLOW_UP_RAM
    ) {
      return
    }
    val taskId = intent.getLongExtra(TaskScheduler.EXTRA_TASK_ID, -1L)
    if (taskId <= 0L) return

    val pendingResult = goAsync()
    CoroutineScope(Dispatchers.IO).launch {
      try {
        val appContext = context.applicationContext
        val db = AppDatabase.getInstance(appContext)
        val repository = PulseCoreRepository(db.pulseCoreDao())
        val optimizer = SystemOptimizer(appContext)
        val thermalController = com.example.system.ThermalThrottleController(appContext)

        if (action == TaskScheduler.ACTION_RUN_FOLLOW_UP_RAM) {
          if (thermalController.shouldPauseForThermalSafety()) {
            SafeWorkChainOrchestrator(appContext).enqueueScheduledTask(
              taskId = taskId,
              taskTitle = intent.getStringExtra(TaskScheduler.EXTRA_TASK_TITLE) ?: "Scheduled Optimization",
              actionType = TaskActionType.RAM_OPTIMIZE,
            )
            return@launch
          }
          val taskTitle =
            intent.getStringExtra(TaskScheduler.EXTRA_TASK_TITLE)
              ?: repository.getTaskById(taskId)?.title
              ?: "Scheduled Optimization"
          val ramResult = optimizer.optimizeRam(OptimizationSource.SCHEDULED)
          repository.recordOptimization(ramResult)
          GuardNotificationHelper.sendScheduledTaskNotification(
            context = appContext,
            taskTitle = taskTitle,
            summary =
              "${TaskActionType.RAM_AND_CACHE.label}: ${ramResult.processesStopped} processes trimmed",
          )
          PulseCoreAccessibilityService.startScheduledAutomation(
            context = appContext,
            actionType = TaskActionType.RAM_OPTIMIZE,
          )
          return@launch
        }

        val task = repository.getTaskById(taskId) ?: return@launch
        if (!task.isEnabled) return@launch

        val actionType = task.resolvedActionType()
        val nowMs = System.currentTimeMillis()
        val repeatMode = task.resolvedRepeatMode()
        val keepRepeating = repeatMode != ScheduleRepeatMode.ONCE
        val updated =
          if (keepRepeating) {
            task.copy(lastRunAtMs = nowMs)
          } else {
            task.copy(lastRunAtMs = nowMs, isEnabled = false)
          }
        repository.updateTask(updated)

        if (keepRepeating && updated.isEnabled) {
          TaskScheduler(appContext).scheduleTask(
            task = updated,
            nowMs = nowMs,
            isRescheduleAfterRun = true,
          )
        }

        SafeWorkChainOrchestrator(appContext).enqueueScheduledTask(
          taskId = task.id,
          taskTitle = task.title,
          actionType = actionType,
        )
      } finally {
        pendingResult.finish()
      }
    }
  }
}

class BootCompletedReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
    val pendingResult = goAsync()
    CoroutineScope(Dispatchers.IO).launch {
      try {
        val appContext = context.applicationContext
        val db = AppDatabase.getInstance(appContext)
        val repository = PulseCoreRepository(db.pulseCoreDao())
        val scheduler = TaskScheduler(appContext)
        repository.getEnabledTasks().forEach { task -> scheduler.scheduleTask(task) }

        val guardPrefs = GuardPreferences(appContext)
        if (guardPrefs.readSettings().isGuardEnabled) {
          SystemGuardService.start(appContext)
        }
      } finally {
        pendingResult.finish()
      }
    }
  }
}
