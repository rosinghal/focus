package app.focus.core

const val VISIT_BUCKET_MS = 10 * 60_000L
const val VISIT_WINDOW_MS = 24 * 60 * 60_000L
const val VISITS_NEEDED = 3
const val SITE_SNOOZE_MS = 24 * 60 * 60_000L

private val INFRASTRUCTURE = setOf(
    "googleapis.com", "gstatic.com", "gvt1.com", "gvt2.com", "googleusercontent.com", "googlesyndication.com", "googleadservices.com",
    "doubleclick.net", "google-analytics.com", "googletagmanager.com", "ytimg.com", "ggpht.com", "cloudfront.net", "akamaihd.net",
    "akamaized.net", "fbcdn.net", "amazonaws.com", "cloudflare.com", "fastly.net", "edgekey.net", "android.com", "firebaseio.com",
)
private val SECOND_LEVEL = setOf("co", "com", "org", "net", "gov", "ac", "edu")

/**
 * The site a DNS lookup points at, or null when it is probably not a page you opened: only a site's own address
 * (example.com, www.example.com or m.example.com) counts, not api. or cdn. hosts or known ad and CDN domains.
 */
fun visitedSite(host: String): String? {
    val name = host.lowercase().trimEnd('.').removePrefix("www.").removePrefix("m.")
    val labels = name.split('.')
    val own = labels.size == 2 || (labels.size == 3 && labels[1] in SECOND_LEVEL && labels[2].length == 2)
    return name.takeIf { own && labels.all { it.isNotEmpty() } && it !in INFRASTRUCTURE }
}

/** Remembers one visit per 10-minute slot and forgets slots older than 24 hours. */
fun addVisit(visits: Map<String, List<Long>>, site: String, nowMs: Long): Map<String, List<Long>> {
    val slot = nowMs / VISIT_BUCKET_MS
    val oldest = (nowMs - VISIT_WINDOW_MS) / VISIT_BUCKET_MS
    val kept = visits.mapValues { (_, slots) -> slots.filter { it > oldest } }.filterValues { it.isNotEmpty() }
    val own = kept[site].orEmpty()
    return if (slot in own) kept else kept + (site to own + slot)
}

/** A site you keep coming back to (several separate visits in 24 hours) has to be sorted into a category. */
fun siteNeedsCategory(
    visits: Map<String, List<Long>>,
    site: String,
    nowMs: Long,
    definitions: Entertainment,
    snoozedUntil: Long,
): Boolean {
    if (nowMs < snoozedUntil || site in definitions.knownSites || siteCategoryOf(site, definitions) != null) return false
    val oldest = (nowMs - VISIT_WINDOW_MS) / VISIT_BUCKET_MS
    return visits[site].orEmpty().count { it > oldest } >= VISITS_NEEDED
}
