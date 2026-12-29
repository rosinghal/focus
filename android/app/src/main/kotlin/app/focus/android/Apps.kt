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
import app.focus.core.rememberCategories
import app.focus.core.withRemembered

fun launchableApps(context: Context): List<InstalledApp> {
    val pm = context.packageManager
    val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    val browsers = browserPackages(context)
    val reported = pm.queryIntentActivities(launcher, 0)
        .map { it.activityInfo.applicationInfo }
        .filter { it.packageName != context.packageName }
        .distinctBy { it.packageName }
        .map { InstalledApp(it.packageName, categoryOf(it, browsers)) }
    val before = loadSeenCategories(context)
    val seen = rememberCategories(before, reported)
    if (seen != before) saveSeenCategories(context, seen)
    return withRemembered(reported, seen)
}

fun browserPackages(context: Context): Set<String> {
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

data class ForegroundScan(val latest: Foreground?, val visible: Set<String>, val lastWebApp: String?)

fun foregroundApp(context: Context, fromMs: Long, nowMs: Long, visible: Set<String>, lastWebApp: String?): ForegroundScan {
    val usage = context.getSystemService(UsageStatsManager::class.java)
    val events = usage.queryEvents(fromMs, nowMs)
    val event = UsageEvents.Event()
    var latest: Foreground? = null
    var seen = visible
    var webApp = lastWebApp
    while (events.hasNextEvent()) {
        events.getNextEvent(event)
        val activity = "${event.packageName}/${event.className.orEmpty()}"
        when (event.eventType) {
            UsageEvents.Event.ACTIVITY_RESUMED -> {
                latest = Foreground(event.packageName, event.className.orEmpty())
                seen = app.focus.core.visibleAfter(seen, activity, true)
                webApp = app.focus.core.webAppAfter(webApp, event.packageName)
            }
            UsageEvents.Event.ACTIVITY_PAUSED, UsageEvents.Event.ACTIVITY_STOPPED -> seen = app.focus.core.visibleAfter(seen, activity, false)
        }
    }
    return ForegroundScan(latest, seen, webApp)
}

val PAYMENT_PACKAGES = setOf(
    "com.google.android.apps.walletnfcrel",
    "com.google.android.apps.nbu.paisa.user",
    "com.samsung.android.spay",
    "com.samsung.android.samsungpay.gear",
)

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
    "com.google.android.gms",
    "com.android.intentresolver",
    "com.google.android.photopicker",
    "com.google.android.apps.walletnfcrel",
    "com.google.android.apps.nbu.paisa.user",
    "com.samsung.android.spay",
    "com.samsung.android.samsungpay.gear",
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

fun sleepHomeApps(context: Context, sleepBlocked: Set<String>, shown: Set<String>, names: Map<String, String>): List<SleepApp> {
    val pm = context.packageManager
    val shortcuts = defaultApps(context).all()
    val essential = essentialApps(context)
    return launchableApps(context)
        .map { it.packageName }
        .filter { (it !in sleepBlocked || it in essential) && it !in shortcuts && it in shown }
        .map { SleepApp(it, names[it] ?: appLabel(context, it)) }
        .sortedBy { it.label.lowercase() }
}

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

/** A cloned or work-profile copy of an app is listed as `<package>#clone:<user serial>`. */
const val CLONE_MARK = "#clone:"

fun packageOfKey(key: String) = key.substringBefore(CLONE_MARK)

/** Apps in other profiles of this phone (OnePlus parallel apps, work profile), which the main app list never shows. */
fun cloneApps(context: Context): List<SleepApp> {
    val launcherApps = context.getSystemService(android.content.pm.LauncherApps::class.java) ?: return emptyList()
    val users = context.getSystemService(android.os.UserManager::class.java) ?: return emptyList()
    val pm = context.packageManager
    return runCatching {
        launcherApps.profiles.filter { it != Process.myUserHandle() }.flatMap { user ->
            val serial = users.getSerialNumberForUser(user)
            launcherApps.getActivityList(null, user).distinctBy { it.applicationInfo.packageName }.map { info ->
                val plain = info.label.toString()
                val badged = pm.getUserBadgedLabel(plain, user).toString()
                SleepApp("${info.applicationInfo.packageName}$CLONE_MARK$serial", if (badged == plain) "$plain (clone)" else badged)
            }
        }
    }.getOrElse {
        logEvent(context, "ERROR clone apps: $it")
        emptyList()
    }
}

/** Adds the clones of the apps already in this list. */
fun withClones(apps: List<SleepApp>, clones: List<SleepApp>): List<SleepApp> {
    val packages = apps.map { it.packageName }.toSet()
    return (apps + clones.filter { packageOfKey(it.packageName) in packages }).sortedBy { it.label.lowercase() }
}

/** Clones picked on their own (by their clone key) whose original app is allowed here. */
fun pickedClones(clones: List<SleepApp>, allowed: Set<String>, picked: (String) -> Boolean, names: Map<String, String>): List<SleepApp> =
    clones.filter { packageOfKey(it.packageName) in allowed && picked(it.packageName) }
        .map { SleepApp(it.packageName, names[it.packageName] ?: it.label) }

/** Starts a clone from its key; false when it is not one or can no longer be found. */
fun launchClone(context: Context, key: String): Boolean {
    if (CLONE_MARK !in key) return false
    val launcherApps = context.getSystemService(android.content.pm.LauncherApps::class.java) ?: return true
    val users = context.getSystemService(android.os.UserManager::class.java) ?: return true
    runCatching {
        val user = users.getUserForSerialNumber(key.substringAfter(CLONE_MARK).toLong()) ?: error("user gone")
        val info = launcherApps.getActivityList(packageOfKey(key), user).first()
        launcherApps.startMainActivity(info.componentName, user, null, null)
    }.onFailure { logEvent(context, "ERROR clone launch $key: $it") }
    return true
}
