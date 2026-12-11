package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.RocketLaunch
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.SystemHealthLevel
import com.example.ui.PulseCoreUiState
import com.example.ui.components.TelemetryGaugeCard
import com.example.ui.components.formatByteSize
import java.util.Locale

@Composable
fun DashboardScreen(
  uiState: PulseCoreUiState,
  onQuickOptimizeRam: () -> Unit,
  onQuickClearCache: () -> Unit,
  isWideLayout: Boolean = false,
  modifier: Modifier = Modifier,
) {
  val telemetry = uiState.telemetry
  val healthColor =
    when (telemetry.healthLevel) {
      SystemHealthLevel.OPTIMAL -> MaterialTheme.colorScheme.secondary
      SystemHealthLevel.ELEVATED -> MaterialTheme.colorScheme.tertiary
      SystemHealthLevel.CRITICAL -> MaterialTheme.colorScheme.error
    }

  LazyColumn(
    modifier = modifier.fillMaxSize().testTag("dashboard_screen"),
    contentPadding = PaddingValues(12.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    item(key = "telemetry_grid") {
      val ramAccent =
        if (telemetry.ramPercent > uiState.guardSettings.ramAlertThresholdPercent) {
          MaterialTheme.colorScheme.error
        } else {
          MaterialTheme.colorScheme.secondary
        }
      val thermalAccent =
        if (
          telemetry.isOverheating ||
            telemetry.batteryTempCelsius >= uiState.guardSettings.batteryTempThresholdCelsius
        ) {
          MaterialTheme.colorScheme.error
        } else {
          MaterialTheme.colorScheme.tertiary
        }
      val cpuDetail =
        if (telemetry.cpuFreqMhz > 0) {
          "${telemetry.cpuCores} Cores • ${telemetry.cpuFreqMhz} MHz"
        } else {
          stringResource(R.string.cpu_cores_label, telemetry.cpuCores)
        }
      val ramDetail = "${telemetry.ramUsedMb} MB / ${telemetry.ramTotalMb} MB"
      val batteryDetail =
        String.format(
          Locale.getDefault(),
          "%.1f°C • %s",
          telemetry.batteryTempCelsius,
          telemetry.batteryStatusLabel,
        )
      val storageDetail =
        stringResource(
          R.string.storage_usage_format,
          formatByteSize(telemetry.storageFreeBytes),
          formatByteSize(telemetry.storageTotalBytes),
        )

      if (isWideLayout) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          TelemetryGaugeCard(
            title = stringResource(R.string.metric_cpu),
            percent = telemetry.cpuPercent,
            primaryValueText = "${telemetry.cpuPercent}%",
            secondaryValueText = cpuDetail,
            icon = Icons.Filled.Speed,
            accentColor = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f).testTag("cpu_gauge_card"),
          )
          TelemetryGaugeCard(
            title = stringResource(R.string.metric_ram),
            percent = telemetry.ramPercent,
            primaryValueText = "${telemetry.ramPercent}%",
            secondaryValueText = ramDetail,
            icon = Icons.Filled.Memory,
            accentColor = ramAccent,
            onClick = onQuickOptimizeRam,
            modifier = Modifier.weight(1f).testTag("ram_gauge_card"),
          )
          TelemetryGaugeCard(
            title = stringResource(R.string.metric_battery),
            percent = telemetry.batteryPercent,
            primaryValueText = "${telemetry.batteryPercent}%",
            secondaryValueText = batteryDetail,
            icon =
              if (telemetry.isCharging) Icons.Filled.BatteryChargingFull
              else Icons.Filled.Thermostat,
            accentColor = thermalAccent,
            modifier = Modifier.weight(1f).testTag("battery_gauge_card"),
          )
          TelemetryGaugeCard(
            title = stringResource(R.string.metric_storage),
            percent = telemetry.storagePercent,
            primaryValueText = "${telemetry.storagePercent}%",
            secondaryValueText = storageDetail,
            icon = Icons.Filled.Storage,
            accentColor = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f).testTag("storage_gauge_card"),
          )
        }
      } else {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            TelemetryGaugeCard(
              title = stringResource(R.string.metric_cpu),
              percent = telemetry.cpuPercent,
              primaryValueText = "${telemetry.cpuPercent}%",
              secondaryValueText = cpuDetail,
              icon = Icons.Filled.Speed,
              accentColor = MaterialTheme.colorScheme.primary,
              modifier = Modifier.weight(1f).testTag("cpu_gauge_card"),
            )
            TelemetryGaugeCard(
              title = stringResource(R.string.metric_ram),
              percent = telemetry.ramPercent,
              primaryValueText = "${telemetry.ramPercent}%",
              secondaryValueText = ramDetail,
              icon = Icons.Filled.Memory,
              accentColor = ramAccent,
              onClick = onQuickOptimizeRam,
              modifier = Modifier.weight(1f).testTag("ram_gauge_card"),
            )
          }
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            TelemetryGaugeCard(
              title = stringResource(R.string.metric_battery),
              percent = telemetry.batteryPercent,
              primaryValueText = "${telemetry.batteryPercent}%",
              secondaryValueText = batteryDetail,
              icon =
                if (telemetry.isCharging) Icons.Filled.BatteryChargingFull
                else Icons.Filled.Thermostat,
              accentColor = thermalAccent,
              modifier = Modifier.weight(1f).testTag("battery_gauge_card"),
            )
            TelemetryGaugeCard(
              title = stringResource(R.string.metric_storage),
              percent = telemetry.storagePercent,
              primaryValueText = "${telemetry.storagePercent}%",
              secondaryValueText = storageDetail,
              icon = Icons.Filled.Storage,
              accentColor = MaterialTheme.colorScheme.primary,
              modifier = Modifier.weight(1f).testTag("storage_gauge_card"),
            )
          }
        }
      }
    }

    item(key = "hero_actions") {
      Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
      ) {
        val containerTint = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
        val heroBrush =
          remember(healthColor, containerTint) {
            Brush.linearGradient(colors = listOf(healthColor.copy(alpha = 0.22f), containerTint))
          }
        Box(
          modifier =
            Modifier.fillMaxWidth()
              .background(heroBrush)
              .padding(12.dp)
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Button(
              onClick = onQuickOptimizeRam,
              enabled = !uiState.isOptimizing,
              modifier = Modifier.weight(1f).height(48.dp).testTag("quick_boost_ram_button"),
            ) {
              Icon(
                imageVector = Icons.Filled.RocketLaunch,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
              )
              Spacer(modifier = Modifier.width(6.dp))
              Text(text = stringResource(R.string.quick_boost_ram), maxLines = 1)
            }
            FilledTonalButton(
              onClick = onQuickClearCache,
              enabled = !uiState.isOptimizing,
              modifier = Modifier.weight(1f).height(48.dp).testTag("quick_clear_cache_button"),
            ) {
              Icon(
                imageVector = Icons.Filled.CleaningServices,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
              )
              Spacer(modifier = Modifier.width(6.dp))
              Text(text = stringResource(R.string.quick_clear_cache), maxLines = 1)
            }
          }
        }
      }
    }
  }
}
