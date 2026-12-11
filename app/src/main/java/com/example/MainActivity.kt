package com.example

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.service.GuardNotificationHelper
import com.example.ui.PulseCoreViewModel
import com.example.ui.PulseTab
import com.example.ui.screens.ClearCacheScreen
import com.example.ui.screens.DashboardScreen
import com.example.ui.screens.GuardPermissionsScreen
import com.example.ui.screens.IgnoreListScreen
import com.example.ui.screens.OptimizeRamScreen
import com.example.ui.screens.ScheduleScreen
import com.example.ui.theme.PulseCoreTheme

class MainActivity : ComponentActivity() {

  private val viewModel: PulseCoreViewModel by viewModels()

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    handleAlertIntent(intent)

    setContent {
      PulseCoreTheme {
        PulseCoreRoot(viewModel = viewModel)
      }
    }
  }

  override fun onResume() {
    super.onResume()
    viewModel.setForegroundActive(true)
    viewModel.refreshEnvironmentState()
  }

  override fun onPause() {
    viewModel.setForegroundActive(false)
    super.onPause()
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    handleAlertIntent(intent)
  }

  private fun handleAlertIntent(intent: Intent?) {
    if (intent?.action == GuardNotificationHelper.ACTION_OPTIMIZE_FROM_ALERT) {
      viewModel.closeClearCacheScreen()
      viewModel.closeIgnoreListScreen()
      viewModel.closeOptimizeRamScreen()
      viewModel.selectTab(PulseTab.DASHBOARD)
    }
  }
}

