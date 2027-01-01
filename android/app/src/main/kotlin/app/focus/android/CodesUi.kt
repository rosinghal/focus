package app.focus.android

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.focus.core.CodeSource
import app.focus.core.RelayConnection
import app.focus.core.SharedCode
import app.focus.core.codeAge
import app.focus.core.formatCode
import app.focus.core.mailboxSummary
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import kotlinx.coroutines.delay

const val EXTRA_CODES = "codes"
private const val AGE_TICK_MS = 10_000L
private const val COPIED_MS = 2_000L

/** Set by the notification to open the list of codes in settings. */
object CodesRequest {
    var open by mutableStateOf(false)
}

@Composable
private fun rememberCodes(): Pair<List<SharedCode>, Long> {
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            CodesHub.refresh()
            now = System.currentTimeMillis()
            delay(AGE_TICK_MS)
        }
    }
    val codes = CodesHub.codes
    return codes to maxOf(now, codes.firstOrNull()?.lastAt ?: 0)
}

@Composable
private fun rememberCopy(code: String): Pair<Boolean, () -> Unit> {
    val context = LocalContext.current
    var copied by remember(code) { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (!copied) return@LaunchedEffect
        delay(COPIED_MS)
        copied = false
    }
    return copied to { copyCode(context, code); copied = true }
}

/** The newest code, shown under the clock on both the home and the sleep screen. Tapping it lists the rest. */
@Composable
fun CodeChip(modifier: Modifier = Modifier) {
    val (codes, now) = rememberCodes()
    var listing by remember { mutableStateOf(false) }
    if (listing) CodesPage({ listing = false })
    val code = codes.firstOrNull()
    if (!CodesHub.onHome || code == null) return
    val (copied, copy) = rememberCopy(code.code)
    Row(
        modifier.padding(top = 16.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.08f)).clickable(onClickLabel = "Show all codes") { listing = true }
            .padding(start = 20.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column(Modifier.weight(1f, fill = false)) {
            Text(formatCode(code.code), style = digits(22), maxLines = 1)
            val more = if (codes.count { !it.replaced } > 1) " · ${codes.count { !it.replaced } - 1} more" else ""
            Text(
                listOf(code.from, codeAge(code, now)).filter { it.isNotEmpty() }.joinToString(" · ") + more,
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Button(onClick = copy, modifier = Modifier.height(48.dp), shape = CircleShape) { Text(if (copied) "Copied" else "Copy") }
    }
}

private fun digits(size: Int) = TextStyle(fontSize = size.sp, fontFeatureSettings = "tnum")

@Composable
fun CodesPage(onDone: () -> Unit, onSetup: (() -> Unit)? = null) = FullScreenModal("Codes", onDone) {
    val (codes, now) = rememberCodes()
    val hint = MaterialTheme.colorScheme.onSurfaceVariant
    Text("Codes disappear 10 minutes after they arrive.", style = MaterialTheme.typography.bodyMedium, color = hint)
    codes.forEach { CodeRow(it, now) }
    if (codes.isEmpty()) Text("No codes right now.", modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp), textAlign = TextAlign.Center)
    if (onSetup != null) {
        TextButton(onClick = onSetup, modifier = Modifier.fillMaxWidth()) { Text("Missing one? Check where codes come from") }
    }
}

@Composable
private fun CodeRow(code: SharedCode, now: Long) {
    val hint = MaterialTheme.colorScheme.onSurfaceVariant
    val (copied, copy) = rememberCopy(code.code)
    val sources = code.sources.joinToString { if (it == CodeSource.ANDROID && CodesHub.isOwn(code)) "This phone" else it.label }
    Card(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text(
                    formatCode(code.code), style = digits(26),
                    color = if (code.replaced) hint else MaterialTheme.colorScheme.onSurface,
                    textDecoration = if (code.replaced) TextDecoration.LineThrough else null,
                )
                if (code.from.isNotEmpty()) Text(code.from, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text("$sources · ${codeAge(code, now)}", style = MaterialTheme.typography.bodyMedium, color = hint)
            }
            if (code.replaced) Text("Replaced", style = MaterialTheme.typography.bodyMedium, color = hint)
            else OutlinedButton(onClick = copy) { Text(if (copied) "Copied" else "Copy") }
        }
    }
}

private fun scan(context: Context, onText: (String) -> Unit, onFail: () -> Unit) {
    val options = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).enableAutoZoom().build()
    GmsBarcodeScanning.getClient(context, options).startScan()
        .addOnSuccessListener { it.rawValue?.let(onText) ?: onFail() }
        .addOnFailureListener { onFail() }
}

