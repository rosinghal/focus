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
import app.focus.core.Schedule
import app.focus.core.perfectStreak
import app.focus.core.siteCategoryOf
import app.focus.core.siteTimeMs
import app.focus.core.recentNights
import app.focus.core.today
import app.focus.core.usageLabel
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale

private const val NIGHTS_SHOWN = 7
private const val BAR_HEIGHT_DP = 56

@Composable
fun ReportCard(
    schedule: Schedule,
    appMs: Map<String, Long>,
    labels: Map<String, String>,
) {
    val context = LocalContext.current
    val zone = ZoneId.systemDefault()
    val events = remember { loadHistory(context) }
    val nights = remember { recentNights(events, LocalDateTime.now(), zone, schedule, trackingSince(context), NIGHTS_SHOWN) }
    val day = remember { today(events, LocalDate.now(), zone) }
    val modeNames = remember { loadConfig(context).modes.associate { it.id to it.name } }
    val streak = perfectStreak(nights)
    val topApps = appMs.entries.filter { it.key != context.packageName }.sortedByDescending { it.value }.take(3).filter { it.value >= 60_000 }

    Section("Your nights", "Each night scores 100 minus the share of sleep hours you spent unlocked.") {
        if (nights.isEmpty()) {
            Text("Nights appear here after your first sleep hours with Focus on.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
                nights.reversed().forEach { night ->
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("${night.score}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Box(
                            Modifier.width(18.dp).height((BAR_HEIGHT_DP * night.score / 100).coerceAtLeast(3).dp)
                                .clip(MaterialTheme.shapes.small)
                                .background(if (night.unlockedMs == 0L) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline),
                        )
                        Text(night.start.dayOfWeek.getDisplayName(TextStyle.NARROW, Locale.getDefault()), style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
            Text(
                if (streak == 0) "No perfect night in a row yet." else "$streak perfect ${if (streak == 1) "night" else "nights"} in a row.",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
    Section("Today") {
        if (day.byMode.isEmpty()) ReportLine("Mode sessions", "none")
        day.byMode.entries.sortedBy { modeNames[it.key].orEmpty().lowercase() }.forEach { (id, total) ->
            ReportLine("${modeNames[id] ?: "Deleted mode"} sessions", "${total.sessions} · ${usageLabel(total.ms)}")
        }
        ReportLine("Unlocked in sleep hours", if (day.unlockedMs == 0L) "none" else usageLabel(day.unlockedMs))
        if (topApps.isNotEmpty()) {
            Text("Most used apps, last 24 h", style = MaterialTheme.typography.labelLarge)
            topApps.forEach { ReportLine(labels[it.key] ?: it.key, usageLabel(it.value)) }
        }
    }
}

@Composable
fun WebsiteTimeCard() {
    val context = LocalContext.current
    val now = System.currentTimeMillis()
    val definitions = remember { loadConfig(context).definitions }
    val sites = remember {
        val times = loadSiteTimes(context)
        times.keys.map { it to siteTimeMs(times, it, now) }.filter { it.second >= 30_000 }.sortedByDescending { it.second }.take(10)
    }
    val watcherOn = loadSiteWatcherOn(context)
    Section(
        "Time on websites, last 24 h",
        if (watcherOn) "Counted while a browser is in front and its address bar can be read."
        else "Turn on Measure time on websites in Setup to count the time you spend on each site.",
    ) {
        if (sites.isEmpty()) {
            Text(
                if (watcherOn) "Nothing yet. Sites show up here after you have used them for about half a minute." else "No data yet.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        sites.forEach { (site, ms) ->
            val category = siteCategoryOf(site, definitions)?.label
            ReportLine(if (category == null) site else "$site · $category", usageLabel(ms))
        }
    }
}

@Composable
private fun ReportLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
