package app.focus.android

import android.content.Context
import app.focus.core.activeMode
import app.focus.core.epochMs
import app.focus.core.isConfigured
import app.focus.core.isLockShown
import app.focus.core.lockHeldUntil
import java.time.LocalDateTime
import java.time.ZoneId
import app.focus.core.AppCategory
import app.focus.core.Config
import app.focus.core.MAX_BREAK_MINUTES
import app.focus.core.MIN_BREAK_MINUTES
import app.focus.core.Entertainment
import app.focus.core.DEFAULT_MODE_ID
import app.focus.core.EventKind
import app.focus.core.Mode
import app.focus.core.ModeKind
import app.focus.core.defaultModes
import app.focus.core.HistoryEvent
import app.focus.core.addEvent
import app.focus.core.decodeEvent
import app.focus.core.encodeEvent
import app.focus.core.endActiveEvent
import app.focus.core.LockState
import app.focus.core.Schedule
import app.focus.core.Pomodoro
import app.focus.core.PomodoroEntry
import app.focus.core.PomodoroSummary
import app.focus.core.decodeEntry
import app.focus.core.decodePomodoro
import app.focus.core.decodeSummary
import app.focus.core.encodeEntry
import app.focus.core.encodePomodoro
import app.focus.core.encodeSummary
import app.focus.core.isValidToken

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

private fun selectionAt(p: android.content.SharedPreferences, prefix: String, legacy: Boolean = false) = Entertainment(
    categories = p.getStringSet("${prefix}categories", emptySet()).orEmpty().mapNotNull { AppCategory.fromId(it) }.toSet(),
    alwaysBlocked = p.getStringSet(if (legacy) "alwaysBlocked" else "${prefix}always", emptySet()).orEmpty(),
    neverBlocked = p.getStringSet(if (legacy) "neverBlocked" else "${prefix}never", emptySet()).orEmpty(),
    sites = p.getStringSet("${prefix}sites", emptySet()).orEmpty(),
    neverSites = p.getStringSet("${prefix}neverSites", emptySet()).orEmpty(),
)

private fun loadModes(p: android.content.SharedPreferences): List<Mode> {
    val ids = p.getString("modeIds", null)
        ?: return defaultModes().map { it.copy(selection = selectionAt(p, "", legacy = true)) }
    return ids.split(",").filter { it.isNotEmpty() }.mapNotNull { id ->
        val name = p.getString("mode.$id.name", null) ?: return@mapNotNull null
        val kind = runCatching { ModeKind.valueOf(p.getString("mode.$id.kind", "").orEmpty()) }.getOrDefault(ModeKind.ALLOW_ONLY)
        Mode(id, name, kind, selectionAt(p, "mode.$id."), p.getInt("mode.$id.break", MIN_BREAK_MINUTES).coerceIn(MIN_BREAK_MINUTES, MAX_BREAK_MINUTES))
    }
}

private fun categoryMap(p: android.content.SharedPreferences, key: String): Map<String, AppCategory> =
    p.getStringSet(key, emptySet()).orEmpty().mapNotNull { entry ->
        val (name, id) = entry.split("=", limit = 2).takeIf { it.size == 2 } ?: return@mapNotNull null
        AppCategory.fromId(id)?.let { name to it }
    }.toMap()

private fun categoryEntries(map: Map<String, AppCategory>): Set<String> = map.map { (name, category) -> "$name=${category.id}" }.toSet()

fun loadSeenCategories(context: Context): Map<String, AppCategory> = categoryMap(prefs(context), "seenCategories")

fun saveSeenCategories(context: Context, seen: Map<String, AppCategory>) {
    prefs(context).edit().putStringSet("seenCategories", categoryEntries(seen)).apply()
}

fun loadConfig(context: Context): Config {
    migrateSleepBlocked(context)
    val p = prefs(context)
    val modes = loadModes(p)
    return Config(
        schedule = Schedule(p.getString("start", "20:00").orEmpty(), p.getString("end", "08:00").orEmpty()),
        definitions = Entertainment(
            knownSites = if (p.contains("knownSites")) p.getStringSet("knownSites", emptySet()).orEmpty() else modes.flatMap { it.selection.sites }.toSet(),
            siteCategories = categoryMap(p, "siteCategories"),
            customCategories = p.getStringSet("customCategories", emptySet()).orEmpty(),
            removedCategories = p.getStringSet("removedCategories", emptySet()).orEmpty(),
            categoryOverrides = categoryMap(p, "categoryOverrides"),
        ),
        modes = modes,
        extraAllowed = p.getStringSet("extraAllowed", emptySet()).orEmpty(),
        sleep = Entertainment(
            categories = p.getStringSet("sleepCategories", emptySet()).orEmpty().mapNotNull { AppCategory.fromId(it) }.toSet(),
            alwaysBlocked = p.getStringSet("sleepBlocked", emptySet()).orEmpty(),
            neverBlocked = p.getStringSet("sleepNever", emptySet()).orEmpty(),
        ),
        showMessages = p.getBoolean("showMessages", true),
        skipBreakMinutes = p.getInt("skipBreakMinutes", MIN_BREAK_MINUTES).coerceIn(MIN_BREAK_MINUTES, MAX_BREAK_MINUTES),
        websiteBlocking = p.getBoolean("websiteBlocking", true),
        homeApps = p.getStringSet("homeApps", emptySet()).orEmpty(),
        homeNames = p.getStringSet("homeNames", emptySet()).orEmpty().mapNotNull { entry ->
            entry.split("=", limit = 2).takeIf { it.size == 2 && it[1].isNotBlank() }?.let { it[0] to it[1] }
        }.toMap(),
        setupDone = p.getBoolean("setupDone", false) || p.getString("passcodeHash", null) != null,
    )
}

