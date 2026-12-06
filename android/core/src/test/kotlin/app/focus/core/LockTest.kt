package app.focus.core

import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class LockTest {
    private val zone = ZoneId.of("UTC")
    private val night = Schedule("20:00", "08:00")
    private val record = createPasscodeRecord("1234", "salt")
    private fun at(day: Int, hour: Int) = LocalDateTime.of(2026, 12, day, hour, 0)
    private fun ms(time: LocalDateTime) = epochMs(time, zone)

    @Test
    fun `locks only when configured, in the window and without bypass`() {
        val now = at(6, 22)
        assertTrue(isLockRequired(now, zone, night, LockState(), configured = true))
        assertFalse(isLockRequired(now, zone, night, LockState(), configured = false))
        assertFalse(isLockRequired(at(6, 12), zone, night, LockState(), configured = true))
        assertFalse(isLockRequired(now, zone, night, LockState(bypassUntil = ms(now) + 1), configured = true))
    }

    @Test
    fun `grace is available once per night`() {
        val now = at(6, 22)
        assertTrue(graceAvailable(now, zone, night, LockState()))
        val used = grantGrace(LockState(), ms(now))
        assertEquals(ms(now) + GRACE_MS, used.bypassUntil)
        assertFalse(graceAvailable(at(6, 23), zone, night, used))
        assertTrue(graceAvailable(at(7, 22), zone, night, used))
        assertFalse(graceAvailable(at(6, 12), zone, night, LockState()))
    }

    @Test
    fun `passcode must wait before submitting`() {
        val now = ms(at(6, 22))
        assertIs<PasscodeOutcome.TooSoon>(submitPasscode(LockState(), record, "1234", now))
        val requested = requestPasscode(LockState(), now)
        assertIs<PasscodeOutcome.TooSoon>(submitPasscode(requested, record, "1234", now + 1_000))
    }

    @Test
    fun `right passcode unlocks for fifteen minutes and is used up for the night`() {
        val now = ms(at(6, 22))
        val requested = requestPasscode(LockState(), now)
        val outcome = assertIs<PasscodeOutcome.Unlocked>(submitPasscode(requested, record, "1234", now + PASSCODE_DELAY_MS))
        assertEquals(now + PASSCODE_DELAY_MS + BYPASS_MS, outcome.state.bypassUntil)
        assertFalse(passcodeAvailable(at(6, 23), zone, night, outcome.state))
        assertTrue(passcodeAvailable(at(7, 22), zone, night, outcome.state))
    }

    @Test
    fun `wrong passcode keeps the lock and counts attempts`() {
        val now = ms(at(6, 22))
        val requested = requestPasscode(LockState(), now)
        val outcome = assertIs<PasscodeOutcome.Rejected>(submitPasscode(requested, record, "0000", now + PASSCODE_DELAY_MS))
        assertEquals(0, outcome.state.bypassUntil)
        assertEquals(1, outcome.state.attempts.failures)
    }

    @Test
    fun `allowed apps are never covered`() {
        val allowed = setOf("com.dialer", "com.sms")
        assertFalse(lockCovers("com.dialer", allowed))
        assertTrue(lockCovers("com.game", allowed))
    }

    @Test
    fun `allowed apps are never blocked by Entertainment mode`() {
        val apps = listOf(InstalledApp("com.sms", AppCategory.SOCIAL), InstalledApp("com.game", AppCategory.SOCIAL))
        val chosen = Entertainment(categories = setOf(AppCategory.SOCIAL))
        assertEquals(setOf("com.game"), blockedPackages(apps, chosen, allowed = setOf("com.sms")))
    }
}
