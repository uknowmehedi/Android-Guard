package com.example.system

import android.app.ActivityManager
import android.app.AppOpsManager
import android.app.usage.StorageStatsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Process
import android.os.StatFs
import android.os.storage.StorageManager
import android.provider.Settings
import com.example.data.GuardPreferences
import com.example.model.CacheSortMode
import com.example.model.InstalledAppCacheInfo
import com.example.model.OptimizationResult
import com.example.model.OptimizationSource
import com.example.model.RunningAppInfo
import com.example.model.TaskActionType
import java.io.File
import java.util.Locale

class SystemOptimizer(private val context: Context) {

  fun getRunningBackgroundApps(
    includeSystemApps: Boolean = false,
    ignoredPackages: Set<String> = GuardPreferences(context).getIgnoredForceStopPackages(),
    defaultIgnoredPackages: Set<String> =
      GuardPreferences(context).getDefaultIgnoredForceStopPackages(),
  ): List<RunningAppInfo> {
    val pm = context.packageManager
    val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
    val selfPkg = context.packageName

    val activePackages =
      am?.runningAppProcesses
        ?.flatMap { proc -> proc.pkgList?.toList().orEmpty() }
        ?.toSet()
        .orEmpty()

    val recentlyUsedPackages: Set<String> =
      if (hasUsageStatsPermission()) {
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
        val now = System.currentTimeMillis()
        val windowStart = now - 6L * 60L * 60L * 1000L
        runCatching {
            usm?.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, windowStart, now)
              ?.filter { it.lastTimeUsed >= windowStart }
              ?.mapNotNull { it.packageName }
              ?.toSet()
          }
          .getOrNull()
          .orEmpty()
      } else {
        emptySet()
      }

