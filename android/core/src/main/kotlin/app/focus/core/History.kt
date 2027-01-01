package app.focus.core

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

enum class EventKind { GRACE, UNLOCK, SESSION, SKIP }

data class HistoryEvent(val kind: EventKind, val startMs: Long, val endMs: Long, val mode: String = "")

fun HistoryEvent.modeId(): String = mode.ifEmpty { DEFAULT_MODE_ID }

data class Night(val start: LocalDateTime, val unlockedMs: Long, val score: Int)

data class ModeDay(val sessions: Int, val ms: Long)

data class Today(val sessions: Int, val sessionMs: Long, val unlockedMs: Long, val byMode: Map<String, ModeDay> = emptyMap())

const val HISTORY_DAYS = 90
const val WIND_DOWN_LEAD_MINUTES = 30

fun addEvent(events: List<HistoryEvent>, event: HistoryEvent, nowMs: Long): List<HistoryEvent> =
    (events + event).filter { it.endMs >= nowMs - HISTORY_DAYS * 24 * HOUR_MS }

fun endActiveEvent(events: List<HistoryEvent>, kinds: Set<EventKind>, nowMs: Long): List<HistoryEvent> {
    val index = events.indexOfLast { it.kind in kinds && it.startMs <= nowMs && it.endMs > nowMs }
    if (index < 0) return events
    return events.toMutableList().also { it[index] = it[index].copy(endMs = nowMs) }
}

fun scheduleLengthMs(schedule: Schedule): Long {
    val from = toMinutes(schedule.start)
    val to = toMinutes(schedule.end)
    val minutes = if (to > from) to - from else to - from + MINUTES_PER_DAY
    return minutes * 60_000L
}

private fun unlockedWithin(events: List<HistoryEvent>, fromMs: Long, toMs: Long): Long =
    events.filter { it.kind != EventKind.SESSION }
        .sumOf { (minOf(it.endMs, toMs) - maxOf(it.startMs, fromMs)).coerceAtLeast(0) }

fun nightScore(unlockedMs: Long, schedule: Schedule): Int {
    val length = scheduleLengthMs(schedule)
    return (100 - unlockedMs * 100 / length).toInt().coerceIn(0, 100)
}

fun recentNights(
    events: List<HistoryEvent>,
    now: LocalDateTime,
    zone: ZoneId,
    schedule: Schedule,
    trackingSinceMs: Long,
    count: Int,
): List<Night> {
    val start = LocalDateTime.of(now.toLocalDate(), java.time.LocalTime.parse(schedule.start))
    val latest = if (epochMs(start, zone) + scheduleLengthMs(schedule) <= epochMs(now, zone)) start else start.minusDays(1)
    return (0 until count).map { latest.minusDays(it.toLong()) }
        .filter { epochMs(it, zone) >= trackingSinceMs }
        .map { nightStart ->
            val from = epochMs(nightStart, zone)
            val unlocked = unlockedWithin(events, from, from + scheduleLengthMs(schedule))
            Night(nightStart, unlocked, nightScore(unlocked, schedule))
        }
}

fun perfectStreak(nights: List<Night>): Int = nights.takeWhile { it.unlockedMs == 0L }.size

enum class NightTone { PERFECT, GOOD, WEAK }

const val GOOD_NIGHT_SCORE = 90

fun nightTone(night: Night): NightTone = when {
    night.unlockedMs == 0L -> NightTone.PERFECT
    night.score >= GOOD_NIGHT_SCORE -> NightTone.GOOD
    else -> NightTone.WEAK
}

/** The same line as the Mac report: average score, perfect nights and the streak (which may reach back further than [shown]). */
fun nightStats(shown: List<Night>, streak: Int): String =
    if (shown.isEmpty()) ""
    else listOfNotNull(
        "${Math.round(shown.map { it.score }.average())}% focused",
        "${shown.count { it.unlockedMs == 0L }} of ${shown.size} perfect",
        if (streak > 0) "$streak-night streak" else null,
    ).joinToString(" · ")

fun today(events: List<HistoryEvent>, date: LocalDate, zone: ZoneId): Today {
    val from = date.atStartOfDay(zone).toInstant().toEpochMilli()
    val to = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    val sessions = events.filter { it.kind == EventKind.SESSION && it.endMs > from && it.startMs < to }
    return Today(
        sessions = sessions.size,
        sessionMs = sessions.sumOf { (minOf(it.endMs, to) - maxOf(it.startMs, from)).coerceAtLeast(0) },
        unlockedMs = unlockedWithin(events, from, to),
        byMode = sessions.groupBy { it.modeId() }.mapValues { (_, list) ->
            ModeDay(list.size, list.sumOf { (minOf(it.endMs, to) - maxOf(it.startMs, from)).coerceAtLeast(0) })
        },
    )
}

fun windDownKey(now: LocalDateTime, schedule: Schedule): String? {
    if (isInBlockWindow(now, schedule)) return null
    val nowMinute = now.hour * 60 + now.minute
    val until = (toMinutes(schedule.start) - nowMinute + MINUTES_PER_DAY) % MINUTES_PER_DAY
    if (until == 0 || until > WIND_DOWN_LEAD_MINUTES) return null
    return now.toLocalDate().toString()
}

fun windDownMinutes(now: LocalDateTime, schedule: Schedule): Int =
    (toMinutes(schedule.start) - (now.hour * 60 + now.minute) + MINUTES_PER_DAY) % MINUTES_PER_DAY

fun encodeEvent(event: HistoryEvent): String =
    "${event.kind.name},${event.startMs},${event.endMs}" + if (event.mode.isEmpty()) "" else ",${event.mode}"

fun decodeEvent(text: String): HistoryEvent? {
    val parts = text.split(",")
    if (parts.size != 3 && parts.size != 4) return null
    val kind = runCatching { EventKind.valueOf(parts[0]) }.getOrNull() ?: return null
    val start = parts[1].toLongOrNull() ?: return null
    val end = parts[2].toLongOrNull() ?: return null
    return HistoryEvent(kind, start, end, parts.getOrNull(3).orEmpty())
}

/** When the break ends: the latest session of a gated mode plus that mode's own break length. */
fun breakUntilMs(events: List<HistoryEvent>, breakModes: List<Mode>): Long =
    events.filter { it.kind == EventKind.SESSION }
        .mapNotNull { event -> breakModes.firstOrNull { it.id == event.modeId() }?.let { event.endMs + it.breakMs } }
        .maxOrNull() ?: 0L
