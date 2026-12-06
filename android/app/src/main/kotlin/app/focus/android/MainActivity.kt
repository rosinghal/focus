package app.focus.android

import android.Manifest
import android.app.TimePickerDialog
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.focus.core.AppCategory
import app.focus.core.Config
import app.focus.core.InstalledApp
import app.focus.core.Schedule
import app.focus.core.blockedPackages
import app.focus.core.needsApproval
import app.focus.core.settingsErrors

class MainActivity : ComponentActivity() {
    private var usageGranted by mutableStateOf(false)
    private var overlayGranted by mutableStateOf(false)
    private var installed by mutableStateOf(emptyList<InstalledApp>())
    private var fingerprintOk by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 0)
        installed = launchableApps(this)
        setContent {
            val apps = remember(installed) {
                installed.map { it.packageName to appLabel(this, it.packageName) }.sortedBy { it.second.lowercase() }
            }
            val categoryCounts = AppCategory.entries.associateWith { category -> installed.count { it.category == category } }
            val uncategorised = installed.count { it.category == null }
            ScreenRoot {
                SettingsScreen(
                    usageGranted = usageGranted,
                    overlayGranted = overlayGranted,
                    fingerprintOk = fingerprintOk,
                    onEnrollFingerprint = { startActivity(Intent(Settings.ACTION_BIOMETRIC_ENROLL)) },
                    onCopyLog = ::copyLog,
                    onClearLog = { clearLog(this) },
                    apps = apps,
                    categoryCounts = categoryCounts,
                    uncategorised = uncategorised,
                    onGrantUsage = { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) },
                    onGrantOverlay = {
                        startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                    },
                    onSave = ::save,
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        usageGranted = hasUsageAccess(this)
        overlayGranted = hasOverlayAccess(this)
        installed = launchableApps(this)
        fingerprintOk = fingerprintAvailable(this)
        EnforcementService.start(this)
    }

    private fun copyLog() {
        val report = logReport(this)
        getSystemService(android.content.ClipboardManager::class.java)
            .setPrimaryClip(android.content.ClipData.newPlainText("Focus log", report))
        android.widget.Toast.makeText(this, "Copied ${report.lines().size} lines", android.widget.Toast.LENGTH_SHORT).show()
    }

    private fun save(form: Form, done: (List<String>) -> Unit) {
        val before = loadConfig(this)
        val errors = settingsErrors(form.schedule, fingerprintAvailable(this))
        if (errors.isNotEmpty()) return done(errors)
        val after = Config(
            schedule = form.schedule,
            entertainment = form.entertainmentOver(before),
            extraAllowed = form.extraAllowed,
            setupDone = true,
        )
        fun persist() {
            saveConfig(this, after)
            logEvent(this, "settings saved: categories=${after.entertainment.categories} alwaysBlocked=${after.entertainment.alwaysBlocked.size}")
            EnforcementService.start(this)
            done(emptyList())
        }
        if (!needsApproval(before, after)) return persist()
        confirmWithFingerprint(this, "Confirm settings change", "Use your fingerprint to save") { ok ->
            if (ok) persist() else done(listOf("Fingerprint not confirmed. Nothing was saved."))
        }
    }
}

data class Form(
    val schedule: Schedule,
    val categories: Set<AppCategory>,
    val extraAllowed: Set<String>,
    val alwaysBlocked: Set<String>,
) {
    fun entertainmentOver(before: Config) = before.entertainment.copy(categories = categories, alwaysBlocked = alwaysBlocked)
}

