package com.example.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Android
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

private object SharedAppIconCache {
  val cache = LruCache<String, ImageBitmap>(120)
  val loadSemaphore = Semaphore(4)
}

@Composable
fun AppPackageIcon(
  packageName: String,
  contentDescription: String,
  size: Dp = 40.dp,
) {
  val context = LocalContext.current
  val iconBitmap by
    produceState<ImageBitmap?>(
      initialValue = SharedAppIconCache.cache.get(packageName),
      key1 = packageName,
    ) {
      if (value == null) {
        val loaded =
          withContext(Dispatchers.IO) {
            SharedAppIconCache.loadSemaphore.withPermit {
              runCatching {
                val drawable = context.packageManager.getApplicationIcon(packageName)
                drawableToImageBitmap(drawable)
              }.getOrNull()
            }
          }
        if (loaded != null) {
          SharedAppIconCache.cache.put(packageName, loaded)
          value = loaded
        }
      }
    }

  if (iconBitmap != null) {
    Image(
      bitmap = iconBitmap!!,
      contentDescription = contentDescription,
      modifier = Modifier.size(size).clip(RoundedCornerShape(10.dp)),
    )
  } else {
    Icon(
      imageVector = Icons.Filled.Android,
      contentDescription = contentDescription,
      tint = MaterialTheme.colorScheme.secondary,
      modifier = Modifier.size(size),
    )
  }
}

private fun drawableToImageBitmap(drawable: Drawable): ImageBitmap {
  if (drawable is BitmapDrawable && drawable.bitmap != null && !drawable.bitmap.isRecycled) {
    val bmp = drawable.bitmap
    val isHardware = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && bmp.config == Bitmap.Config.HARDWARE
    if (!isHardware) {
      val targetW = bmp.width.coerceIn(48, 96)
      val targetH = bmp.height.coerceIn(48, 96)
      val safeCopy =
        if (bmp.width == targetW && bmp.height == targetH) {
          bmp.copy(Bitmap.Config.ARGB_8888, false)
        } else {
          Bitmap.createScaledBitmap(bmp, targetW, targetH, true)
        }
      if (safeCopy != null) {
        return safeCopy.asImageBitmap()
      }
    }
  }
  val width = drawable.intrinsicWidth.coerceIn(48, 96)
  val height = drawable.intrinsicHeight.coerceIn(48, 96)
  val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
  val canvas = Canvas(bitmap)
  drawable.setBounds(0, 0, canvas.width, canvas.height)
  drawable.draw(canvas)
  return bitmap.asImageBitmap()
}
