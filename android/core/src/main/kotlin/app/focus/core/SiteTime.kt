package app.focus.core

const val SITE_TIME_NEEDED_MS = 5 * 60_000L
const val SITE_TIME_SLOT_MS = 10 * 60_000L

/** Time spent on each site per 10-minute slot (slot -> ms), kept for 24 hours. */
fun addSiteTime(times: Map<String, Map<Long, Long>>, site: String, nowMs: Long, deltaMs: Long): Map<String, Map<Long, Long>> {
    val slot = nowMs / SITE_TIME_SLOT_MS
    val oldest = (nowMs - VISIT_WINDOW_MS) / SITE_TIME_SLOT_MS
    val kept = times.mapValues { (_, slots) -> slots.filterKeys { it > oldest } }.filterValues { it.isNotEmpty() }
    val own = kept[site].orEmpty()
    return kept + (site to own + (slot to own.getOrDefault(slot, 0L) + deltaMs))
}

fun siteTimeMs(times: Map<String, Map<Long, Long>>, site: String, nowMs: Long): Long {
    val oldest = (nowMs - VISIT_WINDOW_MS) / SITE_TIME_SLOT_MS
    return times[site].orEmpty().filterKeys { it > oldest }.values.sum()
}

/** A site used for more than 5 minutes in the last 24 hours has to be sorted into a category. */
fun siteTimeNeedsCategory(times: Map<String, Map<Long, Long>>, site: String, nowMs: Long, definitions: Entertainment, snoozedUntil: Long): Boolean =
    nowMs >= snoozedUntil && site !in definitions.knownSites && siteCategoryOf(site, definitions) == null &&
        siteTimeMs(times, site, nowMs) >= SITE_TIME_NEEDED_MS
