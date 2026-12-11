package com.example.data

import com.example.model.OptimizationResult
import kotlinx.coroutines.flow.Flow

class PulseCoreRepository(private val dao: PulseCoreDao) {
  val scheduledTasks: Flow<List<ScheduledTaskEntity>> = dao.observeScheduledTasks()

  suspend fun createTask(task: ScheduledTaskEntity): Long = dao.insertTask(task)

  suspend fun updateTask(task: ScheduledTaskEntity) = dao.updateTask(task)

  suspend fun getTaskById(id: Long): ScheduledTaskEntity? = dao.getTaskById(id)

  suspend fun getEnabledTasks(): List<ScheduledTaskEntity> = dao.getEnabledScheduledTasks()

  suspend fun deleteTask(id: Long) = dao.deleteTaskById(id)

  suspend fun recordOptimization(result: OptimizationResult) {
    dao.insertLog(
      OptimizationLogEntity(
        actionType = result.actionType.name,
        source = result.source.name,
        ramFreedMb = result.ramFreedMb,
        cacheFreedBytes = result.cacheFreedBytes,
        processesStopped = result.processesStopped,
        timestampMs = result.timestampMs,
      )
    )
  }

}
