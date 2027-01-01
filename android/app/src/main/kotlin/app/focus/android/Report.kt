package app.focus.android

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.text.style.TextOverflow
import app.focus.core.Night
import app.focus.core.NightTone
import app.focus.core.nightStats
import app.focus.core.nightTone
import app.focus.core.plural
import app.focus.core.todayEntries
import app.focus.core.todayTotals
import app.focus.core.Schedule
import app.focus.core.perfectStreak
import app.focus.core.recentNights
import app.focus.core.today
import app.focus.core.usageLabel
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale

private const val NIGHTS_SHOWN = 7
private const val STREAK_NIGHTS = 60
private const val BAR_HEIGHT_DP = 56

@Composable
fun ReportCard(
    schedule: Schedule,
    appMs: Map<String, Long>,
    labels: Map<String, String>,
) {
    val context = LocalContext.current
    val zone = ZoneId.systemDefault()
    val now = remember { System.currentTimeMillis() }
    val events = remember { loadHistory(context) }
    val tracked = remember(schedule) { recentNights(events, LocalDateTime.now(), zone, schedule, trackingSince(context), STREAK_NIGHTS) }
    val day = remember { today(events, LocalDate.now(), zone) }
    val pomodoros = remember { loadPomodoroLog(context) }
    val modeNames = remember { loadConfig(context).modes.associate { it.id to it.name } }
    val topApps = appMs.entries.filter { it.key != context.packageName && it.key in labels }.sortedByDescending { it.value }.take(3).filter { it.value >= 60_000 }
    val nights = tracked.take(NIGHTS_SHOWN)
    val entries = todayEntries(pomodoros, now, zone)
    val tasks = entries.map { it.taskName }.filter { it.isNotEmpty() }.distinct()

    Section("Today") {
        val stopped = entries.count { !it.completed }
        ReportLine(
            "Pomodoro focus",
            minutesLabel(todayTotals(pomodoros, now, zone).focusedMs),
            listOfNotNull(plural(entries.size - stopped, "pomodoro"), if (stopped > 0) "$stopped stopped" else null).joinToString(" · ").takeIf { entries.isNotEmpty() },
        )
        day.byMode.entries.sortedBy { modeNames[it.key].orEmpty().lowercase() }.forEach { (id, total) ->
            ReportLine(modeNames[id] ?: "Deleted mode", minutesLabel(total.ms), plural(total.sessions, "session"))
        }
        ReportLine("Unlocked in sleep hours", minutesLabel(day.unlockedMs))
    }
    if (tasks.isNotEmpty()) {
        Section("Pomodoro tasks") {
            tasks.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
        }
    }
    Section("Last 7 nights", nightStats(nights, perfectStreak(tracked)).ifEmpty { "Nights appear here after your first sleep hours with Focus on." }) {
        if (nights.isNotEmpty()) {
            val latest = nights.first().start
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (NIGHTS_SHOWN - 1 downTo 0).forEach { back ->
                    NightColumn(latest.minusDays(back.toLong()), nights.getOrNull(back), Modifier.weight(1f))
                }
            }
        }
    }
    if (topApps.isNotEmpty()) {
        Section("Most used apps", "In the last 24 hours") {
            topApps.forEach { ReportLine(labels[it.key].orEmpty(), usageLabel(it.value)) }
        }
    }
}

private fun minutesLabel(ms: Long): String = if (ms == 0L) "0 min" else usageLabel(ms)

@Composable
private fun NightColumn(start: LocalDateTime, night: Night?, modifier: Modifier) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val tone = night?.let(::nightTone)
    val fill = when (tone) {
        NightTone.PERFECT -> okColor
        NightTone.GOOD -> MaterialTheme.colorScheme.primary
        NightTone.WEAK -> warnColor
        null -> MaterialTheme.colorScheme.outlineVariant
    }
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            if (night == null) "–" else if (tone == NightTone.PERFECT) "✓" else "${night.score}%",
            style = MaterialTheme.typography.labelSmall,
            color = if (tone == NightTone.PERFECT) okColor else muted,
            maxLines = 1,
        )
        Box(
            Modifier.width(18.dp).height(BAR_HEIGHT_DP.dp).clip(CircleShape)
                .then(if (night == null) Modifier.border(1.dp, fill, CircleShape) else Modifier.background(MaterialTheme.colorScheme.surfaceVariant)),
            contentAlignment = Alignment.BottomCenter,
        ) {
            if (night != null) Box(Modifier.width(18.dp).height((BAR_HEIGHT_DP * night.score / 100).coerceAtLeast(3).dp).clip(CircleShape).background(fill))
        }
        Text(start.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault()), style = MaterialTheme.typography.labelSmall, color = muted, maxLines = 1)
    }
}

@Composable
private fun ReportLine(label: String, value: String, detail: String? = null) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(value, style = MaterialTheme.typography.bodyLarge)
    }
}
