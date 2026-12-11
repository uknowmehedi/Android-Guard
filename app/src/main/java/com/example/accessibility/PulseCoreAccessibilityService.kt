package com.example.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import com.example.MainActivity
import com.example.data.AppDatabase
import com.example.data.GuardPreferences
import com.example.data.PulseCoreRepository
import com.example.model.CacheSortMode
import com.example.model.OptimizationSource
import com.example.model.TaskActionType
import com.example.scheduler.TaskScheduler
import com.example.service.GuardNotificationHelper
import com.example.system.SystemOptimizer
import java.lang.ref.WeakReference
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class AssistantActionMode {
  FORCE_STOP,
  CLEAR_CACHE,
}

data class CompletedCacheBatch(
  val baselineStorageFreeBytes: Long,
  val ownFreedBytes: Long,
  val preCacheByPackage: Map<String, Long>,
  val skippedPackages: Set<String>,
)

object ForceStopAssistantState {
  private val _pendingPackages = MutableStateFlow<List<String>>(emptyList())
  val pendingPackages: StateFlow<List<String>> = _pendingPackages.asStateFlow()

  private val _actionMode = MutableStateFlow(AssistantActionMode.FORCE_STOP)
  val actionMode: StateFlow<AssistantActionMode> = _actionMode.asStateFlow()

  private val _completedCount = MutableStateFlow(0)
  val completedCount: StateFlow<Int> = _completedCount.asStateFlow()

  private val _skippedCount = MutableStateFlow(0)
  val skippedCount: StateFlow<Int> = _skippedCount.asStateFlow()

  private val _lastProcessedPackage = MutableStateFlow<String?>(null)
  val lastProcessedPackage: StateFlow<String?> = _lastProcessedPackage.asStateFlow()

  private var ramBatchActive: Boolean = false
  private var ramBaselineAvailBytes: Long = 0L
  private var forceStopBatchCompleted: Boolean = false

  private var cacheBatchActive: Boolean = false
  private var cacheBaselineFreeBytes: Long = 0L
  private var cacheOwnFreedBytes: Long = 0L
  private var cachePreBytesMap: Map<String, Long> = emptyMap()
  private val cacheSkippedSet: MutableSet<String> = mutableSetOf()
  private var cacheBatchCompleted: Boolean = false
  private var followUpForceStopPending: Boolean = false
  private var followUpTaskTitle: String = "Scheduled Optimization"
  private var followUpTaskId: Long = -1L

  fun enqueuePackages(
    packages: List<String>,
    mode: AssistantActionMode = AssistantActionMode.FORCE_STOP,
    baselineAvailBytes: Long = 0L,
    baselineStorageFreeBytes: Long = 0L,
    ownFreedBytes: Long = 0L,
    preCacheByPackage: Map<String, Long> = emptyMap(),
    followUpForceStop: Boolean = false,
    scheduledTaskId: Long = -1L,
    scheduledTaskTitle: String = "Scheduled Optimization",
  ) {
    _actionMode.value = mode
    val distinct = packages.distinct()
    _pendingPackages.value = distinct
    _completedCount.value = 0
    _skippedCount.value = 0
    if (mode == AssistantActionMode.FORCE_STOP && distinct.isNotEmpty()) {
      ramBaselineAvailBytes = baselineAvailBytes.coerceAtLeast(0L)
      ramBatchActive = true
      forceStopBatchCompleted = false
      followUpForceStopPending = false
      cacheBatchActive = false
      cacheBatchCompleted = false
    } else if (mode == AssistantActionMode.CLEAR_CACHE && distinct.isNotEmpty()) {
      cacheBaselineFreeBytes = baselineStorageFreeBytes.coerceAtLeast(0L)
      cacheOwnFreedBytes = ownFreedBytes.coerceAtLeast(0L)
      cachePreBytesMap = preCacheByPackage
      cacheSkippedSet.clear()
      cacheBatchActive = true
      cacheBatchCompleted = false
      followUpForceStopPending = followUpForceStop
      followUpTaskId = scheduledTaskId
      followUpTaskTitle = scheduledTaskTitle
      ramBatchActive = false
      forceStopBatchCompleted = false
    } else {
      ramBatchActive = false
      forceStopBatchCompleted = false
      followUpForceStopPending = false
      cacheBatchActive = false
      cacheBatchCompleted = false
    }
  }

