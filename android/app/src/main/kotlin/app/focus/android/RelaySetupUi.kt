package app.focus.android

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.focus.core.OpenInvite
import app.focus.core.RelayDevice
import app.focus.core.SetupProblem
import app.focus.core.deviceDetail
import app.focus.core.deviceTitle
import app.focus.core.mailboxState
import kotlinx.coroutines.delay

private const val GUIDE_URL = "https://github.com/rosinghal/focus/blob/main/docs/codes.md#set-up-a-relay"
private const val DEVICES_EVERY_MS = 10_000L
private const val COPIED_FOR_MS = 2_000L
private const val NO_ANSWER = "Couldn't reach the relay. Try again."
private const val NO_MAILBOXES = "The relay didn't send the list. Trying again. It may still be updating itself, which can take 6 hours."

/** Runs [then] after the phone's own lock; without one, says so instead. */
internal fun withPhoneLock(context: Context, title: String, detail: String, onError: (String) -> Unit, then: () -> Unit) {
    // Inside a dialog the context is wrapped.
    val activity = generateSequence(context) { (it as? ContextWrapper)?.baseContext }.firstNotNullOfOrNull { it as? Activity }
    if (activity == null || !authAvailable(context)) return onError("Set up a screen lock or fingerprint in Android settings first.")
    confirmWithPhoneLock(activity, title, detail) { ok -> if (ok) then() }
}

@Composable
private fun PlainCard(content: @Composable ColumnScope.() -> Unit) =
    Card(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp), content = content)
    }

@Composable
private fun Field(label: String, value: String, onChange: (String) -> Unit, hint: String? = null, secret: Boolean = false, capitals: Boolean = false) = OutlinedTextField(
    value = value,
    onValueChange = onChange,
    label = { Text(label) },
    supportingText = hint?.let { { Text(it) } },
    singleLine = true,
    visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
    keyboardOptions = KeyboardOptions(
        capitalization = if (capitals) KeyboardCapitalization.Characters else KeyboardCapitalization.None,
        autoCorrectEnabled = false,
        // A password keyboard doesn't learn what is typed.
        keyboardType = if (secret || capitals) KeyboardType.Password else KeyboardType.Uri,
    ),
    shape = MaterialTheme.shapes.medium,
    modifier = Modifier.fillMaxWidth(),
)

