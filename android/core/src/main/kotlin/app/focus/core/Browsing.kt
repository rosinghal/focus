package app.focus.core

/** Keeps the VPN up this long after a browser leaves the front, so a block screen or the notification shade doesn't restart it. */
const val VPN_GRACE_MS = 5_000L

/** How long a lookup for a blocked site waits for the address bar to show it before it is let through. */
const val LOOKUP_HOLD_MS = 800L

/** Apps in the Browsers category, with your own category changes applied. */
fun browsersIn(apps: List<InstalledApp>, definitions: Entertainment): Set<String> =
    apps.filter { categoryOf(it, definitions) == AppCategory.BROWSERS }.map { it.packageName }.toSet()

fun vpnWanted(lastBrowserAtMs: Long, nowMs: Long): Boolean = lastBrowserAtMs > 0 && nowMs - lastBrowserAtMs <= VPN_GRACE_MS

/** The blocked entry that covers the page in the address bar, or null when that page is allowed. */
fun blockedEntryFor(host: String, blocked: Set<String>): String? =
    siteOfHost(host).let { site -> blocked.filter { siteMatches(site, setOf(it)) }.maxByOrNull { it.length } }

/**
 * The VPN refuses a lookup only for the site in the address bar, so a blocked site embedded in another page (a video
 * on a blog) still loads, and the page you opened does not.
 */
fun refusesLookup(query: String, seenBlocked: String?): Boolean =
    seenBlocked != null && siteMatches(siteOfHost(query), setOf(seenBlocked))

private val PRIVATE_LABEL = Regex("\\b(incognito|inprivate|secret mode|private (tab|tabs|browsing|mode|window))\\b", RegexOption.IGNORE_CASE)

/** Browser chrome (not page content) that marks an incognito or private tab: view ids, button labels. */
fun isPrivateLabel(text: String): Boolean = PRIVATE_LABEL.containsMatchIn(text.replace('_', ' ').replace('-', ' '))
