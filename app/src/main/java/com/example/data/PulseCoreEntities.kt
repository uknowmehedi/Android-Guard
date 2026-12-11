package com.example.data

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.example.model.ScheduleRepeatMode
import com.example.model.TaskActionType

@Entity(tableName = "scheduled_tasks")
data class ScheduledTaskEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0L,
  val title: String,
  val hour: Int,
  val minute: Int,
  val actionType: String = TaskActionType.RAM_OPTIMIZE.name,
  val repeatDaily: Boolean = true,
  val repeatMode: String = ScheduleRepeatMode.DAILY.name,
  val isEnabled: Boolean = true,
  val lastRunAtMs: Long? = null,
  val createdAtMs: Long = System.currentTimeMillis(),
) {
  fun resolvedActionType(): TaskActionType =
    runCatching { TaskActionType.valueOf(actionType) }.getOrDefault(TaskActionType.RAM_OPTIMIZE)

  fun resolvedRepeatMode(): ScheduleRepeatMode =
    runCatching { ScheduleRepeatMode.valueOf(repeatMode) }
      .getOrElse { if (repeatDaily) ScheduleRepeatMode.DAILY else ScheduleRepeatMode.ONCE }
}

@Entity(tableName = "optimization_logs")
data class OptimizationLogEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0L,
  val actionType: String,
  val source: String,
  val ramFreedMb: Long,
  val cacheFreedBytes: Long,
  val processesStopped: Int,
  val timestampMs: Long = System.currentTimeMillis(),
)
