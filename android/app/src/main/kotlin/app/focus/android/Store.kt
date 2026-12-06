package app.focus.android

import android.content.Context
import app.focus.core.AppCategory
import app.focus.core.Attempts
import app.focus.core.Config
import app.focus.core.Entertainment
import app.focus.core.LockState
import app.focus.core.PasscodeRecord
import app.focus.core.Schedule

private fun prefs(context: Context) = context.getSharedPreferences("focus", Context.MODE_PRIVATE)

fun loadConfig(context: Context): Config {
    val p = prefs(context)
    val salt = p.getString("passcodeSalt", null)
    val hash = p.getString("passcodeHash", null)
    return Config(
        schedule = Schedule(p.getString("start", "20:00").orEmpty(), p.getString("end", "08:00").orEmpty()),
        passcode = if (salt != null && hash != null) PasscodeRecord(salt, hash) else null,
        entertainment = Entertainment(
            categories = p.getStringSet("categories", emptySet()).orEmpty()
                .mapNotNull { runCatching { AppCategory.valueOf(it) }.getOrNull() }.toSet(),
            alwaysBlocked = p.getStringSet("alwaysBlocked", emptySet()).orEmpty(),
            neverBlocked = p.getStringSet("neverBlocked", emptySet()).orEmpty(),
        ),
        extraAllowed = p.getStringSet("extraAllowed", emptySet()).orEmpty(),
    )
}

fun saveConfig(context: Context, config: Config) {
    prefs(context).edit()
        .putString("start", config.schedule.start)
        .putString("end", config.schedule.end)
        .putString("passcodeSalt", config.passcode?.salt)
        .putString("passcodeHash", config.passcode?.hash)
        .putStringSet("categories", config.entertainment.categories.map { it.name }.toSet())
        .putStringSet("alwaysBlocked", config.entertainment.alwaysBlocked)
        .putStringSet("neverBlocked", config.entertainment.neverBlocked)
        .putStringSet("extraAllowed", config.extraAllowed)
        .apply()
}

fun loadLockState(context: Context): LockState {
    val p = prefs(context)
    return LockState(
        bypassUntil = p.getLong("bypassUntil", 0),
        graceUsedAt = p.getLong("graceUsedAt", 0),
        passcodeUsedAt = p.getLong("passcodeUsedAt", 0),
        passcodeRequestedAt = p.getLong("passcodeRequestedAt", 0).takeIf { it > 0 },
        attempts = Attempts(p.getInt("failures", 0), p.getLong("lockedUntil", 0)),
    )
}

fun saveLockState(context: Context, state: LockState) {
    prefs(context).edit()
        .putLong("bypassUntil", state.bypassUntil)
        .putLong("graceUsedAt", state.graceUsedAt)
        .putLong("passcodeUsedAt", state.passcodeUsedAt)
        .putLong("passcodeRequestedAt", state.passcodeRequestedAt ?: 0)
        .putInt("failures", state.attempts.failures)
        .putLong("lockedUntil", state.attempts.lockedUntil)
        .apply()
}

fun loadSessionUntil(context: Context): Long = prefs(context).getLong("sessionUntil", 0)

fun saveSessionUntil(context: Context, until: Long) {
    prefs(context).edit().putLong("sessionUntil", until).apply()
}

fun saveDiagnostics(context: Context, lastApp: String?, launchedAt: Long) {
    val edit = prefs(context).edit().putLong("heartbeatAt", System.currentTimeMillis())
    if (lastApp != null) edit.putString("lastApp", lastApp).putLong("lastAppAt", System.currentTimeMillis())
    if (launchedAt > 0) edit.putLong("launchedAt", launchedAt)
    edit.apply()
}

fun diagnosticsText(context: Context): String {
    val p = prefs(context)
    val now = System.currentTimeMillis()
    fun ago(at: Long) = if (at == 0L) "never" else "${(now - at) / 1000}s ago"
    return "Service heartbeat: ${ago(p.getLong("heartbeatAt", 0))}\n" +
        "Last app seen: ${p.getString("lastApp", "none")} (${ago(p.getLong("lastAppAt", 0))})\n" +
        "Last block screen launched: ${ago(p.getLong("launchedAt", 0))}"
}
