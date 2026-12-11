package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.RunningAppInfo
import com.example.ui.PulseCoreUiState
import com.example.ui.components.AppPackageIcon

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OptimizeRamScreen(
  uiState: PulseCoreUiState,
  onBack: () -> Unit,
  onToggleAppSelection: (String) -> Unit,
  onToggleCheckAll: () -> Unit,
  onToggleIgnoreApp: (String) -> Unit,
  onOpenIgnoreList: () -> Unit,
  onForceStopSelected: (Boolean) -> Unit,
  onOpenAccessibilitySettings: () -> Unit,
  onGrantUsageAccess: () -> Unit,
  onToggleShowSystemApps: () -> Unit,
  snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
  modifier: Modifier = Modifier,
) {
  BackHandler { onBack() }

  var menuExpanded by remember { mutableStateOf(false) }
  var showAssistDialog by remember { mutableStateOf(false) }

  val context = LocalContext.current
  val selfPkg = context.packageName
  val targetableApps =
    uiState.runningApps.filter {
      !it.isIgnored &&
        it.packageName != selfPkg &&
        (uiState.showSystemAppsInRam || !it.isSystemApp)
    }
  val ignoredApps = uiState.runningApps.filter { it.isIgnored }
  val selectedCount = targetableApps.count { it.isSelected }
  val allChecked = targetableApps.isNotEmpty() && selectedCount == targetableApps.size

  Scaffold(
    modifier = modifier.fillMaxSize().testTag("optimize_ram_screen"),
    containerColor = MaterialTheme.colorScheme.background,
    contentWindowInsets = WindowInsets.safeDrawing,
    snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
    topBar = {
      TopAppBar(
        title = {
          Column {
            Text(
              text = stringResource(R.string.optimize_ram_title),
              style = MaterialTheme.typography.titleLarge,
            )
            Text(
              text = "$selectedCount / ${targetableApps.size} apps • ${ignoredApps.size} ignored",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        },
        navigationIcon = {
          IconButton(
            onClick = onBack,
            modifier = Modifier.testTag("optimize_ram_back_button"),
          ) {
            Icon(
              imageVector = Icons.AutoMirrored.Filled.ArrowBack,
              contentDescription = "Back",
            )
          }
        },
        actions = {
          IconButton(
            onClick = onOpenIgnoreList,
            modifier = Modifier.testTag("open_ignore_list_button"),
          ) {
            Icon(
              imageVector = Icons.Filled.Block,
              contentDescription = stringResource(R.string.ignore_list),
            )
          }
          Box {
            IconButton(
              onClick = { menuExpanded = true },
              modifier = Modifier.testTag("optimize_ram_menu_button"),
            ) {
              Icon(
                imageVector = Icons.Filled.MoreVert,
                contentDescription = "Options",
              )
            }
            DropdownMenu(
              expanded = menuExpanded,
              onDismissRequest = { menuExpanded = false },
            ) {
              DropdownMenuItem(
                text = {
                  Text(
                    if (uiState.showSystemAppsInRam) "Hide System Apps"
                    else stringResource(R.string.show_system_apps)
                  )
                },
                onClick = {
                  menuExpanded = false
                  onToggleShowSystemApps()
                },
              )
              if (!uiState.hasUsageStatsPermission) {
                DropdownMenuItem(
                  text = { Text("Usage Access Settings") },
                  onClick = {
                    menuExpanded = false
                    onGrantUsageAccess()
                  },
                )
              }
              DropdownMenuItem(
                text = { Text("Accessibility Assist") },
                onClick = {
                  menuExpanded = false
                  onOpenAccessibilitySettings()
                },
              )
            }
          }
        },
        colors =
          TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surface,
          ),
      )
    },
    bottomBar = {
      Surface(
        tonalElevation = 4.dp,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth().navigationBarsPadding(),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
          horizontalArrangement = Arrangement.SpaceEvenly,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          TextButton(
            onClick = {
              if (selectedCount == 0) return@TextButton
              if (uiState.isAccessibilityEnabled) {
                onForceStopSelected(true)
              } else {
                showAssistDialog = true
              }
            },
            enabled = selectedCount > 0 && !uiState.isOptimizing,
            modifier = Modifier.height(48.dp).testTag("force_stop_selected_button"),
          ) {
            Text(
              text = stringResource(R.string.force_stop_all),
              fontWeight = FontWeight.SemiBold,
            )
          }
          TextButton(
            onClick = onOpenIgnoreList,
            modifier = Modifier.height(48.dp).testTag("bottom_ignore_list_button"),
          ) {
            Text(
              text = "${stringResource(R.string.ignore_list)} (${ignoredApps.size})",
              fontWeight = FontWeight.SemiBold,
            )
          }
          TextButton(
            onClick = onToggleCheckAll,
            modifier = Modifier.height(48.dp).testTag("check_all_ram_apps_button"),
          ) {
            Text(
              text =
                if (allChecked) stringResource(R.string.uncheck_all)
                else stringResource(R.string.check_all),
              fontWeight = FontWeight.SemiBold,
            )
          }
        }
      }
    },
  ) { innerPadding ->
    Column(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
      if (uiState.isLoadingRamApps && uiState.runningApps.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
          CircularProgressIndicator()
        }
      } else if (targetableApps.isEmpty()) {
        Box(
          modifier = Modifier.fillMaxSize().padding(24.dp),
          contentAlignment = Alignment.Center,
        ) {
          Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth().testTag("optimize_ram_empty_state"),
          ) {
            Column(
              modifier = Modifier.fillMaxWidth().padding(24.dp),
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              Icon(
                imageVector = Icons.Filled.Android,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(44.dp),
              )
              Text(
                text = "No Force Stop target apps",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
              )
              Text(
                text =
                  if (ignoredApps.isNotEmpty()) {
                    "${ignoredApps.size} apps are protected in your Ignore List."
                  } else {
                    "No third-party apps available to Force Stop."
                  },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }
      } else {
        LazyColumn(
          modifier = Modifier.fillMaxSize().testTag("force_stop_apps_list"),
          contentPadding = PaddingValues(bottom = 12.dp),
        ) {
          items(targetableApps, key = { it.packageName }) { app ->
            ForceStopAppRow(
              app = app,
              onToggleSelection = { onToggleAppSelection(app.packageName) },
              onAddToIgnoreList = { onToggleIgnoreApp(app.packageName) },
            )
            HorizontalDivider(
              color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f),
              thickness = 0.5.dp,
            )
          }
        }
      }
    }
  }

  if (showAssistDialog) {
    AlertDialog(
      onDismissRequest = { showAssistDialog = false },
      title = { Text("Enable Force-Stop Assist") },
      text = {
        Text(
          "Turn on Android Guard Accessibility Assist to automatically Force Stop all selected apps (excluding Android Guard and Ignored apps) and skip any stalled app after 5 seconds."
        )
      },
      confirmButton = {
        TextButton(
          onClick = {
            showAssistDialog = false
            onOpenAccessibilitySettings()
          },
          modifier = Modifier.testTag("dialog_enable_force_stop_accessibility_button"),
        ) {
          Text("Enable Accessibility")
        }
      },
      dismissButton = {
        TextButton(
          onClick = {
            showAssistDialog = false
            onForceStopSelected(false)
          },
          modifier = Modifier.testTag("dialog_trim_ram_only_button"),
        ) {
          Text("Background Trim")
        }
      },
    )
  }
}

@Composable
private fun ForceStopAppRow(
  app: RunningAppInfo,
  onToggleSelection: () -> Unit,
  onAddToIgnoreList: () -> Unit,
) {
  Row(
    modifier =
      Modifier.fillMaxWidth()
        .clickable(onClick = onToggleSelection)
        .padding(horizontal = 16.dp, vertical = 10.dp)
        .testTag("force_stop_app_row_${app.packageName}"),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    AppPackageIcon(
      packageName = app.packageName,
      contentDescription = app.appName,
      size = 40.dp,
    )

    Spacer(modifier = Modifier.width(12.dp))

    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = app.appName,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        text = app.estimatedImportance,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }

    IconButton(
      onClick = onAddToIgnoreList,
      modifier = Modifier.size(48.dp).testTag("ignore_app_button_${app.packageName}"),
    ) {
      Icon(
        imageVector = Icons.Filled.Block,
        contentDescription = "Ignore ${app.appName}",
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(20.dp),
      )
    }

    Checkbox(
      checked = app.isSelected,
      onCheckedChange = { onToggleSelection() },
      modifier = Modifier.testTag("force_stop_checkbox_${app.packageName}"),
    )
  }
}
