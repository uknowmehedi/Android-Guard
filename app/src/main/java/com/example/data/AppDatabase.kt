package com.example.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Dao
interface PulseCoreDao {
  @Query("SELECT * FROM scheduled_tasks ORDER BY hour ASC, minute ASC")
  fun observeScheduledTasks(): Flow<List<ScheduledTaskEntity>>

  @Query("SELECT * FROM scheduled_tasks WHERE isEnabled = 1")
  suspend fun getEnabledScheduledTasks(): List<ScheduledTaskEntity>

  @Query("SELECT * FROM scheduled_tasks WHERE id = :id LIMIT 1")
  suspend fun getTaskById(id: Long): ScheduledTaskEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insertTask(task: ScheduledTaskEntity): Long

  @Update
  suspend fun updateTask(task: ScheduledTaskEntity)

  @Query("DELETE FROM scheduled_tasks WHERE id = :id")
  suspend fun deleteTaskById(id: Long)

  @Insert
  suspend fun insertLog(log: OptimizationLogEntity): Long
}

@Database(
  entities = [ScheduledTaskEntity::class, OptimizationLogEntity::class],
  version = 2,
  exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
  abstract fun pulseCoreDao(): PulseCoreDao

  companion object {
    @Volatile private var INSTANCE: AppDatabase? = null

    private val MIGRATION_1_2 =
      object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
          db.execSQL(
            "ALTER TABLE scheduled_tasks ADD COLUMN repeatMode TEXT NOT NULL DEFAULT 'DAILY'"
          )
          db.execSQL(
            "UPDATE scheduled_tasks SET repeatMode = CASE WHEN repeatDaily = 1 THEN 'DAILY' ELSE 'ONCE' END"
          )
        }
      }

    fun getInstance(context: Context): AppDatabase {
      return INSTANCE
        ?: synchronized(this) {
          INSTANCE
            ?: Room.databaseBuilder(
                context.applicationContext,
                AppDatabase::class.java,
                "pulsecore_database",
              )
              .addMigrations(MIGRATION_1_2)
              .build()
              .also { INSTANCE = it }
        }
    }
  }
}
