package app.focus.android

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.focus.core.EventKind
import app.focus.core.Schedule
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import app.focus.core.AppCategory
import app.focus.core.RecentSite
import app.focus.core.browsersIn
import app.focus.core.usageLabel
import app.focus.core.DEFAULT_SESSION_MINUTES
import app.focus.core.Entertainment
import app.focus.core.InstalledApp
import app.focus.core.MAX_MODES
import app.focus.core.assignSiteCategory
import app.focus.core.categoriesOf
import app.focus.core.modeSites
import app.focus.core.removeSite
import app.focus.core.siteCategoryOf
import app.focus.core.siteNotes
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import app.focus.core.SLEEP_ID
import app.focus.core.appNotes
import app.focus.core.modeSummary
import app.focus.core.ModeKind
import app.focus.core.activeMode
import app.focus.core.addMode
import app.focus.core.MAX_BREAK_MINUTES
import app.focus.core.MIN_BREAK_MINUTES
import app.focus.core.breakUntilMs
import app.focus.core.clockTime
import app.focus.core.formatCountdown
import app.focus.core.modeNameError
import app.focus.core.modePackages
import app.focus.core.normalizeSite
import app.focus.core.selectionOf
import app.focus.core.updateMode
import app.focus.core.withDefinitions
import kotlinx.coroutines.delay
import app.focus.core.MAX_SESSION_MINUTES
import app.focus.core.MIN_SESSION_MINUTES
import app.focus.core.Mode
import app.focus.core.SESSION_PRESET_MINUTES
import app.focus.core.sessionUntil
import java.time.ZoneId

const val SLEEP_EDITOR_ID = SLEEP_ID

fun beginSession(context: Context, mode: Mode, minutes: Int): Boolean {
    val startedAt = System.currentTimeMillis()
    val until = sessionUntil(startedAt, minutes) ?: return false
    saveSessionMode(context, mode.id)
    saveSessionUntil(context, until)
    recordEvent(context, EventKind.SESSION, startedAt, until, mode.id)
    logEvent(context, "${mode.name} started for $minutes min")
    return true
}

fun endSession(context: Context, reason: String) {
    saveSessionUntil(context, 0)
    endEvent(context, setOf(EventKind.SESSION), System.currentTimeMillis())
    logEvent(context, "session ended: $reason")
}

