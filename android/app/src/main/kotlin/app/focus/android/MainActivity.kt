package app.focus.android

import android.Manifest
import kotlinx.coroutines.delay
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
import app.focus.core.plural
import app.focus.core.Entertainment
import app.focus.core.Mode
import app.focus.core.modeSites
import app.focus.core.setSitesBlocked
import app.focus.core.isSiteBlocked
import app.focus.core.siteCategoryOf
import app.focus.core.SLEEP_ID
import app.focus.core.appNotes
import app.focus.core.modeSummary
import app.focus.core.ModeKind
import app.focus.core.activeMode
import app.focus.core.breakUntilMs
import app.focus.core.assignCategory
import app.focus.core.selectionOf
import app.focus.core.sleepBlockedPackages
import app.focus.core.withDefinitions
import app.focus.core.isAppBlocked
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.border
import app.focus.core.removeSite
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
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
import app.focus.core.browsersIn
import app.focus.core.recentSites
import app.focus.core.InstalledApp
import app.focus.core.Schedule
import app.focus.core.PREVIEW_MS
import app.focus.core.Tri
import app.focus.core.canStartPreview
import app.focus.core.usageLabel
import app.focus.core.categoryState
import app.focus.core.isSessionActive
import app.focus.core.needsApproval
import app.focus.core.settingsErrors

class MainActivity : ComponentActivity() {
    private var usageGranted by mutableStateOf(false)
    private var overlayGranted by mutableStateOf(false)
    private var installed by mutableStateOf(emptyList<InstalledApp>())
    private var authOk by mutableStateOf(false)
    private var siteBlockingOn by mutableStateOf(false)
    private var addressBarOn by mutableStateOf(false)
    private var blockingSwitch by mutableStateOf(true)
    private var resumes by mutableStateOf(0)

