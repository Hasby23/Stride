package com.example.devicemonitorv2.data.source

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import com.example.devicemonitorv2.domain.model.InstalledAppInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

interface InstalledAppsDataSource {
    suspend fun loadLaunchableApps(): List<InstalledAppInfo>
}

class AndroidInstalledAppsDataSource(
    private val context: Context,
) : InstalledAppsDataSource {

    override suspend fun loadLaunchableApps(): List<InstalledAppInfo> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val launcherIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }

        val resolveInfos = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(
                    launcherIntent,
                    PackageManager.ResolveInfoFlags.of(0L),
                )
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(launcherIntent, 0)
            }
        }.getOrDefault(emptyList())

        val selfPackage = context.packageName
        val uniqueByPackage = LinkedHashMap<String, InstalledAppInfo>()

        for (info in resolveInfos) {
            val pkg = info.activityInfo?.packageName?.trim().orEmpty()
            if (pkg.isBlank() || pkg == selfPackage || uniqueByPackage.containsKey(pkg)) continue
            val label = runCatching { info.loadLabel(pm).toString().trim() }
                .getOrDefault("")
                .ifBlank { pkg.substringAfterLast('.') }
            uniqueByPackage[pkg] = InstalledAppInfo(
                packageName = pkg,
                appName = label,
            )
        }

        uniqueByPackage.values.sortedWith(
            compareBy<InstalledAppInfo> { it.appName.lowercase() }
                .thenBy { it.packageName },
        )
    }
}
