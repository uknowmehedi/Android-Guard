package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.ScheduledTaskEntity
import com.example.model.ScheduleRepeatMode
import com.example.model.TaskActionType
import com.example.ui.PulseCoreViewModel
import com.example.ui.theme.TelemetryMonoStyle

@Composable
fun ScheduleScreen(
  tasks: List<ScheduledTaskEntity>,
  onCreateTask: (Int, Int, TaskActionType, ScheduleRepeatMode) -> Unit,
  onToggleTask: (ScheduledTaskEntity) -> Unit,
  onDeleteTask: (ScheduledTaskEntity) -> Unit,
  modifier: Modifier = Modifier,
) {
  var showCreateDialog by remember { mutableStateOf(false) }

  Box(modifier = modifier.fillMaxSize().testTag("schedule_screen")) {
    LazyColumn(
      modifier = Modifier.fillMaxSize(),
      contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 92.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      item {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Text(
            text = stringResource(R.string.schedule_title),
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onSurface,
          )
          Text(
            text = stringResource(R.string.schedule_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }

      if (tasks.isEmpty()) {
        item {
          Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
          ) {
            Column(
              modifier = Modifier.fillMaxWidth().padding(28.dp),
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              Icon(
                imageVector = Icons.Filled.Schedule,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(44.dp),
              )
              Text(
                text = stringResource(R.string.no_schedules_empty),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }
      } else {
        items(tasks, key = { it.id }) { task ->
          ScheduledTaskCard(
            task = task,
            onToggle = { onToggleTask(task) },
            onDelete = { onDeleteTask(task) },
          )
        }
      }
    }

    FloatingActionButton(
      onClick = { showCreateDialog = true },
      modifier =
        Modifier.align(Alignment.BottomEnd)
          .padding(16.dp)
          .testTag("add_schedule_fab"),
      containerColor = MaterialTheme.colorScheme.primary,
      contentColor = MaterialTheme.colorScheme.onPrimary,
    ) {
      Icon(
        imageVector = Icons.Filled.Add,
        contentDescription = stringResource(R.string.add_schedule),
      )
    }
  }

  if (showCreateDialog) {
    CreateScheduleDialog(
      onDismiss = { showCreateDialog = false },
      onConfirm = { hour, minute, actionType, repeatMode ->
        onCreateTask(hour, minute, actionType, repeatMode)
        showCreateDialog = false
      },
    )
  }
}

@Composable
private fun ScheduledTaskCard(
  task: ScheduledTaskEntity,
  onToggle: () -> Unit,
  onDelete: () -> Unit,
) {
  val action = task.resolvedActionType()
  val repeatMode = task.resolvedRepeatMode()
  Card(
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    shape = MaterialTheme.shapes.medium,
    modifier = Modifier.fillMaxWidth().testTag("schedule_item_${task.id}"),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(16.dp),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(
        modifier = Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Text(
            text = PulseCoreViewModel.formatTime(task.hour, task.minute),
            style = TelemetryMonoStyle.copy(fontSize = MaterialTheme.typography.headlineSmall.fontSize),
            color = MaterialTheme.colorScheme.primary,
          )
          Surface(
            color = MaterialTheme.colorScheme.primaryContainer,
            shape = MaterialTheme.shapes.small,
          ) {
            Text(
              text = action.label,
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onPrimaryContainer,
              modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            )
          }
        }
        Text(
          text = repeatMode.label,
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }

      Row(verticalAlignment = Alignment.CenterVertically) {
        Switch(
          checked = task.isEnabled,
          onCheckedChange = { onToggle() },
          modifier = Modifier.testTag("schedule_toggle_${task.id}"),
        )
        IconButton(
          onClick = onDelete,
          modifier = Modifier.size(48.dp).testTag("schedule_delete_${task.id}"),
        ) {
          Icon(
            imageVector = Icons.Filled.Delete,
            contentDescription = "Delete ${action.label}",
            tint = MaterialTheme.colorScheme.error,
          )
        }
      }
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun CreateScheduleDialog(
  onDismiss: () -> Unit,
  onConfirm: (Int, Int, TaskActionType, ScheduleRepeatMode) -> Unit,
) {
  var selectedCacheClean by remember { mutableStateOf(false) }
  var selectedRamOptimize by remember { mutableStateOf(true) }
  var repeatMode by remember { mutableStateOf(ScheduleRepeatMode.DAILY) }
  val timeState = rememberTimePickerState(initialHour = 2, initialMinute = 0, is24Hour = true)
  val canSave = selectedCacheClean || selectedRamOptimize

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(text = stringResource(R.string.add_schedule)) },
    text = {
      Column(
        modifier = Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        TimeInput(state = timeState)

        Text(
          text = "Select Function (Multi-select)",
          style = MaterialTheme.typography.labelLarge,
        )
        FlowRow(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          FilterChip(
            selected = selectedCacheClean,
            onClick = { selectedCacheClean = !selectedCacheClean },
            label = { Text(TaskActionType.CACHE_CLEAN.label) },
            leadingIcon =
              if (selectedCacheClean) {
                {
                  Icon(
                    imageVector = Icons.Filled.Check,
                    contentDescription = "Selected",
                    modifier = Modifier.size(18.dp),
                  )
                }
              } else {
                null
              },
            modifier = Modifier.testTag("schedule_action_${TaskActionType.CACHE_CLEAN.name}"),
          )
          FilterChip(
            selected = selectedRamOptimize,
            onClick = { selectedRamOptimize = !selectedRamOptimize },
            label = { Text(TaskActionType.RAM_OPTIMIZE.label) },
            leadingIcon =
              if (selectedRamOptimize) {
                {
                  Icon(
                    imageVector = Icons.Filled.Check,
                    contentDescription = "Selected",
                    modifier = Modifier.size(18.dp),
                  )
                }
              } else {
                null
              },
            modifier = Modifier.testTag("schedule_action_${TaskActionType.RAM_OPTIMIZE.name}"),
          )
        }
        if (selectedCacheClean && selectedRamOptimize) {
          Text(
            text = "Auto order: 1. Clear Cache → 10s wait → 2. RAM Optimize",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.testTag("schedule_multi_order_hint"),
          )
        } else if (!canSave) {
          Text(
            text = "Select at least one function",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
          )
        }

        Text(
          text = "Repeat Interval",
          style = MaterialTheme.typography.labelLarge,
        )
        FlowRow(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          ScheduleRepeatMode.entries.forEach { mode ->
            val isSelected = repeatMode == mode
            FilterChip(
              selected = isSelected,
              onClick = { repeatMode = mode },
              label = { Text(mode.label) },
              leadingIcon =
                if (isSelected) {
                  {
                    Icon(
                      imageVector = Icons.Filled.Check,
                      contentDescription = "Selected",
                      modifier = Modifier.size(18.dp),
                    )
                  }
                } else {
                  null
                },
              modifier = Modifier.testTag("schedule_repeat_${mode.name}"),
            )
          }
        }
      }
    },
    confirmButton = {
      TextButton(
        onClick = {
          val resolvedAction =
            when {
              selectedCacheClean && selectedRamOptimize -> TaskActionType.RAM_AND_CACHE
              selectedCacheClean -> TaskActionType.CACHE_CLEAN
              else -> TaskActionType.RAM_OPTIMIZE
            }
          onConfirm(timeState.hour, timeState.minute, resolvedAction, repeatMode)
        },
        enabled = canSave,
        modifier = Modifier.testTag("confirm_schedule_button"),
      ) {
        Text(text = stringResource(R.string.save_task))
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) {
        Text(text = stringResource(R.string.cancel))
      }
    },
  )
}
