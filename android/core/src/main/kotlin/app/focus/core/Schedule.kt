package app.focus.core

import java.time.LocalDateTime
import java.time.LocalTime

data class Schedule(val start: String = "20:00", val end: String = "08:00")

private val TIME_PATTERN = Regex("^([01]\\d|2[0-3]):([0-5]\\d)$")

const val MINUTES_PER_DAY = 24 * 60

fun isValidTime(hhmm: String): Boolean = TIME_PATTERN.matches(hhmm)

fun toMinutes(hhmm: String): Int {
    val (hours, minutes) = hhmm.split(":").map(String::toInt)
    return hours * 60 + minutes
}

fun isMinuteInBlockWindow(minute: Int, schedule: Schedule): Boolean {
    val from = toMinutes(schedule.start)
    val to = toMinutes(schedule.end)
    if (from == to) return false
    return if (from < to) minute in from until to else minute >= from || minute < to
}

fun isInBlockWindow(now: LocalDateTime, schedule: Schedule): Boolean =
    isMinuteInBlockWindow(now.hour * 60 + now.minute, schedule)

fun scheduleLoosened(before: Schedule, after: Schedule): Boolean =
    (0 until MINUTES_PER_DAY).any { isMinuteInBlockWindow(it, before) && !isMinuteInBlockWindow(it, after) }

fun isBypassActive(nowMs: Long, bypassUntil: Long): Boolean = bypassUntil > 0 && nowMs < bypassUntil

fun shouldLock(now: LocalDateTime, nowMs: Long, schedule: Schedule, bypassUntil: Long): Boolean =
    isInBlockWindow(now, schedule) && !isBypassActive(nowMs, bypassUntil)

fun blockPeriodStart(now: LocalDateTime, schedule: Schedule): LocalDateTime? {
    if (!isInBlockWindow(now, schedule)) return null
    val start = now.toLocalDate().atTime(LocalTime.parse(schedule.start))
    return if (start.isAfter(now)) start.minusDays(1) else start
}

fun isGraceAvailable(now: LocalDateTime, schedule: Schedule, graceUsedAt: LocalDateTime?): Boolean {
    val periodStart = blockPeriodStart(now, schedule) ?: return false
    return graceUsedAt == null || graceUsedAt.isBefore(periodStart)
}

fun formatCountdown(ms: Long): String {
    val seconds = maxOf(0L, (ms + 999) / 1000)
    return "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
}

fun minutesUntilEnd(now: LocalDateTime, schedule: Schedule): Int {
    val nowMinute = now.hour * 60 + now.minute
    val diff = toMinutes(schedule.end) - nowMinute
    return if (diff > 0) diff else diff + MINUTES_PER_DAY
}
