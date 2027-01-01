package app.focus.core

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class HistoryTest {
    private val zone = ZoneId.of("UTC")
    private val schedule = Schedule("20:00", "08:00")
    private fun ms(text: String) = epochMs(LocalDateTime.parse(text), zone)

    @Test
    fun `length wraps midnight`() {
        assertEquals(12 * HOUR_MS, scheduleLengthMs(schedule))
        assertEquals(4 * HOUR_MS, scheduleLengthMs(Schedule("10:00", "14:00")))
    }

    @Test
    fun `score drops with unlocked time`() {
        assertEquals(100, nightScore(0, schedule))
        assertEquals(75, nightScore(3 * HOUR_MS, schedule))
        assertEquals(0, nightScore(99 * HOUR_MS, schedule))
    }

    @Test
    fun `ending trims only the active event`() {
        val events = listOf(
            HistoryEvent(EventKind.UNLOCK, 0, 100),
            HistoryEvent(EventKind.UNLOCK, 500, 1500),
        )
        assertEquals(1000L, endActiveEvent(events, setOf(EventKind.UNLOCK), 1000).last().endMs)
        assertEquals(events, endActiveEvent(events, setOf(EventKind.UNLOCK), 300))
    }

    @Test
    fun `old events are dropped`() {
        val old = HistoryEvent(EventKind.GRACE, 0, 1000)
        val result = addEvent(listOf(old), HistoryEvent(EventKind.GRACE, 100 * 24 * HOUR_MS, 100 * 24 * HOUR_MS + 1), 100 * 24 * HOUR_MS)
        assertEquals(1, result.size)
    }

    @Test
    fun `nights count unlocks inside their window and skip untracked ones`() {
        val events = listOf(HistoryEvent(EventKind.UNLOCK, ms("2026-03-09T23:00:00"), ms("2026-03-09T23:15:00")))
        val now = LocalDateTime.parse("2026-03-10T12:00:00")
        val nights = recentNights(events, now, zone, schedule, ms("2026-03-08T00:00:00"), 5)
        assertEquals(listOf("2026-03-09T20:00", "2026-03-08T20:00"), nights.map { it.start.toString() })
        assertEquals(15 * 60_000L, nights[0].unlockedMs)
        assertEquals(98, nights[0].score)
        assertEquals(100, nights[1].score)
    }

    @Test
    fun `tonight counts while it is still running`() {
        val now = LocalDateTime.parse("2026-03-10T22:00:00")
        val nights = recentNights(emptyList(), now, zone, schedule, 0, 1)
        assertEquals("2026-03-09T20:00", nights.single().start.toString())
    }

    @Test
    fun `streak stops at the first night with an unlock`() {
        fun night(unlocked: Long) = Night(LocalDateTime.now(), unlocked, 100)
        assertEquals(2, perfectStreak(listOf(night(0), night(0), night(5), night(0))))
        assertEquals(0, perfectStreak(listOf(night(5))))
    }

    @Test
    fun `today sums sessions and unlocks for the date`() {
        val events = listOf(
            HistoryEvent(EventKind.SESSION, ms("2026-03-10T10:00:00"), ms("2026-03-10T10:25:00")),
            HistoryEvent(EventKind.SESSION, ms("2026-03-09T10:00:00"), ms("2026-03-09T10:25:00")),
            HistoryEvent(EventKind.GRACE, ms("2026-03-10T00:10:00"), ms("2026-03-10T00:11:00")),
        )
        val result = today(events, LocalDate.parse("2026-03-10"), zone)
        assertEquals(Today(1, 25 * 60_000L, 60_000L, mapOf(DEFAULT_MODE_ID to ModeDay(1, 25 * 60_000L))), result)
    }

    @Test
    fun `wind down is due in the half hour before sleep hours`() {
        fun key(time: String) = windDownKey(LocalDateTime.parse("2026-03-10T$time"), schedule)
        assertNull(key("19:29:00"))
        assertEquals("2026-03-10", key("19:30:00"))
        assertEquals("2026-03-10", key("19:59:00"))
        assertNull(key("20:00:00"))
        assertEquals(30, windDownMinutes(LocalDateTime.parse("2026-03-10T19:30:00"), schedule))
    }

    @Test
    fun `events round trip through text`() {
        val event = HistoryEvent(EventKind.SESSION, 5, 9)
        assertEquals(event, decodeEvent(encodeEvent(event)))
        assertNull(decodeEvent("nope"))
        val tagged = HistoryEvent(EventKind.SESSION, 5, 9, "work")
        assertEquals(tagged, decodeEvent(encodeEvent(tagged)))
        assertEquals("SESSION,5,9,work", encodeEvent(tagged))
        assertEquals("SESSION,5,9", encodeEvent(event))
    }

    @Test
    fun `today counts sessions per mode and untagged ones as the default mode`() {
        val events = listOf(
            HistoryEvent(EventKind.SESSION, ms("2026-03-10T10:00:00"), ms("2026-03-10T10:25:00")),
            HistoryEvent(EventKind.SESSION, ms("2026-03-10T11:00:00"), ms("2026-03-10T11:30:00"), "work"),
            HistoryEvent(EventKind.SESSION, ms("2026-03-10T13:00:00"), ms("2026-03-10T13:10:00"), "work"),
        )
        val result = today(events, LocalDate.parse("2026-03-10"), zone)
        assertEquals(3, result.sessions)
        assertEquals(ModeDay(1, 25 * 60_000L), result.byMode[DEFAULT_MODE_ID])
        assertEquals(ModeDay(2, 40 * 60_000L), result.byMode["work"])
    }

    @Test
    fun `a break follows the last session, also when it ended early`() {
        val minute = 60_000L
        val entertainment = Mode(DEFAULT_MODE_ID, "Entertainment")
        val gate = listOf(entertainment)
        assertEquals(0L, breakUntilMs(emptyList(), gate))
        assertEquals(0L, breakUntilMs(listOf(HistoryEvent(EventKind.UNLOCK, 0, 10 * minute)), gate))
        val sessions = listOf(
            HistoryEvent(EventKind.SESSION, 0, 25 * minute),
            HistoryEvent(EventKind.SESSION, 40 * minute, 50 * minute),
        )
        assertEquals(55 * minute, breakUntilMs(sessions, gate))
        val withWork = sessions + HistoryEvent(EventKind.SESSION, 60 * minute, 90 * minute, "work")
        assertEquals(55 * minute, breakUntilMs(withWork, gate))
        assertEquals(95 * minute, breakUntilMs(withWork, gate + Mode("work", "Work")))
        assertEquals(80 * minute, breakUntilMs(sessions, listOf(entertainment.copy(breakMinutes = 30))))
        assertEquals(55 * minute, breakUntilMs(sessions, listOf(entertainment.copy(breakMinutes = 1))))
    }

    @Test
    fun `night stats and tones read like the Mac report`() {
        fun night(unlockedMs: Long, score: Int) = Night(LocalDateTime.of(2026, 1, 1, 20, 0), unlockedMs, score)
        val nights = listOf(night(0, 100), night(1, 96), night(9, 80))
        assertEquals("92% focused · 1 of 3 perfect · 12-night streak", nightStats(nights, 12))
        assertEquals("80% focused · 0 of 1 perfect", nightStats(listOf(night(9, 80)), 0))
        assertEquals("", nightStats(emptyList(), 0))
        assertEquals(listOf(NightTone.PERFECT, NightTone.GOOD, NightTone.WEAK), nights.map(::nightTone))
    }
}
