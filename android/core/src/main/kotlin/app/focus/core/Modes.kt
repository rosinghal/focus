package app.focus.core

enum class ModeKind {
    /** Its apps and sites are held back until you start it; while it runs only they (and essentials) open. */
    ALLOW_ONLY,

    /** Its apps and sites open as usual until you start it; while it runs they are blocked. */
    BLOCK,
}

const val DEFAULT_MODE_ID = "entertainment"
const val MAX_MODE_NAME = 24
const val MAX_MODES = 12
const val SLEEP_NAME = "Sleep"
const val SLEEP_ID = "sleep"

const val MIN_BREAK_MINUTES = 5
const val MAX_BREAK_MINUTES = 30

data class Mode(
    val id: String,
    val name: String,
    val kind: ModeKind = ModeKind.ALLOW_ONLY,
    val selection: Entertainment = Entertainment(),
    /** Wait after a session of this mode before another one can start. */
    val breakMinutes: Int = MIN_BREAK_MINUTES,
) {
    val breakMs: Long get() = breakMinutes.coerceIn(MIN_BREAK_MINUTES, MAX_BREAK_MINUTES) * 60_000L
}

fun defaultModes(): List<Mode> = listOf(Mode(DEFAULT_MODE_ID, "Entertainment"))

fun modeById(modes: List<Mode>, id: String): Mode? = modes.firstOrNull { it.id == id }

fun modeNameError(modes: List<Mode>, name: String, exceptId: String? = null): String? {
    val trimmed = name.trim()
    return when {
        trimmed.isEmpty() -> "Enter a name."
        trimmed.equals(SLEEP_NAME, ignoreCase = true) -> "Sleep is built in and can't be recreated."
        trimmed.length > MAX_MODE_NAME -> "Keep it under ${MAX_MODE_NAME + 1} letters."
        modes.any { it.id != exceptId && it.name.equals(trimmed, ignoreCase = true) } -> "A mode with that name exists."
        else -> null
    }
}

fun newModeId(modes: List<Mode>, seed: Long): String {
    var next = seed
    while (modes.any { it.id == "m" + next.toString(36) }) next++
    return "m" + next.toString(36)
}

fun addMode(modes: List<Mode>, name: String, kind: ModeKind, seed: Long): List<Mode> =
    modes + Mode(newModeId(modes, seed), name.trim(), kind)

fun updateMode(modes: List<Mode>, mode: Mode): List<Mode> = modes.map { if (it.id == mode.id) mode else it }

fun modePackages(apps: List<InstalledApp>, mode: Mode, definitions: Entertainment, never: Set<String>): Set<String> =
    blockedPackages(apps, withDefinitions(mode.selection, definitions), never)

fun activeMode(modes: List<Mode>, sessionModeId: String, nowMs: Long, sessionUntil: Long): Mode? =
    if (isSessionActive(nowMs, sessionUntil)) modeById(modes, sessionModeId) else null

/** What each package gets right now. [allowed] never opens a prompt; [exempt] also stays open during an ALLOW_ONLY session. */
data class ModePlan(
    val session: Mode?,
    val gatedBy: Map<String, String>,
    val sessionSet: Set<String>,
    val allowed: Set<String>,
    val exempt: Set<String>,
    /** Apps in the settings list. Anything else (global search, system overlays) is never blocked. */
    val listed: Set<String> = emptySet(),
)

fun buildPlan(
    apps: List<InstalledApp>,
    modes: List<Mode>,
    definitions: Entertainment,
    active: Mode?,
    never: Set<String>,
    exempt: Set<String>,
): ModePlan {
    val gatedBy = linkedMapOf<String, String>()
    modes.filter { it.kind == ModeKind.ALLOW_ONLY }.forEach { mode ->
        modePackages(apps, mode, definitions, never).forEach { gatedBy.putIfAbsent(it, mode.id) }
    }
    return ModePlan(
        session = active,
        gatedBy = gatedBy,
        sessionSet = active?.let { modePackages(apps, it, definitions, never) }.orEmpty(),
        allowed = never,
        exempt = exempt,
        listed = apps.mapTo(mutableSetOf()) { it.packageName },
    )
}

