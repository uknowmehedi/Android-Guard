package com.example.ui

import android.Manifest
import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.PulseCoreApplication
import com.example.accessibility.AssistantActionMode
import com.example.accessibility.CompletedCacheBatch
import com.example.accessibility.ForceStopAssistantState
import com.example.accessibility.PulseCoreAccessibilityService
import com.example.data.GuardPreferences
import com.example.data.PulseCoreRepository
import com.example.data.ScheduledTaskEntity
import com.example.model.AlertEvaluation
import com.example.model.CacheSortMode
import com.example.model.GuardSettings
import com.example.model.InstalledAppCacheInfo
import com.example.model.OptimizationResult
import com.example.model.OptimizationSource
import com.example.model.RunningAppInfo
import com.example.model.ScheduleRepeatMode
import com.example.model.SystemTelemetry
import com.example.model.TaskActionType
import com.example.scheduler.TaskScheduler
import com.example.service.GuardNotificationHelper
import com.example.service.ResourceThresholdEvaluator
import com.example.service.SystemGuardService
import com.example.system.SystemOptimizer
import com.example.system.SystemTelemetryMonitor
import com.example.system.TelemetryDataSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class PulseTab {
  DASHBOARD,
  SCHEDULE,
  GUARD,
}

data class PulseCoreUiState(
  val activeTab: PulseTab = PulseTab.DASHBOARD,
  val showClearCacheScreen: Boolean = false,
  val showOptimizeRamScreen: Boolean = false,
  val showIgnoreListScreen: Boolean = false,
  val telemetry: SystemTelemetry = SystemTelemetry(),
  val runningApps: List<RunningAppInfo> = emptyList(),
  val installedAppCaches: List<InstalledAppCacheInfo> = emptyList(),
  val cacheSortMode: CacheSortMode = CacheSortMode.NAME_ASC,
  val showSystemAppsInCache: Boolean = true,
  val showSystemAppsInRam: Boolean = false,
  val hasUsageStatsPermission: Boolean = false,
  val isLoadingAppCaches: Boolean = false,
  val isLoadingRamApps: Boolean = false,
  val ignoredPackages: Set<String> = emptySet(),
  val guardSettings: GuardSettings = GuardSettings(),
  val isGuardServiceRunning: Boolean = false,
  val isAccessibilityEnabled: Boolean = false,
  val hasNotificationPermission: Boolean = true,
  val canScheduleExactAlarms: Boolean = true,
  val isOptimizing: Boolean = false,
  val lastOptimizationResult: OptimizationResult? = null,
)

