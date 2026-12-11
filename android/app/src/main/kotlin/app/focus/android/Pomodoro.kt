package app.focus.android

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.focus.core.ClickUpTask
import app.focus.core.FOCUS_MS
import app.focus.core.MIN_GOAL_LENGTH
import app.focus.core.ModeKind
import app.focus.core.breakUntilMs
import app.focus.core.Pomodoro
import app.focus.core.PomodoroPhase
import app.focus.core.PomodoroSummary
import app.focus.core.PomodoroTask
import app.focus.core.activeMode
import app.focus.core.advancePomodoro
import app.focus.core.finishFocus
import app.focus.core.formatCountdown
import app.focus.core.isDueByToday
import app.focus.core.isOverdue
import app.focus.core.isPomodoroActive
import app.focus.core.isStarred
import app.focus.core.isValidToken
import app.focus.core.parseListId
import app.focus.core.parseTaskTitle
import app.focus.core.parseTeamId
import app.focus.core.relativeDue
import app.focus.core.startPomodoro
import app.focus.core.todayEntries
import app.focus.core.todayTotals
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private fun Context.findActivity(): Activity? {
    var current = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}

fun startFocus(context: Context, task: PomodoroTask, mode: String = "", now: Long = System.currentTimeMillis()) {
    savePomodoro(context, startPomodoro(task, now, mode))
    savePomodoroSummary(context, null)
    logEvent(context, "pomodoro started: ${task.name}")
}

private fun recordFocus(context: Context, pomodoro: Pomodoro, now: Long, completed: Boolean) {
    val finish = finishFocus(pomodoro, loadPomodoroLog(context), now, completed, ZoneId.systemDefault())
    savePomodoroLog(context, finish.log)
    savePomodoroSummary(context, finish.summary)
    logEvent(context, "pomodoro focus ${if (completed) "completed" else "stopped"}: ${pomodoro.task.name}")
}

/** Stops the focus (logging what was done) or ends the break; no break follows a stopped focus. */
fun stopFocus(context: Context, now: Long = System.currentTimeMillis()) {
    val pomodoro = loadPomodoro(context) ?: return
    if (pomodoro.phase == PomodoroPhase.FOCUS) {
        recordFocus(context, pomodoro, now, false)
        // Only an allow-only mode ends with the pomodoro: ending a block mode early needs the phone lock.
        val config = loadConfig(context)
        val running = activeMode(config.modes, loadSessionMode(context), now, loadSessionUntil(context))
        if (pomodoro.mode.isNotEmpty() && running?.id == pomodoro.mode && running.kind == ModeKind.ALLOW_ONLY) {
            endSession(context, "pomodoro stopped")
        }
    }
    savePomodoro(context, null)
}

/** Moves a running pomodoro on; returns the phase that just ended, if any. */
fun advanceFocus(context: Context, now: Long): PomodoroPhase? {
    val pomodoro = loadPomodoro(context) ?: return null
    val next = advancePomodoro(pomodoro, now)
    val ended = next.ended ?: return null
    if (ended == PomodoroPhase.FOCUS) recordFocus(context, pomodoro, now, true)
    savePomodoro(context, next.pomodoro)
    return ended
}

private fun lengthLabel(ms: Long): String {
    val minutes = ms / 60_000
    return if (minutes >= 60) "${minutes / 60}h ${minutes % 60}m" else "$minutes min"
}

private fun plural(count: Int, noun: String) = "$count $noun${if (count == 1) "" else "s"}"

private const val NEW_TASK = "new"
private const val SEARCH_DELAY_MS = 400L