@Composable
fun ConnectPage(onClose: () -> Unit, onConnected: () -> Unit) = FullScreenModal("Connect to your relay", { if (!CodesHub.settingUp) onClose() }, action = "Cancel", secret = true) {
    val context = LocalContext.current
    var address by rememberSaveable { mutableStateOf("") }
    // Not saved with the screen: Android would write it to disk.
    var setupKey by remember { mutableStateOf("") }
    var passphrase by remember { mutableStateOf("") }
    var alreadySetUp by remember { mutableStateOf(false) }
    var startingOver by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val body = MaterialTheme.typography.bodyMedium
    val hint = MaterialTheme.colorScheme.onSurfaceVariant

    fun connect(replace: Boolean = false) {
        error = ""
        CodesHub.setUp(context, address, setupKey, if (replace) "" else passphrase, replace) { problem ->
            when {
                problem == null -> onConnected()
                problem == SetupProblem.ALREADY_SET_UP && !alreadySetUp -> alreadySetUp = true
                else -> error = problem.text
            }
        }
    }

    Field("Relay address", address, { address = it; alreadySetUp = false; passphrase = "" })
    Field("Setup key", setupKey, { setupKey = it }, "Printed when the relay was installed. Used once, then forgotten.", secret = true)
    if (alreadySetUp) {
        Section("This relay is already set up", "Enter its recovery passphrase to add this phone.") {
            Field("Recovery passphrase", passphrase, { passphrase = it }, "16 letters and numbers", capitals = true)
        }
    }
    Text(
        "Everyone connected to this relay sees the codes that arrive on this phone, including bank codes. Only use one that you or someone you trust runs.",
        style = body, color = hint,
    )
    if (error.isNotEmpty()) Text(error, style = body, color = MaterialTheme.colorScheme.error)
    BigButton(if (CodesHub.settingUp) "Connecting…" else "Connect", { connect() }, enabled = !CodesHub.settingUp && address.isNotBlank() && setupKey.isNotBlank())
    if (alreadySetUp) {
        TextButton(onClick = { startingOver = true }, enabled = !CodesHub.settingUp, modifier = Modifier.fillMaxWidth().height(48.dp)) {
            Text("I lost it, start over", color = MaterialTheme.colorScheme.error)
        }
    } else {
        TextButton(onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(GUIDE_URL))) }, modifier = Modifier.fillMaxWidth().height(48.dp)) {
            Text("How to set up a relay")
        }
    }

    if (startingOver) {
        AlertDialog(
            onDismissRequest = { startingOver = false },
            title = { Text("Start over on this relay?") },
            text = { Text("Focus makes new keys and a new passphrase. Every device connected now stops working with it and has to be added again.") },
            confirmButton = { TextButton(onClick = { startingOver = false; connect(replace = true) }) { Text("Start over", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { startingOver = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun CopyButton(text: String, label: String, value: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (!copied) return@LaunchedEffect
        delay(COPIED_FOR_MS)
        copied = false
    }
    OutlinedButton(onClick = { copySecret(context, label, value); copied = true }, shape = MaterialTheme.shapes.medium, modifier = modifier.height(48.dp)) {
        Text(if (copied) "Copied" else text)
    }
}

@Composable
fun PassphrasePage(passphrase: String, isNew: Boolean, onClose: () -> Unit) =
    FullScreenModal(if (isNew) "Save this passphrase" else "Recovery passphrase", onClose, action = if (isNew) "Later" else "Done", secret = true) {
        val body = MaterialTheme.typography.bodyMedium
        val hint = MaterialTheme.colorScheme.onSurfaceVariant
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        // Coming back to Focus asks for the phone lock again.
        DisposableEffect(lifecycle) {
            val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP && !isNew) onClose() }
            lifecycle.addObserver(observer)
            onDispose { lifecycle.removeObserver(observer) }
        }
        Text("It reconnects your codes if you lose this phone. Nobody can reset it, not even the relay.", style = MaterialTheme.typography.bodyLarge)
        PlainCard {
            Text(
                passphrase.uppercase().filter(Char::isLetterOrDigit).chunked(4).chunked(2).joinToString("\n") { it.joinToString("-") },
                style = TextStyle(fontSize = 26.sp, lineHeight = 38.sp, fontWeight = FontWeight.Medium, letterSpacing = 1.sp, fontFeatureSettings = "tnum"),
                textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(),
            )
            CopyButton("Copy passphrase", "Recovery passphrase", passphrase, Modifier.fillMaxWidth())
        }
        Text(
            "Keep it in a password manager." + if (isNew) " You can see it again later under Codes, after your fingerprint or PIN." else "",
            style = body, color = hint,
        )
        if (isNew) {
            BigButton("I saved it", onClose)
            if (!canReadTexts(LocalContext.current)) {
                Text("Next, Android asks to let Focus read texts, so codes sent to this phone can be shared.", style = body, color = hint)
            }
        }
    }

@Composable
fun DevicesPage(self: String, onClose: () -> Unit) = FullScreenModal("Devices", onClose) {
    val context = LocalContext.current
    val body = MaterialTheme.typography.bodyMedium
    val hint = MaterialTheme.colorScheme.onSurfaceVariant
    var message by remember { mutableStateOf("") }
    var removing by remember { mutableStateOf<RelayDevice?>(null) }
    var inviting by remember { mutableStateOf(false) }
    var invite by remember { mutableStateOf<Pair<OpenInvite, String>?>(null) }
    var unreachable by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) {
            CodesHub.refreshDevices(context) { unreachable = !it }
            delay(DEVICES_EVERY_MS)
        }
    }

    Text("Everyone here sees every code that arrives, from every phone and mailbox.", style = body, color = hint)
    val devices = CodesHub.devices
    PlainCard {
        if (devices == null) Text(if (unreachable) NO_ANSWER else "Loading…", style = body, color = hint)
        devices.orEmpty().sortedByDescending { it.id == self }.forEach { device ->
            DeviceRow(
                if (device.id == self) "This phone" else deviceTitle(device),
                deviceDetail(device, CodesHub.invites.any { it.id == device.id }, System.currentTimeMillis()),
                onRemove = { removing = device }.takeIf { device.id != self },
            )
        }
    }
    Section("Add a Mac", "Yours, or someone you share codes with. It can then add iPhones, more Android phones and email.") {
        OutlinedButton(
            onClick = {
                withPhoneLock(context, "Make an invite", "Whoever uses it can read your codes", { message = it }) {
                    message = ""
                    inviting = true
                    CodesHub.inviteMac(context) { made, text ->
                        inviting = false
                        if (made == null) message = NO_ANSWER else invite = made to text
                    }
                }
            },
            enabled = !inviting, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth().height(48.dp),
        ) { Text(if (inviting) "Making it…" else "Make an invite") }
    }
    if (message.isNotEmpty()) Text(message, style = body, color = MaterialTheme.colorScheme.error)
    Text("Adding or removing a device asks for your fingerprint or PIN.", style = body, color = hint)

    removing?.let { device ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Remove ${deviceTitle(device)}?") },
            text = { Text("It stops sending codes here and stops seeing new ones.") },
            confirmButton = {
                TextButton(onClick = {
                    removing = null
                    withPhoneLock(context, "Remove ${deviceTitle(device)}", "It stops seeing your codes", { message = it }) {
                        CodesHub.removeDevice(context, device.id) { removed -> message = if (removed) "" else "Couldn't reach the relay, so that device is still connected. Try again." }
                    }
                }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancel") } },
        )
    }
    invite?.let { (made, text) -> InvitePage(made, text) { invite = null } }
}

@Composable
fun MailboxesPage(onClose: () -> Unit) = FullScreenModal("Email accounts", onClose) {
    val context = LocalContext.current
    val body = MaterialTheme.typography.bodyMedium
    val hint = MaterialTheme.colorScheme.onSurfaceVariant
    var unreachable by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) {
            CodesHub.refreshMailboxes(context) { unreachable = !it }
            delay(DEVICES_EVERY_MS)
        }
    }

    Text("The relay looks for sign-in codes in new mail here. Everyone connected sees this list and the codes.", style = body, color = hint)
    val mailboxes = CodesHub.mailboxes
    PlainCard {
        when {
            mailboxes == null -> Text(if (unreachable) NO_MAILBOXES else "Loading…", style = body, color = hint)
            mailboxes.isEmpty() -> Text("None yet.", style = body, color = hint)
            else -> mailboxes.forEach { DeviceRow(it.address, mailboxState(it), onRemove = null) }
        }
    }
    Text("Add or remove accounts in Focus on a Mac, under Settings › Codes. Accounts that a Mac reads by itself aren't listed here.", style = body, color = hint)
}