  fun startFollowUpForceStop(packages: List<String>, baselineAvailBytes: Long) {
    val distinct = packages.distinct()
    if (distinct.isEmpty()) return
    _actionMode.value = AssistantActionMode.FORCE_STOP
    _pendingPackages.value = distinct
    _completedCount.value = 0
    _skippedCount.value = 0
    ramBaselineAvailBytes = baselineAvailBytes.coerceAtLeast(0L)
    ramBatchActive = true
    forceStopBatchCompleted = false
    followUpForceStopPending = false
  }

  fun consumeFollowUpForceStop(): Boolean {
    val requested = followUpForceStopPending
    followUpForceStopPending = false
    return requested
  }

  fun followUpTaskMeta(): Pair<Long, String> = followUpTaskId to followUpTaskTitle

  fun armSystemCacheBatch(baselineStorageFreeBytes: Long, ownFreedBytes: Long) {
    cacheBaselineFreeBytes = baselineStorageFreeBytes.coerceAtLeast(0L)
    cacheOwnFreedBytes = ownFreedBytes.coerceAtLeast(0L)
    cachePreBytesMap = emptyMap()
    cacheSkippedSet.clear()
    cacheBatchActive = true
    cacheBatchCompleted = true
  }

  fun currentTarget(): String? = _pendingPackages.value.firstOrNull()

  fun markCurrentCompleted(): String? {
    val current = _pendingPackages.value
    if (current.isEmpty()) return null
    val finished = current.first()
    _lastProcessedPackage.value = finished
    _completedCount.value = _completedCount.value + 1
    val remaining = current.drop(1)
    _pendingPackages.value = remaining
    if (remaining.isEmpty()) {
      if (ramBatchActive && _actionMode.value == AssistantActionMode.FORCE_STOP) {
        ramBatchActive = false
        forceStopBatchCompleted = true
      }
      if (cacheBatchActive && _actionMode.value == AssistantActionMode.CLEAR_CACHE) {
        cacheBatchActive = false
        cacheBatchCompleted = true
      }
    }
    return remaining.firstOrNull()
  }

  fun markCurrentSkipped(): String? {
    val current = _pendingPackages.value
    if (current.isEmpty()) return null
    val skipped = current.first()
    _lastProcessedPackage.value = skipped
    _skippedCount.value = _skippedCount.value + 1
    if (cacheBatchActive && _actionMode.value == AssistantActionMode.CLEAR_CACHE) {
      cacheSkippedSet.add(skipped)
    }
    val remaining = current.drop(1)
    _pendingPackages.value = remaining
    if (remaining.isEmpty()) {
      if (ramBatchActive && _actionMode.value == AssistantActionMode.FORCE_STOP) {
        ramBatchActive = false
        forceStopBatchCompleted = true
      }
      if (cacheBatchActive && _actionMode.value == AssistantActionMode.CLEAR_CACHE) {
        cacheBatchActive = false
        cacheBatchCompleted = true
      }
    }
    return remaining.firstOrNull()
  }

  fun consumeCompletedRamBaselineBytes(): Long? {
    if (!forceStopBatchCompleted) return null
    forceStopBatchCompleted = false
    return ramBaselineAvailBytes
  }

  fun consumeCompletedCacheBatch(): CompletedCacheBatch? {
    if (!cacheBatchCompleted) return null
    cacheBatchCompleted = false
    val batch =
      CompletedCacheBatch(
        baselineStorageFreeBytes = cacheBaselineFreeBytes,
        ownFreedBytes = cacheOwnFreedBytes,
        preCacheByPackage = cachePreBytesMap,
        skippedPackages = cacheSkippedSet.toSet(),
      )
    cachePreBytesMap = emptyMap()
    cacheSkippedSet.clear()
    return batch
  }

  fun clearQueue() {
    _pendingPackages.value = emptyList()
    ramBatchActive = false
    forceStopBatchCompleted = false
    followUpForceStopPending = false
    cacheBatchActive = false
    cacheBatchCompleted = false
    cachePreBytesMap = emptyMap()
    cacheSkippedSet.clear()
  }
}

class PulseCoreAccessibilityService : AccessibilityService() {

  private var clickedForceStopForCurrentPackage = false
  private var openedStorageForCurrentPackage = false
  private var lastCompletedWindowId: Int = -1
  private var lastActivePackageWindowId: Int = -1
  private var scrolledAttemptsForCurrentPackage: Int = 0
  private var awaitingNewWindowAfterLaunch = false
  private var lastLaunchElapsedMs: Long = 0L