    private fun turnOnBlocking() {
        saveConfig(this, loadConfig(this).copy(websiteBlocking = true))
        blockingSwitch = true
        siteBlockingOn = true
    }
    private val vpnConsent = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()) {
        if (vpnPermitted(this)) turnOnBlocking()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 0)
        installed = launchableApps(this)
        TabRequest.tab = requestedTab(intent)
        CodesRequest.open = intent.getBooleanExtra(EXTRA_CODES, false)
        setContent {
            val labels = remember(installed) { installed.associate { it.packageName to appLabel(this, it.packageName) } }
            ScreenRoot {
                SettingsScreen(
                    usageGranted = usageGranted,
                    overlayGranted = overlayGranted,
                    authOk = authOk,
                    siteBlockingOn = siteBlockingOn,
                    addressBarOn = addressBarOn,
                    blockingSwitch = blockingSwitch,
                    resumes = resumes,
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
                    onStartMode = ::startMode,
                    onEndMode = ::endMode,
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        TabRequest.tab = requestedTab(intent)
        CodesRequest.open = intent.getBooleanExtra(EXTRA_CODES, false)
    }

    override fun onResume() {
        super.onResume()
        usageGranted = hasUsageAccess(this)
        overlayGranted = hasOverlayAccess(this)
        installed = launchableApps(this)
        authOk = authAvailable(this)
        siteBlockingOn = vpnPermitted(this)
        addressBarOn = addressBarReadable(this)
        blockingSwitch = loadConfig(this).websiteBlocking
        resumes++
        EnforcementService.start(this)
    }

    private fun copyLog() {
        val report = logReport(this)
        getSystemService(android.content.ClipboardManager::class.java)
            .setPrimaryClip(android.content.ClipData.newPlainText("Focus log", report))
        android.widget.Toast.makeText(this, "Copied ${report.lines().size} lines", android.widget.Toast.LENGTH_SHORT).show()
    }

    private fun startMode(mode: Mode, minutes: Int, done: (String) -> Unit) {
        val config = loadConfig(this)
        val current = config.modes.firstOrNull { it.id == mode.id } ?: return done("Still saving your changes. Try again in a moment.")
        val now = System.currentTimeMillis()
        if (activeMode(config.modes, loadSessionMode(this), now, loadSessionUntil(this)) != null) return done("A mode is already running.")
        if (current.kind == ModeKind.BLOCK) {
            beginSession(this, current, minutes)
            return done("")
        }
        val gateIds = config.modes.filter { it.kind == ModeKind.ALLOW_ONLY }
        if (breakUntilMs(loadHistory(this), gateIds) > now) return done("Take your break first.")
        if (!authAvailable(this)) return done("Set up a screen lock or fingerprint in Android settings first.")
        confirmWithPhoneLock(this, "Start ${current.name}", "$minutes min") { ok ->
            if (ok) {
                beginSession(this, current, minutes)
                done("")
            } else done("Not confirmed.")
        }
    }

    private fun endMode(mode: Mode) {
        if (mode.kind == ModeKind.BLOCK) {
            confirmWithPhoneLock(this, "End ${mode.name}", "Use your phone lock to end it early") { ok ->
                if (ok) endSession(this, "ended from settings")
            }
        } else endSession(this, "ended from settings")
    }

    private fun save(form: Form, done: (List<String>) -> Unit) {
        val before = loadConfig(this)
        val errors = settingsErrors(form.schedule, authAvailable(this), form.modes)
        if (errors.isNotEmpty()) return done(errors)
        val after = Config(
            schedule = form.schedule,
            definitions = form.definitions,
            modes = form.modes,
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
            logEvent(this, "settings saved: modes=${after.modes.joinToString { "${it.name}(${it.kind}) apps=${it.selection.categories.size}+${it.selection.alwaysBlocked.size} sites=${modeSites(it, after.definitions).size}" }}")
            if (isSessionActive(System.currentTimeMillis(), loadSessionUntil(this)) && after.modes.none { it.id == loadSessionMode(this) }) {
                endSession(this, "its mode was deleted")
            }
            EnforcementService.start(this)
            done(emptyList())
        }
        if (!needsApproval(before, after)) return persist()
        confirmWithPhoneLock(this, "Confirm settings change", "Use your phone lock to apply it") { ok ->
            if (ok) persist() else done(listOf(NOT_CONFIRMED))
        }
    }
}

const val NOT_CONFIRMED = "Not confirmed. The change was undone."

data class Form(
    val schedule: Schedule,
    val definitions: Entertainment,
    val modes: List<Mode>,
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
    addressBarOn: Boolean,
    blockingSwitch: Boolean,
    resumes: Int,
    onSetupLock: () -> Unit,
    onTurnOnBlocking: () -> Unit,
    onCopyLog: () -> Unit,
    onClearLog: () -> Unit,
    installed: List<InstalledApp>,
    labels: Map<String, String>,
    onGrantUsage: () -> Unit,
    onGrantOverlay: () -> Unit,
    onSave: (Form, (List<String>) -> Unit) -> Unit,
    onStartMode: (Mode, Int, (String) -> Unit) -> Unit,
    onEndMode: (Mode) -> Unit,
) {
    val context = LocalContext.current
    val saved = remember { loadConfig(context) }
    var start by remember { mutableStateOf(saved.schedule.start) }
    var end by remember { mutableStateOf(saved.schedule.end) }
    var definitions by remember { mutableStateOf(saved.definitions) }
    var modes by remember { mutableStateOf(saved.modes) }
    var editingMode by rememberSaveable { mutableStateOf<String?>(null) }
    var extraAllowed by remember { mutableStateOf(saved.extraAllowed) }
    var sleep by remember { mutableStateOf(saved.sleep) }
    var sleepExpanded by remember { mutableStateOf(emptySet<String>()) }
    var homeApps by remember { mutableStateOf(saved.homeApps) }
    var homeNames by remember { mutableStateOf(saved.homeNames) }
    var showMessages by remember { mutableStateOf(saved.showMessages) }
    var websiteBlocking by remember { mutableStateOf(saved.websiteBlocking) }
    var pickingHome by remember { mutableStateOf(false) }
    var choosingSleepApps by remember { mutableStateOf(false) }
    var creatingCategory by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<AppCategory?>(null) }
    val appMs = remember(installed) { appUsage(context) }
    val siteTimes = remember(resumes) { loadSiteTimes(context) }
    var expanded by remember { mutableStateOf(emptySet<String>()) }
    val apps = remember(installed) { installed.map { it.packageName to labels[it.packageName].orEmpty() }.sortedBy { it.second.lowercase() } }
    var errors by remember { mutableStateOf(emptyList<String>()) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var baseline by remember { mutableStateOf(Form(saved.schedule, saved.definitions, saved.modes, saved.extraAllowed, saved.sleep, saved.homeApps, saved.homeNames, saved.showMessages, saved.websiteBlocking)) }
    LaunchedEffect(blockingSwitch) {
        websiteBlocking = blockingSwitch
        baseline = baseline.copy(websiteBlocking = blockingSwitch)
    }
    LaunchedEffect(resumes) {
        if (resumes == 0) return@LaunchedEffect
        val fresh = loadConfig(context).definitions
        fun synced(d: Entertainment) = d.copy(knownSites = fresh.knownSites, siteCategories = fresh.siteCategories, categoryOverrides = fresh.categoryOverrides)
        definitions = synced(definitions)
        baseline = baseline.copy(definitions = synced(baseline.definitions))
    }
    var setupDone by remember { mutableStateOf(saved.setupDone) }
    val form = Form(Schedule(start, end), definitions, modes, extraAllowed, sleep, homeApps, homeNames, showMessages, websiteBlocking)
    var pickingAllowed by remember { mutableStateOf(false) }
    val permissionsOk = usageGranted && overlayGranted
    val essential = remember(installed) { essentialApps(context) }
    val browsers = browsersIn(installed, definitions)
    val sleepBlockedNow = sleepBlockedPackages(installed, Config(definitions = definitions, sleep = sleep), essential + extraAllowed).size

    LaunchedEffect(form, setupDone, authOk) {
        if (form == baseline && setupDone) return@LaunchedEffect
        delay(AUTOSAVE_DELAY_MS)
        onSave(form) { result ->
            errors = result
            if (result.isEmpty()) {
                val first = !setupDone
                baseline = form
                setupDone = true
                if (!first) scope.launch { snackbar.showSnackbar("Saved") }
            } else if (result.contains(NOT_CONFIRMED)) {
                start = baseline.schedule.start
                end = baseline.schedule.end
                definitions = baseline.definitions
                modes = baseline.modes
                extraAllowed = baseline.extraAllowed
                sleep = baseline.sleep
                homeApps = baseline.homeApps
                homeNames = baseline.homeNames
                showMessages = baseline.showMessages
                websiteBlocking = baseline.websiteBlocking
            }
        }
    }

    // The key keeps the tab number saved by versions before 1.94 from being restored as a SettingsTab.
    var tab by rememberSaveable(key = "settingsTab") { mutableStateOf(SettingsTab.MODES) }
    LaunchedEffect(TabRequest.tab) {
        TabRequest.tab?.let { tab = it }
        TabRequest.tab = null
    }
    val hasSettings = tab == SettingsTab.MODES || tab == SettingsTab.CATEGORIES || tab == SettingsTab.SETUP
    val scroll = rememberScrollState()
    LaunchedEffect(tab) { scroll.scrollTo(0) }

    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Focus", style = MaterialTheme.typography.headlineLarge, modifier = Modifier.weight(1f))
            val active = permissionsOk && setupDone
            StatusPill(if (active) "Protection on" else "Setup needed", active) { tab = SettingsTab.SETUP }
        }
        Column(
            Modifier.weight(1f)
                .pointerInput(tab) {
                    var travelled = 0f
                    detectHorizontalDragGestures(
                        onDragStart = { travelled = 0f },
                        onDragEnd = {
                            if (travelled < -SWIPE_DISTANCE_PX) tab = SettingsTab.entries[(tab.ordinal + 1).coerceAtMost(SettingsTab.entries.lastIndex)]
                            else if (travelled > SWIPE_DISTANCE_PX) tab = SettingsTab.entries[(tab.ordinal - 1).coerceAtLeast(0)]
                        },
                        onHorizontalDrag = { _, delta -> travelled += delta },
                    )
                }
                .verticalScroll(scroll).padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (!permissionsOk && tab == SettingsTab.MODES) {
                Section("Finish setup", "Focus needs these two permissions to see and cover apps.") {
                    PermissionRow("Usage access", "Lets Focus see which app is open", usageGranted, onGrantUsage)
                    PermissionRow("Display over other apps", "Lets Focus show its screens on top", overlayGranted, onGrantOverlay)
                }
            }

            if (!authOk && tab == SettingsTab.MODES) {
                Section("Phone lock needed", "Focus confirms changes with your phone's screen lock or fingerprint, and this phone has none.") {
                    Button(onClick = onSetupLock, shape = MaterialTheme.shapes.medium) { Text("Set one up") }
                }
            }

            when (tab) {
                SettingsTab.MODES -> {
                ModesTab(
                    modes = modes,
                    onModes = { modes = it },
                    savedModes = baseline.modes,
                    definitions = definitions,
                    onDefinitions = { definitions = it },
                    installed = installed,
                    labels = labels,
                    usage = appMs,
                    never = essential + extraAllowed + browsers,
                    sleep = sleep,
                    essential = essential,
                    extraAllowed = extraAllowed,
                    onPickAllowed = { pickingAllowed = true },
                    editingId = editingMode,
                    onEditing = { editingMode = it },
                    expanded = expanded,
                    onExpanded = { expanded = it },
                    onNewCategory = { creatingCategory = true },
                    onDeleteCategory = { deleting = it },
                    websiteStatus = websiteStatus(modes, definitions, siteBlockingOn, websiteBlocking),
                    setupDone = setupDone,
                    sleepSummary = "${modeSummary(ModeKind.BLOCK, sleepBlockedNow, 0)} · $start to $end",
                    onPreviewSleep = if (canStartPreview(LocalDateTime.now(), baseline.schedule)) {
                        {
                            savePreviewUntil(context, System.currentTimeMillis() + PREVIEW_MS)
                            context.startActivity(Intent(context, LockActivity::class.java))
                        }
                    } else null,
                    sleepContent = {
                        Section("Sleep hours", "The lock covers your blocked apps between these times.") {
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                TimeField("Starts", start, { start = it }, Modifier.weight(1f))
                                TimeField("Ends", end, { end = it }, Modifier.weight(1f))
                            }
                        }

                        Section("Blocked during sleep", "Apps covered by the lock. Essential apps like Phone and Messages, and your Always allowed apps, are never covered.") {
                            Text(modeSummary(ModeKind.BLOCK, sleepBlockedNow, 0), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                            Button(onClick = { choosingSleepApps = true }, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth()) { Text("Choose apps to block") }
                            if (choosingSleepApps) FullScreenModal("Apps covered in sleep hours", { choosingSleepApps = false }) {
                            CategoryList(
                                mode = withDefinitions(sleep, definitions),
                                onMode = { sleep = selectionOf(it) },
                                defs = definitions,
                                onDefs = { definitions = definitions.copy(categoryOverrides = it.categoryOverrides) },
                                installed = installed.filter { it.packageName !in extraAllowed && it.packageName !in essential },
                                labels = labels,
                                usage = appMs,
                                expanded = sleepExpanded,
                                onExpanded = { sleepExpanded = it },
                                onNewCategory = { creatingCategory = true },
                                onDelete = { deleting = it },
                                note = { app -> appNotes(app, modes, sleep, definitions, SLEEP_ID, extraAllowed, essential).joinToString(" · ") },
                            )
                            }
                        }
                    },
                    homeScreenContent = {
                        Section("Home and sleep screen apps", "Listed on the sleep screen, and on Focus's home screen if you use it. Swipe left there for every other allowed app.") {
                            ToggleRow("Messages shortcut", "Show Messages next to Phone and Camera", showMessages) { showMessages = it }
                            Text(
                                if (homeApps.isEmpty()) "No other apps are listed." else "${plural(homeApps.size, "allowed app")} listed.",
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary,
                            )
                            OutlinedButton(onClick = { pickingHome = true }, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth()) { Text("Choose home and sleep screen apps") }
                        }
                    },
                    onStart = onStartMode,
                    onEnd = onEndMode,
                )

                }
                SettingsTab.CATEGORIES -> CategoriesTab(
                    definitions = definitions,
                    onDefinitions = { definitions = it },
                    installed = installed,
                    labels = labels,
                    usage = appMs,
                    expanded = expanded,
                    onExpanded = { expanded = it },
                    onNewCategory = { creatingCategory = true },
                    onDeleteCategory = { deleting = it },
                    recent = recentSites(siteTimes, System.currentTimeMillis(), definitions),
                    timeCounted = websiteBlocking && addressBarOn,
                    onRemoveSite = { site ->
                        definitions = removeSite(definitions, site)
                        modes = modes.map { it.copy(selection = it.selection.copy(sites = it.selection.sites - site, neverSites = it.selection.neverSites - site)) }
                    },
                )
                SettingsTab.SETUP -> {
                SetupTab(baseline.schedule, setupDone, usageGranted, overlayGranted, onGrantUsage, onGrantOverlay, modes, definitions, authOk, onSetupLock, siteBlockingOn, websiteBlocking, { websiteBlocking = it }, onTurnOnBlocking,
                    addressBarOn = addressBarOn,
                    canWriteSecure = remember(resumes) { canWriteSecureSettings(context) },
                    onOpenAccessibility = { context.startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
                )
                HomeScreenSection(
                    isHome = remember(resumes) { launcherPackage(context) == context.packageName },
                    onChoose = { context.startActivity(Intent(android.provider.Settings.ACTION_HOME_SETTINGS)) },
                )
                CodesSection(resumes)
                UpdateSection()
                Section("Troubleshooting") {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedButton(onClick = onCopyLog, shape = MaterialTheme.shapes.medium) { Text("Copy log") }
                        OutlinedButton(onClick = onClearLog, shape = MaterialTheme.shapes.medium) { Text("Clear log") }
                    }
                }

                }
                SettingsTab.POMODORO -> PomodoroTab()
                SettingsTab.REPORT -> ReportCard(baseline.schedule, appMs, labels)
            }
        }

        if (hasSettings && errors.isNotEmpty()) {
            Surface(tonalElevation = 3.dp, shadowElevation = 6.dp) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    errors.forEach { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
                }
            }
        }
        SettingsTabBar(tab) { picked ->
            if (tab == picked) editingMode = null
            tab = picked
        }
    }
    SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 92.dp))
    }

    if (CodesRequest.open) CodesPage({ CodesRequest.open = false }, onSetup = { CodesRequest.open = false; tab = SettingsTab.SETUP })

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
                    val error = categoryNameError(definitions, name)
                    if (error != null) nameError = error
                    else {
                        val next = addCategory(definitions, name)
                        definitions = next
                        categoriesOf(next).firstOrNull { it.label.equals(name.trim(), ignoreCase = true) }?.let { expanded = expanded + it.id }
                        creatingCategory = false
                    }
                }) { Text("Add") }
            },
            dismissButton = { TextButton(onClick = { creatingCategory = false }) { Text("Cancel") } },
        )
    }
    deleting?.let { category ->
        val count = installed.count { categoryOf(it, definitions) == category }
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete ${category.label}?") },
            text = { Text(if (count == 0) "It has no apps." else (if (count == 1) "Its app goes" else "Its $count apps go") + " back to the usual category, or to No category.") },
            confirmButton = {
                TextButton(onClick = {
                    definitions = deleteCategory(definitions, category)
                    modes = modes.map { it.copy(selection = it.selection.copy(categories = it.selection.categories - category)) }
                    sleep = sleep.copy(categories = sleep.categories - category)
                    deleting = null
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
    if (pickingHome) {
        val blocked = sleepBlockedPackages(installed, Config(definitions = definitions, sleep = sleep), essential + extraAllowed)
        val shortcuts = remember { defaultApps(context).all() }
        val candidates = remember(installed, blocked) {
            apps.filter { it.first !in blocked && it.first !in shortcuts && installed.any { app -> app.packageName == it.first } }
        }
        val candidateApps = installed.filter { app -> candidates.any { it.first == app.packageName } }
        val clones = remember(installed) { cloneApps(context) }
        val cloneCandidates = pickedClones(clones, candidates.map { it.first }.toSet(), { true }, emptyMap())
        val candidateClones = cloneCandidates.mapNotNull { clone ->
            candidateApps.find { it.packageName == packageOfKey(clone.packageName) }?.let { InstalledApp(clone.packageName, categoryOf(it, definitions)) }
        }
        HomeAppsDialog(
            candidateApps + candidateClones, labels + cloneCandidates.associate { it.packageName to it.label }, definitions, { definitions = it }, appMs, expanded, { expanded = it },
            { creatingCategory = true }, { deleting = it }, homeApps, homeNames, { homeApps = it }, { homeNames = it },
        ) { pickingHome = false }
    }
    if (pickingAllowed) {
        ListPickerModal(
            "Always allowed apps", "Your own apps that are never covered by the lock and never blocked by any mode. Essential apps like Phone and Messages are already allowed and not listed.", "allowed",
            installed.filter { it.packageName !in essential }, labels, definitions, { definitions = it }, appMs, expanded, { expanded = it },
            { creatingCategory = true }, { deleting = it }, extraAllowed, { extraAllowed = it },
            onDone = { pickingAllowed = false },
        )
    }
}

@Composable
internal fun PermissionRow(title: String, detail: String, granted: Boolean, onGrant: () -> Unit, grantedText: String = "Granted", actionText: String = "Allow") {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (granted) StatusPill(grantedText, true) else Button(onClick = onGrant, shape = MaterialTheme.shapes.medium) { Text(actionText) }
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
    installed: List<InstalledApp>,
    labels: Map<String, String>,
    definitions: Entertainment,
    onDefinitions: (Entertainment) -> Unit,
    usage: Map<String, Long>,
    expanded: Set<String>,
    onExpanded: (Set<String>) -> Unit,
    onNewCategory: () -> Unit,
    onDeleteCategory: (AppCategory) -> Unit,
    shown: Set<String>,
    names: Map<String, String>,
    onShown: (Set<String>) -> Unit,
    onNames: (Map<String, String>) -> Unit,
    onDone: () -> Unit,
) {
    var renaming by remember { mutableStateOf<Pair<String, String>?>(null) }
    ListPickerModal(
        "Shown on the home and sleep screens", "Allowed apps ticked here are listed on the sleep screen and on Focus's home screen. Cloned apps are ticked separately from the app they copy.", "shown",
        installed, labels, definitions, onDefinitions, usage, expanded, onExpanded, onNewCategory, onDeleteCategory, shown, onShown, onDone,
        showMissing = false,
    ) {
        val listed = installed.filter { it.packageName in shown }.sortedBy { (names[it.packageName] ?: labels[it.packageName].orEmpty()).lowercase() }
        if (listed.isNotEmpty()) {
            Text("Names on the home and sleep screens", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            listed.forEach { app ->
                val label = labels[app.packageName].orEmpty()
                val name = names[app.packageName] ?: label
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(name, style = MaterialTheme.typography.bodyLarge)
                        if (name != label) Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = { renaming = app.packageName to name }) { Text("Rename") }
                }
            }
        }
    }
    renaming?.let { (pkg, current) ->
        var text by remember { mutableStateOf(current) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("Name on the home and sleep screens") },
            text = { OutlinedTextField(value = text, onValueChange = { text = it }, singleLine = true, shape = MaterialTheme.shapes.medium) },
            confirmButton = {
                TextButton(onClick = {
                    val label = labels[pkg]
                    onNames(if (text.isBlank() || text.trim() == label) names - pkg else names + (pkg to text.trim()))
                    renaming = null
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun ListPickerModal(
    title: String,
    intro: String,
    verb: String,
    installed: List<InstalledApp>,
    labels: Map<String, String>,
    definitions: Entertainment,
    onDefinitions: (Entertainment) -> Unit,
    usage: Map<String, Long>,
    expanded: Set<String>,
    onExpanded: (Set<String>) -> Unit,
    onNewCategory: () -> Unit,
    onDeleteCategory: (AppCategory) -> Unit,
    selected: Set<String>,
    onChange: (Set<String>) -> Unit,
    onDone: () -> Unit,
    showMissing: Boolean = true,
    extra: @Composable ColumnScope.() -> Unit = {},
) {
    // The same category view as a mode's editor, with "ticked" meaning always allowed.
    val base = withDefinitions(Entertainment(alwaysBlocked = selected), definitions)
    // A category whose installed apps are all allowed shows its switch on.
    val full = categoriesOf(base).filter { category ->
        val apps = installed.filter { categoryOf(it, base) == category }
        apps.isNotEmpty() && apps.all { it.packageName in selected }
    }.toSet()
    val view = base.copy(categories = full)
    val installedNames = installed.map { it.packageName }.toSet()
    FullScreenModal(title, onDone) {
        Text(
            intro,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        CategoryList(
            mode = view,
            onMode = { next -> onChange(installed.filter { isAppBlocked(it, next) }.map { it.packageName }.toSet() + (selected - installedNames)) },
            defs = definitions,
            onDefs = { onDefinitions(definitions.copy(categoryOverrides = it.categoryOverrides)) },
            installed = installed,
            labels = labels,
            usage = usage,
            expanded = expanded,
            onExpanded = onExpanded,
            onNewCategory = onNewCategory,
            onDelete = onDeleteCategory,
            verb = verb,
        )
        extra()
        val missing = (selected - installedNames).sorted()
        if (showMissing && missing.isNotEmpty()) {
            Text("Not installed", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            missing.forEach { pkg -> ToggleRow(pkg, null, true) { onChange(selected - pkg) } }
        }
    }
}

@Composable
internal fun CategoryList(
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
    note: (InstalledApp) -> String = { "" },
    sites: List<String> = emptyList(),
    siteNote: (String) -> String = { "" },
    onSiteAssign: (String, AppCategory?) -> Unit = { _, _ -> },
    onSiteRemove: (String) -> Unit = {},
    hidden: Set<AppCategory> = emptySet(),
    verb: String = "blocked",
    manage: Boolean = false,
) {
    var query by remember { mutableStateOf("") }
    OutlinedTextField(
        value = query,
        onValueChange = { query = it },
        label = { Text(if (sites.isEmpty()) "Search apps" else "Search apps and websites") },
        singleLine = true,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth(),
    )
    Text(
        if (manage) "Sort apps and websites into categories here. Modes then pick a whole category or single apps, and follow whatever you set up in this tab."
        else if (verb == "blocked") "A category switch covers the whole category, including apps added later. Ticking apps one by one covers only those apps."
        else "A category switch selects every app in the category as it is now. Ticking apps one by one selects only those apps.",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (manage) TextButton(onClick = onNewCategory) { Text("+ New category") }
    val searching = query.isNotBlank()
    val options = categoriesOf(mode).filter { it !in hidden }
    (options + null).forEach { category ->
        val inGroup = installed
            .filter { categoryOf(it, mode) == category && labels[it.packageName].orEmpty().contains(query.trim(), ignoreCase = true) }
            .sortedWith(compareByDescending<InstalledApp> { usage[it.packageName] ?: 0L }.thenBy { labels[it.packageName].orEmpty().lowercase() })
        val siteGroup = sites.filter { siteCategoryOf(it, mode) == category && it.contains(query.trim(), ignoreCase = true) }
        val visible = if (searching) inGroup.isNotEmpty() || siteGroup.isNotEmpty() else if (manage && category != null) true else if (category == null) inGroup.isNotEmpty() || siteGroup.isNotEmpty()
        else category.entertainment || inGroup.isNotEmpty() || siteGroup.isNotEmpty() || category in mode.categories
        if (visible) {
            val key = category?.id ?: "none"
            CategoryGroup(
                category = category,
                apps = inGroup,
                sites = siteGroup,
                allSites = sites,
                siteNote = siteNote,
                onSitesBlocked = { list, on -> onMode(setSitesBlocked(mode, list, on)) },
                onAllBlocked = { list, siteList, on -> onMode(setSitesBlocked(setAppsBlocked(mode, list, on), siteList, on)) },
                onSiteAssign = onSiteAssign,
                onSiteRemove = onSiteRemove,
                usage = usage,
                installed = installed,
                labels = labels,
                entertainment = mode,
                open = searching || key in expanded,
                onToggleOpen = { onExpanded(if (key in expanded) expanded - key else expanded + key) },
                onCategoryBlocked = { on -> category?.let { onMode(setCategoryBlocked(mode, it, on, installed, sites)) } },
                onAppsBlocked = { list, on -> onMode(setAppsBlocked(mode, list, on)) },
                options = options,
                onDelete = category?.takeIf { manage }?.let { { onDelete(it) } },
                note = note,
                verb = verb,
                manage = manage,
                onAssign = { pkg, to -> onDefs(defs.copy(categoryOverrides = assignCategory(defs.categoryOverrides, listOf(pkg), to))) },
            )
        }
    }
}

@Composable
private fun CategoryGroup(
    category: AppCategory?,
    apps: List<InstalledApp>,
    sites: List<String>,
    allSites: List<String>,
    siteNote: (String) -> String,
    onSitesBlocked: (List<String>, Boolean) -> Unit,
    onAllBlocked: (List<InstalledApp>, List<String>, Boolean) -> Unit,
    onSiteAssign: (String, AppCategory?) -> Unit,
    onSiteRemove: (String) -> Unit,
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
    note: (InstalledApp) -> String,
    verb: String = "blocked",
    manage: Boolean = false,
) {
    val blockedCount = apps.count { isAppBlocked(it, entertainment) } + sites.count { isSiteBlocked(it, entertainment) }
    val usageMs = apps.sumOf { usage[it.packageName] ?: 0L }
    var removing by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))) {
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onToggleOpen).padding(start = 14.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(if (open) "▾" else "▸", fontSize = 20.sp, modifier = Modifier.padding(end = 10.dp))
            Column(Modifier.weight(1f)) {
                Text(category?.label ?: "No category", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                Text(
                    plural(apps.size, "app") + (if (sites.isEmpty()) "" else " · ${plural(sites.size, "site")}") + (if (manage) "" else " · $blockedCount $verb") +
                        (if (!manage && category != null && category in entertainment.categories) " · includes new ones" else "") +
                        usageMs.takeIf { it >= 60_000 }?.let { " · ${usageLabel(it)}" }.orEmpty(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (manage) {
            } else if (category != null) {
                val state = categoryState(category, installed, entertainment, allSites)
                TriStateSwitch(state) { onCategoryBlocked(state != Tri.ON) }
            } else if (apps.isNotEmpty() || sites.isNotEmpty()) {
                val allBlocked = blockedCount == apps.size + sites.size
                TextButton(onClick = { onAllBlocked(apps, sites, !allBlocked) }) { Text(if (verb == "blocked") (if (allBlocked) "Unblock all" else "Block all") else (if (allBlocked) "Select none" else "Select all")) }
            }
        }
        removing?.let { site ->
            AlertDialog(
                onDismissRequest = { removing = null },
                title = { Text("Remove $site?") },
                text = { Text("It disappears from every mode, not just this one.") },
                confirmButton = { TextButton(onClick = { onSiteRemove(site); removing = null }) { Text("Remove", color = MaterialTheme.colorScheme.error) } },
                dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancel") } },
            )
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
                    note = note(app),
                    manage = manage,
                )
            }
            sites.forEach { site ->
                SiteRow(
                    site = site,
                    category = category,
                    blocked = isSiteBlocked(site, entertainment),
                    onBlocked = { on -> onSitesBlocked(listOf(site), on) },
                    options = options,
                    onAssign = { onSiteAssign(site, it) },
                    onRemove = { removing = site },
                    note = siteNote(site),
                    manage = manage,
                )
            }
            if (apps.isEmpty() && sites.isEmpty()) {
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
private fun SiteRow(
    site: String,
    category: AppCategory?,
    blocked: Boolean,
    onBlocked: (Boolean) -> Unit,
    options: List<AppCategory>,
    onAssign: (AppCategory?) -> Unit,
    onRemove: () -> Unit,
    note: String,
    manage: Boolean,
) {
    Row(Modifier.fillMaxWidth().padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (!manage) Checkbox(checked = blocked, onCheckedChange = onBlocked) else Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(site, style = MaterialTheme.typography.bodyLarge)
            Text(if (note.isEmpty()) "Website" else "Website · $note", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
        }
        if (manage) {
            CategoryMenu(if (category == null) "Assign" else "Move", options, filled = false, onChoose = onAssign)
            TextButton(onClick = onRemove) { Text("✕", color = MaterialTheme.colorScheme.error) }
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
    note: String,
    manage: Boolean,
) {
    Row(Modifier.fillMaxWidth().padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (!manage) Checkbox(checked = blocked, onCheckedChange = onBlocked) else Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            if (note.isNotEmpty()) Text(note, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
            if (usageMs >= 60_000) Text("${usageLabel(usageMs)} in 24h", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (manage) CategoryMenu(if (category == null) "Assign" else "Move", options, filled = false, onChoose = onAssign)
    }
}

@Composable
internal fun LinkRow(title: String, detail: String, onClick: () -> Unit) {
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
    var showChangelog by remember { mutableStateOf(false) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) installsAllowed = canInstallUpdates(context) }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    Section("Updates", "Focus checks GitHub every few hours and installs new versions when it is not sleep hours or a mode session.") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Focus $name", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Text("What's new", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(end = 10.dp))
            Box(
                Modifier.size(32.dp).clip(CircleShape).border(1.5.dp, MaterialTheme.colorScheme.outline, CircleShape).clickable { showChangelog = true },
                contentAlignment = Alignment.Center,
            ) { Text("i", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        if (showChangelog) ChangelogModal(context) { showChangelog = false }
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

private const val SWIPE_DISTANCE_PX = 140f

const val EXTRA_TAB = "tab"

/** The tab another part of the app (the morning prompt) wants shown next. */
private fun requestedTab(intent: Intent) = SettingsTab.entries.firstOrNull { it.name == intent.getStringExtra(EXTRA_TAB) }

object TabRequest {
    var tab by mutableStateOf<SettingsTab?>(null)
}

const val AUTOSAVE_DELAY_MS = 700L
