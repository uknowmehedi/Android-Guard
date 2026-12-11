package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessibilityNew
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.DataUsage
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.PulseCoreUiState
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun GuardPermissionsScreen(
  uiState: PulseCoreUiState,
  onToggleGuard: (Boolean) -> Unit,
  onThresholdsChange: (Int, Float) -> Unit,
  onSendTestAlert: () -> Unit,
  onOpenAccessibilitySettings: () -> Unit,
  onRequestNotificationPermission: () -> Unit,
  onOpenExactAlarmSettings: () -> Unit,
  onOpenUsageAccessSettings: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val settings = uiState.guardSettings

  LazyColumn(
    modifier = modifier.fillMaxSize().testTag("guard_screen"),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    item {
      Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
          text = stringResource(R.string.guard_title),
          style = MaterialTheme.typography.headlineMedium,
          color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
          text = stringResource(R.string.guard_subtitle),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }

    // 1. Background Foreground Guard Service Card
    item {
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(
          modifier = Modifier.fillMaxWidth().padding(16.dp),
          verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Row(
              modifier = Modifier.weight(1f),
              horizontalArrangement = Arrangement.spacedBy(10.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Icon(
                imageVector = Icons.Filled.Shield,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.secondary,
              )
              Column {
                Text(
                  text = stringResource(R.string.guard_banner_title),
                  style = MaterialTheme.typography.titleMedium,
                )
                Text(
                  text =
                    if (uiState.isGuardServiceRunning) stringResource(R.string.guard_status_active)
                    else stringResource(R.string.guard_status_paused),
                  style = MaterialTheme.typography.bodyMedium,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
            }
            Switch(
              checked = uiState.isGuardServiceRunning,
              onCheckedChange = onToggleGuard,
              modifier = Modifier.testTag("guard_service_switch"),
            )
          }

          Text(
            text = stringResource(R.string.threshold_settings_title),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
          )

          Column {
            Text(
              text = "RAM Alert Trigger: > ${settings.ramAlertThresholdPercent}%",
              style = MaterialTheme.typography.bodyMedium,
            )
            Slider(
              value = settings.ramAlertThresholdPercent.toFloat(),
              onValueChange = {
                onThresholdsChange(it.roundToInt(), settings.batteryTempThresholdCelsius)
              },
              valueRange = 70f..95f,
              steps = 4,
              modifier = Modifier.testTag("ram_threshold_slider"),
            )
          }

          Column {
            Text(
              text =
                String.format(
                  Locale.getDefault(),
                  "Battery Thermal Trigger: >= %.1f°C",
                  settings.batteryTempThresholdCelsius,
                ),
              style = MaterialTheme.typography.bodyMedium,
            )
            Slider(
              value = settings.batteryTempThresholdCelsius,
              onValueChange = {
                val rounded = (it * 2f).roundToInt() / 2f
                onThresholdsChange(settings.ramAlertThresholdPercent, rounded)
              },
              valueRange = 38f..50f,
              steps = 11,
              modifier = Modifier.testTag("temp_threshold_slider"),
            )
          }

          FilledTonalButton(
            onClick = onSendTestAlert,
            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("test_alert_button"),
          ) {
            Icon(
              imageVector = Icons.Filled.NotificationsActive,
              contentDescription = null,
              modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text("Send Test High-Priority Alert")
          }
        }
      }
    }

    // 2. Accessibility Service Card (visible only until enabled)
    if (!uiState.isAccessibilityEnabled) {
      item(key = "accessibility_permission_card") {
        Card(
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
          shape = MaterialTheme.shapes.medium,
          modifier = Modifier.fillMaxWidth().testTag("accessibility_permission_card"),
        ) {
          Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Icon(
                  imageVector = Icons.Filled.AccessibilityNew,
                  contentDescription = null,
                  tint = MaterialTheme.colorScheme.primary,
                )
                Text(
                  text = stringResource(R.string.accessibility_card_title),
                  style = MaterialTheme.typography.titleMedium,
                )
              }
              StatusPill(text = stringResource(R.string.accessibility_disabled))
            }

            Text(
              text = stringResource(R.string.accessibility_service_description),
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Button(
              onClick = onOpenAccessibilitySettings,
              modifier =
                Modifier.fillMaxWidth()
                  .height(48.dp)
                  .testTag("open_accessibility_settings_button"),
            ) {
              Text(text = stringResource(R.string.open_accessibility_settings))
            }
          }
        }
      }
    }

    // 3. Push Notification, Exact Alarm & Usage Access Cards (only pending permissions remain visible)
    if (
      !uiState.hasNotificationPermission ||
        !uiState.canScheduleExactAlarms ||
        !uiState.hasUsageStatsPermission
    ) {
      item(key = "pending_system_permissions_card") {
        Card(
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
          shape = MaterialTheme.shapes.medium,
          modifier = Modifier.fillMaxWidth().testTag("pending_system_permissions_card"),
        ) {
          Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            if (!uiState.hasNotificationPermission) {
              Column(
                modifier = Modifier.fillMaxWidth().testTag("notification_permission_section"),
                verticalArrangement = Arrangement.spacedBy(10.dp),
              ) {
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.SpaceBetween,
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                  ) {
                    Icon(
                      imageVector = Icons.Filled.NotificationsActive,
                      contentDescription = null,
                      tint = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                      text = stringResource(R.string.notification_permission_title),
                      style = MaterialTheme.typography.titleMedium,
                    )
                  }
                  StatusPill(text = "Required")
                }
                OutlinedButton(
                  onClick = onRequestNotificationPermission,
                  modifier =
                    Modifier.fillMaxWidth().height(48.dp).testTag("grant_notifications_button"),
                ) {
                  Text(text = stringResource(R.string.notification_permission_grant))
                }
              }
            }

            if (!uiState.canScheduleExactAlarms) {
              Column(
                modifier = Modifier.fillMaxWidth().testTag("exact_alarm_permission_section"),
                verticalArrangement = Arrangement.spacedBy(10.dp),
              ) {
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.SpaceBetween,
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                  ) {
                    Icon(
                      imageVector = Icons.Filled.Alarm,
                      contentDescription = null,
                      tint = MaterialTheme.colorScheme.tertiary,
                    )
                    Text(
                      text = stringResource(R.string.exact_alarm_title),
                      style = MaterialTheme.typography.titleMedium,
                    )
                  }
                  StatusPill(text = "Approximate")
                }
                OutlinedButton(
                  onClick = onOpenExactAlarmSettings,
                  modifier = Modifier.fillMaxWidth().height(48.dp).testTag("exact_alarm_button"),
                ) {
                  Text(text = stringResource(R.string.open_alarm_settings))
                }
              }
            }

            if (!uiState.hasUsageStatsPermission) {
              Column(
                modifier = Modifier.fillMaxWidth().testTag("usage_access_permission_section"),
                verticalArrangement = Arrangement.spacedBy(10.dp),
              ) {
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.SpaceBetween,
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                  ) {
                    Icon(
                      imageVector = Icons.Filled.DataUsage,
                      contentDescription = null,
                      tint = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                      text = stringResource(R.string.usage_access_permission_title),
                      style = MaterialTheme.typography.titleMedium,
                    )
                  }
                  StatusPill(text = "Required")
                }
                OutlinedButton(
                  onClick = onOpenUsageAccessSettings,
                  modifier =
                    Modifier.fillMaxWidth().height(48.dp).testTag("grant_guard_usage_access_button"),
                ) {
                  Text(text = stringResource(R.string.grant_usage_access))
                }
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun StatusPill(text: String) {
  Surface(
    color = MaterialTheme.colorScheme.errorContainer,
    shape = MaterialTheme.shapes.small,
  ) {
    Text(
      text = text,
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.onErrorContainer,
      modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
    )
  }
}
