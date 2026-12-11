package com.example.scheduler

import android.content.Context
import android.os.PowerManager
import androidx.concurrent.futures.CallbackToFutureAdapter
import androidx.work.Data
import androidx.work.ListenableWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.accessibility.PulseCoreAccessibilityService
import com.example.data.AppDatabase
import com.example.data.GuardPreferences
import com.example.data.PulseCoreRepository
import com.example.model.OptimizationSource
import com.example.model.TaskActionType
import com.example.service.GuardNotificationHelper
import com.example.system.SystemOptimizer
import com.example.system.ThermalThrottleController
import com.google.common.util.concurrent.ListenableFuture
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicBoolean

abstract class SafeWakeLockListenableWorker(
  appContext: Context,
  workerParams: WorkerParameters,
  private val wakeLockTagSuffix: String,
) : ListenableWorker(appContext, workerParams) {

  private val workerExecutor: ExecutorService = Executors.newSingleThreadExecutor()
  private val cleanupExecutor: ExecutorService = Executors.newSingleThreadExecutor()
  private val wakeLockGuard = Any()
  private var activeWakeLock: PowerManager.WakeLock? = null
  private val stopRequested = AtomicBoolean(false)

  protected fun isExecutionCancelled(): Boolean = isStopped || stopRequested.get()

  protected abstract fun doSafeWork(
    thermalController: ThermalThrottleController,
  ): Result

  override fun startWork(): ListenableFuture<Result> {
    return CallbackToFutureAdapter.getFuture { completer ->
      var runningFuture: Future<*>? = null

      val releaseWakeLockSafely = {
        synchronized(wakeLockGuard) {
          val wl = activeWakeLock
          activeWakeLock = null
          if (wl != null) {
            runCatching {
              if (wl.isHeld) {
                wl.release()
              }
            }
          }
        }
      }

      completer.addCancellationListener(
        {
          stopRequested.set(true)
          runningFuture?.cancel(true)
          releaseWakeLockSafely()
        },
        cleanupExecutor,
      )

      runningFuture =
        workerExecutor.submit {
          val pm =
            applicationContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
          val wakeLock =
            pm?.newWakeLock(
              PowerManager.PARTIAL_WAKE_LOCK,
              "AndroidGuard:$wakeLockTagSuffix",
            )?.apply {
              setReferenceCounted(false)
              acquire(MAX_WAKE_LOCK_TIMEOUT_MS)
            }
          synchronized(wakeLockGuard) {
            activeWakeLock = wakeLock
          }

          val thermalController = ThermalThrottleController(applicationContext)
          try {
            thermalController.registerListener(workerExecutor)
            if (isExecutionCancelled()) {
              completer.set(Result.retry())
              return@submit
            }
            if (thermalController.shouldPauseForThermalSafety()) {
              completer.set(Result.retry())
              return@submit
            }
            val workResult = doSafeWork(thermalController)
            completer.set(workResult)
          } catch (t: Throwable) {
            if (isExecutionCancelled()) {
              completer.setCancelled()
            } else {
              completer.setException(t)
            }
          } finally {
            runCatching { thermalController.close() }
            releaseWakeLockSafely()
            workerExecutor.shutdown()
            cleanupExecutor.shutdown()
          }
        }

      "AndroidGuard:$wakeLockTagSuffix"
    }
  }

  override fun onStopped() {
    stopRequested.set(true)
    synchronized(wakeLockGuard) {
      val wl = activeWakeLock
      activeWakeLock = null
      if (wl != null) {
        runCatching {
          if (wl.isHeld) {
            wl.release()
          }
        }
      }
    }
    super.onStopped()
  }

  companion object {
    const val MAX_WAKE_LOCK_TIMEOUT_MS = 60_000L
  }
}

