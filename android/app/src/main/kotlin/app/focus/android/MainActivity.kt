package app.focus.android

import android.Manifest
import android.app.TimePickerDialog
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.focus.core.Entertainment
import app.focus.core.assignCategory
import app.focus.core.categoryOf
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
    private var authOk by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 0)
        installed = launchableApps(this)
        setContent {
            val labels = remember(installed) { installed.associate { it.packageName to appLabel(this, it.packageName) } }
            ScreenRoot {
                SettingsScreen(
                    usageGranted = usageGranted,
                    overlayGranted = overlayGranted,
                    authOk = authOk,
                    onSetupLock = {
                        startActivity(Intent(Settings.ACTION_BIOMETRIC_ENROLL).putExtra(Settings.EXTRA_BIOMETRIC_AUTHENTICATORS_ALLOWED, PHONE_LOCK))
                    },
                    onCopyLog = ::copyLog,
                    onClearLog = { clearLog(this) },
                    installed = installed,
                    labels = labels,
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
        authOk = authAvailable(this)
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
        val errors = settingsErrors(form.schedule, authAvailable(this))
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
        confirmWithPhoneLock(this, "Confirm settings change", "Use your fingerprint to save") { ok ->
            if (ok) persist() else done(listOf("Fingerprint not confirmed. Nothing was saved."))
        }
    }
}

data class Form(
    val schedule: Schedule,
    val categories: Set<AppCategory>,
    val extraAllowed: Set<String>,
    val alwaysBlocked: Set<String>,
    val categoryOverrides: Map<String, AppCategory>,
) {
    fun entertainmentOver(before: Config) = before.entertainment.copy(categories = categories, alwaysBlocked = alwaysBlocked, categoryOverrides = categoryOverrides)
}

@Composable
fun SettingsScreen(
    usageGranted: Boolean,
    overlayGranted: Boolean,
    authOk: Boolean,
    onSetupLock: () -> Unit,
    onCopyLog: () -> Unit,
    onClearLog: () -> Unit,
    installed: List<InstalledApp>,
    labels: Map<String, String>,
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
    var overrides by remember { mutableStateOf(saved.entertainment.categoryOverrides) }
    var browsing by remember { mutableStateOf(false) }
    var moreOpen by remember { mutableStateOf(false) }
    val apps = remember(installed) { installed.map { it.packageName to labels[it.packageName].orEmpty() }.sortedBy { it.second.lowercase() } }
    val draft = Entertainment(categories, alwaysBlocked, categoryOverrides = overrides)
    val categoryCounts = AppCategory.entries.associateWith { category -> installed.count { categoryOf(it, draft) == category } }
    val uncategorised = installed.count { categoryOf(it, draft) == null }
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
                AppCategory.entries.filter { it.entertainment }.forEach { category ->
                    CategoryToggle(category, categoryCounts, categories) { categories = it }
                }
                TextButton(onClick = { moreOpen = !moreOpen }) {
                    Text(if (moreOpen) "Hide other categories" else "Other categories (Finance, Food, Health ...)")
                }
                if (moreOpen) {
                    AppCategory.entries.filter { !it.entertainment }.forEach { category ->
                        CategoryToggle(category, categoryCounts, categories) { categories = it }
                    }
                }
                OutlinedButton(onClick = { browsing = true }, shape = MaterialTheme.shapes.medium) {
                    Text("See apps by category")
                }
                OutlinedButton(onClick = { pickingBlocked = true }, shape = MaterialTheme.shapes.medium) {
                    Text("Also block specific apps (${alwaysBlocked.size})")
                }
                if (uncategorised > 0) {
                    Text(
                        "$uncategorised apps have no category. Assign them under See apps by category.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Section(
                "Phone lock",
                "Focus uses your phone's own lock (fingerprint, face or PIN) to confirm starting Entertainment mode, changing these settings and unlocking once a night.",
            ) {
                if (authOk) {
                    StatusPill("Phone lock ready", true)
                } else {
                    Text("This phone has no screen lock or fingerprint set up.", color = MaterialTheme.colorScheme.error)
                    Button(onClick = onSetupLock, shape = MaterialTheme.shapes.medium) { Text("Set one up") }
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
                    onSave(Form(Schedule(start, end), categories, extraAllowed, alwaysBlocked, overrides)) { result ->
                        errors = result
                        status = if (result.isEmpty()) "Saved" else ""
                    }
                })
            }
        }
    }

    if (pickingAllowed) AppPicker("Always allowed apps", apps, extraAllowed, { extraAllowed = it }) { pickingAllowed = false }
    if (browsing) {
        AppsByCategoryDialog(
            installed = installed,
            labels = labels,
            entertainment = draft,
            onAssign = { packages, category -> overrides = assignCategory(overrides, packages, category) },
            onDone = { browsing = false },
        )
    }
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


