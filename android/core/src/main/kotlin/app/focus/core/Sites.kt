package app.focus.core

private val HOST_PATTERN = Regex("^[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+$")

private fun hostPart(text: String): String =
    text.trim().lowercase()
        .removePrefix("https://").removePrefix("http://")
        .substringBefore('/').substringBefore('?').substringBefore('#')
        .substringAfterLast('@').substringBefore(':')

fun hostOf(urlText: String): String? = hostPart(urlText).takeIf { HOST_PATTERN.matches(it) }

fun normalizeSite(input: String): String? = hostOf(input)?.removePrefix("www.")

private val BACKGROUND_HOSTS = Regex(
    "^(safebrowsing\\.(google|googleapis)\\.com|clients?\\d*\\.google\\.com|update\\.googleapis\\.com|optimizationguide-pa\\.googleapis\\.com|" +
        "android\\.clients\\.google\\.com|connectivitycheck\\.gstatic\\.com|www\\.gstatic\\.com|ssl\\.gstatic\\.com)$",
)

/** Lookups the browser makes by itself while any page loads; they say nothing about the site you opened. */
fun isBackgroundHost(host: String): Boolean = BACKGROUND_HOSTS.matches(host.removeSuffix(".").lowercase())

fun siteMatches(host: String, sites: Set<String>): Boolean = sites.any { host == it || host.endsWith(".$it") }

fun siteVerdict(urlText: String?, sites: Set<String>, nowMs: Long, sessionUntil: Long): Verdict {
    val host = urlText?.let(::hostOf) ?: return Verdict.ALLOW
    val onList = siteMatches(host, sites)
    val session = isSessionActive(nowMs, sessionUntil)
    return when {
        onList && !session -> Verdict.OFFER
        !onList && session -> Verdict.NOTICE
        else -> Verdict.ALLOW
    }
}
