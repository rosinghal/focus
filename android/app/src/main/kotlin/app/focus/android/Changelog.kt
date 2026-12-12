package app.focus.android

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.focus.core.ChangeEntry
import app.focus.core.parseChangelog

fun loadChangelog(context: Context): List<ChangeEntry> =
    runCatching { context.assets.open("CHANGELOG.md").bufferedReader().use { parseChangelog(it.readText()) } }.getOrDefault(emptyList())

fun installedVersion(context: Context): String =
    runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty()

@Composable
fun ChangelogModal(context: Context, onDone: () -> Unit) {
    val entries = remember { loadChangelog(context) }
    val current = remember { installedVersion(context) }
    FullScreenModal("What's new", onDone) {
        Text(
            if (current.isEmpty()) "Everything that changed in Focus." else "You have version $current. Newest changes first.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (entries.isEmpty()) {
            Text("The change list isn't available in this build.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        entries.forEach { entry -> EntryBlock(entry, entry.version == current) }
    }
}

@Composable
private fun ColumnScope.EntryBlock(entry: ChangeEntry, current: Boolean) {
    Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            buildString {
                append(entry.version)
                if (entry.date.isNotEmpty()) append("  ·  ").append(entry.date)
                if (current) append("  ·  installed")
            },
            style = MaterialTheme.typography.titleMedium,
            color = if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        )
        entry.sections.forEach { section ->
            Text(section.title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
            section.items.forEach { item -> Text("•  $item", style = MaterialTheme.typography.bodyMedium) }
        }
    }
}