class SafeCacheCleanWorker(
  appContext: Context,
  workerParams: WorkerParameters,
) : SafeWakeLockListenableWorker(appContext, workerParams, "SafeCacheCleanWorker") {

  override fun doSafeWork(thermalController: ThermalThrottleController): Result {
    val taskId = inputData.getLong(SafeWorkChainOrchestrator.KEY_TASK_ID, -1L)
    val taskTitle =
      inputData.getString(SafeWorkChainOrchestrator.KEY_TASK_TITLE) ?: "Scheduled Cache Clean"
    val isChained = inputData.getBoolean(SafeWorkChainOrchestrator.KEY_IS_CHAINED_COMBO, false)

    if (thermalController.shouldPauseForThermalSafety() || isExecutionCancelled()) {
      return Result.retry()
    }

    val optimizer = SystemOptimizer(applicationContext)
    val cacheResult = optimizer.clearAppCache(OptimizationSource.SCHEDULED)
    val repo = PulseCoreRepository(AppDatabase.getInstance(applicationContext).pulseCoreDao())
    repo.recordOptimizationBlocking(cacheResult)

    if (isChained) {
      val handledByAccessibility =
        PulseCoreAccessibilityService.startScheduledAutomation(
          context = applicationContext,
          actionType = TaskActionType.RAM_AND_CACHE,
          ownCacheFreedBytes = cacheResult.cacheFreedBytes,
          taskId = taskId,
          taskTitle = taskTitle,
        )
      GuardNotificationHelper.sendScheduledTaskNotification(
        context = applicationContext,
        taskTitle = taskTitle,
        summary =
          if (handledByAccessibility) "Clear Cache complete • RAM Optimize in 10s"
          else "Clear Cache complete • RAM Optimize queued in 10s",
      )
    } else {
      GuardNotificationHelper.sendScheduledTaskNotification(
        context = applicationContext,
        taskTitle = taskTitle,
        summary = "Cache cleaned (${SystemOptimizer.formatRamFreedSize(cacheResult.cacheFreedBytes)})",
      )
      PulseCoreAccessibilityService.startScheduledAutomation(
        context = applicationContext,
        actionType = TaskActionType.CACHE_CLEAN,
        ownCacheFreedBytes = cacheResult.cacheFreedBytes,
        taskId = taskId,
        taskTitle = taskTitle,
      )
    }

    val output: Data =
      workDataOf(
        SafeWorkChainOrchestrator.KEY_TASK_ID to taskId,
        SafeWorkChainOrchestrator.KEY_TASK_TITLE to taskTitle,
        SafeWorkChainOrchestrator.KEY_CACHE_FREED_BYTES to cacheResult.cacheFreedBytes,
        SafeWorkChainOrchestrator.KEY_PHASE_COMPLETED to TaskActionType.CACHE_CLEAN.name,
        SafeWorkChainOrchestrator.KEY_THERMAL_STATUS to thermalController.currentThermalStatus(),
      )
    return Result.success(output)
  }
}

class SafeRamOptimizeWorker(
  appContext: Context,
  workerParams: WorkerParameters,
) : SafeWakeLockListenableWorker(appContext, workerParams, "SafeRamOptimizeWorker") {

  override fun doSafeWork(thermalController: ThermalThrottleController): Result {
    val taskId = inputData.getLong(SafeWorkChainOrchestrator.KEY_TASK_ID, -1L)
    val taskTitle =
      inputData.getString(SafeWorkChainOrchestrator.KEY_TASK_TITLE) ?: "Scheduled RAM Optimize"
    val upstreamCacheBytes =
      inputData.getLong(SafeWorkChainOrchestrator.KEY_CACHE_FREED_BYTES, 0L)

    if (thermalController.shouldPauseForThermalSafety() || isExecutionCancelled()) {
      return Result.retry()
    }

    val ignored = GuardPreferences(applicationContext).getIgnoredForceStopPackages()
    val optimizer = SystemOptimizer(applicationContext)
    val thirdPartyTargets =
      optimizer
        .getThirdPartyResourceSnapshots(
          ignoredPackages = ignored,
          stepDelayProvider = { thermalController.recommendedStepDelayMs() },
          shouldAbort = { isExecutionCancelled() || thermalController.shouldPauseForThermalSafety() },
        )
        .map { it.packageName }

    if (thermalController.shouldPauseForThermalSafety() || isExecutionCancelled()) {
      return Result.retry()
    }

    val ramResult =
      optimizer.optimizeRam(
        source = OptimizationSource.SCHEDULED,
        ignoredPackages = ignored,
        targetPackages = thirdPartyTargets,
      )
    val repo = PulseCoreRepository(AppDatabase.getInstance(applicationContext).pulseCoreDao())
    repo.recordOptimizationBlocking(ramResult)

    GuardNotificationHelper.sendScheduledTaskNotification(
      context = applicationContext,
      taskTitle = taskTitle,
      summary = "${ramResult.processesStopped} third-party processes trimmed",
    )
    PulseCoreAccessibilityService.startScheduledAutomation(
      context = applicationContext,
      actionType = TaskActionType.RAM_OPTIMIZE,
    )

    val output: Data =
      workDataOf(
        SafeWorkChainOrchestrator.KEY_TASK_ID to taskId,
        SafeWorkChainOrchestrator.KEY_TASK_TITLE to taskTitle,
        SafeWorkChainOrchestrator.KEY_CACHE_FREED_BYTES to upstreamCacheBytes,
        SafeWorkChainOrchestrator.KEY_PROCESSES_STOPPED to ramResult.processesStopped,
        SafeWorkChainOrchestrator.KEY_RAM_FREED_MB to ramResult.ramFreedMb,
        SafeWorkChainOrchestrator.KEY_PHASE_COMPLETED to TaskActionType.RAM_OPTIMIZE.name,
        SafeWorkChainOrchestrator.KEY_THERMAL_STATUS to thermalController.currentThermalStatus(),
      )
    return Result.success(output)
  }
}

private fun PulseCoreRepository.recordOptimizationBlocking(
  result: com.example.model.OptimizationResult,
) {
  kotlinx.coroutines.runBlocking {
    recordOptimization(result)
  }
}