  private val mainHandler = Handler(Looper.getMainLooper())
  private var watchdogPackage: String? = null
  private var watchdogRunnable: Runnable? = null
  private var followUpRamRunnable: Runnable? = null

  override fun onServiceConnected() {
    super.onServiceConnected()
    activeInstance = WeakReference(this)
    _serviceConnected.value = true
  }

  override fun onAccessibilityEvent(event: AccessibilityEvent?) {
    if (event == null) return
    val targetPackage =
      ForceStopAssistantState.currentTarget()
        ?: run {
          cancelWatchdog()
          resetTransientState()
          return
        }

    // Never run automated Settings actions against our own app package
    if (targetPackage == packageName) {
      skipStalledPackageAndContinue()
      return
    }

    // Arm per-app stall watchdog (5s for Force Stop and Clear Cache)
    if (watchdogPackage != targetPackage) {
      armWatchdog(targetPackage)
    }

    val eventPkg = event.packageName?.toString().orEmpty()
    if (eventPkg.isEmpty() || eventPkg == packageName || eventPkg == "com.android.systemui") {
      return
    }

    val root = rootInActiveWindow ?: return
    if (root.packageName?.toString() == packageName) return

    if (awaitingNewWindowAfterLaunch) {
      val elapsed = android.os.SystemClock.elapsedRealtime() - lastLaunchElapsedMs
      val movedToNewWindow =
        event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
          root.windowId != lastCompletedWindowId &&
          root.windowId != lastActivePackageWindowId
      if (movedToNewWindow || elapsed >= LAUNCH_TRANSITION_SETTLE_MS) {
        awaitingNewWindowAfterLaunch = false
      } else {
        return
      }
    }

    when (ForceStopAssistantState.actionMode.value) {
      AssistantActionMode.FORCE_STOP -> handleForceStopEvent(root)
      AssistantActionMode.CLEAR_CACHE -> handleClearCacheEvent(root)
    }
  }

  internal fun armWatchdog(targetPackage: String) {
    cancelWatchdog()
    watchdogPackage = targetPackage
    val runnable = Runnable {
      val stillCurrent = ForceStopAssistantState.currentTarget()
      if (stillCurrent == targetPackage) {
        skipStalledPackageAndContinue()
      }
    }
    watchdogRunnable = runnable
    val timeoutMs = timeoutForMode(ForceStopAssistantState.actionMode.value)
    mainHandler.postDelayed(runnable, timeoutMs)
  }

  internal fun cancelWatchdog() {
    watchdogRunnable?.let { mainHandler.removeCallbacks(it) }
    watchdogRunnable = null
    watchdogPackage = null
  }

  internal fun skipStalledPackageAndContinue() {
    resetTransientState()
    val nextPackage = ForceStopAssistantState.markCurrentSkipped()
    launchNextOrReturn(nextPackage)
  }

  private fun resetTransientState() {
    clickedForceStopForCurrentPackage = false
    openedStorageForCurrentPackage = false
    lastCompletedWindowId = -1
    lastActivePackageWindowId = -1
    scrolledAttemptsForCurrentPackage = 0
    awaitingNewWindowAfterLaunch = false
  }

  private fun handleForceStopEvent(root: AccessibilityNodeInfo) {
    if (isSelfAppInfoScreen(root)) {
      skipStalledPackageAndContinue()
      return
    }
    if (root.windowId == lastCompletedWindowId) return

    if (clickedForceStopForCurrentPackage) {
      val confirmNode = findConfirmButton(root)
      if (confirmNode != null && confirmNode.isEnabled) {
        val confirmTarget =
          if (confirmNode.isClickable) confirmNode else findClickableAncestor(confirmNode)
        if (confirmTarget != null && confirmTarget.isEnabled) {
          confirmTarget.performAction(AccessibilityNodeInfo.ACTION_CLICK)
          clickedForceStopForCurrentPackage = false
          lastCompletedWindowId = root.windowId
          advanceQueueOrReturn()
          return
        }
      }
      val currentForceStop = findForceStopButton(root)
      if (currentForceStop != null && !currentForceStop.isEnabled) {
        clickedForceStopForCurrentPackage = false
        lastCompletedWindowId = root.windowId
        advanceQueueOrReturn()
        return
      }
    }

    val forceStopButton = findForceStopButton(root)
    if (forceStopButton != null) {
      val clickTarget =
        if (forceStopButton.isClickable) forceStopButton else findClickableAncestor(forceStopButton)
      if (forceStopButton.isEnabled && clickTarget != null && clickTarget.isEnabled) {
        clickedForceStopForCurrentPackage = true
        lastActivePackageWindowId = root.windowId
        clickTarget.performAction(AccessibilityNodeInfo.ACTION_CLICK)
      } else {
        clickedForceStopForCurrentPackage = false
        lastCompletedWindowId = root.windowId
        advanceQueueOrReturn()
      }
    }
  }

