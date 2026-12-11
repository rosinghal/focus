package app.focus.core

import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** When sleep hours last ended, or null while they are on. */
fun lastSleepEnd(now: LocalDateTime, schedule: Schedule): LocalDateTime? {
    if (isInBlockWindow(now, schedule)) return null
    val today = LocalDateTime.of(now.toLocalDate(), LocalTime.parse(schedule.end))
    return if (today.isAfter(now)) today.minusDays(1) else today
}

/**
 * Once per morning: the first time the phone is in use after sleep hours end.
 * `busy` covers a running pomodoro or mode, or the lock being up.
 */
fun isMorningPromptDue(now: LocalDateTime, zone: ZoneId, schedule: Schedule, promptedAtMs: Long, inUse: Boolean, busy: Boolean): Boolean {
    if (!inUse || busy) return false
    val end = lastSleepEnd(now, schedule) ?: return false
    return promptedAtMs < epochMs(end, zone)
}
