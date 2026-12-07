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
        ms < 60_000 -> "<1m"
        minutes < 60 -> "${minutes}m"
        else -> "${minutes / 60}h ${(minutes % 60).toString().padStart(2, '0')}m"
    }
}

fun siteKey(urlHost: String): String? {
    val host = normalizeSite(urlHost) ?: return null
    return host.removePrefix("m.").takeIf { it.contains('.') } ?: host
}

private fun bucketKey(host: String, nowMs: Long) = "$host@${nowMs / HOUR_MS}"

fun addSiteTime(buckets: Map<String, Long>, host: String, nowMs: Long, deltaMs: Long): Map<String, Long> {
    val key = bucketKey(host, nowMs)
    return pruneSiteUsage(buckets + (key to (buckets[key] ?: 0L) + deltaMs), nowMs)
}

fun pruneSiteUsage(buckets: Map<String, Long>, nowMs: Long): Map<String, Long> {
    val oldest = nowMs / HOUR_MS - DAY_HOURS + 1
    return buckets.filterKeys { (it.substringAfterLast('@').toLongOrNull() ?: -1L) >= oldest }
}

fun siteUsage(buckets: Map<String, Long>, nowMs: Long): Map<String, Long> =
    pruneSiteUsage(buckets, nowMs).entries
        .groupBy({ it.key.substringBeforeLast('@') }, { it.value })
        .mapValues { it.value.sum() }