  private fun handleClearCacheEvent(root: AccessibilityNodeInfo) {
    if (root.windowId == lastCompletedWindowId && findStorageEntryNode(root) == null) {
      return
    }

    val clearCacheBtn = findClearCacheButton(root)
    if (clearCacheBtn != null) {
      if (clearCacheBtn.isEnabled) {
        val target =
          if (clearCacheBtn.isClickable) clearCacheBtn else findClickableAncestor(clearCacheBtn)
        target?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
      }
      openedStorageForCurrentPackage = false
      scrolledAttemptsForCurrentPackage = 0
      lastCompletedWindowId = root.windowId
      advanceQueueOrReturn()
      return
    }

    val storageRow = findStorageEntryNode(root)
    if (storageRow != null) {
      if (!openedStorageForCurrentPackage || root.windowId != lastCompletedWindowId) {
        openedStorageForCurrentPackage = true
        lastCompletedWindowId = -1
        lastActivePackageWindowId = root.windowId
        storageRow.performAction(AccessibilityNodeInfo.ACTION_CLICK)
      }
      return
    }

    if (!openedStorageForCurrentPackage && scrolledAttemptsForCurrentPackage < 2) {
      val scrollable = findScrollableNode(root)
      if (scrollable != null) {
        scrolledAttemptsForCurrentPackage++
        scrollable.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
      }
    }
  }

  private fun advanceQueueOrReturn() {
    val nextPackage = ForceStopAssistantState.markCurrentCompleted()
    launchNextOrReturn(nextPackage)
  }