@Composable
fun PulseCoreRoot(viewModel: PulseCoreViewModel) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val scheduledTasks by viewModel.scheduledTasks.collectAsStateWithLifecycle()
  val snackbarHostState = remember { SnackbarHostState() }
  val context = LocalContext.current

  val notificationPermissionLauncher =
    rememberLauncherForActivityResult(
      contract = ActivityResultContracts.RequestPermission(),
      onResult = { granted ->
        viewModel.refreshEnvironmentState()
        if (granted && !uiState.isGuardServiceRunning) {
          viewModel.toggleGuardService(true)
        }
      },
    )

  LaunchedEffect(Unit) {
    viewModel.events.collect { message ->
      snackbarHostState.showSnackbar(message)
    }
  }

  LaunchedEffect(Unit) {
    viewModel.launchIntents.collect { intent ->
      runCatching { context.startActivity(intent) }
    }
  }

  if (
    !uiState.showClearCacheScreen &&
      !uiState.showOptimizeRamScreen &&
      !uiState.showIgnoreListScreen &&
      uiState.activeTab != PulseTab.DASHBOARD
  ) {
    BackHandler { viewModel.selectTab(PulseTab.DASHBOARD) }
  }

  val handleToggleGuard: (Boolean) -> Unit = { enable ->
    if (enable && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !uiState.hasNotificationPermission) {
      notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    viewModel.toggleGuardService(enable)
  }

  val navItems =
    listOf(
      Triple(PulseTab.DASHBOARD, stringResource(R.string.nav_dashboard), Icons.Filled.Dashboard to Icons.Outlined.Dashboard),
      Triple(PulseTab.SCHEDULE, stringResource(R.string.nav_schedule), Icons.Filled.Schedule to Icons.Outlined.Schedule),
      Triple(PulseTab.GUARD, stringResource(R.string.nav_guard), Icons.Filled.Shield to Icons.Outlined.Shield),
    )

  val screenKey =
    when {
      uiState.showClearCacheScreen -> "clear_cache"
      uiState.showIgnoreListScreen -> "ignore_list"
      uiState.showOptimizeRamScreen -> "optimize_ram"
      else -> "main_tabs"
    }

  AnimatedContent(
    targetState = screenKey,
    transitionSpec = {
      fadeIn(animationSpec = tween(180)) togetherWith fadeOut(animationSpec = tween(140))
    },
    label = "root_screen_transition",
    modifier = Modifier.fillMaxSize(),
  ) { currentScreen ->
    when (currentScreen) {
      "clear_cache" ->
        ClearCacheScreen(
          uiState = uiState,
          onBack = { viewModel.closeClearCacheScreen() },
          onToggleAppSelection = { pkg -> viewModel.toggleAppCacheSelection(pkg) },
          onToggleCheckAll = { viewModel.toggleCheckAllApps() },
          onSelectSortMode = { mode -> viewModel.setCacheSortMode(mode) },
          onClearSelectedWithAccessibility = {
            viewModel.startAccessibilityCacheClear()
          },
          onClearViaSystemCleaner = {
            viewModel.startSystemCacheCleaner()
          },
          onOpenAccessibilitySettings = {
            runCatching {
              context.startActivity(
                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                  addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
              )
            }
          },
          onGrantUsageAccess = {
            runCatching { context.startActivity(viewModel.buildUsageAccessSettingsIntent()) }
          },
          onToggleShowSystemApps = { viewModel.toggleShowSystemAppsInCache() },
          snackbarHostState = snackbarHostState,
        )
      "ignore_list" ->
        IgnoreListScreen(
          uiState = uiState,
          onBack = { viewModel.closeIgnoreListScreen() },
          onToggleIgnoreApp = { pkg -> viewModel.toggleIgnoreForceStopApp(pkg) },
          onClearAllIgnored = { viewModel.clearAllIgnoredForceStopApps() },
          onToggleShowSystemApps = { viewModel.toggleShowSystemAppsInRam() },
        )
      "optimize_ram" ->
        OptimizeRamScreen(
          uiState = uiState,
          onBack = { viewModel.closeOptimizeRamScreen() },
          onToggleAppSelection = { pkg -> viewModel.toggleRamAppSelection(pkg) },
          onToggleCheckAll = { viewModel.toggleCheckAllRamApps() },
          onToggleIgnoreApp = { pkg -> viewModel.toggleIgnoreForceStopApp(pkg) },
          onOpenIgnoreList = { viewModel.openIgnoreListScreen() },
          onForceStopSelected = { autoLaunch -> viewModel.optimizeRam(autoLaunchForceStop = autoLaunch) },
          onOpenAccessibilitySettings = {
            runCatching {
              context.startActivity(
                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                  addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
              )
            }
          },
          onGrantUsageAccess = {
            runCatching { context.startActivity(viewModel.buildUsageAccessSettingsIntent()) }
          },
          onToggleShowSystemApps = { viewModel.toggleShowSystemAppsInRam() },
          snackbarHostState = snackbarHostState,
        )
      else -> {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavRail = maxWidth >= 700.dp
        val isWideGrid = maxWidth >= 640.dp

        Scaffold(
          modifier = Modifier.fillMaxSize(),
          containerColor = MaterialTheme.colorScheme.background,
          contentWindowInsets = WindowInsets.safeDrawing,
          snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
      bottomBar = {
        if (!useNavRail) {
          NavigationBar {
            navItems.forEach { (tab, label, icons) ->
              val selected = uiState.activeTab == tab
              NavigationBarItem(
                selected = selected,
                onClick = { viewModel.selectTab(tab) },
                icon = {
                  Icon(
                    imageVector = if (selected) icons.first else icons.second,
                    contentDescription = label,
                  )
                },
                label = { Text(text = label, maxLines = 1) },
                modifier = Modifier.testTag("nav_${tab.name.lowercase()}"),
              )
            }
          }
        }
      },
    ) { innerPadding ->
      Row(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
        if (useNavRail) {
          NavigationRail {
            navItems.forEach { (tab, label, icons) ->
              val selected = uiState.activeTab == tab
              NavigationRailItem(
                selected = selected,
                onClick = { viewModel.selectTab(tab) },
                icon = {
                  Icon(
                    imageVector = if (selected) icons.first else icons.second,
                    contentDescription = label,
                  )
                },
                label = { Text(text = label, maxLines = 1) },
                modifier = Modifier.testTag("nav_${tab.name.lowercase()}"),
              )
            }
          }
        }

        Box(
          modifier = Modifier.fillMaxSize(),
          contentAlignment = Alignment.TopCenter,
        ) {
          val contentModifier = Modifier.widthIn(max = 900.dp)
          when (uiState.activeTab) {
            PulseTab.DASHBOARD ->
              DashboardScreen(
                uiState = uiState,
                onQuickOptimizeRam = { viewModel.openOptimizeRamScreen() },
                onQuickClearCache = { viewModel.openClearCacheScreen() },
                isWideLayout = isWideGrid,
                modifier = contentModifier,
              )
            PulseTab.SCHEDULE ->
              ScheduleScreen(
                tasks = scheduledTasks,
                onCreateTask = { hour, minute, action, repeatMode ->
                  viewModel.createScheduledTask(hour, minute, action, repeatMode)
                },
                onToggleTask = { viewModel.toggleScheduledTask(it) },
                onDeleteTask = { viewModel.deleteScheduledTask(it) },
                modifier = contentModifier,
              )
            PulseTab.GUARD ->
              GuardPermissionsScreen(
                uiState = uiState,
                onToggleGuard = handleToggleGuard,
                onThresholdsChange = { ram, temp -> viewModel.updateThresholds(ram, temp) },
                onSendTestAlert = {
                  if (
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                      !uiState.hasNotificationPermission
                  ) {
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                  } else {
                    viewModel.triggerThresholdDiagnosticAlert()
                  }
                },
                onOpenAccessibilitySettings = {
                  runCatching {
                    context.startActivity(
                      Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                      }
                    )
                  }
                },
                onRequestNotificationPermission = {
                  if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                  }
                },
                onOpenExactAlarmSettings = {
                  if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    runCatching {
                      context.startActivity(
                        Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                          data = Uri.fromParts("package", context.packageName, null)
                          addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                      )
                    }
                  }
                },
                onOpenUsageAccessSettings = {
                  runCatching { context.startActivity(viewModel.buildUsageAccessSettingsIntent()) }
                },
                modifier = contentModifier,
              )
          }
        }
      }
    }
  }
}
}
}
}
