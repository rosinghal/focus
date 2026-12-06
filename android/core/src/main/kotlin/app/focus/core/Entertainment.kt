package app.focus.core

enum class AppCategory(val label: String, private val androidValue: Int? = null, val entertainment: Boolean = true) {
    GAMES("Games", 0),
    AUDIO("Music & audio", 1),
    VIDEO("Video", 2),
    IMAGE("Photo", 3),
    SOCIAL("Social", 4),
    NEWS("News & reading", 5),
    SHOPPING("Shopping"),
    BROWSERS("Browsers"),
    MAPS("Maps & travel", 6, entertainment = false),
    PRODUCTIVITY("Productivity", 7, entertainment = false),
    FINANCE("Finance", entertainment = false),
    FOOD("Food & delivery", entertainment = false),
    HEALTH("Health & fitness", entertainment = false),
    EDUCATION("Education", entertainment = false),
    COMMUNICATION("Communication", entertainment = false),
    UTILITIES("Utilities & system", 8, entertainment = false);

    companion object {
        fun fromAndroid(value: Int): AppCategory? = entries.firstOrNull { it.androidValue == value }
    }
}

data class InstalledApp(val packageName: String, val category: AppCategory?)

data class Entertainment(
    val categories: Set<AppCategory> = emptySet(),
    val alwaysBlocked: Set<String> = emptySet(),
    val neverBlocked: Set<String> = emptySet(),
    val categoryOverrides: Map<String, AppCategory> = emptyMap(),
    val sites: Set<String> = emptySet(),
)

fun categoryOf(app: InstalledApp, entertainment: Entertainment): AppCategory? =
    entertainment.categoryOverrides[app.packageName] ?: app.category

const val MIN_SESSION_MINUTES = 5
const val MAX_SESSION_MINUTES = 240
const val DEFAULT_SESSION_MINUTES = 25
val SESSION_PRESET_MINUTES = listOf(15, 25, 45, 60)

fun blockedPackages(apps: List<InstalledApp>, entertainment: Entertainment, allowed: Set<String> = emptySet()): Set<String> =
    apps.filter { categoryOf(it, entertainment) in entertainment.categories }.map { it.packageName }.toSet()
        .plus(entertainment.alwaysBlocked)
        .minus(entertainment.neverBlocked)
        .minus(allowed)

fun isAppBlocked(app: InstalledApp, entertainment: Entertainment): Boolean =
    app.packageName !in entertainment.neverBlocked &&
        (categoryOf(app, entertainment) in entertainment.categories || app.packageName in entertainment.alwaysBlocked)

fun setAppsBlocked(entertainment: Entertainment, apps: List<InstalledApp>, blocked: Boolean): Entertainment =
    apps.fold(entertainment) { current, app ->
        val inCategory = categoryOf(app, current) in current.categories
        val pkg = app.packageName
        if (blocked) {
            current.copy(neverBlocked = current.neverBlocked - pkg, alwaysBlocked = if (inCategory) current.alwaysBlocked else current.alwaysBlocked + pkg)
        } else {
            current.copy(alwaysBlocked = current.alwaysBlocked - pkg, neverBlocked = if (inCategory) current.neverBlocked + pkg else current.neverBlocked)
        }
    }

fun setCategoryBlocked(entertainment: Entertainment, category: AppCategory, blocked: Boolean, apps: List<InstalledApp>): Entertainment {
    val packages = apps.filter { categoryOf(it, entertainment) == category }.map { it.packageName }.toSet()
    return if (blocked) {
        entertainment.copy(categories = entertainment.categories + category, neverBlocked = entertainment.neverBlocked - packages)
    } else {
        entertainment.copy(categories = entertainment.categories - category, alwaysBlocked = entertainment.alwaysBlocked - packages)
    }
}

fun assignCategory(
    overrides: Map<String, AppCategory>,
    packages: Collection<String>,
    category: AppCategory?,
): Map<String, AppCategory> =
    if (category == null) overrides - packages.toSet() else overrides + packages.associateWith { category }

fun isSessionMinutesValid(minutes: Int): Boolean = minutes in MIN_SESSION_MINUTES..MAX_SESSION_MINUTES

fun sessionUntil(nowMs: Long, minutes: Int): Long? =
    if (isSessionMinutesValid(minutes)) nowMs + minutes * 60_000L else null

fun isSessionActive(nowMs: Long, sessionUntil: Long): Boolean = nowMs < sessionUntil

enum class Verdict { ALLOW, OFFER, NOTICE }

fun appVerdict(
    packageName: String,
    blocked: Set<String>,
    allowed: Set<String>,
    sessionExempt: Set<String>,
    nowMs: Long,
    sessionUntil: Long,
): Verdict = when {
    packageName in allowed -> Verdict.ALLOW
    isSessionActive(nowMs, sessionUntil) ->
        if (packageName in blocked || packageName in sessionExempt) Verdict.ALLOW else Verdict.NOTICE
    packageName in blocked -> Verdict.OFFER
    else -> Verdict.ALLOW
}

enum class Tri { OFF, PARTIAL, ON }

fun categoryState(category: AppCategory, apps: List<InstalledApp>, entertainment: Entertainment): Tri {
    val inCategory = apps.filter { categoryOf(it, entertainment) == category }
    if (inCategory.isEmpty()) return if (category in entertainment.categories) Tri.ON else Tri.OFF
    val blocked = inCategory.count { isAppBlocked(it, entertainment) }
    return when (blocked) {
        0 -> Tri.OFF
        inCategory.size -> Tri.ON
        else -> Tri.PARTIAL
    }
}
