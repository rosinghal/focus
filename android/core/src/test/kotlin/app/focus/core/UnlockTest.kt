package app.focus.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class UnlockTest {
    private val record = createPasscodeRecord("1234", "salt")

    @Test
    fun `accepts only exactly four digits`() {
        assertTrue(isValidPasscode("0042"))
        assertFalse(isValidPasscode("123"))
        assertFalse(isValidPasscode("12a4"))
    }

    @Test
    fun `matches the right passcode only`() {
        assertTrue(passcodeMatches(record, "1234"))
        assertFalse(passcodeMatches(record, "1235"))
        assertFalse(passcodeMatches(null, "1234"))
    }

    @Test
    fun `waits the delay after requesting entry`() {
        assertEquals(PASSCODE_DELAY_MS, passcodeDelayRemainingMs(null, 100))
        assertEquals(10_000, passcodeDelayRemainingMs(0, 20_000))
        assertEquals(0, passcodeDelayRemainingMs(0, 40_000))
    }

    @Test
    fun `wrong code counts down attempts`() {
        val result = assertIs<CheckResult.Wrong>(checkPasscode(record, "0000", Attempts(), 0))
        assertEquals(MAX_ATTEMPTS - 1, result.attemptsLeft)
    }

    @Test
    fun `fifth failure locks out and success resets`() {
        var attempts = Attempts()
        repeat(MAX_ATTEMPTS - 1) { attempts = checkPasscode(record, "0000", attempts, 0).attempts }
        val locked = assertIs<CheckResult.LockedOut>(checkPasscode(record, "0000", attempts, 0))
        assertEquals(LOCKOUT_MS, locked.waitMs)
        assertIs<CheckResult.LockedOut>(checkPasscode(record, "1234", locked.attempts, 1_000))
        assertIs<CheckResult.Ok>(checkPasscode(record, "1234", locked.attempts, LOCKOUT_MS))
    }
}