  private fun launchNextOrReturn(nextPackage: String?) {
    cancelWatchdog()
    var resolvedNext = nextPackage
    while (resolvedNext != null && resolvedNext == packageName) {
      resolvedNext = ForceStopAssistantState.markCurrentSkipped()
    }
    if (resolvedNext != null) {
      clickedForceStopForCurrentPackage = false
      openedStorageForCurrentPackage = false
      scrolledAttemptsForCurrentPackage = 0
      awaitingNewWindowAfterLaunch = true
      lastLaunchElapsedMs = android.os.SystemClock.elapsedRealtime()
      armWatchdog(resolvedNext)
      val nextIntent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
          data = Uri.fromParts("package", resolvedNext, null)
          addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
      runCatching { startActivity(nextIntent) }
    } else {
      val followUpRequested = ForceStopAssistantState.consumeFollowUpForceStop()
      val (taskId, taskTitle) = ForceStopAssistantState.followUpTaskMeta()
      if (followUpRequested) {
        scheduleDelayedFollowUpRam(taskId, taskTitle)
      }
      resetTransientState()
      val returnIntent =
        Intent(applicationContext, MainActivity::class.java).apply {
          addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or
              Intent.FLAG_ACTIVITY_CLEAR_TOP or
              Intent.FLAG_ACTIVITY_SINGLE_TOP
          )
        }
      runCatching { startActivity(returnIntent) }
    }
  }

  internal fun scheduleDelayedFollowUpRam(
    taskId: Long = -1L,
    taskTitle: String = "Scheduled Optimization",
  ) {
    cancelFollowUpRam()
    val runnable = Runnable {
      followUpRamRunnable = null
      executeFollowUpRamPhase(taskId, taskTitle)
    }
    followUpRamRunnable = runnable
    mainHandler.postDelayed(runnable, FOLLOW_UP_RAM_DELAY_MS)
  }

  internal fun cancelFollowUpRam() {
    followUpRamRunnable?.let { mainHandler.removeCallbacks(it) }
    followUpRamRunnable = null
  }

  private fun executeFollowUpRamPhase(taskId: Long, taskTitle: String) {
    val appContext = applicationContext
    val optimizer = SystemOptimizer(appContext)
    val ignoredPackages = GuardPreferences(appContext).getIgnoredForceStopPackages()
    val baselineRamBytes = optimizer.getAvailableRamBytes()
    val ramTargets =
      optimizer
        .getRunningBackgroundApps(includeSystemApps = false, ignoredPackages = ignoredPackages)
        .filter { !it.isIgnored && it.packageName.isNotBlank() && it.packageName != packageName }
        .map { it.packageName }
        .distinct()

    CoroutineScope(Dispatchers.IO).launch {
      val ramResult = optimizer.optimizeRam(OptimizationSource.SCHEDULED, ignoredPackages = ignoredPackages)
      runCatching {
        val db = AppDatabase.getInstance(appContext)
        PulseCoreRepository(db.pulseCoreDao()).recordOptimization(ramResult)
      }
      GuardNotificationHelper.sendScheduledTaskNotification(
        context = appContext,
        taskTitle = taskTitle,
        summary = "${TaskActionType.RAM_AND_CACHE.label}: ${ramResult.processesStopped} processes trimmed",
      )
    }

    if (ramTargets.isNotEmpty()) {
      resetTransientState()
      ForceStopAssistantState.startFollowUpForceStop(
        packages = ramTargets,
        baselineAvailBytes = baselineRamBytes,
      )
      val firstRamTarget = ramTargets.first()
      awaitingNewWindowAfterLaunch = true
      lastLaunchElapsedMs = android.os.SystemClock.elapsedRealtime()
      armWatchdog(firstRamTarget)
      runCatching { startActivity(optimizer.buildAppDetailsIntent(firstRamTarget)) }
    }
  }

  private fun findStorageEntryNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
    val matchedNode =
      findFirstNodeMatching(root) { text -> isStorageEntryLabel(text) } ?: return null
    val clickable = findClickableAncestor(matchedNode)
    return if (clickable != null && clickable.isEnabled) clickable else null
  }

  private fun findClearCacheButton(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
    val byId =
      listOf(
          "com.android.settings:id/button2",
          "com.android.settings:id/right_button",
          "com.android.settings:id/clear_cache_button",
          "com.oplus.appdetail:id/button2",
        )
        .firstNotNullOfOrNull { id ->
          root.findAccessibilityNodeInfosByViewId(id).firstOrNull { node ->
            val label = node.text?.toString().orEmpty()
            isClearCacheLabel(label)
          }
        }
    if (byId != null) return byId

    val matchedNode =
      findFirstNodeMatching(root) { text -> isClearCacheLabel(text) } ?: return null
    return if (matchedNode.isClickable) matchedNode else findClickableAncestor(matchedNode)
  }

  private fun findFirstNodeMatching(
    root: AccessibilityNodeInfo,
    predicate: (String) -> Boolean,
  ): AccessibilityNodeInfo? {
    val queue = ArrayDeque<AccessibilityNodeInfo>()
    queue.add(root)
    while (queue.isNotEmpty()) {
      val current = queue.removeFirst()
      val text = current.text?.toString().orEmpty()
      val desc = current.contentDescription?.toString().orEmpty()
      if ((text.isNotBlank() && predicate(text)) || (desc.isNotBlank() && predicate(desc))) {
        return current
      }
      for (i in 0 until current.childCount) {
        current.getChild(i)?.let { queue.add(it) }
      }
    }
    return null
  }

  private fun findScrollableNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
    val queue = ArrayDeque<AccessibilityNodeInfo>()
    queue.add(root)
    while (queue.isNotEmpty()) {
      val current = queue.removeFirst()
      if (current.isScrollable) return current
      for (i in 0 until current.childCount) {
        current.getChild(i)?.let { queue.add(it) }
      }
    }
    return null
  }

  private fun findClickableAncestor(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
    var current = node
    var depth = 0
    while (current != null && depth < 6) {
      if (current.isClickable) return current
      current = current.parent
      depth++
    }
    return null
  }

  private fun findForceStopButton(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
    val byId =
      listOf(
          "com.android.settings:id/right_button",
          "com.android.settings:id/button2",
          "com.android.settings:id/button3",
          "com.oplus.appdetail:id/button2",
        )
        .firstNotNullOfOrNull { id ->
          root.findAccessibilityNodeInfosByViewId(id).firstOrNull { node ->
            val label = node.text?.toString().orEmpty()
            isForceStopLabel(label)
          }
        }
    if (byId != null) return byId

    val matchedNode =
      findFirstNodeMatching(root) { text -> isForceStopLabel(text) } ?: return null
    return if (matchedNode.isClickable) matchedNode else findClickableAncestor(matchedNode) ?: matchedNode
  }

  private fun findConfirmButton(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
    val positiveById = root.findAccessibilityNodeInfosByViewId("android:id/button1").firstOrNull()
    if (positiveById != null) return positiveById

    val confirmLabels = listOf("Force stop", "OK", "ঠিক আছে", "ফোর্স স্টপ")
    for (text in confirmLabels) {
      val matches = root.findAccessibilityNodeInfosByText(text)
      val candidate =
        matches.firstOrNull { it.isClickable && it.isEnabled }
          ?: matches.firstOrNull()?.let { findClickableAncestor(it) }
      if (candidate != null && candidate.isEnabled) return candidate
    }
    return null
  }

  override fun onInterrupt() {
    cancelWatchdog()
    cancelFollowUpRam()
    resetTransientState()
  }

  override fun onDestroy() {
    cancelWatchdog()
    cancelFollowUpRam()
    if (activeInstance?.get() === this) {
      activeInstance = null
    }
    _serviceConnected.value = false
    super.onDestroy()
  }

  private fun isSelfAppInfoScreen(root: AccessibilityNodeInfo): Boolean {
    val appLabel = runCatching { getString(com.example.R.string.app_name) }.getOrNull().orEmpty()
    val matchNode =
      findFirstNodeMatching(root) { text ->
        val trimmed = text.trim()
        trimmed.equals(packageName, ignoreCase = true) ||
          (appLabel.isNotBlank() && trimmed.equals(appLabel, ignoreCase = true))
      }
    return matchNode != null
  }

  private fun startQueuedPackageFromService(targetPackage: String) {
    if (targetPackage == packageName) {
      skipStalledPackageAndContinue()
      return
    }
    resetTransientState()
    awaitingNewWindowAfterLaunch = true
    lastLaunchElapsedMs = android.os.SystemClock.elapsedRealtime()
    armWatchdog(targetPackage)
    val intent =
      Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
        data = Uri.fromParts("package", targetPackage, null)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
      }
    runCatching { startActivity(intent) }
  }

  companion object {
    const val FORCE_STOP_STALL_TIMEOUT_MS = 5_000L
    const val CLEAR_CACHE_STALL_TIMEOUT_MS = 5_000L
    const val STALL_TIMEOUT_MS = CLEAR_CACHE_STALL_TIMEOUT_MS
    const val FOLLOW_UP_RAM_DELAY_MS = 10_000L
    private const val LAUNCH_TRANSITION_SETTLE_MS = 600L

    private var activeInstance: WeakReference<PulseCoreAccessibilityService>? = null

    fun timeoutForMode(mode: AssistantActionMode): Long =
      when (mode) {
        AssistantActionMode.FORCE_STOP -> FORCE_STOP_STALL_TIMEOUT_MS
        AssistantActionMode.CLEAR_CACHE -> CLEAR_CACHE_STALL_TIMEOUT_MS
      }

    fun startScheduledAutomation(
      context: Context,
      actionType: TaskActionType,
      ownCacheFreedBytes: Long = 0L,
      taskId: Long = -1L,
      taskTitle: String = "Scheduled Optimization",
    ): Boolean {
      if (!isEnabled(context)) return false
      val optimizer = SystemOptimizer(context)
      val selfPkg = context.packageName

      val firstTargetToLaunch: String? =
        when (actionType) {
          TaskActionType.CACHE_CLEAN,
          TaskActionType.RAM_AND_CACHE -> {
            val baselineStorage = optimizer.getAvailableStorageBytes()
            val cacheApps =
              SystemOptimizer.sortAppCaches(
                  optimizer.getInstalledAppsCacheInfo(includeSystemApps = true),
                  CacheSortMode.CACHE_DESC,
                )
                .filter { it.packageName != selfPkg }
            if (cacheApps.isNotEmpty()) {
              ForceStopAssistantState.enqueuePackages(
                packages = cacheApps.map { it.packageName },
                mode = AssistantActionMode.CLEAR_CACHE,
                baselineStorageFreeBytes = baselineStorage,
                ownFreedBytes = ownCacheFreedBytes,
                preCacheByPackage = cacheApps.associate { it.packageName to it.cacheBytes },
                followUpForceStop = actionType == TaskActionType.RAM_AND_CACHE,
                scheduledTaskId = taskId,
                scheduledTaskTitle = taskTitle,
              )
              cacheApps.first().packageName
            } else if (actionType == TaskActionType.RAM_AND_CACHE) {
              ForceStopAssistantState.armSystemCacheBatch(
                baselineStorageFreeBytes = baselineStorage,
                ownFreedBytes = ownCacheFreedBytes,
              )
              // Clear Cache finished immediately (no >=100KB third-party app caches); schedule RAM Optimize 10s later
              TaskScheduler(context).scheduleFollowUpRamOptimize(
                taskId = taskId,
                taskTitle = taskTitle,
                delayMs = FOLLOW_UP_RAM_DELAY_MS,
              )
              return true
            } else {
              null
            }
          }
          TaskActionType.RAM_OPTIMIZE -> {
            val ignoredPackages = GuardPreferences(context).getIgnoredForceStopPackages()
            val baselineRam = optimizer.getAvailableRamBytes()
            val ramApps =
              optimizer
                .getRunningBackgroundApps(includeSystemApps = false, ignoredPackages = ignoredPackages)
                .filter { !it.isIgnored && it.packageName.isNotBlank() && it.packageName != selfPkg }
                .map { it.packageName }
                .distinct()
            if (ramApps.isNotEmpty()) {
              ForceStopAssistantState.enqueuePackages(
                packages = ramApps,
                mode = AssistantActionMode.FORCE_STOP,
                baselineAvailBytes = baselineRam,
              )
              ramApps.first()
            } else {
              null
            }
          }
        }

      if (firstTargetToLaunch != null) {
        Handler(Looper.getMainLooper()).post {
          val service = activeInstance?.get()
          if (service != null) {
            service.startQueuedPackageFromService(firstTargetToLaunch)
          } else {
            runCatching { context.startActivity(optimizer.buildAppDetailsIntent(firstTargetToLaunch)) }
          }
        }
        return true
      }
      return false
    }

    private val _serviceConnected = MutableStateFlow(false)
    val serviceConnected: StateFlow<Boolean> = _serviceConnected.asStateFlow()

    fun isForceStopLabel(raw: String): Boolean {
      val label = raw.trim().lowercase(Locale.ROOT)
      if (label.isEmpty()) return false
      return label == "force stop" ||
        label == "force-stop" ||
        label == "force close" ||
        label.contains("force stop") ||
        label.contains("ফোর্স স্টপ")
    }

    fun isStorageEntryLabel(raw: String): Boolean {
      val label = raw.trim().lowercase(Locale.ROOT)
      if (label.isEmpty() || label.contains("clear") || label.contains("delete")) return false
      return label == "storage usage" ||
        label == "storage & cache" ||
        label == "storage and cache" ||
        label == "storage" ||
        label == "internal storage" ||
        label == "স্টোরেজ ব্যবহার" ||
        label == "স্টোরেজ ও ক্যাশ" ||
        label == "স্টোরেজ"
    }

    fun isClearCacheLabel(raw: String): Boolean {
      val label = raw.trim().lowercase(Locale.ROOT)
      if (label.isEmpty()) return false
      if (label.contains("data") || label.contains("storage") || label.contains("default")) {
        return false
      }
      return label == "clear cache" ||
        label.contains("clear cache") ||
        label.contains("ক্যাশ সাফ") ||
        label.contains("ক্যাশ ক্লিয়ার") ||
        label.contains("ক্যাশ মুছুন")
    }

    fun isEnabled(context: Context): Boolean {
      if (_serviceConnected.value) return true
      val expectedComponent = ComponentName(context, PulseCoreAccessibilityService::class.java)
      val enabledServices =
        Settings.Secure.getString(
          context.contentResolver,
          Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        )
      if (!enabledServices.isNullOrBlank()) {
        val colonList = enabledServices.split(':')
        if (
          colonList.any {
            ComponentName.unflattenFromString(it) == expectedComponent ||
              it.contains(PulseCoreAccessibilityService::class.java.name)
          }
        ) {
          return true
        }
      }
      val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
      val running =
        am?.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
          ?: emptyList()
      return running.any { it.resolveInfo?.serviceInfo?.name == PulseCoreAccessibilityService::class.java.name }
    }
  }
}