internal fun host(connection: RelayConnection) = Uri.parse(connection.url).host.orEmpty()

@Composable
fun CodesSection(resumes: Int) {
    val context = LocalContext.current
    val connection = CodesHub.connection
    var pending by remember { mutableStateOf<RelayConnection?>(null) }
    var message by remember { mutableStateOf("") }
    var pasting by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    var unreachable by remember { mutableStateOf(false) }
    var settings by remember { mutableStateOf(loadCodeSettings(context)) }
    var textsAllowed by remember(resumes) { mutableStateOf(canReadTexts(context)) }
    var refused by remember { mutableStateOf(false) }
    val askTexts = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        textsAllowed = granted
        refused = !granted
    }

    fun change(next: CodeSettings) {
        settings = next
        saveCodeSettings(context, next)
    }

    var connecting by remember { mutableStateOf(false) }
    var managing by remember { mutableStateOf(false) }
    var showingMailboxes by remember { mutableStateOf(false) }
    var showingPassphrase by remember { mutableStateOf(false) }

    fun askForTexts() {
        if (!textsAllowed) askTexts.launch(Manifest.permission.RECEIVE_SMS)
    }

    fun read(text: String) = parsePairing(text).onSuccess { pending = it; message = "" }.onFailure { message = it.message.orEmpty() }

    val hint = MaterialTheme.colorScheme.onSurfaceVariant
    val body = MaterialTheme.typography.bodyMedium
    if (connection == null) {
        Section("Codes", "Sign-in codes from your phones, Mac and email, on every device. They pass through your own small server, called a relay.") {
            BigButton("Set up with a relay", { connecting = true; message = "" })
            Text("Is Focus on your Mac already connected? Add this phone from there instead.", style = body, color = hint)
            OutlinedButton(onClick = { scan(context, ::read) { message = "The scanner didn't open or was closed. You can paste the text instead." } }, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth().height(48.dp)) { Text("Scan the code on the Mac") }
            TextButton(onClick = { pasting = true }, modifier = Modifier.fillMaxWidth()) { Text("Paste it as text instead") }
            if (message.isNotEmpty()) Text(message, style = body, color = MaterialTheme.colorScheme.error)
        }
    } else {
        Section(
            when (CodesHub.status) {
                RelayStatus.REMOVED -> "Codes: this phone was removed"
                else -> "Codes: connected"
            },
            when (CodesHub.status) {
                RelayStatus.CONNECTED -> "Through ${host(connection)}. Codes are locked before they leave this phone, and only the devices connected there can open them."
                RelayStatus.OFFLINE -> "Can't reach ${host(connection)} right now. Focus keeps trying."
                RelayStatus.REMOVED -> "Someone removed it on another device. Disconnect, then connect it again."
            },
        ) {
            val manages = connection.passphrase != null && CodesHub.status != RelayStatus.REMOVED
            if (manages) {
                LaunchedEffect(connection) { CodesHub.refreshDevices(context) }
                val others = CodesHub.devices?.count { it.id != connection.deviceId }
                LinkRow("Devices", when (others) {
                    null -> "See, add and remove devices"
                    0 -> "Only this phone so far. Add your Mac."
                    else -> "This phone and $others other${if (others == 1) "" else "s"}"
                }) { managing = true }
                if (CodesHub.oldAccess.isNotEmpty()) Text("Some old devices are still connected from before you started over. Focus keeps trying to remove them.", style = body, color = MaterialTheme.colorScheme.error)
            }
            if (CodesHub.status != RelayStatus.REMOVED) {
                LaunchedEffect(connection, resumes) { CodesHub.refreshMailboxes(context) }
                LinkRow("Email accounts", mailboxSummary(CodesHub.mailboxes)) { showingMailboxes = true }
            }
            ToggleRow("Share codes from this phone", "Reads texts as they arrive and sends only the code and who it's from. Needs the SMS permission.", settings.share && textsAllowed) {
                change(settings.copy(share = it))
                if (it && !textsAllowed) askTexts.launch(Manifest.permission.RECEIVE_SMS)
            }
            if (settings.share && refused && !textsAllowed) {
                Text("Android didn't allow it. In App info, open Permissions › SMS. If it says restricted, tap ⋮ at the top right and allow restricted settings first.", style = body, color = hint)
                OutlinedButton(onClick = { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))) }, shape = MaterialTheme.shapes.medium) { Text("Open App info") }
            }
            ToggleRow("Notify me about codes", "For codes from other devices and email. Codes texted to this phone don't notify twice.", settings.notify) { change(settings.copy(notify = it)) }
            ToggleRow("Show on the home and sleep screens", "A code stays there for 10 minutes.", settings.onHome) { change(settings.copy(onHome = it)) }
            ToggleRow("Copy new codes automatically", "Replaces whatever you copied last.", settings.autoCopy) { change(settings.copy(autoCopy = it)) }
            LinkRow("Recent codes", "The last 10 minutes") { CodesRequest.open = true }
            if (manages) {
                LinkRow("Recovery passphrase", "Shown after your fingerprint or PIN") {
                    withPhoneLock(context, "Show the recovery passphrase", "It opens your codes' keys", { message = it }) { showingPassphrase = true }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    message = "Sending…"
                    CodesHub.sendTest(context) { sent -> message = if (sent) "Test code sent. It should show on every device." else "Couldn't send it. Check your connection." }
                }, shape = MaterialTheme.shapes.medium) { Text("Send a test code") }
                TextButton(onClick = { leaving = true }) { Text("Disconnect") }
            }
            if (message.isNotEmpty()) Text(message, style = body, color = hint)
            Text("Android 17 hides some texts made for autofill (ending like “@site.com #123456”) from apps for 3 hours. They still show in Messages.", style = body, color = hint)
        }
    }

    pending?.let { next ->
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text("Share codes through ${host(next)}?") },
            text = { Text("Everyone connected there sees codes that arrive on this phone, including bank codes, and you see theirs. Only connect to a relay you or someone you trust set up.") },
            confirmButton = {
                TextButton(onClick = {
                    CodesHub.connect(context, next)
                    EnforcementService.start(context)
                    pending = null
                    askForTexts()
                }) { Text("Connect") }
            },
            dismissButton = { TextButton(onClick = { pending = null }) { Text("Cancel") } },
        )
    }
    LaunchedEffect(CodesHub.askForTexts) {
        if (!CodesHub.askForTexts) return@LaunchedEffect
        CodesHub.askForTexts = false
        askForTexts()
    }
    if (connecting) {
        ConnectPage({ connecting = false }) {
            connecting = false
            message = ""
        }
    }
    connection?.passphrase?.let { passphrase ->
        if (CodesHub.passphraseIsNew) PassphrasePage(passphrase, isNew = true) { CodesHub.passphraseIsNew = false; CodesHub.askForTexts = true }
        else if (showingPassphrase) PassphrasePage(passphrase, isNew = false) { showingPassphrase = false }
        if (managing) DevicesPage(connection.deviceId) { managing = false }
    }
    if (showingMailboxes && connection != null) MailboxesPage { showingMailboxes = false }
    if (pasting) {
        var text by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { pasting = false },
            title = { Text("Paste the text from the Mac") },
            text = { OutlinedTextField(value = text, onValueChange = { text = it }, maxLines = 5, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth()) },
            confirmButton = { TextButton(onClick = { pasting = false; read(text) }, enabled = text.isNotBlank()) { Text("Continue") } },
            dismissButton = { TextButton(onClick = { pasting = false }) { Text("Cancel") } },
        )
    }
    if (unreachable) {
        AlertDialog(
            onDismissRequest = { unreachable = false },
            title = { Text("The relay didn't answer") },
            text = {
                val invites = if (CodesHub.invites.isEmpty()) "" else " An invite you made and nobody used keeps working too."
                val old = if (CodesHub.oldAccess.isEmpty()) "" else " So do devices from before you started over."
                Text("This phone is still connected. If you disconnect anyway, its keys keep working on the relay until you remove it on another device.$invites$old")
            },
            confirmButton = { TextButton(onClick = { unreachable = false; CodesHub.disconnect(context, evenIfUnreachable = true) {} }) { Text("Disconnect anyway") } },
            dismissButton = { TextButton(onClick = { unreachable = false }) { Text("Cancel") } },
        )
    }
    if (leaving) {
        AlertDialog(
            onDismissRequest = { leaving = false },
            title = { Text("Disconnect this phone?") },
            text = {
                Text(
                    if (connection?.passphrase == null) "It stops sharing and showing codes. Remove it on the Mac too, so its keys stop working."
                    else "It stops sharing and showing codes. Other devices stay connected. To connect this phone again you need the recovery passphrase and the setup key, or a Mac that's still connected.",
                )
            },
            confirmButton = { TextButton(onClick = {
                    leaving = false
                    message = "Disconnecting…"
                    CodesHub.disconnect(context, evenIfUnreachable = false) { done -> message = ""; unreachable = !done }
                }) { Text("Disconnect") } },
            dismissButton = { TextButton(onClick = { leaving = false }) { Text("Cancel") } },
        )
    }
}