@Composable
private fun DeviceRow(title: String, state: String, onRemove: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(state, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (onRemove != null) OutlinedButton(onClick = onRemove, shape = MaterialTheme.shapes.medium) { Text("Remove") }
    }
}

@Composable
private fun InvitePage(invite: OpenInvite, text: String, onClose: () -> Unit) = FullScreenModal("Invite for a Mac", onClose) {
    val context = LocalContext.current
    Section("1. Send it to the Mac", "Message or email it to yourself. Until it's used, anyone who has it can read your codes.") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = { context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Send the invite")) },
                shape = MaterialTheme.shapes.medium, modifier = Modifier.weight(1f).height(48.dp),
            ) { Text("Share…") }
            CopyButton("Copy", "Focus invite", text, Modifier.weight(1f))
        }
    }
    Section("2. Paste it in Focus on the Mac", "Settings › Codes › Connect… › I have an invite.") {}
    // The device list behind this page keeps checking, and drops the invite once a Mac has used it.
    val expired = System.currentTimeMillis() >= invite.until
    val waiting = CodesHub.invites.any { it.id == invite.id }
    Text(
        when {
            waiting && !expired -> "Waiting for the Mac…"
            expired -> "This invite ran out. Make a new one."
            else -> "The invite was used ✓"
        },
        style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium,
    )
    val detail = when {
        expired -> ""
        waiting -> "It works once, within an hour. You can close this screen."
        else -> "If that wasn't your Mac, remove it under Devices now."
    }
    if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
