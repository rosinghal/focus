package app.focus.android

import android.Manifest
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarHost
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import java.time.LocalDateTime
import android.app.TimePickerDialog
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.focus.core.Entertainment
import app.focus.core.assignCategory
import app.focus.core.selectionOf
import app.focus.core.sleepBlockedPackages
import app.focus.core.withDefinitions
import app.focus.core.isAppBlocked
import app.focus.core.normalizeSite
import app.focus.core.setAppsBlocked
import app.focus.core.setCategoryBlocked
import app.focus.core.categoryOf
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import android.content.Intent
import android.net.VpnService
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
import androidx.compose.ui.unit.sp
import app.focus.core.AppCategory
import app.focus.core.addCategory
import app.focus.core.categoriesOf
import app.focus.core.categoryNameError
import app.focus.core.deleteCategory
import app.focus.core.Config
import app.focus.core.InstalledApp
import app.focus.core.Schedule
import app.focus.core.PREVIEW_MS
import app.focus.core.Tri
import app.focus.core.canStartPreview
import app.focus.core.siteMatches
import app.focus.core.usageLabel
import app.focus.core.blockedPackages
import app.focus.core.categoryState
import app.focus.core.needsApproval
import app.focus.core.settingsErrors

class MainActivity : ComponentActivity() {
    private var usageGranted by mutableStateOf(false)
    private var overlayGranted by mutableStateOf(false)
    private var installed by mutableStateOf(emptyList<InstalledApp>())
    private var authOk by mutableStateOf(false)
    private var siteBlockingOn by mutableStateOf(false)
    private var blockingSwitch by mutableStateOf(true)

    private fun turnOnBlocking() {
        saveConfig(this, loadConfig(this).copy(websiteBlocking = true))
        blockingSwitch = true
        siteBlockingOn = true
        FocusVpnService.start(this)
    }
    private val vpnConsent = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()) {
        if (vpnPermitted(this)) turnOnBlocking()
    }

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
                    siteBlockingOn = siteBlockingOn,
                    blockingSwitch = blockingSwitch,
                    onTurnOnBlocking = {
                        VpnService.prepare(this)?.let { vpnConsent.launch(it) } ?: turnOnBlocking()
                    },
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
        siteBlockingOn = vpnPermitted(this)
        blockingSwitch = loadConfig(this).websiteBlocking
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
            entertainment = form.entertainment,
            extraAllowed = form.extraAllowed,
            sleep = form.sleep,
            homeApps = form.homeApps,
            homeNames = form.homeNames,
            showMessages = form.showMessages,
            websiteBlocking = form.websiteBlocking,
            setupDone = true,
        )
        fun persist() {
            saveConfig(this, after)
            logEvent(this, "settings saved: categories=${after.entertainment.categories} blockedByHand=${after.entertainment.alwaysBlocked.size} exceptions=${after.entertainment.neverBlocked.size} sites=${after.entertainment.sites}")
            EnforcementService.start(this)
            done(emptyList())
        }
        if (!needsApproval(before, after)) return persist()
        confirmWithPhoneLock(this, "Confirm settings change", "Use your phone lock to save") { ok ->
            if (ok) persist() else done(listOf("Not confirmed. Nothing was saved."))
        }
    }
}

data class Form(
    val schedule: Schedule,
    val entertainment: Entertainment,
    val extraAllowed: Set<String>,
    val sleep: Entertainment,
    val homeApps: Set<String>,
    val homeNames: Map<String, String>,
    val showMessages: Boolean,
    val websiteBlocking: Boolean,
)

