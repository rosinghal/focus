package app.focus.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ModesTest {
    private val apps = listOf(
        InstalledApp("com.video", AppCategory.VIDEO),
        InstalledApp("com.social", AppCategory.SOCIAL),
        InstalledApp("com.docs", AppCategory.PRODUCTIVITY),
        InstalledApp("com.mail", AppCategory.COMMUNICATION),
        InstalledApp("com.launcher", null),
    )
    private val fun1 = Mode("fun", "Fun", ModeKind.ALLOW_ONLY, Entertainment(categories = setOf(AppCategory.VIDEO), sites = setOf("youtube.com")))
    private val work = Mode("work", "Work", ModeKind.BLOCK, Entertainment(categories = setOf(AppCategory.SOCIAL), sites = setOf("reddit.com")))
    private val modes = listOf(fun1, work)
    private val never = setOf("com.launcher")
    private val none = Entertainment()

    private fun plan(active: Mode?) = buildPlan(apps, modes, Entertainment(), active, never, never + "com.browser")

    @Test
    fun `starts with the entertainment mode`() {
        val mode = defaultModes().single()
        assertEquals(DEFAULT_MODE_ID, mode.id)
        assertEquals(ModeKind.ALLOW_ONLY, mode.kind)
    }

    @Test
    fun `names must be new and short`() {
        assertNull(modeNameError(modes, "Study"))
        assertEquals("Enter a name.", modeNameError(modes, "  "))
        assertEquals("A mode with that name exists.", modeNameError(modes, "work"))
        assertNull(modeNameError(modes, "work", exceptId = "work"))
        assertNotEquals(null, modeNameError(modes, " sleep "))
        assertNotEquals(null, modeNameError(modes, "x".repeat(MAX_MODE_NAME + 1)))
    }

    @Test
    fun `new modes get unique ids and start empty`() {
        val added = addMode(modes, " Study ", ModeKind.BLOCK, 100)
        assertEquals("Study", added.last().name)
        assertEquals(Entertainment(), added.last().selection)
        val again = addMode(added, "Read", ModeKind.BLOCK, 100)
        assertEquals(4, again.map { it.id }.toSet().size)
    }

    @Test
    fun `an allow-only mode is offered outside sessions and everything else is open`() {
        val plan = plan(null)
        assertEquals(Verdict.OFFER, planVerdict("com.video", plan))
        assertEquals("fun", plan.gatedBy["com.video"])
        assertEquals(Verdict.ALLOW, planVerdict("com.social", plan))
        assertEquals(Verdict.ALLOW, planVerdict("com.docs", plan))
    }

    @Test
    fun `during an allow-only session only its apps and exempt apps open`() {
        val plan = plan(fun1)
        assertEquals(Verdict.ALLOW, planVerdict("com.video", plan))
        assertEquals(Verdict.ALLOW, planVerdict("com.browser", plan))
        assertEquals(Verdict.NOTICE, planVerdict("com.docs", plan))
        assertEquals(Verdict.NOTICE, planVerdict("com.social", plan))
        assertEquals(Verdict.ALLOW, planVerdict("com.launcher", plan))
    }

    @Test
    fun `during a block session its apps are covered and others stay open`() {
        val plan = plan(work)
        assertEquals(Verdict.NOTICE, planVerdict("com.social", plan))
        assertEquals(Verdict.ALLOW, planVerdict("com.docs", plan))
        assertEquals(Verdict.ALLOW, planVerdict("com.mail", plan))
        assertEquals(Verdict.ALLOW, planVerdict("com.launcher", plan))
    }

    @Test
    fun `a block session also keeps allow-only apps closed instead of offering a session`() {
        assertEquals(Verdict.NOTICE, planVerdict("com.video", plan(work)))
    }

    @Test
    fun `the first allow-only mode that holds an app back is the one offered`() {
        val second = Mode("more", "More", ModeKind.ALLOW_ONLY, Entertainment(alwaysBlocked = setOf("com.video", "com.docs")))
        val plan = buildPlan(apps, listOf(fun1, second), Entertainment(), null, never, never)
        assertEquals("fun", plan.gatedBy["com.video"])
        assertEquals("more", plan.gatedBy["com.docs"])
    }

    @Test
    fun `essentials are never covered by any mode`() {
        val all = Mode("all", "All", ModeKind.BLOCK, Entertainment(alwaysBlocked = setOf("com.launcher", "com.docs")))
        val plan = buildPlan(apps, listOf(all), Entertainment(), all, never, never)
        assertEquals(Verdict.ALLOW, planVerdict("com.launcher", plan))
        assertEquals(Verdict.NOTICE, planVerdict("com.docs", plan))
    }

    @Test
    fun `categories you defined are shared by every mode`() {
        val defs = Entertainment(categoryOverrides = mapOf("com.docs" to AppCategory.SOCIAL))
        val plan = buildPlan(apps, modes, defs, work, never, never)
        assertEquals(setOf("com.social", "com.docs"), plan.sessionSet)
    }

    @Test
    fun `a session is only active for a mode that still exists`() {
        assertEquals(work, activeMode(modes, "work", nowMs = 10, sessionUntil = 20))
        assertNull(activeMode(modes, "work", nowMs = 20, sessionUntil = 20))
        assertNull(activeMode(modes, "deleted", nowMs = 10, sessionUntil = 20))
    }

    @Test
    fun `sites follow the same rules as apps`() {
        assertEquals(setOf("youtube.com"), blockedSites(modes, none, null))
        assertEquals(emptySet(), blockedSites(modes, none, fun1))
        assertEquals(setOf("youtube.com", "reddit.com"), blockedSites(modes, none, work))
        assertTrue(siteBlockedHere("m.reddit.com", modes, none, work))
        assertFalse(siteBlockedHere("m.reddit.com", modes, none, null))
        assertFalse(siteBlockedHere("notyoutube.com", modes, none, null))
        assertTrue(siteBlockedHere("youtube.com.", modes, none, null))
    }

    @Test
    fun `another allow-only mode keeps its sites closed during a session`() {
        val other = Mode("games", "Games", ModeKind.ALLOW_ONLY, Entertainment(sites = setOf("chess.com")))
        assertEquals(setOf("chess.com"), blockedSites(listOf(fun1, other), none, fun1))
    }

    @Test
    fun `only allow-only modes offer a site`() {
        assertEquals(fun1, siteOfferMode("www.youtube.com", modes, none))
        assertNull(siteOfferMode("reddit.com", modes, none))
    }

    @Test
    fun `summaries say blocked or allowed with counts`() {
        assertEquals("12 apps blocked · 2 sites blocked", modeSummary(ModeKind.BLOCK, 12, 2))
        assertEquals("1 app allowed", modeSummary(ModeKind.ALLOW_ONLY, 1, 0))
        assertEquals("0 apps blocked", modeSummary(ModeKind.BLOCK, 0, 0))
        assertEquals("2 sites blocked", modeSummary(ModeKind.BLOCK, 0, 2))
        assertEquals("3 apps allowed · 1 site allowed", modeSummary(ModeKind.ALLOW_ONLY, 3, 1))
    }

    @Test
    fun `an app lists what the other modes and sleep do with it`() {
        val app = InstalledApp("com.social", AppCategory.SOCIAL)
        val sleep = Entertainment(alwaysBlocked = setOf("com.social"))
        fun notes(except: String?, extra: Set<String> = emptySet(), essential: Set<String> = emptySet()) =
            appNotes(app, modes, sleep, Entertainment(), except, extra, essential)
        assertEquals(listOf("Blocked in Sleep", "Blocked in Work"), notes(except = "fun"))
        assertEquals(listOf("Blocked in Sleep"), notes(except = "work"))
        assertEquals(listOf("Blocked in Work"), notes(except = SLEEP_ID))
        assertEquals(listOf("Always allowed"), notes(except = "fun", extra = setOf("com.social")))
        assertEquals(listOf("Essential, always allowed"), notes(except = "fun", extra = setOf("com.social"), essential = setOf("com.social")))
        val video = InstalledApp("com.video", AppCategory.VIDEO)
        assertEquals(listOf("Allowed in Fun"), appNotes(video, modes, Entertainment(), Entertainment(), "work", emptySet(), emptySet()))
        assertEquals(emptyList(), appNotes(video, modes, Entertainment(), Entertainment(), "fun", emptySet(), emptySet()))
    }

    @Test
    fun `a category switch blocks every website filed under it, in every mode that ticks it`() {
        val defs = Entertainment(
            knownSites = setOf("youtube.com", "netflix.com", "docs.google.com"),
            siteCategories = mapOf("youtube.com" to AppCategory.VIDEO, "netflix.com" to AppCategory.VIDEO),
        )
        assertEquals(setOf("youtube.com", "netflix.com"), modeSites(fun1.copy(selection = Entertainment(categories = setOf(AppCategory.VIDEO))), defs))
        val withException = fun1.copy(selection = Entertainment(categories = setOf(AppCategory.VIDEO), neverSites = setOf("netflix.com"), sites = setOf("docs.google.com")))
        assertEquals(setOf("youtube.com", "docs.google.com"), modeSites(withException, defs))
        assertEquals(setOf("youtube.com", "netflix.com"), blockedSites(listOf(fun1.copy(selection = Entertainment(categories = setOf(AppCategory.VIDEO)))), defs, null))
    }

    @Test
    fun `a website says where else it is blocked or allowed`() {
        val defs = Entertainment(knownSites = setOf("youtube.com", "reddit.com"))
        assertEquals(listOf("Allowed in Fun"), siteNotes("youtube.com", modes, defs, "work"))
        assertEquals(listOf("Blocked in Work"), siteNotes("reddit.com", modes, defs, "fun"))
        assertEquals(emptyList(), siteNotes("reddit.com", modes, defs, "work"))
    }

    @Test
    fun `apps outside the apps list are never blocked`() {
        val running = plan(fun1)
        assertEquals(Verdict.NOTICE, planVerdict("com.docs", running))
        assertEquals(Verdict.ALLOW, planVerdict("com.google.search.overlay", running))
        assertEquals(Verdict.ALLOW, planVerdict("com.google.search.overlay", plan(work)))
    }

    @Test
    fun `an app with no category has to be sorted before it opens`() {
        val sorted = InstalledApp("com.a", AppCategory.VIDEO)
        val loose = InstalledApp("com.b", null)
        assertFalse(needsCategory(sorted, none, emptySet()))
        assertTrue(needsCategory(loose, none, emptySet()))
        assertFalse(needsCategory(loose, none.copy(categoryOverrides = mapOf("com.b" to AppCategory.GAMES)), emptySet()))
        assertFalse(needsCategory(loose, none, setOf("com.b")))
    }
}