fun planVerdict(packageName: String, plan: ModePlan): Verdict {
    val session = plan.session
    return when {
        plan.listed.isNotEmpty() && packageName !in plan.listed -> Verdict.ALLOW
        packageName in plan.allowed -> Verdict.ALLOW
        session == null -> if (packageName in plan.gatedBy) Verdict.OFFER else Verdict.ALLOW
        session.kind == ModeKind.ALLOW_ONLY ->
            if (packageName in plan.sessionSet || packageName in plan.exempt) Verdict.ALLOW else Verdict.NOTICE
        else -> if (packageName in plan.sessionSet || packageName in plan.gatedBy) Verdict.NOTICE else Verdict.ALLOW
    }
}

/** Sites a mode blocks: its category switches plus sites ticked by hand, minus its exceptions. */
fun modeSites(mode: Mode, definitions: Entertainment): Set<String> {
    val view = withDefinitions(mode.selection, definitions)
    return (definitions.knownSites + mode.selection.sites).filter { isSiteBlocked(it, view) }.toSet()
}

/** Sites blocked right now; the one in the address bar is shown the block screen and refused by the VPN. */
fun blockedSites(modes: List<Mode>, definitions: Entertainment, active: Mode?): Set<String> {
    val gated = modes.filter { it.kind == ModeKind.ALLOW_ONLY && it.id != active?.id }.flatMap { modeSites(it, definitions) }.toSet()
    return when (active?.kind) {
        ModeKind.BLOCK -> gated + modeSites(active, definitions)
        ModeKind.ALLOW_ONLY -> gated - modeSites(active, definitions)
        null -> gated
    }
}

/** The ALLOW_ONLY mode that holds this host back, to offer it. */
fun siteOfferMode(host: String, modes: List<Mode>, definitions: Entertainment): Mode? =
    modes.firstOrNull { it.kind == ModeKind.ALLOW_ONLY && siteMatches(host.removeSuffix(".").lowercase(), modeSites(it, definitions)) }

fun siteBlockedHere(host: String, modes: List<Mode>, definitions: Entertainment, active: Mode?): Boolean =
    siteMatches(host.removeSuffix(".").lowercase(), blockedSites(modes, definitions, active))

fun plural(count: Int, noun: String) = "$count $noun" + if (count == 1) "" else "s"

/** "12 apps blocked · 2 sites blocked", or "allowed" for a mode that only lets its own through. */
fun modeSummary(kind: ModeKind, apps: Int, sites: Int): String {
    val verb = if (kind == ModeKind.BLOCK) "blocked" else "allowed"
    return listOfNotNull(if (apps > 0 || sites == 0) "${plural(apps, "app")} $verb" else null, if (sites > 0) "${plural(sites, "site")} $verb" else null).joinToString(" · ")
}

/** Where else this app is ticked, so one mode's list shows what the others do with it. */
fun appNotes(
    app: InstalledApp,
    modes: List<Mode>,
    sleep: Entertainment,
    definitions: Entertainment,
    exceptId: String?,
    extraAllowed: Set<String>,
    essential: Set<String>,
): List<String> {
    if (app.packageName in essential) return listOf("Essential, always allowed")
    if (app.packageName in extraAllowed) return listOf("Always allowed")
    return buildList {
        if (exceptId != SLEEP_ID && isAppBlocked(app, withDefinitions(sleep, definitions))) add("Blocked in $SLEEP_NAME")
        modes.filter { it.id != exceptId && isAppBlocked(app, withDefinitions(it.selection, definitions)) }.forEach {
            add(if (it.kind == ModeKind.BLOCK) "Blocked in ${it.name}" else "Allowed in ${it.name}")
        }
    }
}

/** Where else this website is blocked or allowed, like [appNotes]. Sleep never covers websites. */
fun siteNotes(site: String, modes: List<Mode>, definitions: Entertainment, exceptId: String?): List<String> =
    modes.filter { it.id != exceptId && isSiteBlocked(site, withDefinitions(it.selection, definitions)) }
        .map { if (it.kind == ModeKind.BLOCK) "Blocked in ${it.name}" else "Allowed in ${it.name}" }