@Composable
fun SettingsScreen(
    usageGranted: Boolean,
    overlayGranted: Boolean,
    fingerprintOk: Boolean,
    onEnrollFingerprint: () -> Unit,
    onCopyLog: () -> Unit,
    onClearLog: () -> Unit,
    apps: List<Pair<String, String>>,
    categoryCounts: Map<AppCategory, Int>,
    uncategorised: Int,
    onGrantUsage: () -> Unit,
    onGrantOverlay: () -> Unit,
    onSave: (Form, (List<String>) -> Unit) -> Unit,
) {
    val context = LocalContext.current
    val saved = remember { loadConfig(context) }
    var start by remember { mutableStateOf(saved.schedule.start) }
    var end by remember { mutableStateOf(saved.schedule.end) }
    var categories by remember { mutableStateOf(saved.entertainment.categories) }
    var extraAllowed by remember { mutableStateOf(saved.extraAllowed) }
    var alwaysBlocked by remember { mutableStateOf(saved.entertainment.alwaysBlocked) }
    var errors by remember { mutableStateOf(emptyList<String>()) }
    var status by remember { mutableStateOf("") }
    var pickingAllowed by remember { mutableStateOf(false) }
    var pickingBlocked by remember { mutableStateOf(false) }
    val permissionsOk = usageGranted && overlayGranted
    val blockingNow = remember(apps) {
        blockedPackages(launchableApps(context), saved.entertainment, essentialApps(context) + saved.extraAllowed).size
    }

    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Focus", style = MaterialTheme.typography.headlineLarge, modifier = Modifier.weight(1f))
                val active = permissionsOk && saved.setupDone
                StatusPill(if (active) "Protection on" else "Setup needed", active)
            }

            if (!permissionsOk) {
                Section("Finish setup", "Focus needs these two permissions to see and cover apps.") {
                    PermissionRow("Usage access", "Lets Focus see which app is open", usageGranted, onGrantUsage)
                    PermissionRow("Display over other apps", "Lets Focus show its screens on top", overlayGranted, onGrantOverlay)
                }
            }

            Section("Sleep hours", "Everything is covered by a lock screen except essential apps like Phone and Messages.") {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TimeField("Starts", start, { start = it }, Modifier.weight(1f))
                    TimeField("Ends", end, { end = it }, Modifier.weight(1f))
                }
                OutlinedButton(onClick = { pickingAllowed = true }, shape = MaterialTheme.shapes.medium) {
                    Text("Also always allow (${extraAllowed.size})")
                }
            }

            Section("Entertainment mode", "Apps in these categories ask how long you want before they open. While it is on, nothing else does.") {
                Text(
                    "Blocking $blockingNow apps with your saved settings",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                AppCategory.entries.forEach { category ->
                    ToggleRow(
                        label = category.label,
                        detail = "${categoryCounts[category] ?: 0} apps",
                        checked = category in categories,
                        onChange = { categories = if (it) categories + category else categories - category },
                    )
                }
                OutlinedButton(onClick = { pickingBlocked = true }, shape = MaterialTheme.shapes.medium) {
                    Text("Also block specific apps (${alwaysBlocked.size})")
                }
                if (uncategorised > 0) {
                    Text(
                        "$uncategorised apps report no category. Add games there by hand.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Section(
                "Fingerprint",
                "Focus asks for your fingerprint to start Entertainment mode, to change these settings, and to unlock once a night during sleep hours.",
            ) {
                if (fingerprintOk) {
                    StatusPill("Fingerprint ready", true)
                } else {
                    Text("No fingerprint is enrolled on this phone.", color = MaterialTheme.colorScheme.error)
                    Button(onClick = onEnrollFingerprint, shape = MaterialTheme.shapes.medium) { Text("Add a fingerprint") }
                }
            }

            Section("Troubleshooting") {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(onClick = onCopyLog, shape = MaterialTheme.shapes.medium) { Text("Copy log") }
                    OutlinedButton(onClick = onClearLog, shape = MaterialTheme.shapes.medium) { Text("Clear log") }
                }
            }
        }

        Surface(tonalElevation = 3.dp, shadowElevation = 6.dp) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                errors.forEach { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
                if (status.isNotEmpty()) Text(status, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium)
                BigButton("Save", {
                    onSave(Form(Schedule(start, end), categories, extraAllowed, alwaysBlocked)) { result ->
                        errors = result
                        status = if (result.isEmpty()) "Saved" else ""
                    }
                })
            }
        }
    }

    if (pickingAllowed) AppPicker("Always allowed apps", apps, extraAllowed, { extraAllowed = it }) { pickingAllowed = false }
    if (pickingBlocked) AppPicker("Also block these apps", apps, alwaysBlocked, { alwaysBlocked = it }) { pickingBlocked = false }
}

@Composable
private fun PermissionRow(title: String, detail: String, granted: Boolean, onGrant: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (granted) StatusPill("Granted", true) else Button(onClick = onGrant, shape = MaterialTheme.shapes.medium) { Text("Allow") }
    }
}

@Composable
private fun TimeField(label: String, value: String, onPick: (String) -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    Column(
        modifier
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable {
                val (h, m) = value.split(":").map { it.toIntOrNull() ?: 0 }
                TimePickerDialog(context, { _, hour, minute -> onPick("%02d:%02d".format(hour, minute)) }, h, m, true).show()
            }
            .padding(16.dp),
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.headlineMedium)
    }
}

@Composable
private fun AppPicker(title: String, apps: List<Pair<String, String>>, selected: Set<String>, onChange: (Set<String>) -> Unit, onDone: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDone,
        confirmButton = { TextButton(onClick = onDone) { Text("Done") } },
        title = { Text(title) },
        text = {
            val missing = (selected - apps.map { it.first }.toSet()).map { it to "$it (not installed)" }
            LazyColumn {
                items(apps + missing) { (pkg, label) ->
                    ToggleRow(label, null, pkg in selected) { onChange(if (it) selected + pkg else selected - pkg) }
                }
            }
        },
    )
}
