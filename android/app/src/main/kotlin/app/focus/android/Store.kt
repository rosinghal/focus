package app.focus.android

import android.content.Context
import app.focus.core.AppCategory
import app.focus.core.Config
import app.focus.core.Entertainment
import app.focus.core.EventKind
import app.focus.core.HistoryEvent
import app.focus.core.addEvent
import app.focus.core.decodeEvent
import app.focus.core.encodeEvent
import app.focus.core.endActiveEvent
import app.focus.core.LockState
import app.focus.core.Schedule

private fun prefs(context: Context) = context.getSharedPreferences("focus", Context.MODE_PRIVATE)

private fun migrateSleepBlocked(context: Context) {
    val p = prefs(context)
    if (p.contains("sleepBlocked") || p.contains("sleepCategories")) return
    val setup = p.getBoolean("setupDone", false) || p.getString("passcodeHash", null) != null
    if (!setup) return
    val allowed = essentialApps(context) + p.getStringSet("extraAllowed", emptySet()).orEmpty()
    val blocked = launchableApps(context).map { it.packageName }.filter { it !in allowed }.toSet()
    p.edit().putStringSet("sleepBlocked", blocked).apply()
}

fun loadConfig(context: Context): Config {
    migrateSleepBlocked(context)
    val p = prefs(context)
    return Config(
        schedule = Schedule(p.getString("start", "20:00").orEmpty(), p.getString("end", "08:00").orEmpty()),
        entertainment = Entertainment(
            categories = p.getStringSet("categories", emptySet()).orEmpty()
                .mapNotNull { AppCategory.fromId(it) }.toSet(),
            alwaysBlocked = p.getStringSet("alwaysBlocked", emptySet()).orEmpty(),
            neverBlocked = p.getStringSet("neverBlocked", emptySet()).orEmpty(),
            sites = p.getStringSet("sites", emptySet()).orEmpty(),
            customCategories = p.getStringSet("customCategories", emptySet()).orEmpty(),
            removedCategories = p.getStringSet("removedCategories", emptySet()).orEmpty(),
            categoryOverrides = p.getStringSet("categoryOverrides", emptySet()).orEmpty().mapNotNull { entry ->
                val (pkg, name) = entry.split("=", limit = 2).takeIf { it.size == 2 } ?: return@mapNotNull null
                AppCategory.fromId(name)?.let { pkg to it }
            }.toMap(),
        ),
        extraAllowed = p.getStringSet("extraAllowed", emptySet()).orEmpty(),
        sleep = Entertainment(
            categories = p.getStringSet("sleepCategories", emptySet()).orEmpty().mapNotNull { AppCategory.fromId(it) }.toSet(),
            alwaysBlocked = p.getStringSet("sleepBlocked", emptySet()).orEmpty(),
            neverBlocked = p.getStringSet("sleepNever", emptySet()).orEmpty(),
        ),
        homeApps = p.getStringSet("homeApps", emptySet()).orEmpty(),
        homeNames = p.getStringSet("homeNames", emptySet()).orEmpty().mapNotNull { entry ->
            entry.split("=", limit = 2).takeIf { it.size == 2 && it[1].isNotBlank() }?.let { it[0] to it[1] }
        }.toMap(),
        setupDone = p.getBoolean("setupDone", false) || p.getString("passcodeHash", null) != null,
    )
}

fun saveConfig(context: Context, config: Config) {
    prefs(context).edit()
        .putString("start", config.schedule.start)
        .putString("end", config.schedule.end)
        .putBoolean("setupDone", config.setupDone)
        .putStringSet("categories", config.entertainment.categories.map { it.id }.toSet())
        .putStringSet("customCategories", config.entertainment.customCategories)
        .putStringSet("removedCategories", config.entertainment.removedCategories)
        .putStringSet("alwaysBlocked", config.entertainment.alwaysBlocked)
        .putStringSet("neverBlocked", config.entertainment.neverBlocked)
        .putStringSet("sites", config.entertainment.sites)
        .putStringSet("categoryOverrides", config.entertainment.categoryOverrides.map { (pkg, category) -> "$pkg=${category.id}" }.toSet())
        .putStringSet("extraAllowed", config.extraAllowed)
        .putStringSet("sleepCategories", config.sleep.categories.map { it.id }.toSet())
        .putStringSet("sleepBlocked", config.sleep.alwaysBlocked)
        .putStringSet("sleepNever", config.sleep.neverBlocked)
        .putStringSet("homeApps", config.homeApps)
        .putStringSet("homeNames", config.homeNames.map { (pkg, name) -> "$pkg=$name" }.toSet())
        .remove("hiddenFromHome")
        .remove("passcodeSalt")
        .remove("passcodeHash")
        .apply()
}

