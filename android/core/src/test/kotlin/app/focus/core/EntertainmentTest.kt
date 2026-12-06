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

    @Test
    fun `blocked apps are allowed only during the session`() {
        val blocked = setOf("com.game")
        assertTrue(shouldBlockApp("com.game", blocked, nowMs = 10, sessionUntil = 0))
        assertFalse(shouldBlockApp("com.game", blocked, nowMs = 10, sessionUntil = 20))
        assertTrue(shouldBlockApp("com.game", blocked, nowMs = 20, sessionUntil = 20))
        assertFalse(shouldBlockApp("com.notes", blocked, nowMs = 10, sessionUntil = 0))
    }
}