private fun saveModes(p: android.content.SharedPreferences, editor: android.content.SharedPreferences.Editor, modes: List<Mode>) {
    val before = p.getString("modeIds", null)?.split(",").orEmpty().filter { it.isNotEmpty() }
    before.filter { id -> modes.none { it.id == id } }.forEach { id ->
        listOf("name", "kind", "break", "categories", "always", "never", "sites", "neverSites").forEach { editor.remove("mode.$id.$it") }
    }
    editor.putString("modeIds", modes.joinToString(",") { it.id })
    modes.forEach { mode ->
        val key = "mode.${mode.id}."
        editor.putString(key + "name", mode.name)
            .putString(key + "kind", mode.kind.name)
            .putInt(key + "break", mode.breakMinutes.coerceIn(MIN_BREAK_MINUTES, MAX_BREAK_MINUTES))
            .putStringSet(key + "categories", mode.selection.categories.map { it.id }.toSet())
            .putStringSet(key + "always", mode.selection.alwaysBlocked)
            .putStringSet(key + "never", mode.selection.neverBlocked)
            .putStringSet(key + "sites", mode.selection.sites)
            .putStringSet(key + "neverSites", mode.selection.neverSites)
    }
    listOf("categories", "alwaysBlocked", "neverBlocked", "sites").forEach { editor.remove(it) }
}

