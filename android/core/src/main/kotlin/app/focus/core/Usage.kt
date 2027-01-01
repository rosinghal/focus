package app.focus.core

const val HOUR_MS = 3_600_000L
const val DAY_HOURS = 24

data class UsageEvent(val packageName: String, val resumed: Boolean, val timeMs: Long)

fun visibleAfter(visible: Set<String>, activity: String, resumed: Boolean): Set<String> =
    if (resumed) visible + activity else visible - activity

fun foregroundMs(events: List<UsageEvent>, nowMs: Long): Map<String, Long> {
    val openSince = mutableMapOf<String, Long>()
    val total = mutableMapOf<String, Long>()
    fun close(pkg: String, at: Long) {
        val since = openSince.remove(pkg) ?: return
        total[pkg] = (total[pkg] ?: 0L) + (at - since).coerceAtLeast(0L)
    }
    events.sortedBy { it.timeMs }.forEach { event ->
        if (event.resumed) openSince.putIfAbsent(event.packageName, event.timeMs) else close(event.packageName, event.timeMs)
    }
    openSince.keys.toList().forEach { close(it, nowMs) }
    return total
}

fun usageLabel(ms: Long): String {
    val minutes = ms / 60_000
    return when {
        ms < 60_000 -> "<1 min"
        minutes < 60 -> "$minutes min"
        else -> "${minutes / 60} h ${(minutes % 60).toString().padStart(2, '0')} min"
    }
}
