package app.focus.core

import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ScheduleTest {
    private val night = Schedule("20:00", "08:00")
    private fun at(day: Int, hour: Int, minute: Int = 0) = LocalDateTime.of(2026, 12, day, hour, minute)

    @Test
    fun `validates HH-MM times`() {
        assertTrue(isValidTime("08:30"))
        assertFalse(isValidTime("24:00"))
        assertFalse(isValidTime("8:30"))
    }

    @Test
    fun `window wraps midnight`() {
        assertTrue(isInBlockWindow(at(6, 20), night))
        assertTrue(isInBlockWindow(at(6, 2), night))
        assertFalse(isInBlockWindow(at(6, 8), night))
        assertFalse(isInBlockWindow(at(6, 12), night))
    }

    @Test
    fun `equal start and end never blocks`() {
        assertFalse(isInBlockWindow(at(6, 10), Schedule("10:00", "10:00")))
    }

    @Test
    fun `detects a loosened schedule`() {
        assertTrue(scheduleLoosened(night, Schedule("21:00", "08:00")))
        assertTrue(scheduleLoosened(night, Schedule("20:00", "07:00")))
        assertFalse(scheduleLoosened(night, Schedule("19:00", "09:00")))
    }

    @Test
    fun `bypass suspends the lock until it expires`() {
        val now = at(6, 22)
        assertFalse(shouldLock(now, 1_000, night, bypassUntil = 2_000))
        assertTrue(shouldLock(now, 2_000, night, bypassUntil = 2_000))
    }

    @Test
    fun `period starts the evening before after midnight`() {
        assertEquals(at(5, 20), blockPeriodStart(at(6, 2), night))
        assertEquals(at(6, 20), blockPeriodStart(at(6, 21), night))
        assertNull(blockPeriodStart(at(6, 12), night))
    }

    @Test
    fun `grace is once per night`() {
        assertTrue(isGraceAvailable(at(6, 22), night, null))
        assertTrue(isGraceAvailable(at(6, 22), night, at(5, 23)))
        assertFalse(isGraceAvailable(at(6, 22), night, at(6, 21)))
        assertFalse(isGraceAvailable(at(6, 12), night, null))
    }

    @Test
    fun `formats countdown`() {
        assertEquals("1:05", formatCountdown(64_100))
        assertEquals("0:00", formatCountdown(-5))
        assertEquals("59:59", formatCountdown(3_599_000))
    }

    @Test
    fun `formats countdown with hours from one hour up`() {
        assertEquals("1:00:00", formatCountdown(3_599_001))
        assertEquals("3:07:05", formatCountdown((3 * 3600 + 7 * 60 + 5) * 1000L))
    }

    @Test
    fun `shows the clock time in the given zone`() {
        assertEquals("00:05", clockTime(5 * 60_000L, ZoneOffset.UTC))
        assertEquals("05:35", clockTime(5 * 60_000L, ZoneId.of("Asia/Kolkata")))
    }

    @Test
    fun `counts minutes until sleep hours end across midnight`() {
        val schedule = Schedule("20:00", "08:00")
        assertEquals(9 * 60, minutesUntilEnd(LocalDateTime.of(2026, 1, 1, 23, 0), schedule))
        assertEquals(30, minutesUntilEnd(LocalDateTime.of(2026, 1, 2, 7, 30), schedule))
    }
}
