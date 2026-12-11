package com.example.ui.components

import android.text.format.Formatter
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.TelemetryMonoStyle

@Composable
fun TelemetryGaugeCard(
  title: String,
  percent: Int,
  primaryValueText: String,
  secondaryValueText: String,
  icon: ImageVector,
  accentColor: Color,
  onClick: (() -> Unit)? = null,
  modifier: Modifier = Modifier,
) {
  val animatedFraction by
    animateFloatAsState(
      targetValue = (percent.coerceIn(0, 100)) / 100f,
      animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing),
      label = "gauge_fraction",
    )
  val trackColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)
  val arcBrush =
    androidx.compose.runtime.remember(accentColor) {
      Brush.sweepGradient(colors = listOf(accentColor.copy(alpha = 0.65f), accentColor))
    }

  val cardColors =
    CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)

  if (onClick != null) {
    Card(
      onClick = onClick,
      modifier = modifier,
      colors = cardColors,
      shape = MaterialTheme.shapes.medium,
    ) {
      TelemetryGaugeCardContent(
        title = title,
        animatedFraction = animatedFraction,
        trackColor = trackColor,
        arcBrush = arcBrush,
        primaryValueText = primaryValueText,
        secondaryValueText = secondaryValueText,
        icon = icon,
        accentColor = accentColor,
      )
    }
  } else {
    Card(
      modifier = modifier,
      colors = cardColors,
      shape = MaterialTheme.shapes.medium,
    ) {
      TelemetryGaugeCardContent(
        title = title,
        animatedFraction = animatedFraction,
        trackColor = trackColor,
        arcBrush = arcBrush,
        primaryValueText = primaryValueText,
        secondaryValueText = secondaryValueText,
        icon = icon,
        accentColor = accentColor,
      )
    }
  }
}

@Composable
private fun TelemetryGaugeCardContent(
  title: String,
  animatedFraction: Float,
  trackColor: Color,
  arcBrush: Brush,
  primaryValueText: String,
  secondaryValueText: String,
  icon: ImageVector,
  accentColor: Color,
) {
    Column(
      modifier = Modifier.fillMaxWidth().padding(12.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = title,
          style = MaterialTheme.typography.titleMedium,
          color = MaterialTheme.colorScheme.onSurface,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f),
        )
        Icon(
          imageVector = icon,
          contentDescription = title,
          tint = accentColor,
          modifier = Modifier.size(18.dp),
        )
      }

      Box(
        modifier = Modifier.fillMaxWidth().height(78.dp),
        contentAlignment = Alignment.Center,
      ) {
        Canvas(modifier = Modifier.size(74.dp)) {
          val strokeWidth = 8.dp.toPx()
          val arcSize = Size(size.width - strokeWidth, size.height - strokeWidth)
          val topLeft = Offset(strokeWidth / 2f, strokeWidth / 2f)

          drawArc(
            color = trackColor,
            startAngle = 135f,
            sweepAngle = 270f,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
          )
          drawArc(
            brush = arcBrush,
            startAngle = 135f,
            sweepAngle = 270f * animatedFraction,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
          )
        }
        Text(
          text = primaryValueText,
          style = TelemetryMonoStyle.copy(fontSize = 16.sp),
          color = MaterialTheme.colorScheme.onSurface,
        )
      }

      Text(
        text = secondaryValueText,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
}

@Composable
fun formatByteSize(bytes: Long): String {
  val context = LocalContext.current
  val safeBytes = bytes.coerceAtLeast(0L)
  return androidx.compose.runtime.remember(safeBytes, context) {
    Formatter.formatShortFileSize(context, safeBytes)
  }
}
