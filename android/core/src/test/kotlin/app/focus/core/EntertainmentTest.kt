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
}