class PulseCoreViewModel(
  application: Application,
  private val repository: PulseCoreRepository,
  private val telemetrySource: TelemetryDataSource,
  private val optimizer: SystemOptimizer,
  private val taskScheduler: TaskScheduler,
  private val guardPreferences: GuardPreferences,
) : AndroidViewModel(application) {

  constructor(application: Application) : this(
    application = application,
    repository = (application as PulseCoreApplication).repository,
    telemetrySource = SystemTelemetryMonitor(application),
    optimizer = SystemOptimizer(application),
    taskScheduler = TaskScheduler(application),
    guardPreferences = application.guardPreferences,
  )

  private val _uiState =
    MutableStateFlow(
      PulseCoreUiState(
        guardSettings = guardPreferences.readSettings(),
        ignoredPackages = guardPreferences.getIgnoredForceStopPackages(),
      )
    )
  val uiState: StateFlow<PulseCoreUiState> = _uiState.asStateFlow()

  val scheduledTasks: StateFlow<List<ScheduledTaskEntity>> =
    repository.scheduledTasks.stateIn(
      scope = viewModelScope,
      started = SharingStarted.WhileSubscribed(5000),
      initialValue = emptyList(),
    )

  val accessibilityPendingQueue: StateFlow<List<String>> = ForceStopAssistantState.pendingPackages

  private val _events = MutableSharedFlow<String>(extraBufferCapacity = 8)
  val events = _events.asSharedFlow()

  private val _launchIntents = MutableSharedFlow<Intent>(extraBufferCapacity = 4)
  val launchIntents = _launchIntents.asSharedFlow()

  @Volatile private var isForegroundActive: Boolean = false
  private var refreshJob: kotlinx.coroutines.Job? = null

  init {
    startTelemetryLoop()
    observeGuardServiceState()
  }

  fun setForegroundActive(active: Boolean) {
    isForegroundActive = active
  }

  private fun observeGuardServiceState() {
    viewModelScope.launch {
      SystemGuardService.isRunning.collect { running ->
        if (_uiState.value.isGuardServiceRunning != running) {
          _uiState.value = _uiState.value.copy(isGuardServiceRunning = running)
        }
      }
    }
  }

  private fun startTelemetryLoop() {
    viewModelScope.launch {
      // Allow initial Compose frame to settle before starting periodic telemetry polling
      delay(400L)
      while (isActive) {
        val current = _uiState.value
        val needsLiveTelemetry =
          !current.showClearCacheScreen &&
            !current.showOptimizeRamScreen &&
            !current.showIgnoreListScreen &&
            current.activeTab == PulseTab.DASHBOARD
        if ((isForegroundActive || current.telemetry.ramTotalMb <= 1L) && needsLiveTelemetry) {
          val settings = withContext(Dispatchers.IO) { guardPreferences.readSettings() }
          val snapshot =
            withContext(Dispatchers.IO) {
              telemetrySource.readSnapshot(
                ramThresholdPercent = settings.ramAlertThresholdPercent,
                tempThresholdCelsius = settings.batteryTempThresholdCelsius,
              )
            }
          val latest = _uiState.value
          val metricsChanged =
            snapshot.copy(timestampMs = latest.telemetry.timestampMs) != latest.telemetry
          if (metricsChanged || latest.guardSettings != settings) {
            _uiState.value =
              latest.copy(
                telemetry = snapshot,
                guardSettings = settings,
              )
          }
        }
        delay(2_000L)
      }
    }
  }

  fun selectTab(tab: PulseTab) {
    if (_uiState.value.activeTab == tab) return
    _uiState.value = _uiState.value.copy(activeTab = tab)
    if (tab == PulseTab.GUARD) {
      refreshEnvironmentState()
    }
  }

  fun refreshEnvironmentState() {
    val context = getApplication<Application>()
    refreshJob?.cancel()
    refreshJob =
      viewModelScope.launch {
        val completedBaselineBytes = ForceStopAssistantState.consumeCompletedRamBaselineBytes()
        val completedCacheBatch = ForceStopAssistantState.consumeCompletedCacheBatch()
        val ignoredPackages =
          withContext(Dispatchers.IO) { guardPreferences.getIgnoredForceStopPackages() }
        val includeSystemInRam = _uiState.value.showSystemAppsInRam
        val previousRamSelection =
          _uiState.value.runningApps.associate { it.packageName to it.isSelected }
        val rawApps =
          withContext(Dispatchers.IO) {
            optimizer.getRunningBackgroundApps(
              includeSystemApps = includeSystemInRam,
              ignoredPackages = ignoredPackages,
            )
          }
        val selfPkg = context.packageName
        val apps =
          rawApps.map { app ->
            app.copy(
              isSelected =
                if (app.packageName == selfPkg || app.isIgnored) false
                else (previousRamSelection[app.packageName] ?: true)
            )
          }
        val notifGranted =
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
              PackageManager.PERMISSION_GRANTED
          } else {
            true
          }
        val accessibilityOn =
          withContext(Dispatchers.IO) { PulseCoreAccessibilityService.isEnabled(context) }
        val exactAlarmOk = taskScheduler.canScheduleExactAlarms()
        val usageAccessOk = withContext(Dispatchers.IO) { optimizer.hasUsageStatsPermission() }
        val settings = withContext(Dispatchers.IO) { guardPreferences.readSettings() }
        if (isForegroundActive && settings.isGuardEnabled) {
          if (!SystemGuardService.isRunning.value) {
            SystemGuardService.start(context)
          }
        } else {
          SystemGuardService.syncState(settings.isGuardEnabled)
        }
        val updatedTelemetry =
          if (
            completedBaselineBytes != null ||
              completedCacheBatch != null ||
              _uiState.value.telemetry.ramTotalMb <= 1L
          ) {
            withContext(Dispatchers.IO) {
              telemetrySource.readSnapshot(
                ramThresholdPercent = settings.ramAlertThresholdPercent,
                tempThresholdCelsius = settings.batteryTempThresholdCelsius,
              )
            }
          } else {
            _uiState.value.telemetry
          }
        _uiState.value =
          _uiState.value.copy(
            telemetry = updatedTelemetry,
            runningApps = apps,
            ignoredPackages = ignoredPackages,
            isAccessibilityEnabled = accessibilityOn,
            hasNotificationPermission = notifGranted,
            canScheduleExactAlarms = exactAlarmOk,
            hasUsageStatsPermission = usageAccessOk,
            guardSettings = settings,
            isGuardServiceRunning = SystemGuardService.isRunning.value || settings.isGuardEnabled,
          )
        if (completedCacheBatch != null && completedBaselineBytes != null) {
          val ramAfterBytes = withContext(Dispatchers.IO) { optimizer.getAvailableRamBytes() }
          val ramFreedBytes = (ramAfterBytes - completedBaselineBytes).coerceAtLeast(0L)
          _uiState.value =
            _uiState.value.copy(
              showOptimizeRamScreen = false,
              showIgnoreListScreen = false,
              activeTab = PulseTab.DASHBOARD,
            )
          emitCompletedCacheAndRamNotice(completedCacheBatch, ramFreedBytes)
        } else {
          if (completedBaselineBytes != null) {
            val afterAvailBytes = withContext(Dispatchers.IO) { optimizer.getAvailableRamBytes() }
            val freedBytes = (afterAvailBytes - completedBaselineBytes).coerceAtLeast(0L)
            _uiState.value =
              _uiState.value.copy(
                showOptimizeRamScreen = false,
                showIgnoreListScreen = false,
                activeTab = PulseTab.DASHBOARD,
              )
            _events.tryEmit(SystemOptimizer.formatRamFreedSize(freedBytes))
          }
          if (completedCacheBatch != null) {
            emitCompletedCacheFreedNotice(completedCacheBatch)
          } else if (_uiState.value.showClearCacheScreen) {
            refreshInstalledAppCaches()
          }
        }
      }
  }

  fun openClearCacheScreen() {
    _uiState.value =
      _uiState.value.copy(
        showClearCacheScreen = true,
        showOptimizeRamScreen = false,
        showIgnoreListScreen = false,
      )
    refreshInstalledAppCaches()
  }

  fun closeClearCacheScreen() {
    _uiState.value = _uiState.value.copy(showClearCacheScreen = false)
  }

  fun openOptimizeRamScreen() {
    _uiState.value =
      _uiState.value.copy(
        showOptimizeRamScreen = true,
        showIgnoreListScreen = false,
        showClearCacheScreen = false,
      )
    refreshForceStopApps()
  }

  fun closeOptimizeRamScreen() {
    _uiState.value = _uiState.value.copy(showOptimizeRamScreen = false, showIgnoreListScreen = false)
  }

  fun openIgnoreListScreen() {
    _uiState.value = _uiState.value.copy(showIgnoreListScreen = true)
    if (_uiState.value.runningApps.isEmpty()) {
      refreshForceStopApps()
    }
  }

  fun closeIgnoreListScreen() {
    _uiState.value = _uiState.value.copy(showIgnoreListScreen = false)
  }

  fun refreshForceStopApps() {
    viewModelScope.launch {
      _uiState.value = _uiState.value.copy(isLoadingRamApps = true)
      val includeSystem = _uiState.value.showSystemAppsInRam
      val ignored =
        withContext(Dispatchers.IO) { guardPreferences.getIgnoredForceStopPackages() }
      val previousSelection =
        _uiState.value.runningApps.associate { it.packageName to it.isSelected }
      val usageGranted = withContext(Dispatchers.IO) { optimizer.hasUsageStatsPermission() }
      val rawApps =
        withContext(Dispatchers.IO) {
          optimizer.getRunningBackgroundApps(
            includeSystemApps = includeSystem,
            ignoredPackages = ignored,
          )
        }
      val selfPkg = getApplication<Application>().packageName
      val merged =
        rawApps.map { app ->
          app.copy(
            isSelected =
              if (app.packageName == selfPkg || app.isIgnored) false
              else (previousSelection[app.packageName] ?: true)
          )
        }
      _uiState.value =
        _uiState.value.copy(
          runningApps = merged,
          ignoredPackages = ignored,
          hasUsageStatsPermission = usageGranted,
          isLoadingRamApps = false,
        )
    }
  }

  fun toggleRamAppSelection(packageName: String) {
    val selfPkg = getApplication<Application>().packageName
    val updated =
      _uiState.value.runningApps.map { app ->
        if (app.packageName == packageName && app.packageName != selfPkg && !app.isIgnored) {
          app.copy(isSelected = !app.isSelected)
        } else {
          app
        }
      }
    _uiState.value = _uiState.value.copy(runningApps = updated)
  }

  fun toggleCheckAllRamApps() {
    val selfPkg = getApplication<Application>().packageName
    val current = _uiState.value.runningApps
    val targetable =
      current.filter {
        !it.isIgnored &&
          it.packageName != selfPkg &&
          (_uiState.value.showSystemAppsInRam || !it.isSystemApp)
      }
    val allChecked = targetable.isNotEmpty() && targetable.all { it.isSelected }
    val target = !allChecked
    val updated =
      current.map { app ->
        if (!app.isIgnored && app.packageName != selfPkg) app.copy(isSelected = target) else app
      }
    _uiState.value = _uiState.value.copy(runningApps = updated)
  }

  fun toggleIgnoreForceStopApp(packageName: String) {
    val selfPkg = getApplication<Application>().packageName
    val updatedIgnored = guardPreferences.toggleIgnoredForceStopPackage(packageName)
    val updatedApps =
      _uiState.value.runningApps.map { app ->
        val ignored = app.packageName in updatedIgnored
        if (app.packageName == packageName) {
          app.copy(isIgnored = ignored, isSelected = app.packageName != selfPkg && !ignored)
        } else {
          app.copy(isIgnored = ignored)
        }
      }
    _uiState.value =
      _uiState.value.copy(
        runningApps = updatedApps,
        ignoredPackages = updatedIgnored,
      )
  }

  fun clearAllIgnoredForceStopApps() {
    val selfPkg = getApplication<Application>().packageName
    val defaults = guardPreferences.resetIgnoredForceStopPackagesToDefault()
    val updatedApps =
      _uiState.value.runningApps.map { app ->
        val ignored = app.packageName in defaults
        app.copy(isIgnored = ignored, isSelected = app.packageName != selfPkg && !ignored)
      }
    _uiState.value =
      _uiState.value.copy(
        runningApps = updatedApps,
        ignoredPackages = defaults,
      )
  }

  fun toggleShowSystemAppsInRam() {
    val next = !_uiState.value.showSystemAppsInRam
    _uiState.value = _uiState.value.copy(showSystemAppsInRam = next)
    refreshForceStopApps()
  }

  fun refreshInstalledAppCaches() {
    viewModelScope.launch {
      _uiState.value = _uiState.value.copy(isLoadingAppCaches = true)
      val includeSystem = _uiState.value.showSystemAppsInCache
      val sortMode = _uiState.value.cacheSortMode
      val previousSelection =
        _uiState.value.installedAppCaches.associate { it.packageName to it.isSelected }
      val usageGranted = withContext(Dispatchers.IO) { optimizer.hasUsageStatsPermission() }
      val rawApps =
        withContext(Dispatchers.IO) {
          optimizer.getInstalledAppsCacheInfo(includeSystemApps = includeSystem)
        }
      val merged =
        rawApps.map { app ->
          app.copy(isSelected = previousSelection[app.packageName] ?: true)
        }
      _uiState.value =
        _uiState.value.copy(
          installedAppCaches = sortAppCaches(merged, sortMode),
          hasUsageStatsPermission = usageGranted,
          isLoadingAppCaches = false,
        )
    }
  }

  fun toggleAppCacheSelection(packageName: String) {
    val updated =
      _uiState.value.installedAppCaches.map { app ->
        if (app.packageName == packageName) app.copy(isSelected = !app.isSelected) else app
      }
    _uiState.value = _uiState.value.copy(installedAppCaches = updated)
  }

  fun toggleCheckAllApps() {
    val current = _uiState.value.installedAppCaches
    val allChecked = current.isNotEmpty() && current.all { it.isSelected }
    val target = !allChecked
    _uiState.value =
      _uiState.value.copy(installedAppCaches = current.map { it.copy(isSelected = target) })
  }

  fun setCacheSortMode(mode: CacheSortMode) {
    val sorted = SystemOptimizer.sortAppCaches(_uiState.value.installedAppCaches, mode)
    _uiState.value = _uiState.value.copy(cacheSortMode = mode, installedAppCaches = sorted)
    _events.tryEmit(
      if (mode == CacheSortMode.CACHE_DESC) "Sorted by Size (GB → MB → KB)"
      else "Sorted by Name (A–Z)"
    )
  }

  fun toggleShowSystemAppsInCache() {
    val next = !_uiState.value.showSystemAppsInCache
    _uiState.value = _uiState.value.copy(showSystemAppsInCache = next)
    refreshInstalledAppCaches()
  }

  fun buildUsageAccessSettingsIntent(): Intent = optimizer.buildUsageAccessSettingsIntent()

  fun startAccessibilityCacheClear() {
    val selfPkg = getApplication<Application>().packageName
    val sortedSelected =
      SystemOptimizer.sortAppCaches(
          _uiState.value.installedAppCaches,
          _uiState.value.cacheSortMode,
        )
        .filter { it.isSelected }
    if (sortedSelected.isEmpty()) return

    viewModelScope.launch {
      val baselineFreeBytes = withContext(Dispatchers.IO) { optimizer.getAvailableStorageBytes() }
      val ownSelected = sortedSelected.any { it.packageName == selfPkg }
      val ownFreedBytes =
        if (ownSelected) {
          val result = withContext(Dispatchers.IO) { optimizer.clearAppCache(OptimizationSource.MANUAL) }
          repository.recordOptimization(result)
          result.cacheFreedBytes
        } else {
          0L
        }
      val otherTargets = sortedSelected.filter { it.packageName != selfPkg }
      if (otherTargets.isNotEmpty()) {
        val preCacheMap = otherTargets.associate { it.packageName to it.cacheBytes }
        val targetPackages = otherTargets.map { it.packageName }
        ForceStopAssistantState.enqueuePackages(
          packages = targetPackages,
          mode = AssistantActionMode.CLEAR_CACHE,
          baselineStorageFreeBytes = baselineFreeBytes,
          ownFreedBytes = ownFreedBytes,
          preCacheByPackage = preCacheMap,
        )
        _launchIntents.tryEmit(optimizer.buildAppDetailsIntent(targetPackages.first()))
      } else {
        val afterFreeBytes = withContext(Dispatchers.IO) { optimizer.getAvailableStorageBytes() }
        val storageDelta = (afterFreeBytes - baselineFreeBytes).coerceAtLeast(0L)
        val freedBytes = if (storageDelta > 0L) storageDelta else ownFreedBytes
        _uiState.value =
          _uiState.value.copy(
            showClearCacheScreen = false,
            activeTab = PulseTab.DASHBOARD,
          )
        refreshInstalledAppCaches()
        _events.tryEmit(SystemOptimizer.formatRamFreedSize(freedBytes))
      }
    }
  }

  fun startSystemCacheCleaner() {
    val systemIntent = optimizer.buildSystemCacheClearIntent() ?: return
    val selfPkg = getApplication<Application>().packageName
    val sortedSelected = _uiState.value.installedAppCaches.filter { it.isSelected }
    viewModelScope.launch {
      val baselineFreeBytes = withContext(Dispatchers.IO) { optimizer.getAvailableStorageBytes() }
      val ownSelected = sortedSelected.any { it.packageName == selfPkg }
      val ownFreedBytes =
        if (ownSelected) {
          val result = withContext(Dispatchers.IO) { optimizer.clearAppCache(OptimizationSource.MANUAL) }
          repository.recordOptimization(result)
          result.cacheFreedBytes
        } else {
          0L
        }
      ForceStopAssistantState.armSystemCacheBatch(
        baselineStorageFreeBytes = baselineFreeBytes,
        ownFreedBytes = ownFreedBytes,
      )
      _launchIntents.tryEmit(systemIntent)
    }
  }

  private suspend fun emitCompletedCacheFreedNotice(batch: CompletedCacheBatch) {
    val totalFreed = finalizeCacheBatchAndComputeFreed(batch)
    _events.tryEmit(SystemOptimizer.formatRamFreedSize(totalFreed))
  }

  private suspend fun emitCompletedCacheAndRamNotice(
    batch: CompletedCacheBatch,
    ramFreedBytes: Long,
  ) {
    val totalCacheFreed = finalizeCacheBatchAndComputeFreed(batch)
    val cacheSizeText = SystemOptimizer.formatRamFreedSize(totalCacheFreed)
    val ramSizeText = SystemOptimizer.formatRamFreedSize(ramFreedBytes)
    _events.tryEmit("$cacheSizeText • $ramSizeText")
  }

  private suspend fun finalizeCacheBatchAndComputeFreed(batch: CompletedCacheBatch): Long {
    val includeSystem = _uiState.value.showSystemAppsInCache
    val sortMode = _uiState.value.cacheSortMode
    val usageGranted = withContext(Dispatchers.IO) { optimizer.hasUsageStatsPermission() }
    val rawApps =
      withContext(Dispatchers.IO) {
        optimizer.getInstalledAppsCacheInfo(includeSystemApps = includeSystem)
      }
    val postByPkg = rawApps.associate { it.packageName to it.cacheBytes }
    val cacheDeltaBytes =
      batch.preCacheByPackage.entries.sumOf { (pkg, preBytes) ->
        if (pkg in batch.skippedPackages) {
          0L
        } else {
          val remaining = postByPkg[pkg] ?: 0L
          (preBytes - remaining).coerceAtLeast(0L)
        }
      }
    val afterFreeBytes = withContext(Dispatchers.IO) { optimizer.getAvailableStorageBytes() }
    val storageDelta = (afterFreeBytes - batch.baselineStorageFreeBytes).coerceAtLeast(0L)
    val totalFreed = if (storageDelta > 0L) storageDelta else (batch.ownFreedBytes + cacheDeltaBytes)

    val previousSelection =
      _uiState.value.installedAppCaches.associate { it.packageName to it.isSelected }
    val merged = rawApps.map { app -> app.copy(isSelected = previousSelection[app.packageName] ?: true) }
    _uiState.value =
      _uiState.value.copy(
        showClearCacheScreen = false,
        activeTab = PulseTab.DASHBOARD,
        installedAppCaches = sortAppCaches(merged, sortMode),
        hasUsageStatsPermission = usageGranted,
        isLoadingAppCaches = false,
      )
    return totalFreed
  }

  private fun sortAppCaches(
    list: List<InstalledAppCacheInfo>,
    mode: CacheSortMode,
  ): List<InstalledAppCacheInfo> = SystemOptimizer.sortAppCaches(list, mode)

  fun optimizeRam(autoLaunchForceStop: Boolean = true) {
    if (_uiState.value.isOptimizing) return
    val context = getApplication<Application>()
    val selfPkg = context.packageName
    viewModelScope.launch {
      val accessibilityOn =
        withContext(Dispatchers.IO) { PulseCoreAccessibilityService.isEnabled(context) }
      if (!autoLaunchForceStop || !accessibilityOn) {
        _uiState.value = _uiState.value.copy(isOptimizing = true)
      }
      val ignored =
        withContext(Dispatchers.IO) { guardPreferences.getIgnoredForceStopPackages() }
      val includeSystem = _uiState.value.showSystemAppsInRam
      val apps =
        if (_uiState.value.showOptimizeRamScreen && _uiState.value.runningApps.isNotEmpty()) {
          _uiState.value.runningApps
        } else {
          withContext(Dispatchers.IO) {
            optimizer.getRunningBackgroundApps(
              includeSystemApps = includeSystem,
              ignoredPackages = ignored,
            )
          }
        }
      val targetPackages =
        apps
          .filter {
            it.isSelected &&
              !it.isIgnored &&
              it.packageName != selfPkg &&
              it.packageName !in ignored
          }
          .map { it.packageName }
          .distinct()

      val baselineAvailBytes = withContext(Dispatchers.IO) { optimizer.getAvailableRamBytes() }
      val result =
        withContext(Dispatchers.IO) {
          optimizer.optimizeRam(
            source = OptimizationSource.MANUAL,
            ignoredPackages = ignored,
            targetPackages = targetPackages,
          )
        }
      repository.recordOptimization(result)
      val settings = withContext(Dispatchers.IO) { guardPreferences.readSettings() }
      val refreshed =
        withContext(Dispatchers.IO) {
          telemetrySource.readSnapshot(
            settings.ramAlertThresholdPercent,
            settings.batteryTempThresholdCelsius,
          )
        }
      val launchIntent =
        if (autoLaunchForceStop && accessibilityOn && targetPackages.isNotEmpty()) {
          prepareAccessibilityForceStop(
            packages = targetPackages,
            baselineAvailBytes = baselineAvailBytes,
          )
        } else {
          null
        }
      _uiState.value =
        _uiState.value.copy(
          isOptimizing = false,
          showOptimizeRamScreen = false,
          activeTab = PulseTab.DASHBOARD,
          telemetry = refreshed,
          runningApps = apps,
          ignoredPackages = ignored,
          isAccessibilityEnabled = accessibilityOn,
          lastOptimizationResult = result,
        )
      if (launchIntent != null) {
        _launchIntents.tryEmit(launchIntent)
      } else {
        val afterAvailBytes = withContext(Dispatchers.IO) { optimizer.getAvailableRamBytes() }
        val freedBytes = (afterAvailBytes - baselineAvailBytes).coerceAtLeast(0L)
        _events.tryEmit(SystemOptimizer.formatRamFreedSize(freedBytes))
      }
    }
  }

  fun prepareAccessibilityForceStop(
    packages: List<String>,
    baselineAvailBytes: Long = optimizer.getAvailableRamBytes(),
  ): Intent? {
    val selfPkg = getApplication<Application>().packageName
    val ignored = guardPreferences.getIgnoredForceStopPackages()
    val targets =
      packages
        .filter { it.isNotBlank() && it != selfPkg && it !in ignored }
        .distinct()
    if (targets.isEmpty()) return null
    ForceStopAssistantState.enqueuePackages(
      packages = targets,
      mode = AssistantActionMode.FORCE_STOP,
      baselineAvailBytes = baselineAvailBytes,
    )
    return optimizer.buildAppDetailsIntent(targets.first())
  }

  fun toggleGuardService(enabled: Boolean) {
    val context = getApplication<Application>()
    guardPreferences.setGuardEnabled(enabled)
    if (enabled) {
      SystemGuardService.start(context)
      _events.tryEmit("Background Resource Guard started")
    } else {
      SystemGuardService.stop(context)
      _events.tryEmit("Background Resource Guard paused")
    }
    _uiState.value =
      _uiState.value.copy(
        isGuardServiceRunning = enabled,
        guardSettings = guardPreferences.readSettings(),
      )
  }

  fun updateThresholds(ramPercent: Int, tempCelsius: Float) {
    guardPreferences.setRamThreshold(ramPercent)
    guardPreferences.setTempThreshold(tempCelsius)
    _uiState.value = _uiState.value.copy(guardSettings = guardPreferences.readSettings())
  }

  fun triggerThresholdDiagnosticAlert() {
    val context = getApplication<Application>()
    val settings = guardPreferences.readSettings()
    val current = _uiState.value.telemetry
    val eval =
      if (
        ResourceThresholdEvaluator.evaluateAlertCondition(current, settings).hasAnyAlert
      ) {
        ResourceThresholdEvaluator.evaluateAlertCondition(current, settings)
      } else {
        AlertEvaluation(
          shouldAlertRam = true,
          shouldAlertThermal = true,
          ramPercent = maxOf(current.ramPercent, settings.ramAlertThresholdPercent + 2),
          batteryTempCelsius =
            maxOf(current.batteryTempCelsius, settings.batteryTempThresholdCelsius + 1.5f),
        )
      }
    GuardNotificationHelper.sendHighPriorityAlert(context, eval, settings)
    _events.tryEmit("High-priority Guard alert dispatched")
  }

  fun createScheduledTask(
    hour: Int,
    minute: Int,
    actionType: TaskActionType,
    repeatMode: ScheduleRepeatMode,
  ) {
    viewModelScope.launch {
      val cleanTitle = "${actionType.label} (${formatTime(hour, minute)})"
      val entity =
        ScheduledTaskEntity(
          title = cleanTitle,
          hour = hour,
          minute = minute,
          actionType = actionType.name,
          repeatDaily = repeatMode == ScheduleRepeatMode.DAILY,
          repeatMode = repeatMode.name,
          isEnabled = true,
        )
      val id = repository.createTask(entity)
      taskScheduler.scheduleTask(entity.copy(id = id))
      _events.tryEmit("Scheduled ${actionType.label} (${repeatMode.label}) for ${formatTime(hour, minute)}")
    }
  }

  fun toggleScheduledTask(task: ScheduledTaskEntity) {
    viewModelScope.launch {
      val updated = task.copy(isEnabled = !task.isEnabled)
      repository.updateTask(updated)
      if (updated.isEnabled) {
        taskScheduler.scheduleTask(updated)
        _events.tryEmit("Enabled '${updated.title}'")
      } else {
        taskScheduler.cancelTask(updated.id)
        _events.tryEmit("Paused '${updated.title}'")
      }
    }
  }

  fun deleteScheduledTask(task: ScheduledTaskEntity) {
    viewModelScope.launch {
      taskScheduler.cancelTask(task.id)
      repository.deleteTask(task.id)
      _events.tryEmit("Removed '${task.title}'")
    }
  }

  companion object {
    fun formatTime(hour: Int, minute: Int): String =
      "%02d:%02d".format(hour.coerceIn(0, 23), minute.coerceIn(0, 59))
  }
}
