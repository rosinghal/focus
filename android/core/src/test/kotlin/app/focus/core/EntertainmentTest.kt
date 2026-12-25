package app.focus.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EntertainmentTest {
    private val apps = listOf(
        InstalledApp("com.game", AppCategory.GAMES),
        InstalledApp("com.video", AppCategory.VIDEO),
        InstalledApp("com.social", AppCategory.SOCIAL),
        InstalledApp("com.notes", null),
    )

    @Test
    fun `maps Android category ids`() {
        assertEquals(AppCategory.SOCIAL, AppCategory.fromAndroid(4))
        assertNull(AppCategory.fromAndroid(-1))
    }

    @Test
    fun `blocks apps in chosen categories`() {
        val chosen = Entertainment(categories = setOf(AppCategory.GAMES, AppCategory.VIDEO))
        assertEquals(setOf("com.game", "com.video"), blockedPackages(apps, chosen))
    }

    @Test
    fun `extra apps are added and exceptions removed`() {
        val chosen = Entertainment(
            categories = setOf(AppCategory.GAMES),
            alwaysBlocked = setOf("com.notes"),
            neverBlocked = setOf("com.game"),
        )
        assertEquals(setOf("com.notes"), blockedPackages(apps, chosen))
    }

    @Test
    fun `an app with no category can be assigned one`() {
        val chosen = Entertainment(categories = setOf(AppCategory.GAMES), categoryOverrides = mapOf("com.notes" to AppCategory.GAMES))
        assertEquals(setOf("com.game", "com.notes"), blockedPackages(apps, chosen))
    }

    @Test
    fun `an override beats the category the app reports`() {
        val chosen = Entertainment(categories = setOf(AppCategory.GAMES), categoryOverrides = mapOf("com.game" to AppCategory.NEWS))
        assertTrue(blockedPackages(apps, chosen).isEmpty())
        assertEquals(AppCategory.NEWS, categoryOf(apps[0], chosen))
        assertNull(categoryOf(apps[3], Entertainment()))
    }

    @Test
    fun `an app keeps its category after it is uninstalled and comes back without one`() {
        val seen = rememberCategories(emptyMap(), listOf(InstalledApp("com.game", AppCategory.GAMES), InstalledApp("com.notes", null)))
        val whileGone = rememberCategories(seen, listOf(InstalledApp("com.notes", null)))
        val back = withRemembered(listOf(InstalledApp("com.game", null), InstalledApp("com.notes", null)), whileGone)
        assertEquals(listOf(AppCategory.GAMES, null), back.map { it.category })
        assertFalse(needsCategory(back[0], Entertainment(), emptySet()))
    }

    @Test
    fun `a newly reported category replaces the remembered one and browsers are not remembered`() {
        val seen = rememberCategories(mapOf("com.a" to AppCategory.GAMES), listOf(InstalledApp("com.a", AppCategory.NEWS), InstalledApp("com.web", AppCategory.BROWSERS)))
        assertEquals(mapOf("com.a" to AppCategory.NEWS), seen)
        assertEquals(AppCategory.VIDEO, withRemembered(listOf(InstalledApp("com.a", AppCategory.VIDEO)), seen)[0].category)
    }

    @Test
    fun `every Android category id maps to one of ours`() {
        assertEquals(AppCategory.PRODUCTIVITY, AppCategory.fromAndroid(7))
        assertEquals(AppCategory.MAPS, AppCategory.fromAndroid(6))
        assertEquals(AppCategory.UTILITIES, AppCategory.fromAndroid(8))
        assertNull(AppCategory.fromAndroid(-1))
        assertEquals(AppCategory.builtIn.size, AppCategory.builtIn.map { it.label }.toSet().size)
    }

    @Test
    fun `assigns and clears a category for several apps at once`() {
        val assigned = assignCategory(mapOf("a" to AppCategory.NEWS), listOf("b", "c"), AppCategory.SHOPPING)
        assertEquals(mapOf("a" to AppCategory.NEWS, "b" to AppCategory.SHOPPING, "c" to AppCategory.SHOPPING), assigned)
        assertEquals(mapOf("a" to AppCategory.NEWS), assignCategory(assigned, listOf("b", "c"), null))
        assertEquals(mapOf("a" to AppCategory.GAMES), assignCategory(assigned, listOf("a"), AppCategory.GAMES).filterKeys { it == "a" })
    }

    @Test
    fun `a category switch ticks every app in it and unticking one makes an exception`() {
        val all = apps
        val on = setCategoryBlocked(Entertainment(), AppCategory.GAMES, true, all)
        assertTrue(isAppBlocked(all[0], on))
        assertFalse(isAppBlocked(all[1], on))
        val withException = setAppsBlocked(on, listOf(all[0]), false)
        assertFalse(isAppBlocked(all[0], withException))
        assertTrue(blockedPackages(all, withException).isEmpty())
        assertTrue(isAppBlocked(all[0], setAppsBlocked(withException, listOf(all[0]), true)))
    }

    @Test
    fun `ticking an app in a category that is off blocks only that app`() {
        val ticked = setAppsBlocked(Entertainment(), listOf(apps[1]), true)
        assertEquals(setOf("com.video"), blockedPackages(apps, ticked))
        assertTrue(setAppsBlocked(ticked, listOf(apps[1]), false).alwaysBlocked.isEmpty())
    }

    @Test
    fun `turning a category off clears its hand-picked apps and turning it on clears its exceptions`() {
        val picked = setAppsBlocked(Entertainment(), listOf(apps[0]), true)
        assertTrue(setCategoryBlocked(picked.copy(categories = setOf(AppCategory.GAMES)), AppCategory.GAMES, false, apps).alwaysBlocked.isEmpty())
        val excepted = setAppsBlocked(setCategoryBlocked(Entertainment(), AppCategory.GAMES, true, apps), listOf(apps[0]), false)
        assertTrue(setCategoryBlocked(excepted, AppCategory.GAMES, true, apps).neverBlocked.isEmpty())
    }

    @Test
    fun `a category reads as partial when only some of its apps are blocked`() {
        val games = listOf(InstalledApp("a", AppCategory.GAMES), InstalledApp("b", AppCategory.GAMES))
        assertEquals(Tri.OFF, categoryState(AppCategory.GAMES, games, Entertainment()))
        val on = setCategoryBlocked(Entertainment(), AppCategory.GAMES, true, games)
        assertEquals(Tri.ON, categoryState(AppCategory.GAMES, games, on))
        assertEquals(Tri.PARTIAL, categoryState(AppCategory.GAMES, games, setAppsBlocked(on, listOf(games[0]), false)))
        assertEquals(Tri.PARTIAL, categoryState(AppCategory.GAMES, games, setAppsBlocked(Entertainment(), listOf(games[1]), true)))
        assertEquals(Tri.ON, categoryState(AppCategory.FINANCE, emptyList(), Entertainment(categories = setOf(AppCategory.FINANCE))))
    }

    @Test
    fun `no categories blocks nothing`() {
        assertTrue(blockedPackages(apps, Entertainment()).isEmpty())
    }

    @Test
    fun `session length must be within limits`() {
        assertEquals(60_000L + 25 * 60_000L, sessionUntil(60_000, 25))
        assertNull(sessionUntil(0, MIN_SESSION_MINUTES - 1))
        assertNull(sessionUntil(0, MAX_SESSION_MINUTES + 1))
        assertTrue(SESSION_PRESET_MINUTES.all(::isSessionMinutesValid))
        assertTrue(DEFAULT_SESSION_MINUTES in SESSION_PRESET_MINUTES)
    }

    private val blocked = setOf("com.game")
    private val allowed = setOf("com.dialer")
    private val exempt = setOf("com.launcher")

    private fun verdict(pkg: String, sessionUntil: Long) = appVerdict(pkg, blocked, allowed, exempt, nowMs = 10, sessionUntil = sessionUntil)

    @Test
    fun `without a session blocked apps get the offer and others are left alone`() {
        assertEquals(Verdict.OFFER, verdict("com.game", sessionUntil = 0))
        assertEquals(Verdict.ALLOW, verdict("com.chrome", sessionUntil = 0))
        assertEquals(Verdict.ALLOW, verdict("com.dialer", sessionUntil = 0))
    }

    @Test
    fun `during a session only entertainment, essential and launcher apps are usable`() {
        assertEquals(Verdict.ALLOW, verdict("com.game", sessionUntil = 20))
        assertEquals(Verdict.ALLOW, verdict("com.dialer", sessionUntil = 20))
        assertEquals(Verdict.ALLOW, verdict("com.launcher", sessionUntil = 20))
        assertEquals(Verdict.NOTICE, verdict("com.chrome", sessionUntil = 20))
    }

    @Test
    fun `the session ends exactly at its end time`() {
        assertEquals(Verdict.OFFER, appVerdict("com.game", blocked, allowed, exempt, nowMs = 20, sessionUntil = 20))
        assertEquals(Verdict.ALLOW, appVerdict("com.chrome", blocked, allowed, exempt, nowMs = 20, sessionUntil = 20))
    }

    @Test
    fun `adds a custom category and rejects bad names`() {
        val base = Entertainment()
        assertEquals("Enter a name.", categoryNameError(base, "  "))
        assertEquals("That category already exists.", categoryNameError(base, "games"))
        assertEquals("Keep it under 25 letters.", categoryNameError(base, "x".repeat(25)))
        assertNull(categoryNameError(base, "Doomscroll"))
        val added = addCategory(base, " Doomscroll ")
        assertEquals("That category already exists.", categoryNameError(added, "doomscroll"))
        val labels = categoriesOf(added).map { it.label }
        assertEquals(labels.sortedBy { it.lowercase() }, labels)
        assertTrue("Doomscroll" in labels)
    }

    @Test
    fun `apps moved into a custom category are blocked with it`() {
        val doom = AppCategory.custom("Doomscroll")
        val apps = listOf(InstalledApp("com.notes", AppCategory.PRODUCTIVITY))
        val e = Entertainment(customCategories = setOf("Doomscroll"), categoryOverrides = mapOf("com.notes" to doom))
        assertEquals(doom, categoryOf(apps[0], e))
        val on = setCategoryBlocked(e, doom, true, apps)
        assertEquals(setOf("com.notes"), blockedPackages(apps, on))
    }

    @Test
    fun `deleting a custom category sends its apps back`() {
        val doom = AppCategory.custom("Doomscroll")
        val app = InstalledApp("com.notes", AppCategory.PRODUCTIVITY)
        val e = Entertainment(categories = setOf(doom), customCategories = setOf("Doomscroll"), categoryOverrides = mapOf("com.notes" to doom))
        val gone = deleteCategory(e, doom)
        assertTrue(gone.customCategories.isEmpty() && gone.categories.isEmpty() && gone.categoryOverrides.isEmpty())
        assertEquals(AppCategory.PRODUCTIVITY, categoryOf(app, gone))
    }

    @Test
    fun `deleting a built-in category leaves its apps uncategorised and it can be added back`() {
        val app = InstalledApp("com.game", AppCategory.GAMES)
        val gone = deleteCategory(Entertainment(categories = setOf(AppCategory.GAMES)), AppCategory.GAMES)
        assertNull(categoryOf(app, gone))
        assertTrue(AppCategory.GAMES !in categoriesOf(gone))
        assertTrue(blockedPackages(listOf(app), gone).isEmpty())
        val back = addCategory(gone, "games")
        assertEquals(AppCategory.GAMES, categoryOf(app, back))
        assertTrue(back.customCategories.isEmpty())
    }

    @Test
    fun `ids resolve to categories`() {
        assertEquals(AppCategory.VIDEO, AppCategory.fromId("VIDEO"))
        assertEquals("Doom", AppCategory.fromId("custom:Doom")?.label)
        assertNull(AppCategory.fromId("NOPE"))
    }

    @Test
    fun `ticking every app one by one does not select the whole category`() {
        val games = listOf(InstalledApp("a", AppCategory.GAMES), InstalledApp("b", AppCategory.GAMES))
        val ticked = setAppsBlocked(Entertainment(), games, true)
        assertEquals(Tri.PARTIAL, categoryState(AppCategory.GAMES, games, ticked))
        assertFalse(AppCategory.GAMES in ticked.categories)
        val all = setCategoryBlocked(ticked, AppCategory.GAMES, true, games)
        assertEquals(Tri.ON, categoryState(AppCategory.GAMES, games, all))
        val withNew = games + InstalledApp("c", AppCategory.GAMES)
        assertTrue(isAppBlocked(withNew[2], all))
        assertFalse(isAppBlocked(withNew[2], ticked))
        assertEquals(Tri.PARTIAL, categoryState(AppCategory.GAMES, withNew, ticked))
        assertEquals(Tri.ON, categoryState(AppCategory.GAMES, withNew, all))
    }

    @Test
    fun `websites file under categories like apps`() {
        val defs = assignSiteCategory(Entertainment(), "youtube.com", AppCategory.VIDEO)
        assertEquals(setOf("youtube.com"), defs.knownSites)
        assertEquals(AppCategory.VIDEO, siteCategoryOf("youtube.com", defs))
        val mode = Entertainment(categories = setOf(AppCategory.VIDEO), knownSites = defs.knownSites, siteCategories = defs.siteCategories)
        assertTrue(isSiteBlocked("youtube.com", mode))
        assertFalse(isSiteBlocked("youtube.com", setSitesBlocked(mode, listOf("youtube.com"), false)))
        val ticked = setSitesBlocked(Entertainment(knownSites = defs.knownSites, siteCategories = defs.siteCategories), listOf("youtube.com"), true)
        assertTrue(isSiteBlocked("youtube.com", ticked))
        assertEquals(Tri.PARTIAL, categoryState(AppCategory.VIDEO, emptyList(), ticked, listOf("youtube.com")))
        assertEquals(Tri.ON, categoryState(AppCategory.VIDEO, emptyList(), setCategoryBlocked(ticked, AppCategory.VIDEO, true, emptyList(), listOf("youtube.com")), listOf("youtube.com")))
        assertNull(siteCategoryOf("youtube.com", defs.copy(removedCategories = setOf(AppCategory.VIDEO.id))))
        assertTrue(deleteCategory(defs, AppCategory.VIDEO).siteCategories.isEmpty())
        assertFalse(removeSite(defs, "youtube.com").knownSites.contains("youtube.com"))
    }
}