@Composable
private fun CategoryToggle(category: AppCategory, counts: Map<AppCategory, Int>, selected: Set<AppCategory>, onChange: (Set<AppCategory>) -> Unit) {
    ToggleRow(
        label = category.label,
        detail = "${counts[category] ?: 0} apps",
        checked = category in selected,
        onChange = { onChange(if (it) selected + category else selected - category) },
    )
}

@Composable
private fun AppsByCategoryDialog(
    installed: List<InstalledApp>,
    labels: Map<String, String>,
    entertainment: Entertainment,
    onAssign: (Collection<String>, AppCategory?) -> Unit,
    onDone: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var picked by remember { mutableStateOf(emptySet<String>()) }
    val groups = (AppCategory.entries + null).map { category ->
        category to installed
            .filter { categoryOf(it, entertainment) == category && labels[it.packageName].orEmpty().contains(query.trim(), ignoreCase = true) }
            .sortedBy { labels[it.packageName].orEmpty().lowercase() }
    }.filter { it.second.isNotEmpty() }
    Dialog(onDismissRequest = onDone, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.padding(top = 24.dp)) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Apps by category", style = MaterialTheme.typography.headlineMedium)
                        Text(
                            "Tick apps to assign several at once, or tap a category on a row. Save in settings to keep it.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(onClick = onDone) { Text("Done") }
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("Search apps") },
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                )
                LazyColumn(Modifier.weight(1f).padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    groups.forEach { (category, list) ->
                        val packages = list.map { it.packageName }
                        item(key = category?.name ?: "none") {
                            Row(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(
                                    checked = packages.all { it in picked },
                                    onCheckedChange = { on -> picked = if (on) picked + packages else picked - packages.toSet() },
                                )
                                Text(
                                    "${category?.label ?: "No category"} (${list.size})",
                                    style = MaterialTheme.typography.titleMedium,
                                    modifier = Modifier.weight(1f),
                                )
                                if (category != null && category in entertainment.categories) StatusPill("Blocked", false)
                            }
                        }
                        items(list, key = { it.packageName }) { app ->
                            AppCategoryRow(
                                label = labels[app.packageName].orEmpty(),
                                category = category,
                                picked = app.packageName in picked,
                                blockedByHand = app.packageName in entertainment.alwaysBlocked,
                                onPick = { on -> picked = if (on) picked + app.packageName else picked - app.packageName },
                                onAssign = { onAssign(listOf(app.packageName), it) },
                            )
                        }
                    }
                }
                if (picked.isNotEmpty()) {
                    Surface(tonalElevation = 3.dp, shadowElevation = 6.dp) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text("${picked.size} selected", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                            TextButton(onClick = { picked = emptySet() }) { Text("Clear") }
                            CategoryMenu("Assign to") { category ->
                                onAssign(picked, category)
                                picked = emptySet()
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CategoryMenu(buttonLabel: String, filled: Boolean = true, onChoose: (AppCategory?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        if (filled) Button(onClick = { open = true }, shape = MaterialTheme.shapes.medium) { Text(buttonLabel) }
        else TextButton(onClick = { open = true }) { Text(buttonLabel) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            AppCategory.entries.forEach { option ->
                DropdownMenuItem(text = { Text(option.label) }, onClick = { onChoose(option); open = false })
            }
            DropdownMenuItem(text = { Text("No category") }, onClick = { onChoose(null); open = false })
        }
    }
}

@Composable
private fun AppCategoryRow(
    label: String,
    category: AppCategory?,
    picked: Boolean,
    blockedByHand: Boolean,
    onPick: (Boolean) -> Unit,
    onAssign: (AppCategory?) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.surface).padding(end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = picked, onCheckedChange = onPick)
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            if (blockedByHand) Text("Blocked by hand", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
        }
        CategoryMenu(category?.label ?: "Assign", filled = false, onChoose = onAssign)
    }
}
