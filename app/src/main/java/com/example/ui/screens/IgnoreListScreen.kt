package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.RunningAppInfo
import com.example.ui.PulseCoreUiState
import com.example.ui.components.AppPackageIcon
import java.util.Locale

private enum class IgnoreFilterMode {
  ALL,
  IGNORED_ONLY,
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IgnoreListScreen(
  uiState: PulseCoreUiState,
  onBack: () -> Unit,
  onToggleIgnoreApp: (String) -> Unit,
  onClearAllIgnored: () -> Unit,
  onToggleShowSystemApps: () -> Unit,
  modifier: Modifier = Modifier,
) {
  BackHandler { onBack() }

  var searchQuery by remember { mutableStateOf("") }
  var filterMode by remember { mutableStateOf(IgnoreFilterMode.ALL) }
  var menuExpanded by remember { mutableStateOf(false) }

  val allApps = uiState.runningApps
  val ignoredCount = remember(allApps) { allApps.count { it.isIgnored } }

  // Stable alphabetical order prevents rows from jumping while rapidly toggling switches ON/OFF
  val displayedApps =
    remember(allApps, searchQuery, filterMode) {
      val q = searchQuery.trim()
      allApps
        .asSequence()
        .filter { app ->
          val matchesFilter =
            when (filterMode) {
              IgnoreFilterMode.ALL -> true
              IgnoreFilterMode.IGNORED_ONLY -> app.isIgnored
            }
          val matchesQuery =
            q.isEmpty() ||
              app.appName.contains(q, ignoreCase = true) ||
              app.packageName.contains(q, ignoreCase = true)
          matchesFilter && matchesQuery
        }
        .sortedWith(
          compareBy<RunningAppInfo> { it.appName.lowercase(Locale.getDefault()) }
            .thenBy { it.packageName }
        )
        .toList()
    }

  Scaffold(
    modifier = modifier.fillMaxSize().testTag("ignore_list_screen"),
    containerColor = MaterialTheme.colorScheme.background,
    contentWindowInsets = WindowInsets.safeDrawing,
    topBar = {
      TopAppBar(
        title = {
          Column {
            Text(
              text = stringResource(R.string.ignore_list_title),
              style = MaterialTheme.typography.titleLarge,
            )
            AnimatedContent(
              targetState = "$ignoredCount ignored • ${allApps.size} apps",
              label = "ignore_count_subtitle",
            ) { subtitle ->
              Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        },
        navigationIcon = {
          IconButton(
            onClick = onBack,
            modifier = Modifier.testTag("ignore_list_back_button"),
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
              modifier = Modifier.testTag("ignore_list_menu_button"),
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
              DropdownMenuItem(
                text = { Text("Restore Default Ignore List") },
                onClick = {
                  menuExpanded = false
                  onClearAllIgnored()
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
  ) { innerPadding ->
    Column(
      modifier = Modifier.fillMaxSize().padding(innerPadding).navigationBarsPadding(),
    ) {
      Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        OutlinedTextField(
          value = searchQuery,
          onValueChange = { searchQuery = it },
          placeholder = { Text("Search apps") },
          leadingIcon = {
            Icon(imageVector = Icons.Filled.Search, contentDescription = null)
          },
          trailingIcon = {
            if (searchQuery.isNotEmpty()) {
              IconButton(
                onClick = { searchQuery = "" },
                modifier = Modifier.testTag("clear_ignore_search_button"),
              ) {
                Icon(imageVector = Icons.Filled.Close, contentDescription = "Clear search")
              }
            }
          },
          singleLine = true,
          shape = MaterialTheme.shapes.small,
          modifier = Modifier.fillMaxWidth().testTag("ignore_search_input"),
        )

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          FilterChip(
            selected = filterMode == IgnoreFilterMode.ALL,
            onClick = { filterMode = IgnoreFilterMode.ALL },
            label = { Text("All (${allApps.size})") },
            modifier = Modifier.testTag("ignore_filter_all"),
          )
          FilterChip(
            selected = filterMode == IgnoreFilterMode.IGNORED_ONLY,
            onClick = { filterMode = IgnoreFilterMode.IGNORED_ONLY },
            label = { Text("Ignored ($ignoredCount)") },
            modifier = Modifier.testTag("ignore_filter_ignored"),
          )
        }

        Text(
          text = "Turn ON to keep an app protected during manual & scheduled Force Stop.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }

      HorizontalDivider(
        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f),
        thickness = 0.5.dp,
      )

      if (uiState.isLoadingRamApps && allApps.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
          CircularProgressIndicator()
        }
      } else if (displayedApps.isEmpty()) {
        Box(
          modifier = Modifier.fillMaxSize().padding(24.dp),
          contentAlignment = Alignment.Center,
        ) {
          Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth().testTag("ignore_list_empty_state"),
          ) {
            Column(
              modifier = Modifier.fillMaxWidth().padding(24.dp),
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              Icon(
                imageVector = Icons.Filled.Block,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(40.dp),
              )
              Text(
                text =
                  if (filterMode == IgnoreFilterMode.IGNORED_ONLY) "No apps ignored yet"
                  else "No matching apps found",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
              )
              Text(
                text =
                  if (filterMode == IgnoreFilterMode.IGNORED_ONLY) {
                    "Switch to All and turn ON any app you want to exclude from Force Stop."
                  } else {
                    "Try a different search keyword or toggle Show System Apps."
                  },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }
      } else {
        LazyColumn(
          modifier = Modifier.fillMaxSize().testTag("ignore_list_apps_column"),
          contentPadding = PaddingValues(bottom = 16.dp),
        ) {
          items(displayedApps, key = { it.packageName }) { app ->
            IgnoreAppRow(
              app = app,
              onToggle = { onToggleIgnoreApp(app.packageName) },
              modifier = Modifier.animateItem(fadeInSpec = tween(180), fadeOutSpec = tween(180)),
            )
            HorizontalDivider(
              color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f),
              thickness = 0.5.dp,
            )
          }
        }
      }
    }
  }
}

@Composable
private fun IgnoreAppRow(
  app: RunningAppInfo,
  onToggle: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val rowBackground by
    animateColorAsState(
      targetValue =
        if (app.isIgnored) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.26f)
        else Color.Transparent,
      animationSpec = tween(durationMillis = 220),
      label = "ignore_row_bg",
    )
  val statusColor by
    animateColorAsState(
      targetValue =
        if (app.isIgnored) MaterialTheme.colorScheme.primary
        else MaterialTheme.colorScheme.onSurfaceVariant,
      animationSpec = tween(durationMillis = 220),
      label = "ignore_status_color",
    )

  Row(
    modifier =
      modifier
        .fillMaxWidth()
        .background(rowBackground)
        .clickable(onClick = onToggle)
        .padding(horizontal = 16.dp, vertical = 12.dp)
        .testTag("ignore_row_${app.packageName}"),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    AppPackageIcon(
      packageName = app.packageName,
      contentDescription = app.appName,
      size = 42.dp,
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
        text =
          if (app.isIgnored) "Protected • Skipped during Force Stop"
          else "${app.estimatedImportance} • Included in Force Stop",
        style = MaterialTheme.typography.bodySmall,
        color = statusColor,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }

    Spacer(modifier = Modifier.width(10.dp))

    Switch(
      checked = app.isIgnored,
      onCheckedChange = { onToggle() },
      thumbContent =
        if (app.isIgnored) {
          {
            Icon(
              imageVector = Icons.Filled.Check,
              contentDescription = null,
              modifier = Modifier.size(SwitchDefaults.IconSize),
            )
          }
        } else {
          null
        },
      modifier = Modifier.testTag("ignore_switch_${app.packageName}"),
    )
  }
}
