package app.focus.core

import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RadiosTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val schedule = Schedule("20:00", "08:00")

    private fun at(day: Int, hour: Int, minute: Int = 0) = LocalDateTime.of(2026, 1, day, hour, minute)
    private fun ms(day: Int, hour: Int, minute: Int = 0) = epochMs(at(day, hour, minute), zone)
    private fun next(now: LocalDateTime, bypassUntil: Long = 0, doneAt: Long = 0, on: Schedule = schedule) =
        radiosOffAt(now, zone, on, bypassUntil, doneAt)

    @Test
    fun `is due one hour after sleep hours start`() {
        assertEquals(ms(10, 21), next(at(10, 12)))
        assertEquals(ms(10, 21), next(at(10, 20, 30)))
        assertEquals(ms(10, 21), next(at(10, 21, 5)))
    }

    @Test
    fun `stays due after midnight until it is done`() {
        assertEquals(ms(10, 21), next(at(11, 3)))
    }

    @Test
    fun `waits for a running skip to end`() {
        assertEquals(ms(10, 22, 30), next(at(10, 21, 30), bypassUntil = ms(10, 22, 30)))
        assertEquals(ms(10, 21), next(at(10, 20, 30), bypassUntil = ms(10, 20, 45)))
    }

    @Test
    fun `runs once per night`() {
        assertEquals(ms(11, 21), next(at(10, 23), doneAt = ms(10, 21)))
        assertEquals(ms(11, 21), next(at(11, 3), doneAt = ms(10, 21)))
        assertEquals(ms(11, 21), next(at(11, 22), doneAt = ms(10, 21)))
    }

    @Test
    fun `skips a night whose unlock lasts until the end`() {
        assertEquals(ms(11, 21), next(at(11, 7), bypassUntil = ms(11, 8)))
    }

    @Test
    fun `never runs when sleep hours are an hour or less`() {
        assertNull(next(at(10, 20, 30), on = Schedule("20:00", "21:00")))
        assertNull(next(at(10, 20, 30), on = Schedule("20:00", "20:00")))
    }
}