/** Time left in a mode, with the clock time it ends at. Digits share one width so the text doesn't shift each second. */
@Composable
fun TimeLeft(until: Long, nowMs: Long, style: TextStyle) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(formatCountdown(until - nowMs), style = style.copy(fontFeatureSettings = "tnum"), maxLines = 1)
        Text("left · until ${clockTime(until, ZoneId.systemDefault())}", color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun DurationPicker(minutes: Int, onMinutes: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.Bottom) {
        Text("$minutes", style = MaterialTheme.typography.displayLarge)
        Text("  min", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(bottom = 14.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Slider(
        value = minutes.toFloat(),
        onValueChange = { onMinutes(it.toInt()) },
        valueRange = MIN_SESSION_MINUTES.toFloat()..MAX_SESSION_MINUTES.toFloat(),
        colors = SliderDefaults.colors(inactiveTrackColor = MaterialTheme.colorScheme.outline),
    )
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SESSION_PRESET_MINUTES.forEach { preset ->
            FilterChip(
                selected = minutes == preset,
                onClick = { onMinutes(preset) },
                label = { Text("$preset", Modifier.fillMaxWidth(), textAlign = TextAlign.Center, maxLines = 1) },
                modifier = Modifier.weight(1f),
                shape = MaterialTheme.shapes.medium,
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primary,
                    selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                ),
            )
        }
    }
}

@Composable
fun ModesTab(
    modes: List<Mode>,
    onModes: (List<Mode>) -> Unit,
    savedModes: List<Mode>,
    definitions: Entertainment,
    onDefinitions: (Entertainment) -> Unit,
    installed: List<InstalledApp>,
    labels: Map<String, String>,
    usage: Map<String, Long>,
    never: Set<String>,
    sleep: Entertainment,
    essential: Set<String>,
    extraAllowed: Set<String>,
    onPickAllowed: () -> Unit,
    editingId: String?,
    onEditing: (String?) -> Unit,
    expanded: Set<String>,
    onExpanded: (Set<String>) -> Unit,
    onNewCategory: () -> Unit,
    onDeleteCategory: (AppCategory) -> Unit,
    websiteStatus: String,
    setupDone: Boolean,
    sleepSummary: String,
    onPreviewSleep: (() -> Unit)?,
    sleepContent: @Composable () -> Unit,
    homeScreenContent: @Composable () -> Unit,
    onStart: (Mode, Int, (String) -> Unit) -> Unit,
    onEnd: (Mode) -> Unit,
) {
    val context = LocalContext.current
    val nowMs by produceState(System.currentTimeMillis()) {
        while (true) {
            value = System.currentTimeMillis()
            delay(1000)
        }
    }
    val running = activeMode(savedModes, loadSessionMode(context), nowMs, loadSessionUntil(context))
    val gateIds = savedModes.filter { it.kind == ModeKind.ALLOW_ONLY }
    val breakLeft = breakUntilMs(loadHistory(context), gateIds) - nowMs
    var creating by remember { mutableStateOf(false) }
    var starting by remember { mutableStateOf<Mode?>(null) }
    var deleting by remember { mutableStateOf<Mode?>(null) }
    val editing = modes.firstOrNull { it.id == editingId }
    BackHandler(enabled = editingId != null) { onEditing(null) }

    if (editingId == SLEEP_EDITOR_ID) {
        TextButton(onClick = { onEditing(null) }) { Text("← All modes") }
        sleepContent()
    } else if (editing != null) {
        ModeEditor(
            mode = editing,
            modes = modes,
            onMode = { changed -> onModes(updateMode(modes, changed)) },
            definitions = definitions,
            onDefinitions = onDefinitions,
            installed = installed,
            labels = labels,
            usage = usage,
            never = never,
            sleep = sleep,
            essential = essential,
            extraAllowed = extraAllowed,
            expanded = expanded,
            onExpanded = onExpanded,
            onNewCategory = onNewCategory,
            onDeleteCategory = onDeleteCategory,
            onRemoveSite = { site ->
                onDefinitions(removeSite(definitions, site))
                onModes(modes.map { it.copy(selection = it.selection.copy(sites = it.selection.sites - site, neverSites = it.selection.neverSites - site)) })
            },
            onBack = { onEditing(null) },
            onDelete = { deleting = editing },
        )
    } else {
        if (!setupDone) {
            Section("Welcome", "Look over Sleep and your modes, and changes save by themselves. Protection turns on once the permissions in Setup are granted. Sleep locks your nights. Modes are for the day, and you start them yourself.") {}
        }
        if (running != null) {
            Section("${running.name} is running") {
                TimeLeft(loadSessionUntil(context), nowMs, MaterialTheme.typography.displayMedium)
                OutlinedButton(onClick = { onEnd(running) }, shape = MaterialTheme.shapes.medium) { Text("End ${running.name}") }
            }
        }
        Section("Sleep", "Locks the phone every night. Built in, so it can't be deleted or started by hand.") {
            Text(sleepSummary, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = { onEditing(SLEEP_EDITOR_ID) }, shape = MaterialTheme.shapes.medium) { Text("Edit") }
                if (onPreviewSleep != null) OutlinedButton(onClick = onPreviewSleep, shape = MaterialTheme.shapes.medium) { Text("Preview") }
            }
            if (onPreviewSleep != null) Text("Preview shows the sleep screen for 5 minutes, outside sleep hours only.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        modes.forEach { mode ->
            val apps = remember(installed, mode, definitions, never) { modePackages(installed, mode, definitions, never).size }
            val sites = modeSites(mode, definitions).size
            val saved = savedModes.any { it == mode }
            val blockedByBreak = mode.kind == ModeKind.ALLOW_ONLY && breakLeft > 0
            Section(mode.name, if (mode.kind == ModeKind.BLOCK) "Blocks its apps and sites while it runs." else "Held back until you start it. While it runs only its apps open.") {
                Text(modeSummary(mode.kind, apps, sites), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(
                        onClick = { starting = mode },
                        enabled = running == null && saved && !blockedByBreak && apps + sites > 0,
                        shape = MaterialTheme.shapes.medium,
                    ) { Text("Start") }
                    OutlinedButton(onClick = { onEditing(mode.id) }, shape = MaterialTheme.shapes.medium) { Text("Edit") }
                }
                when {
                    apps + sites == 0 -> Text("Nothing is ticked yet, so it does nothing. Tap Edit to pick apps and sites.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    !saved -> Text("Saving your changes… try again in a moment.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    blockedByBreak -> Text("Break: ${formatCountdown(breakLeft)} until the next one.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (modes.size < MAX_MODES) {
            OutlinedButton(onClick = { creating = true }, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth()) { Text("+ New mode") }
        }
        homeScreenContent()
        Section("Always allowed apps", "Your own apps that are never blocked by any mode or by Sleep, and open during every session.") {
            LinkRow("Always allowed apps", if (extraAllowed.isEmpty()) "None added yet" else "${extraAllowed.size} added", onPickAllowed)
        }
        val essentialNames = remember(essential, labels) { essential.mapNotNull { labels[it]?.takeIf(String::isNotBlank) }.distinct().sortedBy { it.lowercase() } }
        Section("Essential apps", "Always open, during sleep hours and in every mode, so you can call, text, pay and find your way. Focus decides these itself; add more under Always allowed apps.") {
            Text(
                if (essentialNames.isEmpty()) "Phone, Messages, Contacts, Clock, Camera, payments and system screens." else essentialNames.joinToString("  ·  ") + "  ·  and system screens",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Section("Website blocking") {
            Text(websiteStatus, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

    if (creating) {
        var name by remember { mutableStateOf("") }
        var kind by remember { mutableStateOf(ModeKind.BLOCK) }
        var error by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { creating = false },
            title = { Text("New mode") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it; error = "" },
                        label = { Text("Name, like Work or Study") },
                        singleLine = true,
                        isError = error.isNotEmpty(),
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                    KindChoice(kind) { kind = it }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val problem = modeNameError(modes, name)
                    if (problem != null) error = problem
                    else {
                        val next = addMode(modes, name, kind, System.currentTimeMillis())
                        onModes(next)
                        onEditing(next.last().id)
                        creating = false
                    }
                }) { Text("Create") }
            },
            dismissButton = { TextButton(onClick = { creating = false }) { Text("Cancel") } },
        )
    }

    starting?.let { mode ->
        var minutes by remember { mutableIntStateOf(DEFAULT_SESSION_MINUTES) }
        var message by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { starting = null },
            title = { Text("Start ${mode.name}") },
            text = {
                Column {
                    Text(
                        if (mode.kind == ModeKind.BLOCK) "Its apps and sites are blocked until the timer ends. Ending early needs your phone lock."
                        else "Only its apps and sites, and essentials like Phone, open until the timer ends.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 12.dp),
                    )
                    DurationPicker(minutes) { minutes = it }
                    if (message.isNotEmpty()) Text(message, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp))
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    onStart(mode, minutes) { problem ->
                        if (problem.isEmpty()) starting = null else message = problem
                    }
                }) { Text("Start") }
            },
            dismissButton = { TextButton(onClick = { starting = null }) { Text("Cancel") } },
        )
    }

    deleting?.let { mode ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete ${mode.name}?") },
            text = { Text("Its apps and sites are no longer covered by it. It is removed right away and needs your phone lock.") },
            confirmButton = {
                TextButton(onClick = {
                    onModes(modes.filter { it.id != mode.id })
                    onEditing(null)
                    deleting = null
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun KindChoice(kind: ModeKind, onKind: (ModeKind) -> Unit) {
    listOf(
        ModeKind.BLOCK to ("Blocked while it runs" to "Everything works as usual. Start the mode to block its apps and sites for a set time. Good for Work or Study."),
        ModeKind.ALLOW_ONLY to ("Locked until you start it" to "Its apps and sites are blocked normally. Start the mode to use only them, and essentials, for a set time. Good for Entertainment."),
    ).forEach { (option, text) ->
        Row(Modifier.fillMaxWidth().clickable { onKind(option) }, verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected = kind == option, onClick = { onKind(option) })
            Column(Modifier.weight(1f)) {
                Text(text.first, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                Text(text.second, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun ModeEditor(
    mode: Mode,
    modes: List<Mode>,
    onMode: (Mode) -> Unit,
    definitions: Entertainment,
    onDefinitions: (Entertainment) -> Unit,
    installed: List<InstalledApp>,
    labels: Map<String, String>,
    usage: Map<String, Long>,
    never: Set<String>,
    sleep: Entertainment,
    essential: Set<String>,
    extraAllowed: Set<String>,
    expanded: Set<String>,
    onExpanded: (Set<String>) -> Unit,
    onNewCategory: () -> Unit,
    onDeleteCategory: (AppCategory) -> Unit,
    onRemoveSite: (String) -> Unit,
    onBack: () -> Unit,
    onDelete: () -> Unit,
) {
    var choosingApps by remember { mutableStateOf(false) }
    val browsers = browsersIn(installed, definitions)
    val nameError = modeNameError(modes, mode.name, mode.id)
    val blockingNow = modePackages(installed, mode, definitions, never).size
    TextButton(onClick = onBack) { Text("← All modes") }
    Section(mode.name.ifBlank { "Mode" }) {
        OutlinedTextField(
            value = mode.name,
            onValueChange = { onMode(mode.copy(name = it)) },
            label = { Text("Name") },
            singleLine = true,
            isError = nameError != null,
            supportingText = nameError?.let { { Text(it) } },
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth(),
        )
        KindChoice(mode.kind) { onMode(mode.copy(kind = it)) }
    }
    if (mode.kind == ModeKind.ALLOW_ONLY) {
        Section("Break between sessions", "After a session ends, ${mode.name.ifBlank { "this mode" }} and the other locked modes can't start for ${mode.breakMinutes} minutes. Stretch, drink water, look away from the screen.") {
            Text("${mode.breakMinutes} minutes", style = MaterialTheme.typography.titleMedium)
            Slider(
                value = mode.breakMinutes.toFloat(),
                onValueChange = { onMode(mode.copy(breakMinutes = it.toInt().coerceIn(MIN_BREAK_MINUTES, MAX_BREAK_MINUTES))) },
                valueRange = MIN_BREAK_MINUTES.toFloat()..MAX_BREAK_MINUTES.toFloat(),
                steps = MAX_BREAK_MINUTES - MIN_BREAK_MINUTES - 1,
            )
        }
    }
    Section(
        "Apps and websites",
        (if (mode.kind == ModeKind.BLOCK) "Blocked while ${mode.name.ifBlank { "it" }} runs."
        else "Ticked apps ask how long you want before they open. While it runs, nothing else does.") + " Browsers always open: control them through website categories. Apps in Always allowed are never blocked, so they are not listed here.",
    ) {
        Text(modeSummary(mode.kind, blockingNow, modeSites(mode, definitions).size), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
        if (blockingNow == 0 && modeSites(mode, definitions).isEmpty()) {
            Text("Nothing is ticked yet, so this mode does nothing.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        }
        Button(onClick = { choosingApps = true }, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth()) { Text("Choose apps and categories") }
        if (choosingApps) {
            FullScreenModal("Apps and categories in ${mode.name.ifBlank { "this mode" }}", { choosingApps = false }) {
                CategoryList(
                hidden = setOf(AppCategory.BROWSERS),
                mode = withDefinitions(mode.selection, definitions),
                onMode = { onMode(mode.copy(selection = selectionOf(it))) },
                defs = definitions,
                onDefs = { onDefinitions(definitions.copy(categoryOverrides = it.categoryOverrides)) },
                installed = installed.filter { it.packageName !in browsers && it.packageName !in extraAllowed && it.packageName !in essential },
                labels = labels,
                usage = usage,
                expanded = expanded,
                onExpanded = onExpanded,
                onNewCategory = onNewCategory,
                onDelete = onDeleteCategory,
                note = { app -> appNotes(app, modes, sleep, definitions, mode.id, extraAllowed, essential).joinToString(" · ") },
                sites = definitions.knownSites.sorted(),
                siteNote = { site -> siteNotes(site, modes, definitions, mode.id).joinToString(" · ") },
                onSiteAssign = { site, to -> onDefinitions(assignSiteCategory(definitions, site, to)) },
                onSiteRemove = onRemoveSite,
            )
            }
        }
    }
    TextButton(onClick = onDelete) { Text("Delete ${mode.name.ifBlank { "mode" }}", color = MaterialTheme.colorScheme.error) }
}

@Composable
fun SetupTab(
    schedule: Schedule,
    setupDone: Boolean,
    usageGranted: Boolean,
    overlayGranted: Boolean,
    onGrantUsage: () -> Unit,
    onGrantOverlay: () -> Unit,
    modes: List<Mode>,
    definitions: Entertainment,
    authOk: Boolean,
    onSetupLock: () -> Unit,
    siteBlockingOn: Boolean,
    websiteBlocking: Boolean,
    onWebsiteBlocking: (Boolean) -> Unit,
    onTurnOnBlocking: () -> Unit,
    addressBarOn: Boolean,
    canWriteSecure: Boolean,
    onOpenAccessibility: () -> Unit,
) {
    val on = usageGranted && overlayGranted && setupDone
    val noSites = modes.none { modeSites(it, definitions).isNotEmpty() }
    val blockingReady = siteBlockingOn && websiteBlocking
    Section(
        if (on) "Protection is on" else "Setup needed",
        "Protection is on once Focus can see which app is open and cover it, and your settings have been saved once. Then it covers blocked apps in sleep hours and while a mode runs.",
    ) {
        PermissionRow("Usage access", "Lets Focus see which app is open", usageGranted, onGrantUsage)
        PermissionRow("Display over other apps", "Lets Focus show its screens on top", overlayGranted, onGrantOverlay)
        DoneRow("Settings saved", "Sleep hours ${schedule.start} to ${schedule.end}", setupDone)
        PermissionRow("Phone lock", "Confirms starting modes, changing settings and unlocking once a night", authOk, onSetupLock, grantedText = "Ready", actionText = "Set up")
        DoneRow("Modes", if (modes.isEmpty()) "None yet. Create one in Modes." else modes.joinToString { it.name }, modes.isNotEmpty())
        DoneRow(
            "Website blocking",
            when {
                !websiteBlocking -> "Off, listed websites are not blocked and time is not counted"
                blockingReady -> if (noSites) "On, counting time. No websites in a mode yet" else "On"
                noSites -> "Optional, no websites in a mode yet"
                else -> "Needs the steps below"
            },
            done = blockingReady || noSites,
            doneText = if (blockingReady) "On" else "Optional",
            todoText = if (websiteBlocking) "Not yet" else "Off",
        )
    }
    Section(
        "Website blocking",
        "Blocks the site you open in a browser, not what a page loads by itself (a video embedded in a blog still plays). The block screen opens and a local VPN, on only while a browser is in front, refuses that site.",
    ) {
        if (siteBlockingOn) {
            ToggleRow("Website blocking", "Turn off to stop blocking sites and counting time on them.", websiteBlocking, onWebsiteBlocking)
        } else {
            Text(
                "Step 1: allow Focus's local VPN. It only answers your browsers' address lookups; no traffic leaves your phone through it.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(onClick = onTurnOnBlocking, shape = MaterialTheme.shapes.medium) { Text("Allow the VPN") }
        }
        when {
            canWriteSecure -> Text(
                "Address bar: ready. Focus reads it only while a browser is in front, to block exactly the page you see and count time per site (not in incognito or private tabs).",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            addressBarOn -> {
                Text(
                    "Address bar: on in Accessibility settings. It stays on in every app, and some payment apps refuse to open next to it. Grant this once from a computer with USB debugging and Focus will switch it on only while a browser is in front:",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(ADB_GRANT, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
            }
            else -> {
                Text(
                    "Optional: let Focus read the browser's address bar. Without it, Focus guesses the page you opened from your browser's lookups, so it can miss a page or catch an embedded one, and time on websites isn't counted. To add it, grant this once from a computer with USB debugging (Focus then reads the bar only while a browser is in front):",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(ADB_GRANT, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                OutlinedButton(onClick = onOpenAccessibility, shape = MaterialTheme.shapes.medium) { Text("Or turn on Focus in Accessibility settings") }
            }
        }
        Text(
            "Turn off Private DNS in Android's network settings and Secure DNS in your browser, or the VPN can't refuse the site. Links opened inside other apps aren't covered.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val sites = modes.sumOf { modeSites(it, definitions).size }
        Text("$sites sites across ${modes.count { modeSites(it, definitions).isNotEmpty() }} modes", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
    }
}

private const val ADB_GRANT = "adb shell pm grant app.focus.android android.permission.WRITE_SECURE_SETTINGS"

@Composable
fun HomeScreenSection(isHome: Boolean, onChoose: () -> Unit) {
    Section(
        "Home screen",
        "Optional. Use Focus as your home screen: your apps by category on the left, Focus settings as the first app, swipe right for Google and swipe down for notifications. During sleep hours it shows the lock like any other screen.",
    ) {
        Text(
            if (isHome) "Focus is your home screen." else "Another app is your home screen.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedButton(onClick = onChoose, shape = MaterialTheme.shapes.medium) { Text(if (isHome) "Change home app" else "Choose Focus as home app") }
    }
}

fun websiteStatus(modes: List<Mode>, definitions: Entertainment, siteBlockingReady: Boolean, websiteBlocking: Boolean): String {
    val sites = modes.sumOf { modeSites(it, definitions).size }
    return when {
        sites == 0 -> "No websites in any mode yet. Add them in a mode, switch blocking in Setup."
        siteBlockingReady && websiteBlocking -> "On for $sites sites. Change it in Setup."
        websiteBlocking -> "Needs setup, so the $sites sites are not blocked yet. Finish it in Setup."
        else -> "Off, so the $sites sites are not blocked. Turn it on in Setup."
    }
}

@Composable
private fun DoneRow(title: String, detail: String, done: Boolean, doneText: String = "Done", todoText: String = "Not yet") {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        StatusPill(if (done) doneText else todoText, done)
    }
}

/** A full-screen modal for long pickers; content scrolls and Done closes it. */
@Composable
internal fun FullScreenModal(title: String, onDone: () -> Unit, action: String = "Done", secret: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    val policy = if (secret) SecureFlagPolicy.SecureOn else SecureFlagPolicy.Inherit
    Dialog(onDismissRequest = onDone, properties = DialogProperties(usePlatformDefaultWidth = false, securePolicy = policy)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    TextButton(onClick = onDone) { Text(action) }
                }
                Column(
                    Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    content = content,
                )
            }
        }
    }
}

@Composable
fun CategoriesTab(
    definitions: Entertainment,
    onDefinitions: (Entertainment) -> Unit,
    installed: List<InstalledApp>,
    labels: Map<String, String>,
    usage: Map<String, Long>,
    expanded: Set<String>,
    onExpanded: (Set<String>) -> Unit,
    onNewCategory: () -> Unit,
    onDeleteCategory: (AppCategory) -> Unit,
    recent: List<RecentSite>,
    timeCounted: Boolean,
    onRemoveSite: (String) -> Unit,
) {
    var siteInput by remember { mutableStateOf("") }
    var siteError by remember { mutableStateOf("") }
    var siteChoice by remember { mutableStateOf<AppCategory?>(null) }
    var pickingCategory by remember { mutableStateOf(false) }
    val view = withDefinitions(Entertainment(), definitions)
    Section("Websites", "Add a site and pick its category. Every mode that covers that category covers the site, subdomains included.") {
        OutlinedTextField(
            value = siteInput,
            onValueChange = { siteInput = it; siteError = "" },
            label = { Text("youtube.com") },
            singleLine = true,
            isError = siteError.isNotEmpty(),
            supportingText = siteError.takeIf { it.isNotEmpty() }?.let { { Text(it) } },
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f)) {
                OutlinedButton(onClick = { pickingCategory = true }, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth()) {
                    Text("Category: ${siteChoice?.label ?: "none"}  ▾", maxLines = 1)
                }
                DropdownMenu(expanded = pickingCategory, onDismissRequest = { pickingCategory = false }) {
                    (categoriesOf(view).filter { it != AppCategory.BROWSERS } + null).forEach { option ->
                        DropdownMenuItem(text = { Text(option?.label ?: "No category") }, onClick = { siteChoice = option; pickingCategory = false })
                    }
                }
            }
            Button(onClick = {
                val site = normalizeSite(siteInput)
                if (site == null) siteError = "Enter a site like youtube.com"
                else {
                    onDefinitions(assignSiteCategory(definitions, site, siteChoice))
                    siteInput = ""
                }
            }, shape = MaterialTheme.shapes.medium) { Text("Add") }
        }
    }
    Section(
        "Visited in the last 24 hours",
        if (timeCounted) "Time while a browser was in front, incognito and private tabs left out. Give a site a category so your modes can block or allow it."
        else "Counting time on websites needs Website blocking and the address-bar reader, both in Setup.",
    ) {
        if (recent.isEmpty()) {
            Text(
                if (timeCounted) "Nothing yet. Sites show up here after about half a minute on them." else "No data yet.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        val choices = categoriesOf(view).filter { it != AppCategory.BROWSERS }
        recent.forEach { visit ->
            RecentSiteRow(visit, choices) { onDefinitions(assignSiteCategory(definitions, visit.site, it)) }
        }
    }
    Section("Categories", "Move apps and websites between categories, or make your own.") {
        CategoryList(
            mode = view,
            onMode = {},
            defs = definitions,
            onDefs = { onDefinitions(definitions.copy(categoryOverrides = it.categoryOverrides)) },
            installed = installed,
            labels = labels,
            usage = usage,
            expanded = expanded,
            onExpanded = onExpanded,
            onNewCategory = onNewCategory,
            onDelete = onDeleteCategory,
            sites = definitions.knownSites.sorted(),
            onSiteAssign = { site, to -> onDefinitions(assignSiteCategory(definitions, site, to)) },
            onSiteRemove = onRemoveSite,
            manage = true,
        )
    }
}

@Composable
private fun RecentSiteRow(visit: RecentSite, choices: List<AppCategory>, onPick: (AppCategory) -> Unit) {
    var picking by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(visit.site, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(usageLabel(visit.ms), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Box {
            val label = "${visit.category?.label ?: "Category"} ▾"
            val padding = PaddingValues(horizontal = 12.dp)
            if (visit.category == null) Button(onClick = { picking = true }, shape = MaterialTheme.shapes.medium, contentPadding = padding) { Text(label, maxLines = 1) }
            else OutlinedButton(onClick = { picking = true }, shape = MaterialTheme.shapes.medium, contentPadding = padding, modifier = Modifier.widthIn(max = 130.dp)) {
                Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            DropdownMenu(expanded = picking, onDismissRequest = { picking = false }) {
                choices.forEach { option ->
                    DropdownMenuItem(text = { Text(option.label) }, onClick = { picking = false; onPick(option) })
                }
            }
        }
    }
}
