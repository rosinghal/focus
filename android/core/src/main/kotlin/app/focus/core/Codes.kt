package app.focus.core

const val CODE_TTL_MS = 10 * 60_000L
const val CODE_MERGE_WINDOW_MS = 5 * 60_000L
const val CODE_FRESH_MS = 2 * 60_000L
private const val MAX_KEYWORD_DISTANCE = 80
private const val SAME_ENTRY_MS = 2_000L

enum class CodeSource(val id: String, val label: String) {
    IPHONE("iphone", "iPhone"),
    ANDROID("android", "Android phone"),
    MAC("mac", "Mac"),
    EMAIL("email", "Email"),
}

data class CodeEntry(val code: String, val source: CodeSource, val from: String, val at: Long)

data class SharedCode(
    val code: String,
    val from: String,
    val sources: List<CodeSource>,
    val at: Long,
    val lastAt: Long,
    val replaces: String? = null,
    val replaced: Boolean = false,
)

/**
 * The ASCII meaning of \w and \b, which is what JavaScript uses. Android reads the shorthands (and \d) as Unicode, unlike
 * the JVM that runs the tests, and Kotlin's `$` also matches before a last newline, so these patterns use none of them.
 */
private const val WORD = "A-Za-z0-9_"
private const val EDGE = "(?:(?<![$WORD])(?=[$WORD])|(?<=[$WORD])(?![$WORD]))"

private val KEYWORD = Regex(
    "$EDGE(?:otp|one[- ]?time|passcode|pass ?code|verification|verify|verifying|security code|login code|log[- ]?in|sign[- ]?in|" +
        "2fa|two[- ]factor|authenticat[$WORD]*|code|pin)$EDGE",
    RegexOption.IGNORE_CASE,
)
private val CANDIDATE = Regex(
    "(?<![$WORD.,/:+*₹$€£-])(?:[A-Z]{1,3}-)?([0-9]{3}[ -][0-9]{3}|[0-9]{4,8}|(?=[A-Z0-9]*[0-9])(?=[A-Z0-9]*[A-Z])[A-Z0-9]{5,8})" +
        "(?![$WORD*]|[-/:][0-9]|[.,][0-9])",
)

/** Numbers that sit next to codes in bank and delivery messages: amounts, card or account endings, order references. */
private val NOT_A_CODE_BEFORE = Regex(
    "(?:$EDGE(?:rs|inr|usd|eur|gbp|ending(?: (?:in|with))?|(?:a/c|acct|account|card|order|ref(?:erence)?)" +
        "(?: (?:no|number))?|call|dial|since)$EDGE[ .:#]*|[₹$€£#]\\s*)\\z",
    RegexOption.IGNORE_CASE,
)

/** The last line of a text made for autofill: "@example.com #123456" (the WebOTP format). */
private val AUTOFILL = Regex("(?:^|\\n)@([a-z0-9.-]+\\.[a-z]{2,})\\s+#([A-Za-z0-9]{4,10})$EDGE", RegexOption.IGNORE_CASE)

/** Phrases that name a sign-in code. An advert has to use one of them before its number counts. */
private val STRONG = Regex(
    "$EDGE(?:otp|passcode|one[- ]time (?:pass|code|pin)[$WORD]*|(?:verification|security|log[- ]?in|sign[- ]?in|confirmation|" +
        "authentication|access|authorization|single[- ]use|2fa|two[- ]factor) (?:pass)?code|code is|" +
        "your (?:[$WORD.-]+ ){0,3}code|enter (?:this|the|following) code)$EDGE",
    RegexOption.IGNORE_CASE,
)
private val PROMO = Regex(
    "% off|$EDGE(?:coupon|promo|discount|voucher|cashback|referral|redeem|sale ends|free delivery|checkout)$EDGE",
    RegexOption.IGNORE_CASE,
)

/** Focus's own unlock codes must never come back to the person who is locked out. */
private val OWN_CODE = Regex("^\\s*Focus: someone wants$EDGE")
private val EMAIL_SENDER = Regex("^\\s*\"?([^\"<]*?)\"?\\s*<?[^\\s<@]+@([^\\s>]+)>?\\s*\\z")
private val NUMBER = Regex("^\\+?[0-9\\s()-]+\\z")
private val YEAR = Regex("^(?:19|20)[0-9][0-9]\\z")
private val SHARED = Regex("^[A-Za-z0-9]{3,12}\\z")

private fun distance(keyword: IntRange, candidate: IntRange): Int =
    if (candidate.first > keyword.last) candidate.first - keyword.last - 1 else maxOf(0, keyword.first - candidate.last - 1)