fun loadLockState(context: Context): LockState {
    val p = prefs(context)
    return LockState(
        bypassUntil = p.getLong("bypassUntil", 0),
        graceUsedAt = p.getLong("graceUsedAt", 0),
        unlockUsedAt = maxOf(p.getLong("unlockUsedAt", 0), p.getLong("passcodeUsedAt", 0)),
        unlockRequestedAt = p.getLong("unlockRequestedAt", 0).takeIf { it > 0 },
    )
}

fun saveLockState(context: Context, state: LockState) {
    prefs(context).edit()
        .putLong("bypassUntil", state.bypassUntil)
        .putLong("graceUsedAt", state.graceUsedAt)
        .putLong("unlockUsedAt", state.unlockUsedAt)
        .putLong("unlockRequestedAt", state.unlockRequestedAt ?: 0)
        .apply()
}

fun loadPreviewUntil(context: Context): Long = prefs(context).getLong("previewUntil", 0)

fun savePreviewUntil(context: Context, until: Long) {
    prefs(context).edit().putLong("previewUntil", until).apply()
}

fun loadUpdateNextAt(context: Context): Long = prefs(context).getLong("updateNextAt", 0)

fun saveUpdateNextAt(context: Context, at: Long) {
    prefs(context).edit().putLong("updateNextAt", at).apply()
}

fun loadUpdateNotified(context: Context): String = prefs(context).getString("updateNotified", "").orEmpty()

fun saveUpdateNotified(context: Context, version: String) {
    prefs(context).edit().putString("updateNotified", version).apply()
}

fun loadSessionUntil(context: Context): Long = prefs(context).getLong("sessionUntil", 0)

fun saveSessionUntil(context: Context, until: Long) {
    prefs(context).edit().putLong("sessionUntil", until).apply()
}

fun loadSiteUsage(context: Context): Map<String, Long> =
    prefs(context).getStringSet("siteUsage", emptySet()).orEmpty().mapNotNull {
        val ms = it.substringAfterLast('=').toLongOrNull() ?: return@mapNotNull null
        it.substringBeforeLast('=') to ms
    }.toMap()

fun saveSiteUsage(context: Context, usage: Map<String, Long>) {
    prefs(context).edit().putStringSet("siteUsage", usage.map { "${it.key}=${it.value}" }.toSet()).apply()
}

fun loadHistory(context: Context): List<HistoryEvent> =
    prefs(context).getStringSet("history", emptySet()).orEmpty().mapNotNull(::decodeEvent).sortedBy { it.startMs }

private fun saveHistory(context: Context, events: List<HistoryEvent>) {
    prefs(context).edit().putStringSet("history", events.map(::encodeEvent).toSet()).apply()
}

fun recordEvent(context: Context, kind: EventKind, startMs: Long, endMs: Long) {
    saveHistory(context, addEvent(loadHistory(context), HistoryEvent(kind, startMs, endMs), startMs))
}

fun endEvent(context: Context, kinds: Set<EventKind>, nowMs: Long) {
    saveHistory(context, endActiveEvent(loadHistory(context), kinds, nowMs))
}

fun trackingSince(context: Context): Long {
    val p = prefs(context)
    val saved = p.getLong("trackingSince", 0)
    if (saved > 0) return saved
    return System.currentTimeMillis().also { p.edit().putLong("trackingSince", it).apply() }
}

fun loadWindDownKey(context: Context): String = prefs(context).getString("windDownKey", "").orEmpty()

fun saveWindDownKey(context: Context, key: String) {
    prefs(context).edit().putString("windDownKey", key).apply()
}