    val apps =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0L))
      } else {
        @Suppress("DEPRECATION")
        pm.getInstalledApplications(0)
      }

    return apps
      .mapNotNull { appInfo ->
        val pkg = appInfo.packageName
        val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
        val isExplicitOrDefaultIgnore = pkg in ignoredPackages || pkg in defaultIgnoredPackages
        if (!isExplicitOrDefaultIgnore && !includeSystemApps && isSystem) return@mapNotNull null

        val label =
          runCatching { pm.getApplicationLabel(appInfo).toString() }
            .getOrDefault(pkg)
            .ifBlank { pkg }
        val isStopped = (appInfo.flags and ApplicationInfo.FLAG_STOPPED) != 0
        val importance =
          when {
            pkg == selfPkg -> "Android Guard"
            pkg in activePackages -> "Active"
            !isStopped && pkg in recentlyUsedPackages -> "Recently Used"
            isStopped -> "Stopped"
            else -> "Background"
          }
        val isIgnored = pkg in ignoredPackages
        RunningAppInfo(
          packageName = pkg,
          appName = label,
          isSystemApp = isSystem,
          estimatedImportance = importance,
          isSelected = pkg != selfPkg && !isIgnored,
          isIgnored = isIgnored,
        )
      }
      .distinctBy { it.packageName }
      .sortedWith(
        compareBy<RunningAppInfo> { it.isIgnored }
          .thenBy {
            when (it.estimatedImportance) {
              "Active" -> 0
              "Recently Used" -> 1
              "Background" -> 2
              else -> 3
            }
          }
          .thenBy { it.appName.lowercase(Locale.getDefault()) }
      )
  }

  fun getAvailableRamBytes(): Long {
    val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
    val memInfo = ActivityManager.MemoryInfo()
    am?.getMemoryInfo(memInfo)
    return memInfo.availMem.coerceAtLeast(0L)
  }

  fun getAvailableStorageBytes(): Long {
    return runCatching {
      StatFs(Environment.getDataDirectory().path).availableBytes.coerceAtLeast(0L)
    }.getOrDefault(0L)
  }

  fun getThirdPartyResourceSnapshots(
    ignoredPackages: Set<String> = GuardPreferences(context).getIgnoredForceStopPackages(),
    stepDelayProvider: () -> Long = { 0L },
    shouldAbort: () -> Boolean = { false },
  ): List<RunningAppInfo> {
    val pm = context.packageManager
    val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
    val selfPkg = context.packageName
    val protectedPackages =
      ignoredPackages + GuardPreferences(context).getDefaultIgnoredForceStopPackages()

    val activePackages =
      am?.runningAppProcesses
        ?.flatMap { proc -> proc.pkgList?.toList().orEmpty() }
        ?.toSet()
        .orEmpty()

    val recentlyUsedPackages: Set<String> =
      if (hasUsageStatsPermission()) {
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
        val now = System.currentTimeMillis()
        val windowStart = now - 6L * 60L * 60L * 1000L
        runCatching {
            usm?.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, windowStart, now)
              ?.filter { it.lastTimeUsed >= windowStart }
              ?.mapNotNull { it.packageName }
              ?.toSet()
          }
          .getOrNull()
          .orEmpty()
      } else {
        emptySet()
      }

    val apps =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0L))
      } else {
        @Suppress("DEPRECATION")
        pm.getInstalledApplications(0)
      }

    val thirdPartyList = ArrayList<RunningAppInfo>()
    for (appInfo in apps) {
      if (shouldAbort()) break
      val stepDelay = stepDelayProvider()
      if (stepDelay < 0L) break
      if (!isSafeThirdPartyApplication(appInfo, selfPkg, protectedPackages)) continue

      val pkg = appInfo.packageName
      val label =
        runCatching { pm.getApplicationLabel(appInfo).toString() }
          .getOrDefault(pkg)
          .ifBlank { pkg }
      val isStopped = (appInfo.flags and ApplicationInfo.FLAG_STOPPED) != 0
      val importance =
        when {
          pkg in activePackages -> "Active"
          !isStopped && pkg in recentlyUsedPackages -> "Recently Used"
          isStopped -> "Stopped"
          else -> "Background"
        }
      thirdPartyList.add(
        RunningAppInfo(
          packageName = pkg,
          appName = label,
          isSystemApp = false,
          estimatedImportance = importance,
          isSelected = true,
          isIgnored = false,
        )
      )
      if (stepDelay > 0L) {
        try {
          Thread.sleep(stepDelay.coerceAtMost(500L))
        } catch (_: InterruptedException) {
          Thread.currentThread().interrupt()
          break
        }
      }
    }
    return thirdPartyList.distinctBy { it.packageName }
  }

  fun optimizeRam(
    source: OptimizationSource,
    ignoredPackages: Set<String> = GuardPreferences(context).getIgnoredForceStopPackages(),
    targetPackages: List<String>? = null,
  ): OptimizationResult {
    val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
    val pm = context.packageManager
    val beforeMem = ActivityManager.MemoryInfo()
    am?.getMemoryInfo(beforeMem)
    val beforeAvailMb = beforeMem.availMem / (1024L * 1024L)

    val selfPkg = context.packageName
    val resolvedTargets =
      if (targetPackages != null) {
        targetPackages.filter { it.isNotBlank() && it != selfPkg && it !in ignoredPackages }.distinct()
      } else {
        getThirdPartyResourceSnapshots(ignoredPackages = ignoredPackages)
          .map { it.packageName }
      }

    var trimmedCount = 0
    resolvedTargets.forEach { pkg ->
      if (pkg == selfPkg || pkg in ignoredPackages) return@forEach
      val installedInfo =
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
              pm.getApplicationInfo(pkg, PackageManager.ApplicationInfoFlags.of(0L))
            } else {
              @Suppress("DEPRECATION")
              pm.getApplicationInfo(pkg, 0)
            }
          }
          .getOrNull()
      if (
        installedInfo != null &&
          !isSafeThirdPartyApplication(installedInfo, selfPkg, ignoredPackages)
      ) {
        return@forEach
      }
      try {
        am?.killBackgroundProcesses(pkg)
        trimmedCount++
      } catch (_: SecurityException) {
        // Ignore protected processes
      }
    }

    val afterMem = ActivityManager.MemoryInfo()
    am?.getMemoryInfo(afterMem)
    val afterAvailMb = afterMem.availMem / (1024L * 1024L)
    val freedMb = (afterAvailMb - beforeAvailMb).coerceAtLeast(0L)

    return OptimizationResult(
      actionType = TaskActionType.RAM_OPTIMIZE,
      source = source,
      ramFreedMb = freedMb,
      cacheFreedBytes = 0L,
      processesStopped = trimmedCount,
    )
  }

  fun clearAppCache(source: OptimizationSource): OptimizationResult {
    var freedBytes = 0L
    val cacheDirs =
      listOfNotNull(
        context.cacheDir,
        context.codeCacheDir,
        context.externalCacheDir,
      )
    cacheDirs.forEach { dir ->
      freedBytes += deleteDirectoryContents(dir)
    }

    return OptimizationResult(
      actionType = TaskActionType.CACHE_CLEAN,
      source = source,
      ramFreedMb = 0L,
      cacheFreedBytes = freedBytes,
      processesStopped = 0,
    )
  }

  fun buildSystemCacheClearIntent(): Intent? {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      Intent(StorageManager.ACTION_CLEAR_APP_CACHE)
    } else {
      Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS)
    }
  }

  fun buildAppDetailsIntent(packageName: String): Intent {
    return Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
      data = Uri.fromParts("package", packageName, null)
      addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    }
  }

  fun hasUsageStatsPermission(): Boolean {
    val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return false
    val mode =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        appOps.unsafeCheckOpNoThrow(
          AppOpsManager.OPSTR_GET_USAGE_STATS,
          Process.myUid(),
          context.packageName,
        )
      } else {
        @Suppress("DEPRECATION")
        appOps.checkOpNoThrow(
          AppOpsManager.OPSTR_GET_USAGE_STATS,
          Process.myUid(),
          context.packageName,
        )
      }
    return mode == AppOpsManager.MODE_ALLOWED
  }

  fun buildUsageAccessSettingsIntent(): Intent {
    return Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).apply {
      addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
  }

  fun getInstalledAppsCacheInfo(includeSystemApps: Boolean = true): List<InstalledAppCacheInfo> {
    val pm = context.packageManager
    val apps =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0L))
      } else {
        @Suppress("DEPRECATION")
        pm.getInstalledApplications(0)
      }

    val usageGranted = hasUsageStatsPermission()
    val storageStatsManager =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        context.getSystemService(Context.STORAGE_STATS_SERVICE) as? StorageStatsManager
      } else {
        null
      }
    val userHandle = Process.myUserHandle()

    val mapped =
      apps
        .mapNotNull { appInfo ->
          val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
          if (!includeSystemApps && isSystem) return@mapNotNull null

          val label =
            runCatching { pm.getApplicationLabel(appInfo).toString() }
              .getOrDefault(appInfo.packageName)
              .ifBlank { appInfo.packageName }

          val cacheBytes =
            if (appInfo.packageName == context.packageName) {
              calculateDirectorySize(context.cacheDir) +
                calculateDirectorySize(context.codeCacheDir) +
                calculateDirectorySize(context.externalCacheDir)
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && storageStatsManager != null && usageGranted) {
              runCatching {
                val uuid = appInfo.storageUuid
                storageStatsManager.queryStatsForPackage(uuid, appInfo.packageName, userHandle).cacheBytes
              }.getOrDefault(0L)
            } else {
              0L
            }

          InstalledAppCacheInfo(
            packageName = appInfo.packageName,
            appName = label,
            cacheBytes = cacheBytes.coerceAtLeast(0L),
            isSystemApp = isSystem,
            isSelected = true,
          )
        }
        .distinctBy { it.packageName }
        .sortedBy { it.appName.lowercase(Locale.getDefault()) }

    return filterAppsUsingCache(mapped)
  }

  private fun calculateDirectorySize(dir: File?): Long {
    if (dir == null || !dir.exists()) return 0L
    var total = 0L
    dir.listFiles()?.forEach { child ->
      total += if (child.isDirectory) calculateDirectorySize(child) else child.length()
    }
    return total
  }

  private fun deleteDirectoryContents(dir: File?): Long {
    if (dir == null || !dir.exists()) return 0L
    var bytesDeleted = 0L
    dir.listFiles()?.forEach { child ->
      bytesDeleted +=
        if (child.isDirectory) {
          val sub = deleteDirectoryContents(child)
          child.delete()
          sub
        } else {
          val len = child.length()
          if (child.delete()) len else 0L
        }
    }
    return bytesDeleted
  }

  companion object {
    const val MIN_CACHE_DISPLAY_BYTES = 100L * 1024L
    private const val SYSTEM_PROTECTED_FLAGS =
      ApplicationInfo.FLAG_SYSTEM or
        ApplicationInfo.FLAG_UPDATED_SYSTEM_APP or
        ApplicationInfo.FLAG_PERSISTENT

    fun isSafeThirdPartyApplication(
      appInfo: ApplicationInfo,
      selfPkg: String,
      protectedPackages: Set<String>,
    ): Boolean {
      val pkg = appInfo.packageName
      if (pkg.isBlank() || pkg == selfPkg || pkg in protectedPackages) return false
      if ((appInfo.flags and SYSTEM_PROTECTED_FLAGS) != 0) return false
      if (appInfo.uid in 1 until Process.FIRST_APPLICATION_UID) return false
      return true
    }

    fun filterAppsUsingCache(apps: List<InstalledAppCacheInfo>): List<InstalledAppCacheInfo> {
      return apps.filter { it.cacheBytes >= MIN_CACHE_DISPLAY_BYTES }
    }

    fun sortAppCaches(
      apps: List<InstalledAppCacheInfo>,
      mode: CacheSortMode,
    ): List<InstalledAppCacheInfo> {
      return when (mode) {
        CacheSortMode.NAME_ASC ->
          apps.sortedWith(
            compareBy<InstalledAppCacheInfo> { it.appName.lowercase(Locale.getDefault()) }
              .thenByDescending { it.cacheBytes }
          )
        CacheSortMode.CACHE_DESC ->
          apps.sortedWith(
            compareByDescending<InstalledAppCacheInfo> { it.cacheBytes }
              .thenBy { it.appName.lowercase(Locale.getDefault()) }
          )
      }
    }

    fun formatCacheSize(bytes: Long): String {
      val safe = bytes.coerceAtLeast(0L)
      val gb = safe / (1024.0 * 1024.0 * 1024.0)
      val mb = safe / (1024.0 * 1024.0)
      val kb = safe / 1024.0
      return when {
        gb >= 1.0 -> String.format(Locale.US, "%.2fGB", gb)
        mb >= 1.0 -> String.format(Locale.US, "%.2fMB", mb)
        kb >= 1.0 -> String.format(Locale.US, "%.2fKB", kb)
        else -> "${safe}B"
      }
    }

    fun formatRamFreedSize(bytes: Long): String {
      val safe = bytes.coerceAtLeast(0L)
      if (safe == 0L) return "0 MB"
      val gb = safe / (1024.0 * 1024.0 * 1024.0)
      val mb = safe / (1024.0 * 1024.0)
      val kb = safe / 1024.0
      return when {
        gb >= 1.0 -> String.format(Locale.US, "%.2f GB", gb)
        mb >= 1.0 -> String.format(Locale.US, "%.1f MB", mb).replace(".0 MB", " MB")
        else -> String.format(Locale.US, "%.0f KB", kb.coerceAtLeast(1.0))
      }
    }
  }
}