/** The same rules as `detectCode` in src/codes.js, for texts: emails are only read by the relay or a Mac. */
fun detectCode(text: String): String? {
    if (OWN_CODE.containsMatchIn(text)) return null
    AUTOFILL.find(text)?.let { return it.groupValues[2] }
    if (PROMO.containsMatchIn(text) && !STRONG.containsMatchIn(text)) return null
    val keywords = KEYWORD.findAll(text).map { it.range }.toList()
    if (keywords.isEmpty()) return null
    return CANDIDATE.findAll(text)
        .filterNot { NOT_A_CODE_BEFORE.containsMatchIn(text.substring(0, it.range.first)) }
        .map { match -> match.groupValues[1].replace(Regex("[ -]"), "") to keywords.minOf { distance(it, match.range) } }
        .filter { (_, near) -> near <= MAX_KEYWORD_DISTANCE }
        .minByOrNull { (code, near) -> near + if (YEAR.matches(code)) MAX_KEYWORD_DISTANCE else 0 }
        ?.first
}

fun codeSenderName(sender: String): String {
    EMAIL_SENDER.find(sender)?.let { return it.groupValues[1].ifEmpty { it.groupValues[2] } }
    // Indian SMS headers carry the operator and message type around the name: "VM-HDFCBK-S".
    return sender.trim().replace(Regex("^[A-Z]{2}-"), "").replace(Regex("-[A-Z]\\z"), "")
}

private fun serviceName(sender: String, text: String) =
    AUTOFILL.find(text)?.groupValues?.get(1)?.lowercase() ?: codeSenderName(sender)

fun toCodeEntry(source: CodeSource, sender: String, text: String, at: Long): CodeEntry? =
    detectCode(text)?.let { CodeEntry(it, source, serviceName(sender, text), at) }

/** What arrives from the relay. iPhone texts are packed by the relay itself, so they name no source and carry the whole message. */
fun fromCodePayload(code: String, sender: String, source: String, message: String, receivedAtS: Long, nowMs: Long): CodeEntry? {
    val clean = code.replace(Regex("[ -]"), "")
    if (!SHARED.matches(clean) || OWN_CODE.containsMatchIn(message)) return null
    return CodeEntry(
        clean,
        CodeSource.entries.firstOrNull { it.id == source } ?: CodeSource.IPHONE,
        serviceName(sender.take(100), message),
        if (receivedAtS > 0) minOf(receivedAtS * 1000, nowMs) else nowMs,
    )
}

private fun betterName(current: String, next: String) =
    if (current.isEmpty() || (NUMBER.matches(current) && next.isNotEmpty() && !NUMBER.matches(next))) next else current

/** Every device stores what it received and merges when showing, so two devices writing at once can't lose a code. */
fun mergeCodes(entries: List<CodeEntry>, nowMs: Long): List<SharedCode> {
    val merged = mutableListOf<SharedCode>()
    for (entry in entries.sortedBy { it.at }) {
        val code = entry.code.uppercase()
        val index = merged.indexOfFirst { it.code == code && entry.at - it.lastAt <= CODE_MERGE_WINDOW_MS }
        if (index < 0) {
            merged += SharedCode(code, entry.from, listOf(entry.source), entry.at, entry.at)
        } else {
            val same = merged[index]
            merged[index] = same.copy(
                from = betterName(same.from, entry.from),
                sources = (same.sources + entry.source).distinct(),
                lastAt = entry.at,
            )
        }
    }
    // A code sent again makes the earlier one useless, so only the newest from a sender is offered.
    for (index in merged.indices) {
        val code = merged[index]
        val older = (0 until index).lastOrNull { code.from.isNotEmpty() && merged[it].from == code.from && !merged[it].replaced } ?: continue
        if (code.at - merged[older].at > CODE_MERGE_WINDOW_MS) continue
        merged[older] = merged[older].copy(replaced = true)
        merged[index] = code.copy(replaces = merged[older].code)
    }
    return merged.filter { nowMs - it.lastAt < CODE_TTL_MS }.sortedByDescending { it.lastAt }
}

fun addCodeEntry(entries: List<CodeEntry>, entry: CodeEntry, nowMs: Long): List<CodeEntry> {
    val kept = entries.filter { nowMs - it.at < CODE_TTL_MS + CODE_MERGE_WINDOW_MS }
    val known = kept.any { it.code == entry.code && it.source == entry.source && kotlin.math.abs(it.at - entry.at) < SAME_ENTRY_MS }
    return if (known) kept else kept + entry
}

fun formatCode(code: String): String {
    if (code.length < 6 || !code.all { it in '0'..'9' }) return code
    val half = (code.length + 1) / 2
    return "${code.take(half)} ${code.drop(half)}"
}

private fun sourceLabels(code: SharedCode, ownPhone: Boolean) =
    code.sources.map { if (it == CodeSource.ANDROID && ownPhone) "this phone" else it.label }

fun codeSources(code: SharedCode, ownPhone: Boolean = false): String {
    val names = sourceLabels(code, ownPhone)
    return "From " + if (names.size < 2) names.joinToString() else "${names.dropLast(1).joinToString()} and ${names.last()}"
}

fun codeAge(code: SharedCode, nowMs: Long): String =
    ((nowMs - code.lastAt).coerceAtLeast(0) / 60_000).let { if (it == 0L) "just now" else "$it min ago" }
