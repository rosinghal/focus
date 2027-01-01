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
    private fun at(day: Int, hour: Int) = LocalDateTime.of(2026, 12, day, hour, 0)
    private fun ms(time: LocalDateTime) = epochMs(time, zone)

    @Test
    fun `locks only when configured, in the window and without bypass`() {
        val now = at(6, 22)
        assertTrue(isLockRequired(now, zone, night, LockState(), configured = true, heldUntil = 0))
        assertFalse(isLockRequired(now, zone, night, LockState(), configured = false, heldUntil = 0))
        assertFalse(isLockRequired(at(6, 12), zone, night, LockState(), configured = true, heldUntil = 0))
        assertFalse(isLockRequired(now, zone, night, LockState(bypassUntil = ms(now) + 1), configured = true, heldUntil = 0))
    }

    @Test
    fun `only a mode running since before sleep hours holds the lock off`() {
        val start = ms(at(6, 20))
        val now = at(6, 21)
        val until = ms(at(6, 22))
        fun held(clock: LocalDateTime, startedAt: Long, sessionUntil: Long = until) = lockHeldUntil(clock, zone, night, startedAt, sessionUntil)
        assertEquals(until, held(now, start - 1))
        assertEquals(0, held(now, start))
        assertEquals(0, held(now, start + 60_000))
        assertEquals(0, held(now, 0))
        assertEquals(0, held(at(6, 22), start - 1))
        assertEquals(0, held(now, start - 1, 0))
        assertEquals(0, held(at(6, 19), start - 7_200_000))
        assertEquals(ms(at(7, 2)), held(at(7, 1), start - 1, ms(at(7, 2))))
        assertFalse(isLockRequired(now, zone, night, LockState(), configured = true, heldUntil = until))
        assertTrue(isLockRequired(at(6, 22), zone, night, LockState(), configured = true, heldUntil = until))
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
    fun `unlock must wait before it is granted`() {
        val now = ms(at(6, 22))
        assertIs<UnlockResult.TooSoon>(grantUnlock(LockState(), now))
        val requested = requestUnlock(LockState(), now)
        assertIs<UnlockResult.TooSoon>(grantUnlock(requested, now + 1_000))
    }

    @Test
    fun `unlock grants fifteen minutes and is used up for the night`() {
        val now = ms(at(6, 22))
        val requested = requestUnlock(LockState(), now)
        val granted = assertIs<UnlockResult.Granted>(grantUnlock(requested, now + UNLOCK_DELAY_MS))
        assertEquals(now + UNLOCK_DELAY_MS + BYPASS_MS, granted.state.bypassUntil)
        assertFalse(unlockAvailable(at(6, 23), zone, night, granted.state))
        assertTrue(unlockAvailable(at(7, 22), zone, night, granted.state))
    }

    @Test
    fun `only blocked apps are covered and essentials never are`() {
        val blocked = setOf("com.game", "com.dialer")
        val essential = setOf("com.dialer")
        assertFalse(lockCovers("com.dialer", blocked, essential))
        assertFalse(lockCovers("com.notes", blocked, essential))
        assertTrue(lockCovers("com.game", blocked, essential))
    }

    @Test
    fun `allowed apps are never blocked by Entertainment mode`() {
        val apps = listOf(InstalledApp("com.sms", AppCategory.SOCIAL), InstalledApp("com.game", AppCategory.SOCIAL))
        val chosen = Entertainment(categories = setOf(AppCategory.SOCIAL))
        assertEquals(setOf("com.game"), blockedPackages(apps, chosen, allowed = setOf("com.sms")))
    }

    @Test
    fun `preview only runs outside sleep hours and ends on time`() {
        val schedule = Schedule("20:00", "08:00")
        val day = LocalDateTime.parse("2026-03-10T12:00:00")
        val night = LocalDateTime.parse("2026-03-10T22:00:00")
        assertEquals(true, canStartPreview(day, schedule))
        assertEquals(false, canStartPreview(night, schedule))
        assertEquals(true, isPreviewActive(day, 1000, schedule, 2000))
        assertEquals(false, isPreviewActive(day, 3000, schedule, 2000))
        assertEquals(false, isPreviewActive(night, 1000, schedule, 2000))
    }

    @Test
    fun `lock is shown during a preview but not once it is over`() {
        val schedule = Schedule("20:00", "08:00")
        val zone = ZoneId.of("UTC")
        val day = LocalDateTime.parse("2026-03-10T12:00:00")
        val until = epochMs(day, zone) + PREVIEW_MS
        assertEquals(true, isLockShown(day, zone, schedule, LockState(), true, until, 0))
        assertEquals(false, isLockShown(day, zone, schedule, LockState(), true, 0, 0))
    }

    @Test
    fun `skip budget is two hours per night and resets next night`() {
        val night1 = at(6, 22)
        val full = skipRemainingMs(emptyList(), night1, this.night, zone)
        assertEquals(SKIP_BUDGET_MS, full)
        val used = listOf(HistoryEvent(EventKind.SKIP, ms(night1), ms(night1) + 90 * 60_000L))
        assertEquals(SKIP_BUDGET_MS - 90 * 60_000L, skipRemainingMs(used, at(6, 23), this.night, zone))
        assertEquals(SKIP_BUDGET_MS - 90 * 60_000L, skipRemainingMs(used, at(7, 3), this.night, zone))
        assertEquals(SKIP_BUDGET_MS, skipRemainingMs(used, at(7, 21), this.night, zone))
        assertEquals(0, skipRemainingMs(used, at(7, 12), this.night, zone))
    }

    @Test
    fun `ending a skip early returns the unused time`() {
        val start = ms(at(6, 22))
        val running = listOf(HistoryEvent(EventKind.SKIP, start, start + 120 * 60_000L))
        val ended = endActiveEvent(running, setOf(EventKind.SKIP), start + 30 * 60_000L)
        assertEquals(SKIP_BUDGET_MS - 30 * 60_000L, skipRemainingMs(ended, at(6, 23), this.night, zone))
    }

    @Test
    fun `skips are separated by a break that ends from the real end of the last skip`() {
        val start = ms(at(6, 22))
        val skip = listOf(HistoryEvent(EventKind.SKIP, start, start + 15 * 60_000L))
        assertEquals(0, skipBreakLeftMs(emptyList(), start, 5))
        assertEquals(5 * 60_000L, skipBreakLeftMs(skip, start + 15 * 60_000L, 5))
        assertEquals(0, skipBreakLeftMs(skip, start + 20 * 60_000L, 5))
        assertEquals(10 * 60_000L, skipBreakLeftMs(skip, start + 20 * 60_000L, 15))
        assertEquals(5 * 60_000L, skipBreakLeftMs(skip, start + 15 * 60_000L, 1))
        val ended = endActiveEvent(skip, setOf(EventKind.SKIP), start + 5 * 60_000L)
        assertEquals(0, skipBreakLeftMs(ended, start + 10 * 60_000L, 5))
    }

    @Test
    fun `a skip is refused during the break`() {
        val now = ms(at(6, 22))
        val requested = requestUnlock(LockState(), now)
        val later = now + UNLOCK_DELAY_MS
        val refused = assertIs<UnlockResult.TooSoon>(grantSkip(requested, later, 15, 100 * 60_000L, breakLeftMs = 120_000L))
        assertEquals(120_000L, refused.waitMs)
        assertIs<UnlockResult.Granted>(grantSkip(requested, later, 15, 100 * 60_000L, breakLeftMs = 0))
    }

    @Test
    fun `a skip is capped by what is left and needs the wait`() {
        val now = ms(at(6, 22))
        val requested = requestUnlock(LockState(), now)
        val remaining = 100 * 60_000L
        assertIs<UnlockResult.TooSoon>(grantSkip(requested, now + 1_000, 30, remaining))
        val later = now + UNLOCK_DELAY_MS
        assertIs<UnlockResult.Invalid>(grantSkip(requested, later, 101, remaining))
        assertIs<UnlockResult.Invalid>(grantSkip(requested, later, SKIP_MIN_MINUTES - 1, remaining))
        val granted = assertIs<UnlockResult.Granted>(grantSkip(requested, later, 100, remaining))
        assertEquals(later + 100 * 60_000L, granted.state.bypassUntil)
        assertEquals(null, granted.state.unlockUsedAt.takeIf { it > 0 })
        assertTrue(skipAvailable(SKIP_MIN_MINUTES * 60_000L))
        assertFalse(skipAvailable(SKIP_MIN_MINUTES * 60_000L - 1))
    }

    @Test
    fun `an allow-only mode in its break is not offered with a skip`() {
        val minute = 60_000L
        val entertainment = Mode(DEFAULT_MODE_ID, "Entertainment")
        val work = Mode("work", "Work", ModeKind.BLOCK)
        val events = listOf(HistoryEvent(EventKind.SESSION, 0, 25 * minute))
        assertEquals(listOf(entertainment, work), skipModeChoices(listOf(entertainment, work), emptyList(), 30 * minute))
        assertEquals(listOf(work), skipModeChoices(listOf(entertainment, work), events, 27 * minute))
        assertEquals(listOf(entertainment, work), skipModeChoices(listOf(entertainment, work), events, 31 * minute))
    }
}
