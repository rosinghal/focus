package app.focus.core

import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

const val RADIOS_OFF_AFTER_MS = 60 * 60_000L

/**
 * When Bluetooth or mobile data should next switch off: an hour into sleep hours, or when a running skip ends if that
 * is later. A time in the past means now. Once done ([doneAt]) it waits for the next night, so turning one back on by
 * hand is respected. Null when sleep hours are too short to reach it.
 */
fun radiosOffAt(now: LocalDateTime, zone: ZoneId, schedule: Schedule, bypassUntil: Long, doneAt: Long): Long? {
    val lengthMs = scheduleLengthMs(schedule)
    if (schedule.start == schedule.end || lengthMs <= RADIOS_OFF_AFTER_MS) return null
    val tonight = blockPeriodStart(now, schedule)?.let { epochMs(it, zone) }
    if (tonight != null && doneAt < tonight) {
        val due = maxOf(tonight + RADIOS_OFF_AFTER_MS, bypassUntil)
        if (due < tonight + lengthMs) return due
    }
    val today = now.toLocalDate().atTime(LocalTime.parse(schedule.start))
    val next = if (today.isAfter(now)) today else today.plusDays(1)
    return epochMs(next, zone) + RADIOS_OFF_AFTER_MS
}