fun saveConfig(context: Context, config: Config) {
    val p = prefs(context)
    val editor = p.edit()
    saveModes(p, editor, config.modes)
    editor
        .putString("start", config.schedule.start)
        .putString("end", config.schedule.end)
        .putBoolean("setupDone", config.setupDone)
        .putStringSet("knownSites", config.definitions.knownSites)
        .putStringSet("siteCategories", categoryEntries(config.definitions.siteCategories))
        .putStringSet("customCategories", config.definitions.customCategories)
        .putStringSet("removedCategories", config.definitions.removedCategories)
        .putStringSet("categoryOverrides", categoryEntries(config.definitions.categoryOverrides))
        .putStringSet("extraAllowed", config.extraAllowed)
        .putStringSet("sleepCategories", config.sleep.categories.map { it.id }.toSet())
        .putStringSet("sleepBlocked", config.sleep.alwaysBlocked)
        .putStringSet("sleepNever", config.sleep.neverBlocked)
        .putBoolean("showMessages", config.showMessages)
        .putInt("skipBreakMinutes", config.skipBreakMinutes)
        .putBoolean("websiteBlocking", config.websiteBlocking)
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

fun loadSessionMode(context: Context): String = prefs(context).getString("sessionMode", DEFAULT_MODE_ID).orEmpty()

fun saveSession(context: Context, modeId: String, startedAt: Long, until: Long) {
    prefs(context).edit().putString("sessionMode", modeId).putLong("sessionStartedAt", startedAt).putLong("sessionUntil", until).apply()
}

/** End of the running mode when it is holding sleep hours off, else 0. */
fun lockHeldUntil(context: Context, config: Config, clock: LocalDateTime = LocalDateTime.now()): Long {
    val zone = ZoneId.systemDefault()
    val until = loadSessionUntil(context)
    activeMode(config.modes, loadSessionMode(context), epochMs(clock, zone), until) ?: return 0
    return lockHeldUntil(clock, zone, config.schedule, prefs(context).getLong("sessionStartedAt", 0), until)
}

fun lockShown(context: Context, config: Config, clock: LocalDateTime = LocalDateTime.now()): Boolean =
    isLockShown(clock, ZoneId.systemDefault(), config.schedule, loadLockState(context), isConfigured(config), loadPreviewUntil(context), lockHeldUntil(context, config, clock))

fun loadSessionUntil(context: Context): Long = prefs(context).getLong("sessionUntil", 0)

fun saveSessionUntil(context: Context, until: Long) {
    prefs(context).edit().putLong("sessionUntil", until).apply()
}


fun loadHistory(context: Context): List<HistoryEvent> =
    prefs(context).getStringSet("history", emptySet()).orEmpty().mapNotNull(::decodeEvent).sortedBy { it.startMs }

private fun saveHistory(context: Context, events: List<HistoryEvent>) {
    prefs(context).edit().putStringSet("history", events.map(::encodeEvent).toSet()).apply()
}

fun recordEvent(context: Context, kind: EventKind, startMs: Long, endMs: Long, mode: String = "") {
    saveHistory(context, addEvent(loadHistory(context), HistoryEvent(kind, startMs, endMs, mode), startMs))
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

data class ClickUpConfig(val token: String = "", val teamId: String = "", val listId: String = "") {
    val ready get() = isValidToken(token) && teamId.isNotEmpty()
}

fun loadClickUp(context: Context): ClickUpConfig {
    val p = prefs(context)
    return ClickUpConfig(p.getString("clickupToken", "").orEmpty(), p.getString("clickupTeam", "").orEmpty(), p.getString("clickupList", "").orEmpty())
}

fun saveClickUp(context: Context, config: ClickUpConfig) {
    prefs(context).edit().putString("clickupToken", config.token).putString("clickupTeam", config.teamId).putString("clickupList", config.listId).apply()
}

fun loadPomodoro(context: Context): Pomodoro? = prefs(context).getString("pomodoro", null)?.let(::decodePomodoro)

fun savePomodoro(context: Context, pomodoro: Pomodoro?) {
    prefs(context).edit().apply { if (pomodoro == null) remove("pomodoro") else putString("pomodoro", encodePomodoro(pomodoro)) }.apply()
}

fun loadPomodoroSummary(context: Context): PomodoroSummary? = prefs(context).getString("pomodoroSummary", null)?.let(::decodeSummary)

fun savePomodoroSummary(context: Context, summary: PomodoroSummary?) {
    prefs(context).edit().apply { if (summary == null) remove("pomodoroSummary") else putString("pomodoroSummary", encodeSummary(summary)) }.apply()
}

fun loadPomodoroLog(context: Context): List<PomodoroEntry> =
    prefs(context).getStringSet("pomodoroLog", emptySet()).orEmpty().mapNotNull(::decodeEntry).sortedBy { it.at }

fun savePomodoroLog(context: Context, log: List<PomodoroEntry>) {
    prefs(context).edit().putStringSet("pomodoroLog", log.map(::encodeEntry).toSet()).apply()
}

fun loadLastWebApp(context: Context): String? = prefs(context).getString("lastWebApp", null)

fun saveLastWebApp(context: Context, packageName: String?) {
    prefs(context).edit().putString("lastWebApp", packageName).apply()
}

fun loadMorningPromptedAt(context: Context): Long = prefs(context).getLong("morningPromptedAt", 0)

fun saveMorningPromptedAt(context: Context, at: Long) {
    prefs(context).edit().putLong("morningPromptedAt", at).apply()
}

fun loadMorningPromptOn(context: Context): Boolean = prefs(context).getBoolean("morningPrompt", true)

fun saveMorningPromptOn(context: Context, on: Boolean) {
    prefs(context).edit().putBoolean("morningPrompt", on).apply()
}

/** The mode last started with a task, so the same task offers it again. */
fun loadTaskMode(context: Context, key: String): String =
    prefs(context).getStringSet("taskModes", emptySet()).orEmpty().firstOrNull { it.startsWith("$key=") }?.substringAfter("=").orEmpty()

fun saveTaskMode(context: Context, key: String, modeId: String) {
    val kept = prefs(context).getStringSet("taskModes", emptySet()).orEmpty().filterNot { it.startsWith("$key=") }
    val next = if (modeId.isEmpty()) kept else kept + "$key=$modeId"
    prefs(context).edit().putStringSet("taskModes", next.takeLast(200).toSet()).apply()
}

fun loadSiteSnoozedUntil(context: Context, site: String): Long = prefs(context).getLong("siteSnooze.$site", 0)

fun saveSiteSnoozedUntil(context: Context, site: String, until: Long) {
    prefs(context).edit().putLong("siteSnooze.$site", until).apply()
}

fun loadSiteTimes(context: Context): Map<String, Map<Long, Long>> =
    prefs(context).getStringSet("siteTimes", emptySet()).orEmpty().mapNotNull { entry ->
        entry.split("=", limit = 2).takeIf { it.size == 2 }?.let { (site, slots) ->
            site to slots.split(",").mapNotNull { slot -> slot.split(":").takeIf { it.size == 2 }?.let { (a, b) -> a.toLongOrNull()?.let { s -> b.toLongOrNull()?.let { ms -> s to ms } } } }.toMap()
        }
    }.toMap()

fun saveSiteTimes(context: Context, times: Map<String, Map<Long, Long>>) {
    prefs(context).edit().putStringSet("siteTimes", times.map { (site, slots) -> "$site=" + slots.entries.joinToString(",") { "${it.key}:${it.value}" } }.toSet()).apply()
}
