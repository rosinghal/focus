package app.focus.core

class AppCategory(val id: String, val label: String, private val androidValue: Int? = null, val entertainment: Boolean = true) {
    override fun equals(other: Any?): Boolean = other is AppCategory && other.id == id
    override fun hashCode(): Int = id.hashCode()
    override fun toString(): String = id

    companion object {
        val GAMES = AppCategory("GAMES", "Games", 0)
        val AUDIO = AppCategory("AUDIO", "Music & audio", 1)
        val VIDEO = AppCategory("VIDEO", "Video", 2)
        val IMAGE = AppCategory("IMAGE", "Photo", 3)
        val SOCIAL = AppCategory("SOCIAL", "Social", 4)
        val NEWS = AppCategory("NEWS", "News & reading", 5)
        val SHOPPING = AppCategory("SHOPPING", "Shopping")
        val BROWSERS = AppCategory("BROWSERS", "Browsers")
        val MAPS = AppCategory("MAPS", "Maps & travel", 6, entertainment = false)
        val PRODUCTIVITY = AppCategory("PRODUCTIVITY", "Productivity", 7, entertainment = false)
        val FINANCE = AppCategory("FINANCE", "Finance", entertainment = false)
        val FOOD = AppCategory("FOOD", "Food & delivery", entertainment = false)
        val HEALTH = AppCategory("HEALTH", "Health & fitness", entertainment = false)
        val EDUCATION = AppCategory("EDUCATION", "Education", entertainment = false)
        val COMMUNICATION = AppCategory("COMMUNICATION", "Communication", entertainment = false)
        val UTILITIES = AppCategory("UTILITIES", "Utilities & system", 8, entertainment = false)

        val builtIn = listOf(
            GAMES, AUDIO, VIDEO, IMAGE, SOCIAL, NEWS, SHOPPING, BROWSERS,
            MAPS, PRODUCTIVITY, FINANCE, FOOD, HEALTH, EDUCATION, COMMUNICATION, UTILITIES,
        )

        fun fromAndroid(value: Int): AppCategory? = builtIn.firstOrNull { it.androidValue == value }

        fun custom(name: String): AppCategory = AppCategory(CUSTOM_PREFIX + name, name)

        fun fromId(id: String): AppCategory? =
            builtIn.firstOrNull { it.id == id } ?: id.takeIf { it.startsWith(CUSTOM_PREFIX) }?.let { custom(it.removePrefix(CUSTOM_PREFIX)) }
    }
}

private const val CUSTOM_PREFIX = "custom:"
const val MAX_CATEGORY_NAME = 24

data class InstalledApp(val packageName: String, val category: AppCategory?)

data class Entertainment(
    val categories: Set<AppCategory> = emptySet(),
    val alwaysBlocked: Set<String> = emptySet(),
    val neverBlocked: Set<String> = emptySet(),
    val categoryOverrides: Map<String, AppCategory> = emptyMap(),
    val sites: Set<String> = emptySet(),
    val neverSites: Set<String> = emptySet(),
    val knownSites: Set<String> = emptySet(),
    val siteCategories: Map<String, AppCategory> = emptyMap(),
    val customCategories: Set<String> = emptySet(),
    val removedCategories: Set<String> = emptySet(),
)

fun categoryOf(app: InstalledApp, entertainment: Entertainment): AppCategory? =
    (entertainment.categoryOverrides[app.packageName] ?: app.category)?.takeIf { it.id !in entertainment.removedCategories }

/** Reported categories to keep for later. Browsers are left out: they are recognised by what they can open, and modes exempt them. */
fun rememberCategories(seen: Map<String, AppCategory>, reported: List<InstalledApp>): Map<String, AppCategory> =
    seen + reported.mapNotNull { app -> app.category?.takeIf { it != AppCategory.BROWSERS }?.let { app.packageName to it } }

/** The same app can report no category after a reinstall, because the store that installed it may have been the one to set it. */
fun withRemembered(reported: List<InstalledApp>, seen: Map<String, AppCategory>): List<InstalledApp> =
    reported.map { if (it.category == null) it.copy(category = seen[it.packageName]) else it }

/** An app in the list with no category yet: it has to be sorted before it opens. */
fun needsCategory(app: InstalledApp, entertainment: Entertainment, exempt: Set<String>): Boolean =
    app.packageName !in exempt && categoryOf(app, entertainment) == null

fun categoriesOf(entertainment: Entertainment): List<AppCategory> =
    (entertainment.customCategories.map(AppCategory::custom) + AppCategory.builtIn.filter { it.id !in entertainment.removedCategories })
        .sortedBy { it.label.lowercase() }

fun categoryNameError(entertainment: Entertainment, name: String): String? {
    val trimmed = name.trim()
    return when {
        trimmed.isEmpty() -> "Enter a name."
        trimmed.length > MAX_CATEGORY_NAME -> "Keep it under ${MAX_CATEGORY_NAME + 1} letters."
        categoriesOf(entertainment).any { it.label.equals(trimmed, ignoreCase = true) } -> "That category already exists."
        else -> null
    }
}

