package app.focus.android

import android.Manifest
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.focus.core.AppCategory
import app.focus.core.CheckResult
import app.focus.core.Config
import app.focus.core.Schedule
import app.focus.core.blockedPackages
import app.focus.core.checkPasscode
import app.focus.core.createPasscodeRecord
import app.focus.core.needsApproval
import app.focus.core.settingsErrors
import java.util.UUID

class MainActivity : ComponentActivity() {
    private var usageGranted by mutableStateOf(false)
    private var overlayGranted by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 0)
        val installed = launchableApps(this)
        val apps = installed.map { it.packageName to appLabel(this, it.packageName) }.sortedBy { it.second.lowercase() }
        val categoryCounts = AppCategory.entries.associateWith { category -> installed.count { it.category == category } }
        val uncategorised = installed.count { it.category == null }
        setContent {
            MaterialTheme {
                SettingsScreen(
                    usageGranted = usageGranted,
                    overlayGranted = overlayGranted,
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
        EnforcementService.start(this)
    }

    private fun copyLog() {
        val report = logReport(this)
        getSystemService(android.content.ClipboardManager::class.java)
            .setPrimaryClip(android.content.ClipData.newPlainText("Focus log", report))
        android.widget.Toast.makeText(this, "Copied ${report.lines().size} lines", android.widget.Toast.LENGTH_SHORT).show()
    }

    private fun save(form: Form): List<String> {
        val before = loadConfig(this)
        val errors = settingsErrors(form.schedule, form.newPasscode, form.confirmPasscode, before.passcode != null)
        if (errors.isNotEmpty()) return errors
        val after = Config(
            schedule = form.schedule,
            passcode = if (form.newPasscode.isEmpty()) before.passcode else createPasscodeRecord(form.newPasscode, UUID.randomUUID().toString()),
            entertainment = form.entertainmentOver(before),
            extraAllowed = form.extraAllowed,
        )
        if (needsApproval(before, after)) {
            val state = loadLockState(this)
            val result = checkPasscode(before.passcode, form.currentPasscode, state.attempts, System.currentTimeMillis())
            saveLockState(this, state.copy(attempts = result.attempts))
            when (result) {
                is CheckResult.Ok -> Unit
                is CheckResult.Wrong -> return listOf("Loosening settings needs your current passcode. ${result.attemptsLeft} tries left.")
                is CheckResult.LockedOut -> return listOf("Too many tries. Try again in a minute.")
            }
        }
        saveConfig(this, after)
        logEvent(this, "settings saved: categories=${after.entertainment.categories} alwaysBlocked=${after.entertainment.alwaysBlocked.size}")
        EnforcementService.start(this)
        return emptyList()
    }
}

data class Form(
    val schedule: Schedule,
    val categories: Set<AppCategory>,
    val extraAllowed: Set<String>,
    val alwaysBlocked: Set<String>,
    val newPasscode: String,
    val confirmPasscode: String,
    val currentPasscode: String,
) {
    fun entertainmentOver(before: Config) = before.entertainment.copy(categories = categories, alwaysBlocked = alwaysBlocked)
}

@Composable
fun SettingsScreen(
    usageGranted: Boolean,
    overlayGranted: Boolean,
    onCopyLog: () -> Unit,
    onClearLog: () -> Unit,
    apps: List<Pair<String, String>>,
    categoryCounts: Map<AppCategory, Int>,
    uncategorised: Int,
    onGrantUsage: () -> Unit,
    onGrantOverlay: () -> Unit,
    onSave: (Form) -> List<String>,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val saved = remember { loadConfig(context) }
    var start by remember { mutableStateOf(saved.schedule.start) }
    var end by remember { mutableStateOf(saved.schedule.end) }
    var categories by remember { mutableStateOf(saved.entertainment.categories) }
    var extraAllowed by remember { mutableStateOf(saved.extraAllowed) }
    var alwaysBlocked by remember { mutableStateOf(saved.entertainment.alwaysBlocked) }
    var pickingBlocked by remember { mutableStateOf(false) }
    var newPasscode by remember { mutableStateOf("") }
    var confirmPasscode by remember { mutableStateOf("") }
    var currentPasscode by remember { mutableStateOf("") }
    var errors by remember { mutableStateOf(emptyList<String>()) }
    var status by remember { mutableStateOf("") }
    var picking by remember { mutableStateOf(false) }

    Column(
        Modifier.padding(24.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Focus", style = MaterialTheme.typography.headlineMedium)

        Text("Sleep hours", style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(start, { start = it }, label = { Text("Start") }, singleLine = true, modifier = Modifier.weight(1f))
            OutlinedTextField(end, { end = it }, label = { Text("End") }, singleLine = true, modifier = Modifier.weight(1f))
        }
        Text("Phone, messages, contacts and clock apps stay available while locked.")
        OutlinedButton(onClick = { picking = true }) { Text("Also always allow (${extraAllowed.size})") }

        Text("Entertainment mode", style = MaterialTheme.typography.titleMedium)
        Text("Blocked app categories. Opening one asks how long you want. Changes apply after Save.")
        Text("Blocking ${blockedPackages(launchableApps(context), saved.entertainment, essentialApps(context) + saved.extraAllowed).size} apps now (saved settings)")
        AppCategory.entries.forEach { category ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(
                    checked = category in categories,
                    onCheckedChange = { categories = if (it) categories + category else categories - category },
                )
                Text("${category.label} (${categoryCounts[category] ?: 0} apps)")
            }
        }
        OutlinedButton(onClick = { pickingBlocked = true }) { Text("Also block these apps (${alwaysBlocked.size})") }
        if (uncategorised > 0) Text("$uncategorised apps report no category; add them above to block them.")

        Text("Passcode", style = MaterialTheme.typography.titleMedium)
        PasscodeField(if (saved.passcode == null) "Passcode (4 digits)" else "New passcode (leave blank to keep)", newPasscode) { newPasscode = it }
        PasscodeField("Confirm passcode", confirmPasscode) { confirmPasscode = it }
        if (saved.passcode != null) {
            PasscodeField("Current passcode (needed to loosen settings)", currentPasscode) { currentPasscode = it }
        }
        errors.forEach { Text(it, color = MaterialTheme.colorScheme.error) }
        if (status.isNotEmpty()) Text(status)
        Button(onClick = {
            errors = onSave(Form(Schedule(start, end), categories, extraAllowed, alwaysBlocked, newPasscode, confirmPasscode, currentPasscode))
            status = if (errors.isEmpty()) "Saved" else ""
            if (errors.isEmpty()) {
                newPasscode = ""
                confirmPasscode = ""
                currentPasscode = ""
            }
        }) { Text("Save") }

        Text("Permissions", style = MaterialTheme.typography.titleMedium)
        Text("Troubleshooting", style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = onCopyLog) { Text("Copy log") }
            OutlinedButton(onClick = onClearLog) { Text("Clear log") }
        }
        if (!usageGranted) Button(onClick = onGrantUsage) { Text("Allow usage access") } else Text("Usage access: granted")
        if (!overlayGranted) Button(onClick = onGrantOverlay) { Text("Allow display over other apps") } else Text("Display over other apps: granted")
    }

    if (picking) AppPicker("Always allowed apps", apps, extraAllowed, { extraAllowed = it }) { picking = false }
    if (pickingBlocked) AppPicker("Also block these apps", apps, alwaysBlocked, { alwaysBlocked = it }) { pickingBlocked = false }
}

@Composable
private fun AppPicker(title: String, apps: List<Pair<String, String>>, selected: Set<String>, onChange: (Set<String>) -> Unit, onDone: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDone,
        confirmButton = { TextButton(onClick = onDone) { Text("Done") } },
        title = { Text(title) },
        text = {
            LazyColumn {
                items(apps) { (pkg, label) ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = pkg in selected, onCheckedChange = { onChange(if (it) selected + pkg else selected - pkg) })
                        Text(label)
                    }
                }
            }
        },
    )
}

@Composable
private fun PasscodeField(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = { onChange(it.filter(Char::isDigit).take(4)) },
        label = { Text(label) },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
        modifier = Modifier.fillMaxWidth(),
    )
}
