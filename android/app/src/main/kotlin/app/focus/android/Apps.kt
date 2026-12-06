package app.focus.android

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Process
import android.provider.Settings
import app.focus.core.AppCategory
import app.focus.core.InstalledApp

fun launchableApps(context: Context): List<InstalledApp> {
    val pm = context.packageManager
    val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return pm.queryIntentActivities(launcher, 0)
        .map { it.activityInfo.applicationInfo }
        .filter { it.packageName != context.packageName }
        .distinctBy { it.packageName }
        .map { InstalledApp(it.packageName, categoryOf(it)) }
}

@Suppress("DEPRECATION")
private fun categoryOf(info: ApplicationInfo): AppCategory? =
    AppCategory.fromAndroid(info.category).takeIf { it != null }
        ?: AppCategory.GAMES.takeIf { info.flags and ApplicationInfo.FLAG_IS_GAME != 0 }

fun appLabel(context: Context, packageName: String): String =
    runCatching {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
    }.getOrDefault(packageName)

fun hasUsageAccess(context: Context): Boolean {
    val ops = context.getSystemService(AppOpsManager::class.java)
    return ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName) ==
        AppOpsManager.MODE_ALLOWED
}

fun hasOverlayAccess(context: Context): Boolean = Settings.canDrawOverlays(context)

fun foregroundPackage(context: Context, nowMs: Long): String? {
    val usage = context.getSystemService(UsageStatsManager::class.java)
    val events = usage.queryEvents(nowMs - 10_000, nowMs)
    val event = UsageEvents.Event()
    var latest: String? = null
    while (events.hasNextEvent()) {
        events.getNextEvent(event)
        if (event.eventType == UsageEvents.Event.ACTIVITY_RESUMED) latest = event.packageName
    }
    return latest
}

fun launcherPackage(context: Context): String? {
    val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
    return context.packageManager.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
}
