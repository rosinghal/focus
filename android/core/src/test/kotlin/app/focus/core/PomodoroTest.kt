package app.focus.core

import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PomodoroTest {
    private val zone = ZoneId.of("UTC")
    private val task = PomodoroTask("t1", "Write report #work")
    private val t0 = 1_800_000_000_000L

    @Test
    fun `focus runs 25 minutes then a 5 minute break then ends`() {
        val p = startPomodoro(task, t0)
        assertTrue(isFocusing(p, t0 + 1))
        assertEquals(PomodoroAdvance(p, null), advancePomodoro(p, t0 + 1))
        val next = advancePomodoro(p, t0 + FOCUS_MS)
        assertEquals(PomodoroPhase.FOCUS, next.ended)
        assertEquals(PomodoroPhase.BREAK, next.pomodoro?.phase)
        assertEquals(t0 + FOCUS_MS + POMODORO_BREAK_MS, next.pomodoro?.until)
        assertFalse(isFocusing(next.pomodoro, t0 + FOCUS_MS + 1))
        val done = advancePomodoro(next.pomodoro, t0 + FOCUS_MS + POMODORO_BREAK_MS)
        assertEquals(PomodoroPhase.BREAK, done.ended)
        assertNull(done.pomodoro)
    }

    @Test
    fun `stopping early logs the focused time and todays totals`() {
        val p = startPomodoro(task, t0)
        val stopped = finishFocus(p, emptyList(), t0 + 10 * 60_000L, completed = false, zone = zone)
        assertEquals(10 * 60_000L, stopped.summary.focusedMs)
        assertEquals(PomodoroTotals(0, 10 * 60_000L), stopped.summary.today)
        val full = finishFocus(p, stopped.log, t0 + FOCUS_MS, completed = true, zone = zone)
        assertEquals(FOCUS_MS, full.summary.focusedMs)
        assertEquals(PomodoroTotals(1, 10 * 60_000L + FOCUS_MS), full.summary.today)
        assertEquals(2, todayEntries(full.log, t0 + FOCUS_MS, zone).size)
    }

    @Test
    fun `the log keeps 90 days`() {
        val old = PomodoroEntry(t0 - 91 * 24 * HOUR_MS, 0, 0, 0, true, "", "old")
        val finish = finishFocus(startPomodoro(task, t0), listOf(old), t0 + FOCUS_MS, true, zone)
        assertEquals(1, finish.log.size)
    }

    @Test
    fun `entries, pomodoros and summaries survive saving`() {
        val p = startPomodoro(PomodoroTask("a,b", "Plan, review & ship"), t0)
        assertEquals(p, decodePomodoro(encodePomodoro(p)))
        val finish = finishFocus(p, emptyList(), t0 + FOCUS_MS, true, zone)
        assertEquals(finish.log.single(), decodeEntry(encodeEntry(finish.log.single())))
        assertEquals(finish.summary, decodeSummary(encodeSummary(finish.summary)))
        assertNull(decodePomodoro("nonsense"))
    }

    @Test
    fun `task titles split hashtags into lowercase tags`() {
        assertEquals(ParsedTitle("Fix login bug", listOf("work", "urgent")), parseTaskTitle("Fix #Work login bug #urgent #work"))
        assertEquals(ParsedTitle("C# notes", emptyList()), parseTaskTitle("C# notes"))
    }

    @Test
    fun `ids come from bare numbers or ClickUp links`() {
        assertEquals("1234567", parseTeamId("https://app.clickup.com/1234567/v/l/6-900000000001-1"))
        assertEquals("1234567", parseTeamId(" 1234567 "))
        assertNull(parseTeamId("hello"))
        assertEquals("900000000001", parseListId("https://app.clickup.com/1234567/v/l/6-900000000001-1"))
        assertEquals("55", parseListId("55"))
        assertTrue(isValidToken("pk_123_abcDEF"))
        assertFalse(isValidToken("nope"))
    }

    @Test
    fun `matching and due lists sort by priority`() {
        val noon = todayDueDate(t0, zone)
        val tasks = listOf(
            ClickUpTask("1", "Write the quarterly report", due = noon, priority = 3),
            ClickUpTask("2", "Report bug", due = noon - 2 * 24 * HOUR_MS, priority = 2),
            ClickUpTask("3", "Unrelated", due = noon + 5 * 24 * HOUR_MS),
        )
        assertEquals(listOf("2", "1"), matchTasks("quarterly report", tasks).map { it.id })
        assertEquals(listOf("2", "1"), dueTasks(tasks, t0, zone).map { it.id })
        assertTrue(isStarred(tasks[1]))
        assertFalse(isStarred(tasks[0]))
    }

    @Test
    fun `due labels are relative and finished tasks are dropped`() {
        val noon = todayDueDate(t0, zone)
        assertEquals("Due today", relativeDue(noon, t0, zone))
        assertEquals("Due tomorrow", relativeDue(tomorrowDueDate(t0, zone), t0, zone))
        assertEquals("Due 3 days ago", relativeDue(noon - 3 * 24 * HOUR_MS, t0, zone))
        assertEquals("Due in 2 weeks", relativeDue(noon + 14 * 24 * HOUR_MS, t0, zone))
        assertTrue(isOverdue(noon - 24 * HOUR_MS, t0, zone))
        assertFalse(isOpenTask("Complete", "done"))
        assertTrue(isOpenTask("open", "open"))
        assertEquals("complete", closingStatus(listOf("open" to "open", "complete" to "closed", "done" to "done")))
        assertEquals("done", closingStatus(listOf("open" to "open", "done" to "done")))
    }

    @Test
    fun `the mode started with a pomodoro is remembered`() {
        val p = startPomodoro(task, t0, "work")
        assertEquals("work", p.mode)
        assertEquals(p, decodePomodoro(encodePomodoro(p)))
        assertEquals("", decodePomodoro("FOCUS,1,2,a,b")?.mode)
    }

    @Test
    fun `the morning prompt comes once after sleep hours end`() {
        val night = Schedule("20:00", "08:00")
        fun at(day: Int, hour: Int, minute: Int = 0) = java.time.LocalDateTime.of(2026, 12, day, hour, minute)
        val yesterdayNoon = epochMs(at(9, 12), zone)
        assertNull(lastSleepEnd(at(10, 3), night))
        assertEquals(at(10, 8), lastSleepEnd(at(10, 9), night))
        assertEquals(at(10, 8), lastSleepEnd(at(10, 19), night))
        assertFalse(isMorningPromptDue(at(10, 3), zone, night, yesterdayNoon, inUse = true, busy = false))
        assertTrue(isMorningPromptDue(at(10, 8, 5), zone, night, yesterdayNoon, inUse = true, busy = false))
        assertFalse(isMorningPromptDue(at(10, 8, 5), zone, night, yesterdayNoon, inUse = false, busy = false))
        assertFalse(isMorningPromptDue(at(10, 8, 5), zone, night, yesterdayNoon, inUse = true, busy = true))
        val shown = epochMs(at(10, 8, 6), zone)
        assertFalse(isMorningPromptDue(at(10, 12), zone, night, shown, inUse = true, busy = false))
        assertTrue(isMorningPromptDue(at(11, 8, 1), zone, night, shown, inUse = true, busy = false))
    }
}