@Composable
fun SettingsScreen(
    usageGranted: Boolean,
    overlayGranted: Boolean,
    authOk: Boolean,
    siteBlockingOn: Boolean,
    blockingSwitch: Boolean,
    onSetupLock: () -> Unit,
    onTurnOnBlocking: () -> Unit,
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
    var entertainment by remember { mutableStateOf(saved.entertainment) }
    var extraAllowed by remember { mutableStateOf(saved.extraAllowed) }
    var sleep by remember { mutableStateOf(saved.sleep) }
    var sleepExpanded by remember { mutableStateOf(emptySet<String>()) }
    var homeApps by remember { mutableStateOf(saved.homeApps) }
    var homeNames by remember { mutableStateOf(saved.homeNames) }
    var showMessages by remember { mutableStateOf(saved.showMessages) }
    var websiteBlocking by remember { mutableStateOf(saved.websiteBlocking) }
    var pickingHome by remember { mutableStateOf(false) }
    var creatingCategory by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<AppCategory?>(null) }
    val categoryOptions = categoriesOf(entertainment)
    var query by remember { mutableStateOf("") }
    val appMs = remember(installed) { appUsage(context) }
    var expanded by remember { mutableStateOf(emptySet<String>()) }
    var siteInput by remember { mutableStateOf("") }
    var siteError by remember { mutableStateOf("") }
    val apps = remember(installed) { installed.map { it.packageName to labels[it.packageName].orEmpty() }.sortedBy { it.second.lowercase() } }
    var errors by remember { mutableStateOf(emptyList<String>()) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var baseline by remember { mutableStateOf(Form(saved.schedule, saved.entertainment, saved.extraAllowed, saved.sleep, saved.homeApps, saved.homeNames, saved.showMessages, saved.websiteBlocking)) }
    LaunchedEffect(blockingSwitch) {
        websiteBlocking = blockingSwitch
        baseline = baseline.copy(websiteBlocking = blockingSwitch)
    }
    var setupDone by remember { mutableStateOf(saved.setupDone) }
    val form = Form(Schedule(start, end), entertainment, extraAllowed, sleep, homeApps, homeNames, showMessages, websiteBlocking)
    var pickingAllowed by remember { mutableStateOf(false) }
    val permissionsOk = usageGranted && overlayGranted
    val essential = remember(installed) { essentialApps(context) }
    val sleepBlockedNow = sleepBlockedPackages(installed, Config(entertainment = entertainment, sleep = sleep), essential).size
    val blockingNow = blockedPackages(installed, entertainment, essential + extraAllowed).size

    var tab by rememberSaveable { mutableStateOf(0) }
    val hasSettings = tab <= 1
    val scroll = rememberScrollState()
    LaunchedEffect(tab) { scroll.scrollTo(0) }

    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Focus", style = MaterialTheme.typography.headlineLarge, modifier = Modifier.weight(1f))
            val active = permissionsOk && saved.setupDone
            StatusPill(if (active) "Protection on" else "Setup needed", active)
        }
        ScrollableTabRow(selectedTabIndex = tab, containerColor = Color.Transparent, edgePadding = 12.dp) {
            listOf("Sleep", "Entertainment", "Report", "Help").forEachIndexed { index, title ->
                Tab(selected = tab == index, onClick = { tab = index }, text = { Text(title, maxLines = 1, style = MaterialTheme.typography.labelLarge) })
            }
        }
        Column(
            Modifier.weight(1f).verticalScroll(scroll).padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (!permissionsOk) {
                Section("Finish setup", "Focus needs these two permissions to see and cover apps.") {
                    PermissionRow("Usage access", "Lets Focus see which app is open", usageGranted, onGrantUsage)
                    PermissionRow("Display over other apps", "Lets Focus show its screens on top", overlayGranted, onGrantOverlay)
                }
            }

            if (!authOk && tab != 3) {
                Section("Phone lock needed", "Focus confirms changes with your phone's screen lock or fingerprint, and this phone has none.") {
                    Button(onClick = onSetupLock, shape = MaterialTheme.shapes.medium) { Text("Set one up") }
                }
            }

            when (tab) {
                0 -> {
                Section("Sleep hours", "Blocked apps are covered by a lock screen. Essential apps like Phone and Messages are never blocked.") {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TimeField("Starts", start, { start = it }, Modifier.weight(1f))
                        TimeField("Ends", end, { end = it }, Modifier.weight(1f))
                    }
                    ToggleRow("Messages on the sleep screen", "Shortcut next to Phone and Camera", showMessages) { showMessages = it }
                    LinkRow("Apps on the sleep screen", "Choose which allowed apps are listed") { pickingHome = true }
                    if (canStartPreview(LocalDateTime.now(), saved.schedule)) {
                        LinkRow("Preview sleep screen", "5 minutes, outside sleep hours only") {
                            savePreviewUntil(context, System.currentTimeMillis() + PREVIEW_MS)
                            context.startActivity(Intent(context, LockActivity::class.java))
                        }
                    }
                }

                Section("Blocked apps", "Covered by the lock during sleep hours. A category switch ticks all its apps.") {
                    Text("Blocking $sleepBlockedNow apps", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                    CategoryList(
                        mode = withDefinitions(sleep, entertainment),
                        onMode = { sleep = selectionOf(it) },
                        defs = entertainment,
                        onDefs = { entertainment = entertainment.copy(categoryOverrides = it.categoryOverrides) },
                        installed = installed,
                        labels = labels,
                        usage = appMs,
                        expanded = sleepExpanded,
                        onExpanded = { sleepExpanded = it },
                        onNewCategory = { creatingCategory = true },
                        onDelete = { deleting = it },
                    )
                }

                }
                1 -> {
                Section("Entertainment mode", "Ticked apps ask how long you want before they open. While it is on, nothing else does. A category switch ticks all its apps.") {
                    Text("Blocking $blockingNow apps", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                    CategoryList(
                        mode = entertainment,
                        onMode = { entertainment = it },
                        defs = entertainment,
                        onDefs = { entertainment = entertainment.copy(categoryOverrides = it.categoryOverrides) },
                        installed = installed,
                        labels = labels,
                        usage = appMs,
                        expanded = expanded,
                        onExpanded = { expanded = it },
                        onNewCategory = { creatingCategory = true },
                        onDelete = { deleting = it },
                    )
                }

                Section("Always allowed apps", "Never blocked by Entertainment mode, and the only apps open during a session.") {
                    LinkRow("Always allowed apps", if (extraAllowed.isEmpty()) "Essentials only" else "${extraAllowed.size} added to the essentials") { pickingAllowed = true }
                }

                Section("Websites", "Sites held back behind Entertainment mode, like youtube.com. Subdomains are included.") {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = siteInput,
                            onValueChange = { siteInput = it; siteError = "" },
                            label = { Text("youtube.com") },
                            singleLine = true,
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier.weight(1f),
                        )
                        Button(onClick = {
                            val site = normalizeSite(siteInput)
                            if (site == null) siteError = "Enter a site like youtube.com"
                            else {
                                entertainment = entertainment.copy(sites = entertainment.sites + site)
                                siteInput = ""
                            }
                        }, shape = MaterialTheme.shapes.medium) { Text("Add") }
                    }
                    if (siteError.isNotEmpty()) Text(siteError, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                    entertainment.sites.sorted().forEach { site ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(site, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                            TextButton(onClick = { entertainment = entertainment.copy(sites = entertainment.sites - site) }) { Text("Remove") }
                        }
                    }
                    if (siteBlockingOn) {
                        ToggleRow("Website blocking", "Uses a local VPN. Turn off to use apps that refuse VPNs.", websiteBlocking) { websiteBlocking = it }
                        Text(
                            "Blocks the sites by name for every app. Turn off Private DNS in Android's network settings and Secure DNS in Chrome, or they bypass it. A page that is already open keeps working until you reload it.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else if (entertainment.sites.isNotEmpty()) {
                        Text(
                            "Focus sets up a local VPN to block these sites by name. No traffic leaves your phone through it.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(onClick = onTurnOnBlocking, shape = MaterialTheme.shapes.medium) { Text("Turn on website blocking") }
                    }
                }

                }
                2 -> {
                ReportCard(saved.schedule, appMs, labels)

                }
                else -> {
                Section(
                    "Phone lock",
                    "Focus uses your phone's own lock (fingerprint, face or PIN) to confirm starting Entertainment mode, changing settings and unlocking once a night.",
                ) {
                    if (authOk) {
                        StatusPill("Phone lock ready", true)
                    } else {
                        Text("This phone has no screen lock or fingerprint set up.", color = MaterialTheme.colorScheme.error)
                        Button(onClick = onSetupLock, shape = MaterialTheme.shapes.medium) { Text("Set one up") }
                    }
                }

                UpdateSection()
                Section("Troubleshooting") {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedButton(onClick = onCopyLog, shape = MaterialTheme.shapes.medium) { Text("Copy log") }
                        OutlinedButton(onClick = onClearLog, shape = MaterialTheme.shapes.medium) { Text("Clear log") }
                    }
                }
                }
            }
        }

        if (hasSettings) {
            Surface(tonalElevation = 3.dp, shadowElevation = 6.dp) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    errors.forEach { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
                    BigButton("Save", {
                        onSave(form) { result ->
                            errors = result
                            if (result.isEmpty()) {
                                baseline = form
                                setupDone = true
                                scope.launch { snackbar.showSnackbar("Saved") }
                            }
                        }
                    }, enabled = form != baseline || !setupDone)
                }
            }
        }
    }
    SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = if (hasSettings) 88.dp else 16.dp))
    }

    if (creatingCategory) {
        var name by remember { mutableStateOf("") }
        var nameError by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { creatingCategory = false },
            title = { Text("New category") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it; nameError = "" },
                        label = { Text("Name") },
                        singleLine = true,
                        isError = nameError.isNotEmpty(),
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        nameError.ifEmpty { "Move apps into it with Move or Assign. It starts unticked." },
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (nameError.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val error = categoryNameError(entertainment, name)
                    if (error != null) nameError = error
                    else {
                        val next = addCategory(entertainment, name)
                        entertainment = next
                        categoriesOf(next).firstOrNull { it.label.equals(name.trim(), ignoreCase = true) }?.let { expanded = expanded + it.id }
                        creatingCategory = false
                    }
                }) { Text("Add") }
            },
            dismissButton = { TextButton(onClick = { creatingCategory = false }) { Text("Cancel") } },
        )
    }
    deleting?.let { category ->
        val count = installed.count { categoryOf(it, entertainment) == category }
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete ${category.label}?") },
            text = { Text(if (count == 0) "It has no apps." else (if (count == 1) "Its app goes" else "Its $count apps go") + " back to the usual category, or to No category.") },
            confirmButton = {
                TextButton(onClick = {
                    entertainment = deleteCategory(entertainment, category)
                    deleting = null
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
    if (pickingHome) {
        val blocked = sleepBlockedPackages(installed, Config(entertainment = entertainment, sleep = sleep), essential)
        val shortcuts = remember { defaultApps(context).all() }
        val candidates = remember(installed, blocked) {
            apps.filter { it.first !in blocked && it.first !in shortcuts && installed.any { app -> app.packageName == it.first } }
        }
        HomeAppsDialog(candidates, homeApps, homeNames, { homeApps = it }, { homeNames = it }) { pickingHome = false }
    }
    if (pickingAllowed) AppPicker("Always allowed apps", apps, extraAllowed, { extraAllowed = it }) { pickingAllowed = false }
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
private fun HomeAppsDialog(
    apps: List<Pair<String, String>>,
    shown: Set<String>,
    names: Map<String, String>,
    onShown: (Set<String>) -> Unit,
    onNames: (Map<String, String>) -> Unit,
    onDone: () -> Unit,
) {
    var renaming by remember { mutableStateOf<Pair<String, String>?>(null) }
    AlertDialog(
        onDismissRequest = onDone,
        confirmButton = { TextButton(onClick = onDone) { Text("Done") } },
        title = { Text("Shown on the sleep screen") },
        text = {
            var query by remember { mutableStateOf("") }
            val rows = apps.map { (pkg, label) -> Triple(pkg, label, names[pkg] ?: label) }
                .filter { it.third.contains(query.trim(), ignoreCase = true) || it.second.contains(query.trim(), ignoreCase = true) }
                .sortedBy { it.third.lowercase() }
            Column {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text("Search apps") },
                singleLine = true,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            )
            LazyColumn {
                items(rows) { (pkg, label, name) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) {
                            ToggleRow(name, if (name != label) label else null, pkg in shown) { onShown(if (it) shown + pkg else shown - pkg) }
                        }
                        TextButton(onClick = { renaming = pkg to name }) { Text("Rename") }
                    }
                }
                if (rows.isEmpty()) item { Text("No apps match.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            }
        },
    )
    renaming?.let { (pkg, current) ->
        var text by remember { mutableStateOf(current) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("Name on the sleep screen") },
            text = { OutlinedTextField(value = text, onValueChange = { text = it }, singleLine = true, shape = MaterialTheme.shapes.medium) },
            confirmButton = {
                TextButton(onClick = {
                    val label = apps.firstOrNull { it.first == pkg }?.second
                    onNames(if (text.isBlank() || text.trim() == label) names - pkg else names + (pkg to text.trim()))
                    renaming = null
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun AppPicker(title: String, apps: List<Pair<String, String>>, selected: Set<String>, onChange: (Set<String>) -> Unit, onDone: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDone,
        confirmButton = { TextButton(onClick = onDone) { Text("Done") } },
        title = { Text(title) },
        text = {
            var query by remember { mutableStateOf("") }
            val missing = (selected - apps.map { it.first }.toSet()).map { it to "$it (not installed)" }
            val shown = (apps + missing).filter { it.second.contains(query.trim(), ignoreCase = true) }
            Column {
                if (apps.size > 6) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        label = { Text("Search apps") },
                        singleLine = true,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    )
                }
                LazyColumn {
                    items(shown) { (pkg, label) ->
                        ToggleRow(label, null, pkg in selected) { onChange(if (it) selected + pkg else selected - pkg) }
                    }
                    if (shown.isEmpty()) item { Text("No apps match.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
        },
    )
}


@Composable
private fun CategoryList(
    mode: Entertainment,
    onMode: (Entertainment) -> Unit,
    defs: Entertainment,
    onDefs: (Entertainment) -> Unit,
    installed: List<InstalledApp>,
    labels: Map<String, String>,
    usage: Map<String, Long>,
    expanded: Set<String>,
    onExpanded: (Set<String>) -> Unit,
    onNewCategory: () -> Unit,
    onDelete: (AppCategory) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    OutlinedTextField(
        value = query,
        onValueChange = { query = it },
        label = { Text("Search apps") },
        singleLine = true,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth(),
    )
    TextButton(onClick = onNewCategory) { Text("+ New category") }
    val searching = query.isNotBlank()
    val options = categoriesOf(mode)
    (options + null).forEach { category ->
        val inGroup = installed
            .filter { categoryOf(it, mode) == category && labels[it.packageName].orEmpty().contains(query.trim(), ignoreCase = true) }
            .sortedWith(compareByDescending<InstalledApp> { usage[it.packageName] ?: 0L }.thenBy { labels[it.packageName].orEmpty().lowercase() })
        val visible = if (searching) inGroup.isNotEmpty() else if (category == null) inGroup.isNotEmpty()
        else category.entertainment || inGroup.isNotEmpty() || category in mode.categories
        if (visible) {
            val key = category?.id ?: "none"
            CategoryGroup(
                category = category,
                apps = inGroup,
                usage = usage,
                installed = installed,
                labels = labels,
                entertainment = mode,
                open = searching || key in expanded,
                onToggleOpen = { onExpanded(if (key in expanded) expanded - key else expanded + key) },
                onCategoryBlocked = { on -> category?.let { onMode(setCategoryBlocked(mode, it, on, installed)) } },
                onAppsBlocked = { list, on -> onMode(setAppsBlocked(mode, list, on)) },
                options = options,
                onDelete = category?.let { { onDelete(it) } },
                onAssign = { pkg, to -> onDefs(defs.copy(categoryOverrides = assignCategory(defs.categoryOverrides, listOf(pkg), to))) },
            )
        }
    }
}

@Composable
private fun CategoryGroup(
    category: AppCategory?,
    apps: List<InstalledApp>,
    installed: List<InstalledApp>,
    usage: Map<String, Long>,
    labels: Map<String, String>,
    entertainment: Entertainment,
    open: Boolean,
    onToggleOpen: () -> Unit,
    onCategoryBlocked: (Boolean) -> Unit,
    onAppsBlocked: (List<InstalledApp>, Boolean) -> Unit,
    options: List<AppCategory>,
    onDelete: (() -> Unit)?,
    onAssign: (String, AppCategory?) -> Unit,
) {
    val blockedCount = apps.count { isAppBlocked(it, entertainment) }
    val usageMs = apps.sumOf { usage[it.packageName] ?: 0L }
    Column(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))) {
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onToggleOpen).padding(start = 14.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(if (open) "▾" else "▸", fontSize = 20.sp, modifier = Modifier.padding(end = 10.dp))
            Column(Modifier.weight(1f)) {
                Text(category?.label ?: "No category", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                Text("${apps.size} apps · $blockedCount blocked" + usageMs.takeIf { it >= 60_000 }?.let { " · ${usageLabel(it)}" }.orEmpty(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (category != null) {
                val state = categoryState(category, installed, entertainment)
                TriStateSwitch(state) { onCategoryBlocked(state != Tri.ON) }
            } else if (apps.isNotEmpty()) {
                val allBlocked = blockedCount == apps.size
                TextButton(onClick = { onAppsBlocked(apps, !allBlocked) }) { Text(if (allBlocked) "Unblock all" else "Block all") }
            }
        }
        if (open) {
            apps.forEach { app ->
                AppCategoryRow(
                    label = labels[app.packageName].orEmpty(),
                    category = category,
                    usageMs = usage[app.packageName] ?: 0L,
                    blocked = isAppBlocked(app, entertainment),
                    onBlocked = { on -> onAppsBlocked(listOf(app), on) },
                    options = options,
                    onAssign = { onAssign(app.packageName, it) },
                )
            }
            if (apps.isEmpty()) {
                Text("No apps here.", Modifier.padding(start = 16.dp, bottom = 12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (onDelete != null) {
                TextButton(onClick = onDelete, modifier = Modifier.padding(start = 4.dp)) { Text("Delete category", color = MaterialTheme.colorScheme.error) }
            }
        }
    }
}

@Composable
private fun CategoryMenu(buttonLabel: String, options: List<AppCategory>, filled: Boolean = true, onChoose: (AppCategory?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        if (filled) Button(onClick = { open = true }, shape = MaterialTheme.shapes.medium) { Text(buttonLabel) }
        else TextButton(onClick = { open = true }) { Text(buttonLabel) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { option ->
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
    usageMs: Long,
    blocked: Boolean,
    onBlocked: (Boolean) -> Unit,
    options: List<AppCategory>,
    onAssign: (AppCategory?) -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = blocked, onCheckedChange = onBlocked)
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            if (usageMs >= 60_000) Text("${usageLabel(usageMs)} in 24h", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        CategoryMenu(if (category == null) "Assign" else "Move", options, filled = false, onChoose = onAssign)
    }
}

@Composable
private fun LinkRow(title: String, detail: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).clickable(onClick = onClick).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text("›", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun UpdateSection() {
    val context = LocalContext.current
    val (name, _) = remember { installedVersion(context) }
    var installsAllowed by remember { mutableStateOf(canInstallUpdates(context)) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) installsAllowed = canInstallUpdates(context) }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    Section("Updates", "Focus checks GitHub every few hours and installs new versions when it is not sleep hours or an Entertainment session.") {
        Text("Focus $name", style = MaterialTheme.typography.bodyLarge)
        if (updateStatus.isNotEmpty()) {
            Text(updateStatus, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (!installsAllowed) {
            Text(
                "Android needs your permission before Focus can install updates itself.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(
                onClick = { context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))) },
                shape = MaterialTheme.shapes.medium,
            ) { Text("Allow installing updates") }
        }
        OutlinedButton(onClick = { runUpdate(context, manual = true) }, enabled = !updateBusy, shape = MaterialTheme.shapes.medium) {
            Text("Check for updates")
        }
    }
}
