package app.focus.core

/** Keeps the VPN up this long after a browser leaves the front, so a block screen or the notification shade doesn't restart it. */
const val VPN_GRACE_MS = 5_000L

/** How long a lookup for a blocked site waits for the address bar to show it before it is let through. */
const val LOOKUP_HOLD_MS = 800L

/** Apps in the Browsers category, with your own category changes applied. */
fun browsersIn(apps: List<InstalledApp>, definitions: Entertainment): Set<String> =
    apps.filter { categoryOf(it, definitions) == AppCategory.BROWSERS }.map { it.packageName }.toSet()

fun vpnWanted(lastBrowserAtMs: Long, nowMs: Long): Boolean = lastBrowserAtMs > 0 && nowMs - lastBrowserAtMs <= VPN_GRACE_MS

private const val WEB_APP_PREFIX = "org.chromium.webapk."

/** The last installed web app opened under its own package, after [packageName] came to the front. */
fun webAppAfter(lastWebApp: String?, packageName: String): String? =
    if (packageName.startsWith(WEB_APP_PREFIX)) packageName else lastWebApp

/**
 * The installed web app this browser screen shows, or null for any other screen. A web app opens under its own package
 * and at once hands over to a screen of its browser; reopening it shows only that screen. Android doesn't say which web
 * app is in it, so it counts as the last one opened.
 */
fun webAppShown(className: String, lastWebApp: String?): String? =
    lastWebApp?.takeIf { WEB_APP_SCREEN.matches(className.substringAfterLast('.')) }

private val WEB_APP_SCREEN = Regex("(SameTask)?WebApkActivity\\d*")

/** How long a blocked page may stay in the address bar before the block screen returns: enough to type another address. */
const val REOFFER_MS = 15_000L

/** Reads come every few seconds while a browser is in front, so a longer gap means you were elsewhere. */
const val READ_GAP_MS = 7_000L

data class BlockedPage(val entry: String, val sinceMs: Long, val lastReadMs: Long)

/**
 * Follows a blocked page in the address bar, and says whether to show the block screen: at once for a newly seen page,
 * then every [REOFFER_MS] while it stays there, because a page that had already loaded works without the network.
 */
fun afterBlockedRead(page: BlockedPage?, entry: String?, nowMs: Long): Pair<BlockedPage?, Boolean> = when {
    entry == null -> null to false
    page?.entry != entry -> BlockedPage(entry, nowMs, nowMs) to true
    nowMs - page.lastReadMs > READ_GAP_MS -> BlockedPage(entry, nowMs, nowMs) to false
    nowMs - page.sinceMs >= REOFFER_MS -> BlockedPage(entry, nowMs, nowMs) to true
    else -> page.copy(lastReadMs = nowMs) to false
}

/** The blocked entry that covers the page in the address bar, or null when that page is allowed. */
fun blockedEntryFor(host: String, blocked: Set<String>): String? =
    siteOfHost(host).let { site -> blocked.filter { siteMatches(site, setOf(it)) }.maxByOrNull { it.length } }

/**
 * The VPN refuses a lookup only for the site in the address bar, so a blocked site embedded in another page (a video
 * on a blog) still loads, and the page you opened does not.
 */
fun refusesLookup(query: String, seenBlocked: String?): Boolean =
    seenBlocked != null && siteMatches(siteOfHost(query), setOf(seenBlocked))

/** Without the address-bar reader, a lookup this long after the previous one starts a new page rather than loading part of one. */
const val BURST_GAP_MS = 1_500L

private val BACKGROUND_HOSTS = Regex(
    "^(safebrowsing\\.(google|googleapis)\\.com|clients?\\d*\\.google\\.com|update\\.googleapis\\.com|optimizationguide-pa\\.googleapis\\.com|" +
        "android\\.clients\\.google\\.com|connectivitycheck\\.gstatic\\.com|www\\.gstatic\\.com|ssl\\.gstatic\\.com|accounts\\.google\\.com|" +
        "content-autofill\\.googleapis\\.com|beacons\\d*\\.gvt\\d\\.com|redirector\\.gvt\\d\\.com)$",
)

/** Lookups a browser makes by itself (safe browsing, suggestions, updates); they say nothing about the page you opened. */
fun isBackgroundHost(host: String): Boolean = BACKGROUND_HOSTS.matches(host.trimEnd('.').lowercase())

data class LookupGuess(val lastLookupAtMs: Long = 0L, val seen: String? = null)

/**
 * Guesses the page you opened from DNS alone, for when the address bar can't be read. A blocked site's own address
 * (x.com, www.x.com, m.x.com) looked up after a quiet gap is the page you opened; looked up inside another page's burst
 * of lookups it is something that page embeds. Any other page opened after a quiet gap clears the guess.
 */
fun guessAfterLookup(guess: LookupGuess, host: String, blocked: Set<String>, nowMs: Long): LookupGuess {
    if (isBackgroundHost(host)) return guess
    val quiet = nowMs - guess.lastLookupAtMs >= BURST_GAP_MS
    val entry = blockedEntryFor(host, blocked)
    val seen = when {
        entry != null && siteOfHost(host) == entry && quiet -> entry
        entry == null && quiet -> null
        else -> guess.seen
    }
    return LookupGuess(nowMs, seen)
}

private val PRIVATE_LABEL = Regex("\\b(incognito|inprivate|secret mode|private (tab|tabs|browsing|mode|window))\\b", RegexOption.IGNORE_CASE)

/** Browser chrome (not page content) that marks an incognito or private tab: view ids, button labels. */
fun isPrivateLabel(text: String): Boolean = PRIVATE_LABEL.containsMatchIn(text.replace('_', ' ').replace('-', ' '))
