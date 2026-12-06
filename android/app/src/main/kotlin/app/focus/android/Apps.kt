package app.focus.android

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import androidx.compose.ui.graphics.asImageBitmap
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
    val browsers = browserPackages(context)
    return pm.queryIntentActivities(launcher, 0)
        .map { it.activityInfo.applicationInfo }
        .filter { it.packageName != context.packageName }
        .distinctBy { it.packageName }
        .map { InstalledApp(it.packageName, categoryOf(it, browsers)) }
}

private fun browserPackages(context: Context): Set<String> {
    val web = Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://example.com")).addCategory(Intent.CATEGORY_BROWSABLE)
    return context.packageManager.queryIntentActivities(web, PackageManager.MATCH_ALL).map { it.activityInfo.packageName }.toSet()
}

@Suppress("DEPRECATION")
private fun categoryOf(info: ApplicationInfo, browsers: Set<String>): AppCategory? =
    AppCategory.BROWSERS.takeIf { info.packageName in browsers }
        ?: AppCategory.fromAndroid(info.category)
        ?: AppCategory.GAMES.takeIf { info.flags and ApplicationInfo.FLAG_IS_GAME != 0 }
        ?: AppCategory.UTILITIES.takeIf { info.flags and ApplicationInfo.FLAG_SYSTEM != 0 }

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

data class Foreground(val packageName: String, val className: String)

fun foregroundApp(context: Context, fromMs: Long, nowMs: Long): Foreground? {
    val usage = context.getSystemService(UsageStatsManager::class.java)
    val events = usage.queryEvents(fromMs, nowMs)
    val event = UsageEvents.Event()
    var latest: Foreground? = null
    while (events.hasNextEvent()) {
        events.getNextEvent(event)
        if (event.eventType == UsageEvents.Event.ACTIVITY_RESUMED) latest = Foreground(event.packageName, event.className.orEmpty())
    }
    return latest
}

private val ESSENTIAL_PACKAGES = setOf(
    "android",
    "com.android.systemui",
    "com.android.phone",
    "com.android.server.telecom",
    "com.android.incallui",
    "com.android.emergency",
    "com.android.contacts",
    "com.google.android.contacts",
    "com.google.android.deskclock",
    "com.android.deskclock",
    "com.google.android.permissioncontroller",
    "com.android.permissioncontroller",
    "com.google.android.packageinstaller",
    "com.android.packageinstaller",
)

data class DefaultApps(val phone: String?, val messages: String?, val camera: String?) {
    fun all() = listOfNotNull(phone, messages, camera).toSet()
}

fun defaultApps(context: Context): DefaultApps {
    val pm = context.packageManager
    fun installed(pkg: String) = runCatching { pm.getApplicationInfo(pkg, 0) }.isSuccess
    fun resolved(intent: Intent) = pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName?.takeIf { it != "android" }
    val phone = context.getSystemService(android.telecom.TelecomManager::class.java)?.defaultDialerPackage
        ?: listOf("com.google.android.dialer", "com.android.dialer").firstOrNull(::installed)
    val messages = android.provider.Telephony.Sms.getDefaultSmsPackage(context)
        ?: listOf("com.google.android.apps.messaging", "com.android.mms").firstOrNull(::installed)
    val camera = resolved(Intent(android.provider.MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA))
        ?: resolved(Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE))
    return DefaultApps(phone, messages, camera)
}

fun essentialApps(context: Context): Set<String> {
    val pm = context.packageManager
    val clock = Intent(android.provider.AlarmClock.ACTION_SHOW_ALARMS)
    val defaultClock = pm.resolveActivity(clock, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
    val systemClocks = pm.queryIntentActivities(clock, PackageManager.MATCH_ALL)
        .filter { it.activityInfo.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM != 0 }
        .map { it.activityInfo.packageName }
    return (ESSENTIAL_PACKAGES + listOfNotNull(defaultClock) + systemClocks + defaultApps(context).all() + context.packageName)
        .filter { it == "android" || runCatching { pm.getApplicationInfo(it, 0) }.isSuccess }
        .toSet()
}

fun launcherPackage(context: Context): String? {
    val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
    return context.packageManager.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
}

data class SleepApp(val packageName: String, val label: String)

fun sleepHomeApps(context: Context, extraAllowed: Set<String>): List<SleepApp> {
    val pm = context.packageManager
    val shortcuts = defaultApps(context).all()
    val allowed = essentialApps(context) + extraAllowed
    return launchableApps(context)
        .map { it.packageName }
        .filter { it in allowed && it !in shortcuts }
        .map { SleepApp(it, appLabel(context, it)) }
        .sortedBy { it.label.lowercase() }
}

fun siteWatcherEnabled(context: Context): Boolean {
    val enabled = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
    val name = android.content.ComponentName(context, SiteWatcherService::class.java)
    return enabled.split(':').any { it.equals(name.flattenToString(), true) || it.equals(name.flattenToShortString(), true) }
}

fun appIcon(context: Context, packageName: String): androidx.compose.ui.graphics.ImageBitmap? =
    runCatching {
        val drawable = context.packageManager.getApplicationIcon(packageName)
        val bitmap = android.graphics.Bitmap.createBitmap(144, 144, android.graphics.Bitmap.Config.ARGB_8888)
        drawable.setBounds(0, 0, 144, 144)
        drawable.draw(android.graphics.Canvas(bitmap))
        bitmap.asImageBitmap()
    }.getOrNull()

fun appUsage(context: Context, nowMs: Long = System.currentTimeMillis()): Map<String, Long> {
    if (!hasUsageAccess(context)) return emptyMap()
    val events = context.getSystemService(UsageStatsManager::class.java).queryEvents(nowMs - 24 * 3_600_000L, nowMs)
    val found = mutableListOf<app.focus.core.UsageEvent>()
    val event = UsageEvents.Event()
    while (events.hasNextEvent()) {
        events.getNextEvent(event)
        when (event.eventType) {
            UsageEvents.Event.ACTIVITY_RESUMED -> found += app.focus.core.UsageEvent(event.packageName, true, event.timeStamp)
            UsageEvents.Event.ACTIVITY_PAUSED -> found += app.focus.core.UsageEvent(event.packageName, false, event.timeStamp)
        }
    }
    return app.focus.core.foregroundMs(found, nowMs)
}

fun actionIntent(action: DefaultAction, packageName: String?): Intent =
    Intent(action.intent).apply { packageName?.let(::setPackage) }

enum class DefaultAction(val intent: Intent) {
    PHONE(Intent(Intent.ACTION_DIAL)),
    MESSAGES(Intent(Intent.ACTION_SENDTO, android.net.Uri.parse("smsto:"))),
    CAMERA(Intent(android.provider.MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)),
}

fun actionIcon(context: Context, action: DefaultAction, packageName: String?): androidx.compose.ui.graphics.ImageBitmap? {
    val pm = context.packageManager
    val drawable = runCatching {
        pm.resolveActivity(actionIntent(action, packageName), 0)?.loadIcon(pm)
    }.getOrNull() ?: return packageName?.let { appIcon(context, it) }
    return runCatching {
        val bitmap = android.graphics.Bitmap.createBitmap(144, 144, android.graphics.Bitmap.Config.ARGB_8888)
        drawable.setBounds(0, 0, 144, 144)
        drawable.draw(android.graphics.Canvas(bitmap))
        bitmap.asImageBitmap()
    }.getOrNull()
}
