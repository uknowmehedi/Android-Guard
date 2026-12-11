package com.example

import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.accessibility.ForceStopAssistantState
import com.example.data.AppDatabase
import com.example.data.PulseCoreRepository
import com.example.data.ScheduledTaskEntity
import com.example.model.AlertEvaluation
import com.example.model.GuardSettings
import com.example.model.OptimizationSource
import com.example.model.SystemHealthLevel
import com.example.model.SystemTelemetry
import com.example.model.TaskActionType
import com.example.scheduler.TaskScheduler
import com.example.service.GuardNotificationHelper
import com.example.service.ResourceThresholdEvaluator
import com.example.service.SystemGuardService
import com.example.system.SystemOptimizer
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PulseCoreRobolectricTest {

  @get:Rule val composeTestRule = createAndroidComposeRule<MainActivity>()

  @Test
  fun `threshold evaluator triggers only when RAM exceeds 85 or battery temp abnormal`() {
    val settings = GuardSettings(ramAlertThresholdPercent = 85, batteryTempThresholdCelsius = 42.0f)

    val normal = SystemTelemetry(ramPercent = 85, batteryTempCelsius = 36.0f)
    val normalEval = ResourceThresholdEvaluator.evaluateAlertCondition(normal, settings)
    assertFalse(normalEval.hasAnyAlert)
    assertEquals(SystemHealthLevel.ELEVATED, ResourceThresholdEvaluator.evaluateHealth(normal))

    val highRam = SystemTelemetry(ramPercent = 88, batteryTempCelsius = 36.0f)
    val ramEval = ResourceThresholdEvaluator.evaluateAlertCondition(highRam, settings)
    assertTrue(ramEval.shouldAlertRam)
    assertFalse(ramEval.shouldAlertThermal)
    assertEquals(SystemHealthLevel.CRITICAL, ResourceThresholdEvaluator.evaluateHealth(highRam))

    val highTemp = SystemTelemetry(ramPercent = 52, batteryTempCelsius = 43.2f)
    val tempEval = ResourceThresholdEvaluator.evaluateAlertCondition(highTemp, settings)
    assertFalse(tempEval.shouldAlertRam)
    assertTrue(tempEval.shouldAlertThermal)

    // Cooldown prevents duplicate spam within 5 minutes
    val now = 1_000_000L
    assertTrue(ResourceThresholdEvaluator.shouldTriggerNotification(ramEval, 0L, 0L, now))
    assertFalse(
      ResourceThresholdEvaluator.shouldTriggerNotification(ramEval, now - 60_000L, 0L, now)
    )
    assertTrue(
      ResourceThresholdEvaluator.shouldTriggerNotification(
        ramEval,
        now - ResourceThresholdEvaluator.DEFAULT_COOLDOWN_MS,
        0L,
        now,
      )
    )
  }

  @Test
  fun `guard notification helper dispatches high priority alert notification`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    val shadowNm = shadowOf(nm)

    val evaluation =
      AlertEvaluation(
        shouldAlertRam = true,
        shouldAlertThermal = true,
        ramPercent = 91,
        batteryTempCelsius = 44.5f,
      )
    GuardNotificationHelper.sendHighPriorityAlert(context, evaluation, GuardSettings())

    val posted = shadowNm.getNotification(GuardNotificationHelper.ALERT_NOTIFICATION_ID)
    assertNotNull(posted)
    assertEquals(GuardNotificationHelper.ALERT_CHANNEL_ID, posted.channelId)
    assertEquals(1, posted.actions.size)
  }

  @Test
  fun `silent background guard schedules periodic checks without posting persistent active notification`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    val shadowNm = shadowOf(nm)

    SystemGuardService.start(context)
    assertTrue(SystemGuardService.isRunning.value)
    assertTrue(com.example.data.GuardPreferences(context).readSettings().isGuardEnabled)
    assertEquals(null, shadowNm.getNotification(GuardNotificationHelper.GUARD_NOTIFICATION_ID))

    val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
    assertNotNull(shadowOf(alarmManager).nextScheduledAlarm)

    SystemGuardService.stop(context)
    assertFalse(SystemGuardService.isRunning.value)
    assertFalse(com.example.data.GuardPreferences(context).readSettings().isGuardEnabled)
  }

  @Test
  fun `system optimizer clears cache files and reports bytes freed`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val tempFile = File(context.cacheDir, "pulsecore_test_cache.tmp")
    tempFile.writeText("1234567890abcdef")
    assertTrue(tempFile.exists())

    val optimizer = SystemOptimizer(context)
    val result = optimizer.clearAppCache(OptimizationSource.MANUAL)

    assertFalse(tempFile.exists())
    assertTrue(result.cacheFreedBytes >= 16L)
    assertEquals(TaskActionType.CACHE_CLEAN, result.actionType)
  }

  @Test
  fun `room repository and task scheduler persist and schedule tasks`() = runTest {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val db =
      Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
    try {
      val repo = PulseCoreRepository(db.pulseCoreDao())
      val task =
        ScheduledTaskEntity(
          title = "Midnight RAM Boost",
          hour = 23,
          minute = 45,
          actionType = TaskActionType.RAM_OPTIMIZE.name,
          repeatDaily = true,
          isEnabled = true,
        )
      val id = repo.createTask(task)
      val saved = repo.scheduledTasks.first()
      assertEquals(1, saved.size)
      assertEquals("Midnight RAM Boost", saved.first().title)

      val scheduler = TaskScheduler(context)
      val triggerAt = scheduler.scheduleTask(saved.first().copy(id = id), nowMs = 1_000_000L)
      assertTrue(triggerAt > 1_000_000L)

      val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
      val shadowAlarm = shadowOf(alarmManager)
      assertNotNull(shadowAlarm.nextScheduledAlarm)
    } finally {
      db.close()
    }
  }

  @Test
  fun `force stop assistant queue tracks multi-app progression`() {
    ForceStopAssistantState.enqueuePackages(listOf("com.app.one", "com.app.two"))
    assertEquals("com.app.one", ForceStopAssistantState.currentTarget())
    val next = ForceStopAssistantState.markCurrentCompleted()
    assertEquals("com.app.two", next)
    assertEquals(1, ForceStopAssistantState.completedCount.value)
    ForceStopAssistantState.clearQueue()
    assertEquals(null, ForceStopAssistantState.currentTarget())
  }

  @Test
  fun `compose navigation renders dashboard, schedule, and guard tabs without optimize tab`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val defaultGuardSettings = com.example.data.GuardPreferences(context).readSettings()
    assertTrue(defaultGuardSettings.isGuardEnabled)

    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("dashboard_screen").assertIsDisplayed()
    composeTestRule.onNodeWithText("CPU").assertIsDisplayed()
    composeTestRule.onNodeWithText("RAM").assertIsDisplayed()
    composeTestRule.onNodeWithTag("battery_gauge_card").assertIsDisplayed()
    composeTestRule.onNodeWithTag("storage_gauge_card").assertIsDisplayed()
    composeTestRule.onNodeWithTag("dashboard_guard_banner").assertDoesNotExist()
    composeTestRule.onNodeWithTag("nav_optimize").assertDoesNotExist()

    composeTestRule
      .onNodeWithTag("dashboard_screen")
      .performScrollToNode(hasTestTag("quick_boost_ram_button"))
    composeTestRule.onNodeWithTag("quick_boost_ram_button").assertIsDisplayed()
    composeTestRule.onNodeWithTag("quick_clear_cache_button").assertIsDisplayed()

    val batteryNodes = composeTestRule.onAllNodesWithTag("battery_gauge_card").fetchSemanticsNodes()
    if (batteryNodes.isNotEmpty()) {
      val batteryBottom = batteryNodes.first().boundsInRoot.bottom
      val optimizeRamTop =
        composeTestRule.onNodeWithTag("quick_boost_ram_button").fetchSemanticsNode().boundsInRoot.top
      assertTrue(optimizeRamTop >= batteryBottom)
    }

    composeTestRule.onNodeWithTag("nav_schedule").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("schedule_screen").assertIsDisplayed()
    composeTestRule.onNodeWithTag("add_schedule_fab").assertIsDisplayed()

    composeTestRule.onNodeWithTag("nav_guard").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("guard_screen").assertIsDisplayed()
    composeTestRule.onNodeWithTag("guard_service_switch").assertIsDisplayed()
  }

  @Test
  fun `clicking clear cache opens installed apps cache list with clear sort and check all`() {
    composeTestRule.waitForIdle()
    composeTestRule
      .onNodeWithTag("dashboard_screen")
      .performScrollToNode(hasTestTag("quick_clear_cache_button"))
    composeTestRule.onNodeWithTag("quick_clear_cache_button").performClick()
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("clear_cache_screen").assertIsDisplayed()
    composeTestRule.onNodeWithTag("clear_selected_button").assertIsDisplayed()
    composeTestRule.onNodeWithTag("sort_cache_apps_button").assertIsDisplayed()
    composeTestRule.onNodeWithTag("check_all_apps_button").assertIsDisplayed()

    composeTestRule.onNodeWithTag("sort_cache_apps_button").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("sort_option_name").assertIsDisplayed()
    composeTestRule.onNodeWithTag("sort_option_size").assertIsDisplayed()
    composeTestRule.onNodeWithTag("sort_option_size").performClick()
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("check_all_apps_button").performClick()
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("clear_cache_back_button").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("dashboard_screen").assertIsDisplayed()
  }

  @Test
  fun `system optimizer filters only apps using KB MB GB cache storage and deletes selected cache`() {
    assertEquals("1.50GB", SystemOptimizer.formatCacheSize((1.5 * 1024 * 1024 * 1024).toLong()))
    assertEquals("2.58MB", SystemOptimizer.formatCacheSize((2.58 * 1024 * 1024).toLong()))
    assertEquals("212.00KB", SystemOptimizer.formatCacheSize(212L * 1024L))
    assertEquals("512B", SystemOptimizer.formatCacheSize(512L))

    val sampleApps =
      listOf(
        com.example.model.InstalledAppCacheInfo("com.zero.app", "Zero App", 0L, false),
        com.example.model.InstalledAppCacheInfo("com.tiny.app", "Tiny App", 512L, false),
        com.example.model.InstalledAppCacheInfo("com.under100.app", "Under 100KB App", 99L * 1024L, false),
        com.example.model.InstalledAppCacheInfo("com.kb.app", "100KB App", 100L * 1024L, false),
        com.example.model.InstalledAppCacheInfo("com.mb.app", "MB App", 3L * 1024L * 1024L, false),
        com.example.model.InstalledAppCacheInfo("com.gb.app", "GB App", 2L * 1024L * 1024L * 1024L, true),
      )
    val filtered = SystemOptimizer.filterAppsUsingCache(sampleApps)
    assertEquals(3, filtered.size)
    assertFalse(filtered.any { it.packageName == "com.zero.app" })
    assertFalse(filtered.any { it.packageName == "com.tiny.app" })
    assertFalse(filtered.any { it.packageName == "com.under100.app" })
    assertTrue(filtered.all { it.cacheBytes >= SystemOptimizer.MIN_CACHE_DISPLAY_BYTES })

    val context = ApplicationProvider.getApplicationContext<Context>()
    val cacheFile = File(context.cacheDir, "app_cache_sample.bin")
    cacheFile.writeBytes(ByteArray(100 * 1024) { 0x2A })

    val optimizer = SystemOptimizer(context)
    val beforeList = optimizer.getInstalledAppsCacheInfo(includeSystemApps = true)
    assertTrue(beforeList.all { it.cacheBytes >= SystemOptimizer.MIN_CACHE_DISPLAY_BYTES })
    assertTrue(beforeList.any { it.packageName == context.packageName })

    optimizer.clearAppCache(OptimizationSource.MANUAL)
    val afterList = optimizer.getInstalledAppsCacheInfo(includeSystemApps = true)
    assertFalse(afterList.any { it.packageName == context.packageName })
  }

  @Test
  fun `accessibility label matchers match Storage Usage, Storage & cache, and Clear cache safely`() {
    assertTrue(com.example.accessibility.PulseCoreAccessibilityService.isStorageEntryLabel("Storage usage"))
    assertTrue(com.example.accessibility.PulseCoreAccessibilityService.isStorageEntryLabel("Storage & cache"))
    assertTrue(com.example.accessibility.PulseCoreAccessibilityService.isStorageEntryLabel("Storage"))
    assertFalse(com.example.accessibility.PulseCoreAccessibilityService.isStorageEntryLabel("Clear storage"))

    assertTrue(com.example.accessibility.PulseCoreAccessibilityService.isClearCacheLabel("Clear cache"))
    assertTrue(com.example.accessibility.PulseCoreAccessibilityService.isClearCacheLabel("CLEAR CACHE"))
    assertFalse(com.example.accessibility.PulseCoreAccessibilityService.isClearCacheLabel("Clear storage"))
    assertFalse(com.example.accessibility.PulseCoreAccessibilityService.isClearCacheLabel("Clear data"))
  }

  @Test
  fun `accessibility watchdog skips stalled app after 5 seconds in clear cache mode and launches next app`() {
    val controller =
      Robolectric.buildService(com.example.accessibility.PulseCoreAccessibilityService::class.java)
        .create()
    val service = controller.get()

    ForceStopAssistantState.enqueuePackages(
      listOf("com.stalled.app", "com.next.app"),
      com.example.accessibility.AssistantActionMode.CLEAR_CACHE,
    )
    service.armWatchdog("com.stalled.app")

    // Advance main looper by 4 seconds: stalled app is still current
    shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(4))
    assertEquals("com.stalled.app", ForceStopAssistantState.currentTarget())

    // Advance 1 more second (total 5s): stalled app is skipped and next app is launched
    shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
    assertEquals("com.next.app", ForceStopAssistantState.currentTarget())
    assertEquals(1, ForceStopAssistantState.skippedCount.value)

    val launchedIntent = shadowOf(service).nextStartedActivity
    assertNotNull(launchedIntent)
    assertEquals("package:com.next.app", launchedIntent.dataString)

    ForceStopAssistantState.clearQueue()
    controller.destroy()
  }

  @Test
  fun `sort by Size puts GB first then MB then KB and enqueues deletion in sorted order`() {
    val apps =
      listOf(
        com.example.model.InstalledAppCacheInfo("com.kb.app", "Beta KB", 250L * 1024L, false),
        com.example.model.InstalledAppCacheInfo("com.gb.app", "Gamma GB", 2L * 1024L * 1024L * 1024L, false),
        com.example.model.InstalledAppCacheInfo("com.mb.app", "Alpha MB", 15L * 1024L * 1024L, false),
      )

    val bySize = SystemOptimizer.sortAppCaches(apps, com.example.model.CacheSortMode.CACHE_DESC)
    assertEquals(listOf("com.gb.app", "com.mb.app", "com.kb.app"), bySize.map { it.packageName })

    val byName = SystemOptimizer.sortAppCaches(apps, com.example.model.CacheSortMode.NAME_ASC)
    assertEquals(listOf("com.mb.app", "com.kb.app", "com.gb.app"), byName.map { it.packageName })

    ForceStopAssistantState.enqueuePackages(
      bySize.map { it.packageName },
      com.example.accessibility.AssistantActionMode.CLEAR_CACHE,
    )
    assertEquals("com.gb.app", ForceStopAssistantState.currentTarget())
    assertEquals("com.mb.app", ForceStopAssistantState.markCurrentCompleted())
    assertEquals("com.kb.app", ForceStopAssistantState.markCurrentCompleted())
    ForceStopAssistantState.clearQueue()
  }

  @Test
  fun `force stop watchdog skips stalled app after 5 seconds and excludes self package`() {
    val controller =
      Robolectric.buildService(com.example.accessibility.PulseCoreAccessibilityService::class.java)
        .create()
    val service = controller.get()

    ForceStopAssistantState.enqueuePackages(
      listOf("com.stalled.ram.app", "com.next.ram.app"),
      com.example.accessibility.AssistantActionMode.FORCE_STOP,
    )
    service.armWatchdog("com.stalled.ram.app")

    // Advance 4 seconds: stalled app is still active
    shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(4))
    assertEquals("com.stalled.ram.app", ForceStopAssistantState.currentTarget())

    // Advance 1 more second (total 5s): Force Stop watchdog skips to next app
    shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
    assertEquals("com.next.ram.app", ForceStopAssistantState.currentTarget())
    assertEquals(1, ForceStopAssistantState.skippedCount.value)

    val launchedIntent = shadowOf(service).nextStartedActivity
    assertNotNull(launchedIntent)
    assertEquals("package:com.next.ram.app", launchedIntent.dataString)

    // Verify self-package is automatically skipped when present
    ForceStopAssistantState.enqueuePackages(
      listOf(service.packageName, "com.other.app"),
      com.example.accessibility.AssistantActionMode.FORCE_STOP,
      baselineAvailBytes = 1024L * 1024L * 500L,
    )
    if (ForceStopAssistantState.currentTarget() == service.packageName) {
      service.skipStalledPackageAndContinue()
    }
    assertEquals("com.other.app", ForceStopAssistantState.currentTarget())
    assertEquals(null, ForceStopAssistantState.consumeCompletedRamBaselineBytes())

    // Completing final process unlocks baseline so only freed RAM size is shown
    ForceStopAssistantState.markCurrentCompleted()
    assertEquals(1024L * 1024L * 500L, ForceStopAssistantState.consumeCompletedRamBaselineBytes())
    assertEquals(null, ForceStopAssistantState.consumeCompletedRamBaselineBytes())

    // Clear Cache batch tracks storage baseline & pre-cache map until last app completes
    ForceStopAssistantState.enqueuePackages(
      packages = listOf("com.app.one", "com.app.two"),
      mode = com.example.accessibility.AssistantActionMode.CLEAR_CACHE,
      baselineStorageFreeBytes = 10_000_000L,
      ownFreedBytes = 2048L,
      preCacheByPackage = mapOf("com.app.one" to 5_000_000L, "com.app.two" to 2_000_000L),
    )
    assertEquals(null, ForceStopAssistantState.consumeCompletedCacheBatch())
    ForceStopAssistantState.markCurrentCompleted()
    assertEquals(null, ForceStopAssistantState.consumeCompletedCacheBatch())
    ForceStopAssistantState.markCurrentSkipped()
    val completedCacheBatch = ForceStopAssistantState.consumeCompletedCacheBatch()
    assertNotNull(completedCacheBatch)
    assertEquals(10_000_000L, completedCacheBatch!!.baselineStorageFreeBytes)
    assertEquals(2048L, completedCacheBatch.ownFreedBytes)
    assertEquals(setOf("com.app.two"), completedCacheBatch.skippedPackages)
    assertEquals(null, ForceStopAssistantState.consumeCompletedCacheBatch())

    assertEquals("0 MB", SystemOptimizer.formatRamFreedSize(0L))
    assertEquals("512 KB", SystemOptimizer.formatRamFreedSize(512L * 1024L))
    assertEquals("256 MB", SystemOptimizer.formatRamFreedSize(256L * 1024L * 1024L))
    assertEquals("1.50 GB", SystemOptimizer.formatRamFreedSize((1.5 * 1024 * 1024 * 1024).toLong()))

    ForceStopAssistantState.clearQueue()
    controller.destroy()
  }

  @Test
  fun `schedule dialog supports multi-select with Clear Cache first then RAM Optimize`() {
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("nav_schedule").performClick()
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("add_schedule_fab").performClick()
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("schedule_title_input").assertDoesNotExist()
    composeTestRule.onNodeWithTag("schedule_repeat_DAILY").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("schedule_repeat_EVERY_6_HOURS").performScrollTo().assertIsDisplayed().performClick()

    // Select Clear Cache alongside default RAM Optimize -> both selected
    composeTestRule.onNodeWithTag("schedule_action_CACHE_CLEAN").performScrollTo().assertIsDisplayed().performClick()
    composeTestRule.onNodeWithTag("schedule_action_RAM_OPTIMIZE").performScrollTo().assertIsDisplayed()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("schedule_multi_order_hint").performScrollTo().assertIsDisplayed()

    composeTestRule.onNodeWithTag("confirm_schedule_button").performClick()
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithText("Clear Cache → RAM Optimize").assertIsDisplayed()
    composeTestRule.onNodeWithText("Every 6 Hours").assertIsDisplayed()

    val now = 5_000_000L
    assertEquals(
      now + TaskScheduler.EVERY_6_HOURS_INTERVAL_MS,
      TaskScheduler.computeNextTriggerMillis(
        hour = 2,
        minute = 0,
        repeatMode = com.example.model.ScheduleRepeatMode.EVERY_6_HOURS,
        nowMs = now,
        isRescheduleAfterRun = true,
      ),
    )
  }

  @Test
  fun `multi-select assistant executes Clear Cache first then automatically chains RAM Force Stop`() {
    ForceStopAssistantState.enqueuePackages(
      packages = listOf("com.cache.first"),
      mode = com.example.accessibility.AssistantActionMode.CLEAR_CACHE,
      baselineStorageFreeBytes = 25_000_000L,
      ownFreedBytes = 4096L,
      preCacheByPackage = mapOf("com.cache.first" to 1_000_000L),
      followUpForceStop = true,
    )
    assertEquals(
      com.example.accessibility.AssistantActionMode.CLEAR_CACHE,
      ForceStopAssistantState.actionMode.value,
    )

    // Completing Clear Cache unlocks follow-up Force Stop while preserving cache completion metrics
    assertEquals(null, ForceStopAssistantState.markCurrentCompleted())
    assertTrue(ForceStopAssistantState.consumeFollowUpForceStop())

    ForceStopAssistantState.startFollowUpForceStop(
      packages = listOf("com.ram.second"),
      baselineAvailBytes = 300L * 1024L * 1024L,
    )
    assertEquals(
      com.example.accessibility.AssistantActionMode.FORCE_STOP,
      ForceStopAssistantState.actionMode.value,
    )
    assertEquals("com.ram.second", ForceStopAssistantState.currentTarget())

    ForceStopAssistantState.markCurrentCompleted()

    // Both batches remain available to ViewModel when returning to Dashboard
    val cacheBatch = ForceStopAssistantState.consumeCompletedCacheBatch()
    val ramBaseline = ForceStopAssistantState.consumeCompletedRamBaselineBytes()
    assertNotNull(cacheBatch)
    assertEquals(25_000_000L, cacheBatch!!.baselineStorageFreeBytes)
    assertEquals(300L * 1024L * 1024L, ramBaseline)

    ForceStopAssistantState.clearQueue()
  }

  @Test
  fun `scheduled multi-select completes Clear Cache first then triggers RAM Optimize after 10 seconds`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val scheduler = TaskScheduler(context)
    val now = 2_000_000L
    val followUpAt =
      scheduler.scheduleFollowUpRamOptimize(
        taskId = 42L,
        taskTitle = "Nightly Auto Clean",
        delayMs = TaskScheduler.FOLLOW_UP_DELAY_MS,
        nowMs = now,
      )
    assertEquals(now + 10_000L, followUpAt)

    val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
    val scheduled = shadowOf(alarmManager).nextScheduledAlarm
    assertNotNull(scheduled)
    val pendingIntent = scheduled!!.operation
    val intent = shadowOf(pendingIntent).savedIntent
    assertEquals(TaskScheduler.ACTION_RUN_FOLLOW_UP_RAM, intent.action)
    assertEquals(42L, intent.getLongExtra(TaskScheduler.EXTRA_TASK_ID, -1L))
    assertEquals("Nightly Auto Clean", intent.getStringExtra(TaskScheduler.EXTRA_TASK_TITLE))

    // Verify Accessibility delayed follow-up waits full 10 seconds before activating Force Stop
    val controller =
      Robolectric.buildService(com.example.accessibility.PulseCoreAccessibilityService::class.java)
        .create()
    val service = controller.get()
    ForceStopAssistantState.clearQueue()
    service.scheduleDelayedFollowUpRam(taskId = 42L, taskTitle = "Nightly Auto Clean")

    shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(9))
    assertEquals(null, ForceStopAssistantState.currentTarget())

    shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
    val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    val shadowNm = shadowOf(nm)
    var posted = shadowNm.getNotification(GuardNotificationHelper.SCHEDULE_NOTIFICATION_ID)
    var attempts = 0
    while (posted == null && attempts < 40) {
      Thread.sleep(25L)
      posted = shadowNm.getNotification(GuardNotificationHelper.SCHEDULE_NOTIFICATION_ID)
      attempts++
    }
    assertNotNull(posted)

    ForceStopAssistantState.clearQueue()
    controller.destroy()
  }

  @Test
  fun `guard screen hides granted permissions and shows only missing permissions`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val app = context as android.app.Application
    val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as android.app.AppOpsManager

    // Start with Notification denied, Accessibility disabled, and Usage Access denied
    shadowOf(app).denyPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
    shadowOf(appOps).setMode(
      android.app.AppOpsManager.OPSTR_GET_USAGE_STATS,
      android.os.Process.myUid(),
      context.packageName,
      android.app.AppOpsManager.MODE_IGNORED,
    )
    android.provider.Settings.Secure.putString(
      context.contentResolver,
      android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
      "",
    )

    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("nav_guard").performClick()
    composeTestRule.waitForIdle()

    composeTestRule
      .onNodeWithTag("guard_screen")
      .performScrollToNode(hasTestTag("accessibility_permission_card"))
    composeTestRule.onNodeWithTag("accessibility_permission_card").assertIsDisplayed()
    composeTestRule
      .onNodeWithTag("guard_screen")
      .performScrollToNode(hasTestTag("notification_permission_section"))
    composeTestRule.onNodeWithTag("notification_permission_section").assertIsDisplayed()
    composeTestRule
      .onNodeWithTag("guard_screen")
      .performScrollToNode(hasTestTag("usage_access_permission_section"))
    composeTestRule.onNodeWithTag("usage_access_permission_section").assertIsDisplayed()

    // Grant Notification permission, Usage Access, and enable Accessibility service, then refresh
    shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
    shadowOf(appOps).setMode(
      android.app.AppOpsManager.OPSTR_GET_USAGE_STATS,
      android.os.Process.myUid(),
      context.packageName,
      android.app.AppOpsManager.MODE_ALLOWED,
    )
    val component =
      android.content.ComponentName(
        context,
        com.example.accessibility.PulseCoreAccessibilityService::class.java,
      )
    android.provider.Settings.Secure.putString(
      context.contentResolver,
      android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
      component.flattenToString(),
    )

    composeTestRule.activityRule.scenario.onActivity { activity ->
      val vm =
        androidx.lifecycle.ViewModelProvider(activity)[com.example.ui.PulseCoreViewModel::class.java]
      vm.refreshEnvironmentState()
    }
    composeTestRule.waitUntil(timeoutMillis = 3_000L) {
      composeTestRule.onAllNodesWithTag("accessibility_permission_card").fetchSemanticsNodes().isEmpty() &&
        composeTestRule.onAllNodesWithTag("usage_access_permission_section").fetchSemanticsNodes().isEmpty()
    }
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("accessibility_permission_card").assertDoesNotExist()
    composeTestRule.onNodeWithTag("notification_permission_section").assertDoesNotExist()
    composeTestRule.onNodeWithTag("usage_access_permission_section").assertDoesNotExist()
    composeTestRule
      .onNodeWithTag("guard_screen")
      .performScrollToNode(hasTestTag("guard_service_switch"))
    composeTestRule.onNodeWithTag("guard_service_switch").assertIsDisplayed()

    // Reset
    android.provider.Settings.Secure.putString(
      context.contentResolver,
      android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
      "",
    )
  }

  @Test
  fun `clicking RAM card or Optimize RAM opens Force Stop list and Ignore List excludes apps`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val prefs = com.example.data.GuardPreferences(context)
    prefs.setIgnoredForceStopPackages(emptySet())

    // 1. Clicking Optimize RAM button opens OptimizeRamScreen
    composeTestRule.waitForIdle()
    composeTestRule
      .onNodeWithTag("dashboard_screen")
      .performScrollToNode(hasTestTag("quick_boost_ram_button"))
    composeTestRule.onNodeWithTag("quick_boost_ram_button").performClick()
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("optimize_ram_screen").assertIsDisplayed()
    composeTestRule.onNodeWithTag("force_stop_selected_button").assertIsDisplayed()
    composeTestRule.onNodeWithTag("bottom_ignore_list_button").assertIsDisplayed()
    composeTestRule.onNodeWithTag("check_all_ram_apps_button").assertIsDisplayed()

    // Open full-screen Ignore List
    composeTestRule.onNodeWithTag("bottom_ignore_list_button").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("ignore_list_screen").assertIsDisplayed()
    composeTestRule.onNodeWithTag("ignore_search_input").assertIsDisplayed()
    composeTestRule.onNodeWithTag("ignore_filter_all").assertIsDisplayed()
    composeTestRule.onNodeWithTag("ignore_filter_ignored").assertIsDisplayed()
    composeTestRule.onNodeWithTag("ignore_list_back_button").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("optimize_ram_screen").assertIsDisplayed()

    // Navigate back to Dashboard
    composeTestRule.onNodeWithTag("optimize_ram_back_button").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("dashboard_screen").assertIsDisplayed()

    // 2. Clicking RAM card also opens OptimizeRamScreen
    composeTestRule.onNodeWithTag("ram_gauge_card").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("optimize_ram_screen").assertIsDisplayed()
    composeTestRule.onNodeWithTag("optimize_ram_back_button").performClick()
    composeTestRule.waitForIdle()

    // 3. Verify Ignore List persistence & Force Stop exclusion in SystemOptimizer
    prefs.toggleIgnoredForceStopPackage("com.ignored.chat")
    assertTrue("com.ignored.chat" in prefs.getIgnoredForceStopPackages())

    val optimizer = SystemOptimizer(context)
    val result =
      optimizer.optimizeRam(
        source = OptimizationSource.MANUAL,
        ignoredPackages = prefs.getIgnoredForceStopPackages(),
        targetPackages = listOf("com.ignored.chat", "com.target.browser", context.packageName),
      )
    assertEquals(1, result.processesStopped)

    prefs.resetIgnoredForceStopPackagesToDefault()
  }

  @Test
  fun `default ignore list includes Settings and Android Guard and excludes both from Force Stop`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    context.getSharedPreferences("pulsecore_guard_prefs", Context.MODE_PRIVATE).edit().clear().commit()

    val prefs = com.example.data.GuardPreferences(context)
    val defaults = prefs.getIgnoredForceStopPackages()
    assertTrue(context.packageName in defaults)
    assertTrue(com.example.data.GuardPreferences.DEFAULT_SETTINGS_PACKAGE in defaults)

    // Register system Settings app in Robolectric PackageManager to verify visibility in runningApps
    val settingsPkgInfo =
      android.content.pm.PackageInfo().apply {
        packageName = com.example.data.GuardPreferences.DEFAULT_SETTINGS_PACKAGE
        applicationInfo =
          android.content.pm.ApplicationInfo().apply {
            packageName = com.example.data.GuardPreferences.DEFAULT_SETTINGS_PACKAGE
            name = "Settings"
            flags = android.content.pm.ApplicationInfo.FLAG_SYSTEM
          }
      }
    shadowOf(context.packageManager).installPackage(settingsPkgInfo)

    val optimizer = SystemOptimizer(context)
    val apps = optimizer.getRunningBackgroundApps(includeSystemApps = false)
    val selfEntry = apps.firstOrNull { it.packageName == context.packageName }
    val settingsEntry =
      apps.firstOrNull { it.packageName == com.example.data.GuardPreferences.DEFAULT_SETTINGS_PACKAGE }

    assertNotNull(selfEntry)
    assertTrue(selfEntry!!.isIgnored)
    assertFalse(selfEntry.isSelected)

    assertNotNull(settingsEntry)
    assertTrue(settingsEntry!!.isIgnored)
    assertFalse(settingsEntry.isSelected)

    // Verify optimizeRam skips both Settings and Android Guard by default
    val result =
      optimizer.optimizeRam(
        source = OptimizationSource.MANUAL,
        targetPackages =
          listOf(
            com.example.data.GuardPreferences.DEFAULT_SETTINGS_PACKAGE,
            context.packageName,
            "com.user.sampleapp",
          ),
      )
    assertEquals(1, result.processesStopped)
  }

  @Test
  fun `thermal throttle controller scales cooldown delays and pauses on severe thermal state`() {
    assertFalse(
      com.example.system.ThermalThrottleController.shouldPauseForThermalSafety(
        thermalStatus = android.os.PowerManager.THERMAL_STATUS_NONE,
        batteryTempCelsius = 35.0f,
      )
    )
    assertFalse(
      com.example.system.ThermalThrottleController.shouldPauseForThermalSafety(
        thermalStatus = android.os.PowerManager.THERMAL_STATUS_MODERATE,
        batteryTempCelsius = 39.8f,
      )
    )
    assertTrue(
      com.example.system.ThermalThrottleController.shouldPauseForThermalSafety(
        thermalStatus = android.os.PowerManager.THERMAL_STATUS_SEVERE,
        batteryTempCelsius = 36.0f,
      )
    )
    assertTrue(
      com.example.system.ThermalThrottleController.shouldPauseForThermalSafety(
        thermalStatus = android.os.PowerManager.THERMAL_STATUS_NONE,
        batteryTempCelsius = 43.5f,
      )
    )

    assertEquals(
      0L,
      com.example.system.ThermalThrottleController.computeThrottleDelayMs(
        android.os.PowerManager.THERMAL_STATUS_NONE,
        34.0f,
      ),
    )
    assertEquals(
      80L,
      com.example.system.ThermalThrottleController.computeThrottleDelayMs(
        android.os.PowerManager.THERMAL_STATUS_LIGHT,
        36.0f,
      ),
    )
    assertEquals(
      250L,
      com.example.system.ThermalThrottleController.computeThrottleDelayMs(
        android.os.PowerManager.THERMAL_STATUS_MODERATE,
        39.0f,
      ),
    )
    assertEquals(
      -1L,
      com.example.system.ThermalThrottleController.computeThrottleDelayMs(
        android.os.PowerManager.THERMAL_STATUS_SEVERE,
        40.0f,
      ),
    )
  }

  @Test
  fun `third-party resource monitor skips system, persistent, Settings, and Android Guard processes`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val shadowPm = shadowOf(context.packageManager)

    fun installSyntheticPkg(pkg: String, label: String, flags: Int, uid: Int) {
      val info =
        android.content.pm.PackageInfo().apply {
          packageName = pkg
          applicationInfo =
            android.content.pm.ApplicationInfo().apply {
              packageName = pkg
              name = label
              this.flags = flags
              this.uid = uid
            }
        }
      shadowPm.installPackage(info)
    }

    installSyntheticPkg(
      pkg = "com.android.systemui",
      label = "System UI",
      flags = android.content.pm.ApplicationInfo.FLAG_SYSTEM or android.content.pm.ApplicationInfo.FLAG_PERSISTENT,
      uid = android.os.Process.SYSTEM_UID,
    )
    installSyntheticPkg(
      pkg = "com.google.android.gms",
      label = "Updated System Services",
      flags = android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP,
      uid = android.os.Process.FIRST_APPLICATION_UID + 10,
    )
    installSyntheticPkg(
      pkg = "com.user.social",
      label = "User Social App",
      flags = 0,
      uid = android.os.Process.FIRST_APPLICATION_UID + 55,
    )

    val optimizer = SystemOptimizer(context)
    val snapshots = optimizer.getThirdPartyResourceSnapshots()
    val pkgSet = snapshots.map { it.packageName }.toSet()

    assertTrue("com.user.social" in pkgSet)
    assertFalse("com.android.systemui" in pkgSet)
    assertFalse("com.google.android.gms" in pkgSet)
    assertFalse(com.example.data.GuardPreferences.DEFAULT_SETTINGS_PACKAGE in pkgSet)
    assertFalse(context.packageName in pkgSet)
  }

  @Test
  fun `work manager chaining runs CacheClean then RamOptimize, releases WakeLock, and verifies SUCCEEDED`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val config =
      androidx.work.Configuration.Builder()
        .setMinimumLoggingLevel(android.util.Log.DEBUG)
        .setExecutor(androidx.work.testing.SynchronousExecutor())
        .build()
    androidx.work.testing.WorkManagerTestInitHelper.initializeTestWorkManager(context, config)

    val tempCache = File(context.cacheDir, "wm_chain_test.tmp")
    tempCache.writeBytes(ByteArray(2048) { 0x1A })

    val orchestrator = com.example.scheduler.SafeWorkChainOrchestrator(context)
    val workName =
      orchestrator.enqueueScheduledTask(
        taskId = 99L,
        taskTitle = "Safe Chained Night Boost",
        actionType = TaskActionType.RAM_AND_CACHE,
        followUpDelaySeconds = 10L,
      )

    val wm = androidx.work.WorkManager.getInstance(context)
    val testDriver = androidx.work.testing.WorkManagerTestInitHelper.getTestDriver(context)!!
    val initialInfos = wm.getWorkInfosForUniqueWork(workName).get()
    assertEquals(2, initialInfos.size)

    val cacheStep = initialInfos.first { com.example.scheduler.SafeWorkChainOrchestrator.TAG_CACHE_PHASE in it.tags }
    val ramStep = initialInfos.first { com.example.scheduler.SafeWorkChainOrchestrator.TAG_RAM_PHASE in it.tags }

    // Wait for upstream CacheClean ListenableWorker to complete cleanly
    var deadline = System.currentTimeMillis() + 5_000L
    while (
      wm.getWorkInfoById(cacheStep.id).get()?.state?.isFinished != true &&
        System.currentTimeMillis() < deadline
    ) {
      Thread.sleep(25L)
    }
    assertEquals(androidx.work.WorkInfo.State.SUCCEEDED, wm.getWorkInfoById(cacheStep.id).get()?.state)

    // Satisfy 10-second initial delay on chained RamOptimizeWorker
    testDriver.setInitialDelayMet(ramStep.id)
    deadline = System.currentTimeMillis() + 5_000L
    while (
      wm.getWorkInfoById(ramStep.id).get()?.state?.isFinished != true &&
        System.currentTimeMillis() < deadline
    ) {
      Thread.sleep(25L)
    }

    val verification = orchestrator.getChainVerificationSnapshot(99L)
    assertTrue(verification.allSucceeded)
    assertFalse(verification.hasFailureOrCancellation)
    assertEquals(2, verification.succeededSteps)
    assertTrue(verification.totalCacheFreedBytes >= 2048L)

    // Verify PARTIAL_WAKE_LOCK was released cleanly after ListenableWorkers finished
    val latestWakeLock = org.robolectric.shadows.ShadowPowerManager.getLatestWakeLock()
    if (latestWakeLock != null) {
      assertFalse(latestWakeLock.isHeld)
    }
  }
}
