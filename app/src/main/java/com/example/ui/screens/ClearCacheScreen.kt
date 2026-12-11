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
import androidx.compose.material.icons.filled.Check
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.CacheSortMode
import com.example.model.InstalledAppCacheInfo
import com.example.system.SystemOptimizer
import com.example.ui.PulseCoreUiState
import com.example.ui.components.AppPackageIcon
import com.example.ui.theme.TelemetryMonoStyle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClearCacheScreen(
  uiState: PulseCoreUiState,
  onBack: () -> Unit,
  onToggleAppSelection: (String) -> Unit,
  onToggleCheckAll: () -> Unit,
  onSelectSortMode: (CacheSortMode) -> Unit,
  onClearSelectedWithAccessibility: () -> Unit,
  onClearViaSystemCleaner: () -> Unit,
  onOpenAccessibilitySettings: () -> Unit,
  onGrantUsageAccess: () -> Unit,
  onToggleShowSystemApps: () -> Unit,
  snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
  modifier: Modifier = Modifier,
) {
  BackHandler { onBack() }

  var menuExpanded by remember { mutableStateOf(false) }
  var sortMenuExpanded by remember { mutableStateOf(false) }
  var showAssistDialog by remember { mutableStateOf(false) }

  val apps =
    uiState.installedAppCaches.filter { it.cacheBytes >= SystemOptimizer.MIN_CACHE_DISPLAY_BYTES }
  val selectedApps = apps.filter { it.isSelected }
  val selectedCount = selectedApps.size
  val selectedBytes = selectedApps.sumOf { it.cacheBytes }
  val allChecked = apps.isNotEmpty() && selectedCount == apps.size

  Scaffold(
    modifier = modifier.fillMaxSize().testTag("clear_cache_screen"),
    containerColor = MaterialTheme.colorScheme.background,
    contentWindowInsets = WindowInsets.safeDrawing,
    snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
    topBar = {
      TopAppBar(
        title = {
          Column {
            Text(
              text = stringResource(R.string.clear_cache_title),
              style = MaterialTheme.typography.titleLarge,
            )
            Text(
              text =
                "$selectedCount / ${apps.size} apps • ${SystemOptimizer.formatCacheSize(selectedBytes)} • ${uiState.cacheSortMode.label}",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        },
        navigationIcon = {
          IconButton(
            onClick = onBack,
            modifier = Modifier.testTag("clear_cache_back_button"),
          ) {
            Icon(
              imageVector = Icons.AutoMirrored.Filled.ArrowBack,
              contentDescription = "Back",
            )
          }
        },
        actions = {
          Box {
            IconButton(
              onClick = { menuExpanded = true },
              modifier = Modifier.testTag("clear_cache_menu_button"),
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
                    if (uiState.showSystemAppsInCache) "Hide System Apps"
                    else stringResource(R.string.show_system_apps)
                  )
                },
                onClick = {
                  menuExpanded = false
                  onToggleShowSystemApps()
                },
              )
              DropdownMenuItem(
                text = { Text("Usage Access Settings") },
                onClick = {
                  menuExpanded = false
                  onGrantUsageAccess()
                },
              )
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
              if (selectedCount == 0) {
                onClearSelectedWithAccessibility()
              } else if (uiState.isAccessibilityEnabled) {
                onClearSelectedWithAccessibility()
              } else {
                showAssistDialog = true
              }
            },
            modifier = Modifier.height(48.dp).testTag("clear_selected_button"),
          ) {
            Text(
              text = stringResource(R.string.clear_selected),
              fontWeight = FontWeight.SemiBold,
            )
          }
          Box {
            TextButton(
              onClick = { sortMenuExpanded = true },
              modifier = Modifier.height(48.dp).testTag("sort_cache_apps_button"),
            ) {
              Text(
                text = stringResource(R.string.sort_apps),
                fontWeight = FontWeight.SemiBold,
              )
            }
            DropdownMenu(
              expanded = sortMenuExpanded,
              onDismissRequest = { sortMenuExpanded = false },
            ) {
              DropdownMenuItem(
                text = { Text("Name") },
                trailingIcon = {
                  if (uiState.cacheSortMode == CacheSortMode.NAME_ASC) {
                    Icon(
                      imageVector = Icons.Filled.Check,
                      contentDescription = "Selected",
                    )
                  }
                },
                onClick = {
                  sortMenuExpanded = false
                  onSelectSortMode(CacheSortMode.NAME_ASC)
                },
                modifier = Modifier.testTag("sort_option_name"),
              )
              DropdownMenuItem(
                text = {
                  Column {
                    Text("Size")
                    Text(
                      text = "GB → MB → KB",
                      style = MaterialTheme.typography.bodySmall,
                      color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                  }
                },
                trailingIcon = {
                  if (uiState.cacheSortMode == CacheSortMode.CACHE_DESC) {
                    Icon(
                      imageVector = Icons.Filled.Check,
                      contentDescription = "Selected",
                    )
                  }
                },
                onClick = {
                  sortMenuExpanded = false
                  onSelectSortMode(CacheSortMode.CACHE_DESC)
                },
                modifier = Modifier.testTag("sort_option_size"),
              )
            }
          }
          TextButton(
            onClick = onToggleCheckAll,
            modifier = Modifier.height(48.dp).testTag("check_all_apps_button"),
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
      if (!uiState.hasUsageStatsPermission) {
        Card(
          colors =
            CardDefaults.cardColors(
              containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
            ),
          shape = MaterialTheme.shapes.small,
          modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
          Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(
              text = stringResource(R.string.usage_access_banner),
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onPrimaryContainer,
              modifier = Modifier.weight(1f),
            )
            Spacer(modifier = Modifier.width(8.dp))
            TextButton(
              onClick = onGrantUsageAccess,
              modifier = Modifier.testTag("grant_usage_access_button"),
            ) {
              Text(text = stringResource(R.string.grant_usage_access))
            }
          }
        }
      }

      if (uiState.isLoadingAppCaches && apps.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
          CircularProgressIndicator()
        }
      } else if (apps.isEmpty()) {
        Box(
          modifier = Modifier.fillMaxSize().padding(24.dp),
          contentAlignment = Alignment.Center,
        ) {
          Card(
            colors =
              CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth().testTag("clear_cache_empty_state"),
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
                text =
                  if (uiState.hasUsageStatsPermission) "All app caches are clean"
                  else "Usage Access required to scan app caches",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
              )
              Text(
                text =
                  if (uiState.hasUsageStatsPermission) {
                    "Only apps with 100 KB or more cache files appear here."
                  } else {
                    "Grant Usage Access so Android Guard can list apps using 100 KB or more cache storage."
                  },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }
      } else {
        LazyColumn(
          modifier = Modifier.fillMaxSize().testTag("installed_apps_cache_list"),
          contentPadding = PaddingValues(bottom = 12.dp),
        ) {
          items(apps, key = { it.packageName }) { app ->
            InstalledAppCacheRow(
              app = app,
              onToggle = { onToggleAppSelection(app.packageName) },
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
      title = { Text("Clear Selected App Caches") },
      text = {
        Text(
          "Android requires either Accessibility Assist to clear each selected app's cache automatically, or Android's built-in System Cache Cleaner."
        )
      },
      confirmButton = {
        TextButton(
          onClick = {
            showAssistDialog = false
            onClearViaSystemCleaner()
          },
          modifier = Modifier.testTag("dialog_system_cache_button"),
        ) {
          Text("System Cache Cleaner")
        }
      },
      dismissButton = {
        TextButton(
          onClick = {
            showAssistDialog = false
            onOpenAccessibilitySettings()
          },
          modifier = Modifier.testTag("dialog_enable_accessibility_button"),
        ) {
          Text("Enable Accessibility")
        }
      },
    )
  }
}

@Composable
private fun InstalledAppCacheRow(
  app: InstalledAppCacheInfo,
  onToggle: () -> Unit,
) {
  Row(
    modifier =
      Modifier.fillMaxWidth()
        .clickable(onClick = onToggle)
        .padding(horizontal = 16.dp, vertical = 10.dp)
        .testTag("cache_app_row_${app.packageName}"),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    AppPackageIcon(
      packageName = app.packageName,
      contentDescription = app.appName,
      size = 40.dp,
    )

    Spacer(modifier = Modifier.width(14.dp))

    Text(
      text = app.appName,
      style = MaterialTheme.typography.titleMedium,
      color = MaterialTheme.colorScheme.onSurface,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.weight(1f),
    )

    Spacer(modifier = Modifier.width(8.dp))

    val formattedSize =
      remember(app.cacheBytes) { SystemOptimizer.formatCacheSize(app.cacheBytes) }
    Text(
      text = formattedSize,
      style = TelemetryMonoStyle.copy(fontSize = MaterialTheme.typography.bodyMedium.fontSize),
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    Spacer(modifier = Modifier.width(8.dp))

    Checkbox(
      checked = app.isSelected,
      onCheckedChange = { onToggle() },
      modifier = Modifier.testTag("cache_checkbox_${app.packageName}"),
    )
  }
}
