package com.example.data

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import com.example.model.GuardSettings
import com.example.service.ResourceThresholdEvaluator

class GuardPreferences(context: Context) {
  private val appContext: Context = context.applicationContext ?: context
  private val prefs: SharedPreferences =
    appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

  fun readSettings(): GuardSettings {
    return GuardSettings(
      isGuardEnabled = prefs.getBoolean(KEY_GUARD_ENABLED, true),
      ramAlertThresholdPercent =
        prefs.getInt(KEY_RAM_THRESHOLD, ResourceThresholdEvaluator.DEFAULT_RAM_THRESHOLD_PERCENT),
      batteryTempThresholdCelsius =
        prefs.getFloat(
          KEY_TEMP_THRESHOLD,
          ResourceThresholdEvaluator.DEFAULT_TEMP_THRESHOLD_CELSIUS,
        ),
    )
  }

  fun setGuardEnabled(enabled: Boolean) {
    prefs.edit().putBoolean(KEY_GUARD_ENABLED, enabled).apply()
  }

  fun setRamThreshold(percent: Int) {
    prefs.edit().putInt(KEY_RAM_THRESHOLD, percent.coerceIn(50, 95)).apply()
  }

  fun setTempThreshold(celsius: Float) {
    prefs.edit().putFloat(KEY_TEMP_THRESHOLD, celsius.coerceIn(35.0f, 55.0f)).apply()
  }

  fun getLastRamAlertAtMs(): Long = prefs.getLong(KEY_LAST_RAM_ALERT_MS, 0L)

  fun setLastRamAlertAtMs(timestampMs: Long) {
    prefs.edit().putLong(KEY_LAST_RAM_ALERT_MS, timestampMs).apply()
  }

  fun getLastTempAlertAtMs(): Long = prefs.getLong(KEY_LAST_TEMP_ALERT_MS, 0L)

  fun setLastTempAlertAtMs(timestampMs: Long) {
    prefs.edit().putLong(KEY_LAST_TEMP_ALERT_MS, timestampMs).apply()
  }

  fun getDefaultIgnoredForceStopPackages(): Set<String> {
    val defaults = linkedSetOf(appContext.packageName, DEFAULT_SETTINGS_PACKAGE)
    val pm = appContext.packageManager
    val resolvedSettingsPkg =
      runCatching {
          val intent = Intent(Settings.ACTION_SETTINGS)
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.resolveActivity(
              intent,
              PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()),
            )
          } else {
            @Suppress("DEPRECATION")
            pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
          }?.activityInfo?.packageName
        }
        .getOrNull()
    if (!resolvedSettingsPkg.isNullOrBlank()) {
      defaults.add(resolvedSettingsPkg)
    }
    return defaults
  }

  fun getIgnoredForceStopPackages(): Set<String> {
    val saved = prefs.getStringSet(KEY_IGNORED_FORCE_STOP_PACKAGES, null)?.toSet()
    val initialized = prefs.getBoolean(KEY_DEFAULT_IGNORE_INITIALIZED, false)
    if (!initialized) {
      val merged = saved.orEmpty() + getDefaultIgnoredForceStopPackages()
      prefs
        .edit()
        .putStringSet(KEY_IGNORED_FORCE_STOP_PACKAGES, merged)
        .putBoolean(KEY_DEFAULT_IGNORE_INITIALIZED, true)
        .apply()
      return merged
    }
    return saved.orEmpty()
  }

  fun setIgnoredForceStopPackages(packages: Set<String>) {
    prefs
      .edit()
      .putStringSet(KEY_IGNORED_FORCE_STOP_PACKAGES, packages.toSet())
      .putBoolean(KEY_DEFAULT_IGNORE_INITIALIZED, true)
      .apply()
  }

  fun resetIgnoredForceStopPackagesToDefault(): Set<String> {
    val defaults = getDefaultIgnoredForceStopPackages()
    setIgnoredForceStopPackages(defaults)
    return defaults
  }

  fun toggleIgnoredForceStopPackage(packageName: String): Set<String> {
    val updated = getIgnoredForceStopPackages().toMutableSet()
    if (!updated.add(packageName)) {
      updated.remove(packageName)
    }
    setIgnoredForceStopPackages(updated)
    return updated
  }

  companion object {
    const val DEFAULT_SETTINGS_PACKAGE = "com.android.settings"
    private const val PREFS_NAME = "pulsecore_guard_prefs"
    private const val KEY_GUARD_ENABLED = "guard_enabled"
    private const val KEY_RAM_THRESHOLD = "ram_threshold"
    private const val KEY_TEMP_THRESHOLD = "temp_threshold"
    private const val KEY_LAST_RAM_ALERT_MS = "last_ram_alert_ms"
    private const val KEY_LAST_TEMP_ALERT_MS = "last_temp_alert_ms"
    private const val KEY_IGNORED_FORCE_STOP_PACKAGES = "ignored_force_stop_packages"
    private const val KEY_DEFAULT_IGNORE_INITIALIZED = "default_ignore_initialized"
  }
}
