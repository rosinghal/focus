package app.focus.android

import android.content.Context
import app.focus.core.AppCategory
import app.focus.core.Entertainment

private const val FILE = "focus"

private fun prefs(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

fun loadEntertainment(context: Context): Entertainment {
    val p = prefs(context)
    return Entertainment(
        categories = p.getStringSet("categories", emptySet()).orEmpty().mapNotNull { runCatching { AppCategory.valueOf(it) }.getOrNull() }.toSet(),
        alwaysBlocked = p.getStringSet("alwaysBlocked", emptySet()).orEmpty(),
        neverBlocked = p.getStringSet("neverBlocked", emptySet()).orEmpty(),
    )
}

fun saveEntertainment(context: Context, entertainment: Entertainment) {
    prefs(context).edit()
        .putStringSet("categories", entertainment.categories.map { it.name }.toSet())
        .putStringSet("alwaysBlocked", entertainment.alwaysBlocked)
        .putStringSet("neverBlocked", entertainment.neverBlocked)
        .apply()
}

fun loadSessionUntil(context: Context): Long = prefs(context).getLong("sessionUntil", 0)

fun saveSessionUntil(context: Context, until: Long) {
    prefs(context).edit().putLong("sessionUntil", until).apply()
}
