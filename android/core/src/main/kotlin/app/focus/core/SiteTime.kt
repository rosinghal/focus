package app.focus.core

const val SITE_TIME_NEEDED_MS = 15 * 60_000L
const val SITE_TIME_SLOT_MS = 10 * 60_000L
const val SITE_TIME_WINDOW_MS = 24 * 60 * 60_000L
const val SITE_SNOOZE_MS = 24 * 60 * 60_000L
const val RECENT_SITE_MIN_MS = 30_000L

data class RecentSite(val site: String, val ms: Long, val category: AppCategory?)

/** The site an address-bar host belongs to, without the www. or m. people don't think of as part of it. */
fun siteOfHost(host: String): String = host.lowercase().trimEnd('.').removePrefix("www.").removePrefix("m.")

/** Time spent on each site per 10-minute slot (slot -> ms), kept for 24 hours. */
fun addSiteTime(times: Map<String, Map<Long, Long>>, site: String, nowMs: Long, deltaMs: Long): Map<String, Map<Long, Long>> {
    val kept = pruneSiteTimes(times, nowMs)
    val slot = nowMs / SITE_TIME_SLOT_MS
    val own = kept[site].orEmpty()
    return kept + (site to own + (slot to own.getOrDefault(slot, 0L) + deltaMs))
}

fun pruneSiteTimes(times: Map<String, Map<Long, Long>>, nowMs: Long): Map<String, Map<Long, Long>> {
    val oldest = (nowMs - SITE_TIME_WINDOW_MS) / SITE_TIME_SLOT_MS
    return times.mapValues { (_, slots) -> slots.filterKeys { it > oldest } }.filterValues { it.isNotEmpty() }
}

fun siteTimeMs(times: Map<String, Map<Long, Long>>, site: String, nowMs: Long): Long =
    pruneSiteTimes(times, nowMs)[site].orEmpty().values.sum()

/** A site used for 15 minutes or more in the last 24 hours is offered a category once, unless it has one or was snoozed. */
fun siteTimeNeedsCategory(times: Map<String, Map<Long, Long>>, site: String, nowMs: Long, definitions: Entertainment, snoozedUntil: Long): Boolean =
    nowMs >= snoozedUntil && knownSiteFor(site, definitions) == null && siteTimeMs(times, site, nowMs) >= SITE_TIME_NEEDED_MS

/** The listed site that covers this one (music.youtube.com is covered by youtube.com), the most specific first. */
fun knownSiteFor(site: String, definitions: Entertainment): String? =
    definitions.knownSites.filter { siteMatches(site, setOf(it)) }.maxByOrNull { it.length }

/** Sites used in the last 24 hours: ones without a category first, then the most used. */
fun recentSites(times: Map<String, Map<Long, Long>>, nowMs: Long, definitions: Entertainment): List<RecentSite> =
    pruneSiteTimes(times, nowMs)
        .map { (site, slots) -> RecentSite(site, slots.values.sum(), knownSiteFor(site, definitions)?.let { siteCategoryOf(it, definitions) }) }
        .filter { it.ms >= RECENT_SITE_MIN_MS }
        .sortedWith(compareBy<RecentSite> { it.category != null }.thenByDescending { it.ms }.thenBy { it.site })
