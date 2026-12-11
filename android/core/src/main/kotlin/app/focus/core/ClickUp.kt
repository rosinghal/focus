package app.focus.core

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

const val CLICKUP_MAX_MATCHES = 5
const val CLICKUP_TASKS_TTL_MS = 60_000L
const val CLICKUP_HIGH_PRIORITY = 2
private const val NO_PRIORITY = 5
private val STOP_WORDS = setOf("the", "and", "for", "with", "from", "into", "about")

data class ClickUpTask(
    val id: String,
    val name: String,
    val url: String = "",
    val list: String = "",
    val status: String = "",
    val due: Long? = null,
    val priority: Int? = null,
    val tags: List<String> = emptyList(),
)

data class ParsedTitle(val name: String, val tags: List<String>)

fun isValidToken(token: String) = Regex("^pk_[A-Za-z0-9_]+$").matches(token)

/** Both accept a bare id or a link copied from ClickUp, e.g. https://app.clickup.com/1234567/v/l/6-900000000001-1. */
fun parseTeamId(input: String): String? {
    val text = input.trim()
    if (Regex("^\\d+$").matches(text)) return text
    return Regex("app\\.clickup\\.com/(\\d+)(?:[/?#]|$)").find(text)?.groupValues?.get(1)
}

fun parseListId(input: String): String? {
    val text = input.trim()
    if (Regex("^\\d+$").matches(text)) return text
    return (Regex("/v/li?/\\d+-(\\d+)-\\d+").find(text) ?: Regex("/v/li/(\\d+)(?:[/?#]|$)").find(text))?.groupValues?.get(1)
}

fun words(text: String): List<String> =
    text.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length >= 3 && it !in STOP_WORDS }

fun isOpenTask(status: String, type: String): Boolean {
    val finished = setOf("done", "closed")
    return type.lowercase() !in finished && status.lowercase() !in finished
}

/** The closed status is named per list, so pick it by type; lists without one fall back to a done-type status. */
fun closingStatus(statuses: List<Pair<String, String>>): String? =
    (statuses.firstOrNull { it.second == "closed" } ?: statuses.firstOrNull { it.second == "done" })?.first

fun isStarred(task: ClickUpTask) = (task.priority ?: NO_PRIORITY) <= CLICKUP_HIGH_PRIORITY

private fun byPriority(tasks: List<ClickUpTask>) = tasks.sortedBy { it.priority ?: NO_PRIORITY }

private fun day(ms: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()

fun startOfDayMs(date: LocalDate, zone: ZoneId): Long = date.atStartOfDay(zone).toInstant().toEpochMilli()

fun isDueByToday(due: Long?, now: Long, zone: ZoneId): Boolean =
    due != null && due < startOfDayMs(day(now, zone).plusDays(1), zone)

fun isOverdue(due: Long?, now: Long, zone: ZoneId): Boolean = due != null && due < startOfDayMs(day(now, zone), zone)

fun dueTasks(tasks: List<ClickUpTask>, now: Long, zone: ZoneId): List<ClickUpTask> =
    byPriority(tasks.filter { isDueByToday(it.due, now, zone) }.sortedBy { it.due ?: Long.MAX_VALUE })

fun matchTasks(query: String, tasks: List<ClickUpTask>): List<ClickUpTask> {
    val wanted = words(query)
    val scored = tasks.map { task -> task to wanted.count { task.name.lowercase().contains(it) } }.filter { it.second > 0 }
    return byPriority(
        scored.sortedWith(compareByDescending<Pair<ClickUpTask, Int>> { it.second }.thenBy { it.first.due ?: Long.MAX_VALUE })
            .take(CLICKUP_MAX_MATCHES).map { it.first },
    )
}

fun relativeDue(due: Long, now: Long, zone: ZoneId): String {
    val days = ChronoUnit.DAYS.between(day(now, zone), day(due, zone)).toInt()
    fun phrase(count: Int, unit: String) = when {
        count < 0 -> "${-count} $unit${if (-count == 1) "" else "s"} ago"
        else -> "in $count $unit${if (count == 1) "" else "s"}"
    }
    return "Due " + when {
        days == 0 -> "today"
        days == 1 -> "tomorrow"
        days == -1 -> "yesterday"
        kotlin.math.abs(days) < 14 -> phrase(days, "day")
        kotlin.math.abs(days) < 60 -> phrase(Math.round(days / 7.0).toInt(), "week")
        else -> phrase(Math.round(days / 30.0).toInt(), "month")
    }
}

/** Noon keeps the due date on the right day whatever timezone ClickUp renders it in. */
fun todayDueDate(now: Long, zone: ZoneId): Long = day(now, zone).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()

fun tomorrowDueDate(now: Long, zone: ZoneId): Long = day(now, zone).plusDays(1).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()

private val HASHTAG = Regex("(^|\\s)#([\\p{L}\\p{N}_-]+)")

/** ClickUp stores tag names in lowercase, so "#Bug" and "#bug" are the same tag. */
fun parseTaskTitle(title: String): ParsedTitle {
    val tags = HASHTAG.findAll(title).map { it.groupValues[2].lowercase() }.distinct().toList()
    return ParsedTitle(title.replace(HASHTAG, " ").replace(Regex("\\s+"), " ").trim(), tags)
}

const val MIN_GOAL_LENGTH = 3
