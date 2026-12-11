package com.example.scheduler

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OverwritingInputMerger
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.example.model.TaskActionType
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

data class ChainVerificationResult(
  val uniqueWorkName: String,
  val totalSteps: Int,
  val succeededSteps: Int,
  val allSucceeded: Boolean,
  val hasFailureOrCancellation: Boolean,
  val totalCacheFreedBytes: Long,
  val totalProcessesStopped: Int,
)

class SafeWorkChainOrchestrator(context: Context) {
  private val workManager: WorkManager = WorkManager.getInstance(context.applicationContext)

  fun enqueueScheduledTask(
    taskId: Long,
    taskTitle: String,
    actionType: TaskActionType,
    followUpDelaySeconds: Long = FOLLOW_UP_RAM_DELAY_SECONDS,
  ): String {
    val workName = uniqueWorkName(taskId)
    val baseInput =
      workDataOf(
        KEY_TASK_ID to taskId,
        KEY_TASK_TITLE to taskTitle,
        KEY_IS_CHAINED_COMBO to (actionType == TaskActionType.RAM_AND_CACHE),
      )

    when (actionType) {
      TaskActionType.RAM_AND_CACHE -> {
        val clearCacheWork =
          OneTimeWorkRequestBuilder<SafeCacheCleanWorker>()
            .setInputData(baseInput)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
            .addTag(TAG_CACHE_PHASE)
            .build()

        val ramOptimizeWork =
          OneTimeWorkRequestBuilder<SafeRamOptimizeWorker>()
            .setInputData(baseInput)
            .setInputMerger(OverwritingInputMerger::class.java)
            .setInitialDelay(followUpDelaySeconds.coerceAtLeast(1L), TimeUnit.SECONDS)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
            .addTag(TAG_RAM_PHASE)
            .build()

        workManager
          .beginUniqueWork(workName, ExistingWorkPolicy.REPLACE, clearCacheWork)
          .then(ramOptimizeWork)
          .enqueue()
      }
      TaskActionType.CACHE_CLEAN -> {
        val clearCacheWork =
          OneTimeWorkRequestBuilder<SafeCacheCleanWorker>()
            .setInputData(baseInput)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
            .addTag(TAG_CACHE_PHASE)
            .build()
        workManager.enqueueUniqueWork(workName, ExistingWorkPolicy.REPLACE, clearCacheWork)
      }
      TaskActionType.RAM_OPTIMIZE -> {
        val ramOptimizeWork =
          OneTimeWorkRequestBuilder<SafeRamOptimizeWorker>()
            .setInputData(baseInput)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
            .addTag(TAG_RAM_PHASE)
            .build()
        workManager.enqueueUniqueWork(workName, ExistingWorkPolicy.REPLACE, ramOptimizeWork)
      }
    }
    return workName
  }

  fun observeChainVerification(taskId: Long): Flow<ChainVerificationResult> {
    val workName = uniqueWorkName(taskId)
    return workManager.getWorkInfosForUniqueWorkFlow(workName).map { infos ->
      verifyChainState(workName, infos)
    }
  }

  fun getChainVerificationSnapshot(taskId: Long): ChainVerificationResult {
    val workName = uniqueWorkName(taskId)
    val infos = runCatching { workManager.getWorkInfosForUniqueWork(workName).get() }.getOrDefault(emptyList())
    return verifyChainState(workName, infos)
  }

  companion object {
    const val KEY_TASK_ID = "task_id"
    const val KEY_TASK_TITLE = "task_title"
    const val KEY_IS_CHAINED_COMBO = "is_chained_combo"
    const val KEY_CACHE_FREED_BYTES = "cache_freed_bytes"
    const val KEY_PROCESSES_STOPPED = "processes_stopped"
    const val KEY_RAM_FREED_MB = "ram_freed_mb"
    const val KEY_PHASE_COMPLETED = "phase_completed"
    const val KEY_THERMAL_STATUS = "thermal_status"
    const val TAG_CACHE_PHASE = "safe_cache_phase"
    const val TAG_RAM_PHASE = "safe_ram_phase"
    const val FOLLOW_UP_RAM_DELAY_SECONDS = 10L

    fun uniqueWorkName(taskId: Long): String = "android_guard_schedule_$taskId"

    fun verifyChainState(
      workName: String,
      infos: List<WorkInfo>,
    ): ChainVerificationResult {
      val succeededCount = infos.count { it.state == WorkInfo.State.SUCCEEDED }
      val failedOrCancelled =
        infos.any {
          it.state == WorkInfo.State.FAILED || it.state == WorkInfo.State.CANCELLED
        }
      val allDoneSuccessfully = infos.isNotEmpty() && infos.all { it.state == WorkInfo.State.SUCCEEDED }
      val totalCacheBytes =
        infos.maxOfOrNull { it.outputData.getLong(KEY_CACHE_FREED_BYTES, 0L) } ?: 0L
      val totalProcesses =
        infos.sumOf { it.outputData.getInt(KEY_PROCESSES_STOPPED, 0) }
      return ChainVerificationResult(
        uniqueWorkName = workName,
        totalSteps = infos.size,
        succeededSteps = succeededCount,
        allSucceeded = allDoneSuccessfully,
        hasFailureOrCancellation = failedOrCancelled,
        totalCacheFreedBytes = totalCacheBytes,
        totalProcessesStopped = totalProcesses,
      )
    }
  }
}
