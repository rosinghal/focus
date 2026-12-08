package app.focus.core

private val HOST_PATTERN = Regex("^[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+$")

private fun hostPart(text: String): String =
    text.trim().lowercase()
        .removePrefix("https://").removePrefix("http://")
        .substringBefore('/').substringBefore('?').substringBefore('#')
        .substringAfterLast('@').substringBefore(':')

fun hostOf(urlText: String): String? = hostPart(urlText).takeIf { HOST_PATTERN.matches(it) }

fun normalizeSite(input: String): String? = hostOf(input)?.removePrefix("www.")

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

fun siteBlockedNow(host: String, sites: Set<String>, nowMs: Long, sessionUntil: Long): Boolean =
    siteMatches(host.removeSuffix(".").lowercase(), sites) && !isSessionActive(nowMs, sessionUntil)