fun addCategory(entertainment: Entertainment, name: String): Entertainment {
    val trimmed = name.trim()
    val removed = AppCategory.builtIn.firstOrNull { it.id in entertainment.removedCategories && it.label.equals(trimmed, ignoreCase = true) }
    return if (removed != null) entertainment.copy(removedCategories = entertainment.removedCategories - removed.id)
    else entertainment.copy(customCategories = entertainment.customCategories + trimmed)
}

fun deleteCategory(entertainment: Entertainment, category: AppCategory): Entertainment {
    val custom = category.id.startsWith("custom:")
    return entertainment.copy(
        categories = entertainment.categories - category,
        categoryOverrides = entertainment.categoryOverrides.filterValues { it != category },
        siteCategories = entertainment.siteCategories.filterValues { it != category },
        customCategories = if (custom) entertainment.customCategories - category.label else entertainment.customCategories,
        removedCategories = if (custom) entertainment.removedCategories else entertainment.removedCategories + category.id,
    )
}

const val MIN_SESSION_MINUTES = 5
const val MAX_SESSION_MINUTES = 240
const val DEFAULT_SESSION_MINUTES = 25
val SESSION_PRESET_MINUTES = listOf(15, 25, 45, 60, 90)

fun blockedPackages(apps: List<InstalledApp>, entertainment: Entertainment, allowed: Set<String> = emptySet()): Set<String> =
    apps.filter { categoryOf(it, entertainment) in entertainment.categories }.map { it.packageName }.toSet()
        .plus(entertainment.alwaysBlocked)
        .minus(entertainment.neverBlocked)
        .minus(allowed)

fun withDefinitions(mode: Entertainment, defs: Entertainment): Entertainment =
    mode.copy(
        customCategories = defs.customCategories,
        removedCategories = defs.removedCategories,
        categoryOverrides = defs.categoryOverrides,
        knownSites = defs.knownSites,
        siteCategories = defs.siteCategories,
    )

fun selectionOf(mode: Entertainment): Entertainment =
    Entertainment(categories = mode.categories, alwaysBlocked = mode.alwaysBlocked, neverBlocked = mode.neverBlocked, sites = mode.sites, neverSites = mode.neverSites)

fun sleepBlockedPackages(apps: List<InstalledApp>, config: Config, essential: Set<String>): Set<String> =
    blockedPackages(apps, withDefinitions(config.sleep, config.definitions), essential)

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

fun setCategoryBlocked(
    entertainment: Entertainment,
    category: AppCategory,
    blocked: Boolean,
    apps: List<InstalledApp>,
    sites: List<String> = emptyList(),
): Entertainment {
    val packages = apps.filter { categoryOf(it, entertainment) == category }.map { it.packageName }.toSet()
    val inCategory = sites.filter { siteCategoryOf(it, entertainment) == category }.toSet()
    return if (blocked) {
        entertainment.copy(categories = entertainment.categories + category, neverBlocked = entertainment.neverBlocked - packages, neverSites = entertainment.neverSites - inCategory)
    } else {
        entertainment.copy(categories = entertainment.categories - category, alwaysBlocked = entertainment.alwaysBlocked - packages, sites = entertainment.sites - inCategory)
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

/** ON only when the whole category is selected, which also covers anything added later; ticking items one by one stays PARTIAL. */
fun categoryState(category: AppCategory, apps: List<InstalledApp>, entertainment: Entertainment, sites: List<String> = emptyList()): Tri {
    val inCategory = apps.filter { categoryOf(it, entertainment) == category }
    val siteList = sites.filter { siteCategoryOf(it, entertainment) == category }
    val selected = category in entertainment.categories
    if (inCategory.isEmpty() && siteList.isEmpty()) return if (selected) Tri.ON else Tri.OFF
    val blocked = inCategory.count { isAppBlocked(it, entertainment) } + siteList.count { isSiteBlocked(it, entertainment) }
    return when {
        selected && blocked == inCategory.size + siteList.size -> Tri.ON
        blocked == 0 && !selected -> Tri.OFF
        else -> Tri.PARTIAL
    }
}

fun siteCategoryOf(site: String, entertainment: Entertainment): AppCategory? =
    entertainment.siteCategories[site]?.takeIf { it.id !in entertainment.removedCategories }

fun isSiteBlocked(site: String, entertainment: Entertainment): Boolean =
    site !in entertainment.neverSites &&
        (site in entertainment.sites || siteCategoryOf(site, entertainment)?.let { it in entertainment.categories } == true)

fun setSitesBlocked(entertainment: Entertainment, sites: List<String>, blocked: Boolean): Entertainment =
    sites.fold(entertainment) { current, site ->
        val inCategory = siteCategoryOf(site, current)?.let { it in current.categories } == true
        if (blocked) current.copy(neverSites = current.neverSites - site, sites = if (inCategory) current.sites else current.sites + site)
        else current.copy(sites = current.sites - site, neverSites = if (inCategory) current.neverSites + site else current.neverSites)
    }

fun assignSiteCategory(definitions: Entertainment, site: String, category: AppCategory?): Entertainment =
    definitions.copy(
        knownSites = definitions.knownSites + site,
        siteCategories = if (category == null) definitions.siteCategories - site else definitions.siteCategories + (site to category),
    )

fun removeSite(definitions: Entertainment, site: String): Entertainment =
    definitions.copy(knownSites = definitions.knownSites - site, siteCategories = definitions.siteCategories - site)