@Composable
fun PomodoroTab() {
    val context = LocalContext.current
    val zone = remember { ZoneId.systemDefault() }
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            value = System.currentTimeMillis()
            delay(1000)
        }
    }
    var bump by remember { mutableStateOf(0) }
    var cfg by remember { mutableStateOf(loadClickUp(context)) }
    val pomodoro = loadPomodoro(context).also { bump }
    val summary = loadPomodoroSummary(context)
    val log = loadPomodoroLog(context)
    val config = remember { loadConfig(context) }
    val running = activeMode(config.modes, loadSessionMode(context), now, loadSessionUntil(context))

    if (isPomodoroActive(pomodoro, now) && pomodoro != null) {
        RunningSection(context, pomodoro, summary, cfg, now) { bump++ }
    } else if (summary != null) {
        SummarySection(context, summary, cfg) { bump++ }
    }
    if (!isPomodoroActive(pomodoro, now)) {
        StartSection(context, cfg, running?.name, now, zone) { bump++ }
    }
    val today = todayEntries(log, now, zone)
    if (today.isNotEmpty()) {
        val totals = todayTotals(log, now, zone)
        Section("Today", "${plural(totals.count, "pomodoro")} finished, ${lengthLabel(totals.focusedMs)} focused") {
            val time = DateTimeFormatter.ofPattern("HH:mm")
            today.forEach { entry ->
                Text(
                    "${Instant.ofEpochMilli(entry.startedAt).atZone(zone).format(time)} · ${lengthLabel(entry.focusedMs)}${if (entry.completed) "" else " (stopped)"} · ${entry.taskName.ifEmpty { "No task" }}",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
    var morning by remember { mutableStateOf(loadMorningPromptOn(context)) }
    Section("Morning prompt") {
        ToggleRow("Open this tab each morning", "The first time you pick up your phone after sleep hours end, Focus opens the Pomodoro tab so you can pick the day's first task.", morning) {
            morning = it
            saveMorningPromptOn(context, it)
        }
    }
    ClickUpSection(cfg) { cfg = it; saveClickUp(context, it) }
}

@Composable
private fun RunningSection(context: Context, pomodoro: Pomodoro, summary: PomodoroSummary?, cfg: ClickUpConfig, now: Long, onChanged: () -> Unit) {
    val focus = pomodoro.phase == PomodoroPhase.FOCUS
    val modeName = loadConfig(context).modes.firstOrNull { it.id == pomodoro.mode }?.name
    Section(if (focus) "Focus" else "Break", listOfNotNull(pomodoro.task.name.ifEmpty { null }, modeName?.let { "with $it" }).joinToString(" · ").ifEmpty { null }) {
        Text(
            formatCountdown((pomodoro.until - now).coerceAtLeast(0)),
            style = MaterialTheme.typography.displayLarge,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        if (!focus) Text(
            "Take a real break. Stand up, stretch, drink some water and look away from the screen. Please don't keep working.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (!focus && summary != null) SummaryDetails(context, summary, cfg, onChanged)
        OutlinedButton(onClick = { stopFocus(context); onChanged() }, modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium) {
            Text(if (focus) "Stop" else "End break")
        }
    }
}

@Composable
private fun SummarySection(context: Context, summary: PomodoroSummary, cfg: ClickUpConfig, onChanged: () -> Unit) {
    Section(if (summary.completed) "Pomodoro complete" else "Pomodoro stopped", summary.task.name.ifEmpty { null }) {
        SummaryDetails(context, summary, cfg, onChanged)
        OutlinedButton(onClick = { savePomodoroSummary(context, null); onChanged() }, modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium) {
            Text("Dismiss")
        }
    }
}

@Composable
private fun SummaryDetails(context: Context, summary: PomodoroSummary, cfg: ClickUpConfig, onChanged: () -> Unit) {
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf("") }
    Text(
        "Focused ${lengthLabel(summary.focusedMs)}. Today: ${plural(summary.today.count, "pomodoro")}, ${lengthLabel(summary.today.focusedMs)}.",
        style = MaterialTheme.typography.bodyMedium,
    )
    if (summary.task.id.isNotEmpty() && cfg.ready) {
        if (summary.taskCompleted) {
            Text("Task marked complete in ClickUp.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
        } else {
            Button(
                onClick = {
                    scope.launch {
                        error = ""
                        runCatching { withContext(Dispatchers.IO) { ClickUpClient(cfg.token, cfg.teamId, cfg.listId).completeTask(summary.task.id) } }
                            .onSuccess { savePomodoroSummary(context, summary.copy(taskCompleted = true)); onChanged() }
                            .onFailure { error = "Couldn't complete the task in ClickUp." }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
            ) { Text("Mark task complete") }
        }
    }
    if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun StartSection(context: Context, cfg: ClickUpConfig, blockedBy: String?, now: Long, zone: ZoneId, onStarted: () -> Unit) {
    val scope = rememberCoroutineScope()
    var goal by rememberSaveable { mutableStateOf("") }
    var selection by rememberSaveable { mutableStateOf<String?>(null) }
    var tasks by remember { mutableStateOf(emptyList<ClickUpTask>()) }
    var loading by remember { mutableStateOf(false) }
    var starting by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var refresh by remember { mutableStateOf(0) }
    val client = remember(cfg) { ClickUpClient(cfg.token, cfg.teamId, cfg.listId) }
    val modes = remember { loadConfig(context).modes }
    var modeChoice by rememberSaveable { mutableStateOf("") }
    val parsed = parseTaskTitle(goal)
    val goalValid = parsed.name.length >= MIN_GOAL_LENGTH
    val canCreate = cfg.ready && cfg.listId.isNotEmpty()

    LaunchedEffect(goal, cfg, refresh) {
        if (!cfg.ready) {
            tasks = emptyList()
            return@LaunchedEffect
        }
        if (goal.isNotEmpty()) delay(SEARCH_DELAY_MS)
        loading = true
        runCatching { withContext(Dispatchers.IO) { client.search(goal, System.currentTimeMillis(), zone) } }
            .onSuccess { tasks = it; error = "" }
            .onFailure { tasks = emptyList(); error = "Couldn't load your ClickUp tasks. Check the token and workspace below." }
        loading = false
    }

    val chosen = if (selection == NEW_TASK) null else tasks.firstOrNull { it.id == (selection ?: tasks.firstOrNull()?.id) }
    val creating = chosen == null && goalValid && canCreate
    val canStart = blockedBy == null && !starting && (chosen != null || goalValid)
    LaunchedEffect(chosen?.id) { chosen?.let { modeChoice = loadTaskMode(context, it.id) } }
    val mode = modes.firstOrNull { it.id == modeChoice }

    Section("Pomodoro", "25 minutes of focus, then a 5-minute break. Apps held back by your modes stay closed while you focus.") {
        if (blockedBy != null) {
            Text("$blockedBy is running. Finish it before starting a pomodoro.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        }
        OutlinedTextField(
            value = goal,
            onValueChange = { goal = it; selection = null },
            label = { Text(if (cfg.ready) "Goal (add #tags for a new task)" else "What will you work on?") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        if (cfg.ready) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    when {
                        loading -> "Loading tasks…"
                        goalValid && tasks.isEmpty() -> "No matching tasks."
                        goalValid -> "Matching tasks assigned to you"
                        tasks.isEmpty() -> "Nothing due today. Write a goal to find or create a task."
                        else -> "Due today and overdue"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { client.refresh(); refresh++ }) { Text("Refresh") }
            }
            val picked = chosen
            tasks.forEach { task ->
                val here = picked?.id == task.id
                TaskRow(
                    selected = here,
                    title = task.name,
                    detail = taskDetail(task, now, zone),
                    onSelect = { selection = task.id },
                ) {
                    val change = { block: () -> Unit ->
                        scope.launch {
                            error = ""
                            runCatching { withContext(Dispatchers.IO) { block() } }
                                .onSuccess { client.refresh(); refresh++ }
                                .onFailure { error = "ClickUp didn't accept that change." }
                        }
                        Unit
                    }
                    TextButton(onClick = { change { client.completeTask(task.id) } }) { Text("Done") }
                    if (isDueByToday(task.due, now, zone)) TextButton(onClick = { change { client.postponeTask(task.id, System.currentTimeMillis(), zone) } }) { Text("Tomorrow") }
                    TextButton(onClick = { change { client.setStarred(task.id, !isStarred(task)) } }) { Text(if (isStarred(task)) "Unstar" else "Star") }
                    if (task.url.isNotEmpty()) {
                        TextButton(onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(task.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }) { Text("Open") }
                    }
                }
            }
            if (goalValid && canCreate && tasks.none { it.name.trim().equals(parsed.name, ignoreCase = true) }) {
                TaskRow(
                    selected = selection == NEW_TASK || (chosen == null),
                    title = "Create “${parsed.name}”",
                    detail = "New task, due today" + parsed.tags.joinToString("") { " #$it" },
                    onSelect = { selection = NEW_TASK },
                )
            }
            if (goalValid && !canCreate) {
                Text("Set a list in the ClickUp section below to create tasks from here. This pomodoro will use your goal as its name.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (modes.isNotEmpty()) {
            Text("Mode for this pomodoro (optional)", style = MaterialTheme.typography.labelLarge)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = mode == null, onClick = { modeChoice = "" }, label = { Text("None") })
                modes.forEach { option ->
                    FilterChip(selected = mode?.id == option.id, onClick = { modeChoice = option.id }, label = { Text(option.name) })
                }
            }
            if (mode != null) {
                Text(
                    if (mode.kind == ModeKind.ALLOW_ONLY) "${mode.name} runs for the 25 minutes: only its apps and sites open. Starting it asks for your phone lock."
                    else "${mode.name} runs for the 25 minutes: its apps and sites are blocked.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        val begin = {
            scope.launch {
                starting = true
                error = ""
                val result = runCatching {
                    withContext(Dispatchers.IO) {
                        when {
                            chosen != null -> PomodoroTask(chosen.id, chosen.name)
                            creating -> client.createTask(goal, System.currentTimeMillis(), zone).let { PomodoroTask(it.id, it.name) }
                            else -> PomodoroTask("", parsed.name)
                        }
                    }
                }
                result.onSuccess { task ->
                    startFocus(context, task, mode?.id.orEmpty())
                    if (mode != null) beginSession(context, mode, (FOCUS_MS / 60_000).toInt())
                    if (task.id.isNotEmpty()) saveTaskMode(context, task.id, mode?.id.orEmpty())
                    goal = ""
                    selection = null
                    onStarted()
                }.onFailure { error = "Couldn't create the task in ClickUp. Check the token and list below." }
                starting = false
            }
            Unit
        }
        BigButton(if (creating) "Create and start" else "Start", {
            val gate = mode
            if (gate == null || gate.kind != ModeKind.ALLOW_ONLY) return@BigButton begin()
            val gateIds = loadConfig(context).modes.filter { it.kind == ModeKind.ALLOW_ONLY }.map { it.id }.toSet()
            val activity = context.findActivity()
            when {
                breakUntilMs(loadHistory(context), gateIds) > System.currentTimeMillis() -> error = "Take your break first."
                !authAvailable(context) || activity == null -> error = "Set up a screen lock or fingerprint in Android settings first."
                else -> confirmWithPhoneLock(activity, "Start ${gate.name}", "Pomodoro, 25 min") { ok ->
                    if (ok) begin() else error = "Not confirmed."
                }
            }
        }, enabled = canStart)
    }
}

private fun taskDetail(task: ClickUpTask, now: Long, zone: ZoneId): String {
    val parts = listOfNotNull(
        task.due?.let { relativeDue(it, now, zone) + if (isOverdue(it, now, zone)) " (overdue)" else "" },
        task.list.takeIf { it.isNotEmpty() },
        task.status.takeIf { it.isNotEmpty() },
    )
    return parts.joinToString(" · ") + task.tags.joinToString("") { " #$it" }
}

@Composable
private fun TaskRow(selected: Boolean, title: String, detail: String, onSelect: () -> Unit, actions: @Composable RowScope.() -> Unit = {}) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onSelect)) {
        Row(verticalAlignment = Alignment.Top) {
            RadioButton(selected = selected, onClick = onSelect)
            Column(Modifier.weight(1f).padding(top = 12.dp)) {
                Text(title, style = MaterialTheme.typography.bodyLarge)
                if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (selected) Row(Modifier.padding(start = 48.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), content = actions)
    }
}

@Composable
private fun ClickUpSection(saved: ClickUpConfig, onSaved: (ClickUpConfig) -> Unit) {
    var token by remember { mutableStateOf(saved.token) }
    var team by remember { mutableStateOf(saved.teamId) }
    var list by remember { mutableStateOf(saved.listId) }
    var message by remember { mutableStateOf("") }
    var failed by remember { mutableStateOf(false) }
    Section(
        "ClickUp (optional)",
        if (saved.ready) "Connected. Your pomodoro tasks come from ClickUp." else "Pick tasks assigned to you and create new ones. Without it, a pomodoro just uses the goal you type.",
    ) {
        OutlinedTextField(token, { token = it.trim() }, label = { Text("API token (starts with pk_)") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
        OutlinedTextField(team, { team = it }, label = { Text("Workspace ID or link") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(list, { list = it }, label = { Text("List for new tasks (ID or link)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        if (message.isNotEmpty()) {
            Text(message, color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium)
        }
        Button(
            onClick = {
                val teamId = parseTeamId(team)
                val listId = parseListId(list)
                when {
                    token.isEmpty() -> {
                        onSaved(ClickUpConfig())
                        team = ""
                        list = ""
                        failed = false
                        message = "ClickUp disconnected."
                    }
                    !isValidToken(token) -> { failed = true; message = "That doesn't look like a ClickUp token. It starts with pk_." }
                    teamId == null -> { failed = true; message = "Paste your workspace ID or a link to it from ClickUp." }
                    list.isNotBlank() && listId == null -> { failed = true; message = "Couldn't read that list. Paste its ID or a link to it." }
                    else -> {
                        team = teamId
                        list = listId.orEmpty()
                        onSaved(ClickUpConfig(token, teamId, listId.orEmpty()))
                        failed = false
                        message = "Saved."
                    }
                }
            },
            shape = MaterialTheme.shapes.medium,
        ) { Text("Save") }
    }
}
