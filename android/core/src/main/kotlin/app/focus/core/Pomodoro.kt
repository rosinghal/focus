package app.focus.core

import java.net.URLDecoder
import java.net.URLEncoder
import java.time.Instant
import java.time.ZoneId

const val FOCUS_MS = 25 * 60_000L
const val POMODORO_BREAK_MS = 5 * 60_000L
const val POMODORO_LOG_DAYS = 90

enum class PomodoroPhase { FOCUS, BREAK }

/** A task id is empty for a goal that was never linked to ClickUp. */
data class PomodoroTask(val id: String, val name: String)

/** `mode` is the id of the mode started together with the pomodoro, or empty. */
data class Pomodoro(val phase: PomodoroPhase, val startedAt: Long, val until: Long, val task: PomodoroTask, val mode: String = "")

data class PomodoroEntry(
    val at: Long,
    val startedAt: Long,
    val endedAt: Long,
    val focusedMs: Long,
    val completed: Boolean,
    val taskId: String,
    val taskName: String,
)

data class PomodoroTotals(val count: Int, val focusedMs: Long)

data class PomodoroSummary(
    val completed: Boolean,
    val taskCompleted: Boolean,
    val task: PomodoroTask,
    val startedAt: Long,
    val endedAt: Long,
    val focusedMs: Long,
    val today: PomodoroTotals,
)

data class PomodoroAdvance(val pomodoro: Pomodoro?, val ended: PomodoroPhase?)

data class PomodoroFinish(val log: List<PomodoroEntry>, val summary: PomodoroSummary)

fun startPomodoro(task: PomodoroTask, now: Long, mode: String = "") = Pomodoro(PomodoroPhase.FOCUS, now, now + FOCUS_MS, task, mode)

fun isPomodoroActive(pomodoro: Pomodoro?, now: Long) = pomodoro != null && pomodoro.until > now

fun isFocusing(pomodoro: Pomodoro?, now: Long) = isPomodoroActive(pomodoro, now) && pomodoro?.phase == PomodoroPhase.FOCUS

/** Next pomodoro (null once it is over) and the phase that just ended, if any. */
fun advancePomodoro(pomodoro: Pomodoro?, now: Long): PomodoroAdvance {
    if (pomodoro == null || pomodoro.until > now) return PomodoroAdvance(pomodoro, null)
    return when (pomodoro.phase) {
        PomodoroPhase.FOCUS -> PomodoroAdvance(
            pomodoro.copy(phase = PomodoroPhase.BREAK, until = pomodoro.until + POMODORO_BREAK_MS),
            PomodoroPhase.FOCUS,
        )
        PomodoroPhase.BREAK -> PomodoroAdvance(null, PomodoroPhase.BREAK)
    }
}

fun focusedMs(pomodoro: Pomodoro, now: Long): Long =
    if (pomodoro.phase == PomodoroPhase.FOCUS) (minOf(now, pomodoro.until) - pomodoro.startedAt).coerceAtLeast(0) else FOCUS_MS

fun todayTotals(log: List<PomodoroEntry>, now: Long, zone: ZoneId): PomodoroTotals {
    val day = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val today = log.filter { Instant.ofEpochMilli(it.at).atZone(zone).toLocalDate() == day }
    return PomodoroTotals(today.count { it.completed }, today.sumOf { it.focusedMs })
}

/** Ends the focus part: logs it (keeping POMODORO_LOG_DAYS of entries) and builds the summary to show. */
fun finishFocus(pomodoro: Pomodoro, log: List<PomodoroEntry>, now: Long, completed: Boolean, zone: ZoneId): PomodoroFinish {
    val focused = focusedMs(pomodoro, now)
    val entry = PomodoroEntry(now, pomodoro.startedAt, pomodoro.startedAt + focused, focused, completed, pomodoro.task.id, pomodoro.task.name)
    val next = log.filter { it.at > now - POMODORO_LOG_DAYS * 24 * HOUR_MS } + entry
    val summary = PomodoroSummary(completed, false, pomodoro.task, pomodoro.startedAt, entry.endedAt, focused, todayTotals(next, now, zone))
    return PomodoroFinish(next, summary)
}

fun todayEntries(log: List<PomodoroEntry>, now: Long, zone: ZoneId): List<PomodoroEntry> {
    val day = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    return log.filter { Instant.ofEpochMilli(it.at).atZone(zone).toLocalDate() == day }.sortedByDescending { it.at }
}

private fun enc(text: String) = URLEncoder.encode(text, "UTF-8")
private fun dec(text: String) = URLDecoder.decode(text, "UTF-8")

fun encodeEntry(e: PomodoroEntry) =
    listOf(e.at, e.startedAt, e.endedAt, e.focusedMs, e.completed, enc(e.taskId), enc(e.taskName)).joinToString(",")

fun decodeEntry(text: String): PomodoroEntry? {
    val p = text.split(",")
    if (p.size != 7) return null
    return PomodoroEntry(
        p[0].toLongOrNull() ?: return null, p[1].toLongOrNull() ?: return null, p[2].toLongOrNull() ?: return null,
        p[3].toLongOrNull() ?: return null, p[4].toBooleanStrictOrNull() ?: return null, dec(p[5]), dec(p[6]),
    )
}

fun encodePomodoro(p: Pomodoro) = listOf(p.phase.name, p.startedAt, p.until, enc(p.task.id), enc(p.task.name), enc(p.mode)).joinToString(",")

fun decodePomodoro(text: String): Pomodoro? {
    val p = text.split(",")
    if (p.size != 5 && p.size != 6) return null
    val phase = runCatching { PomodoroPhase.valueOf(p[0]) }.getOrNull() ?: return null
    return Pomodoro(phase, p[1].toLongOrNull() ?: return null, p[2].toLongOrNull() ?: return null, PomodoroTask(dec(p[3]), dec(p[4])), p.getOrNull(5)?.let(::dec).orEmpty())
}

fun encodeSummary(s: PomodoroSummary) = listOf(
    s.completed, s.taskCompleted, s.startedAt, s.endedAt, s.focusedMs, s.today.count, s.today.focusedMs, enc(s.task.id), enc(s.task.name),
).joinToString(",")

fun decodeSummary(text: String): PomodoroSummary? {
    val p = text.split(",")
    if (p.size != 9) return null
    return PomodoroSummary(
        completed = p[0].toBooleanStrictOrNull() ?: return null,
        taskCompleted = p[1].toBooleanStrictOrNull() ?: return null,
        startedAt = p[2].toLongOrNull() ?: return null,
        endedAt = p[3].toLongOrNull() ?: return null,
        focusedMs = p[4].toLongOrNull() ?: return null,
        today = PomodoroTotals(p[5].toIntOrNull() ?: return null, p[6].toLongOrNull() ?: return null),
        task = PomodoroTask(dec(p[7]), dec(p[8])),
    )
}
