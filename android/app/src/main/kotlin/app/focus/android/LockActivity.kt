package app.focus.android

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.focus.core.CheckResult
import app.focus.core.LockState
import app.focus.core.PasscodeOutcome
import app.focus.core.formatCountdown
import app.focus.core.graceAvailable
import app.focus.core.grantGrace
import app.focus.core.isConfigured
import app.focus.core.isLockRequired
import app.focus.core.passcodeAvailable
import app.focus.core.passcodeDelayRemainingMs
import app.focus.core.requestPasscode
import app.focus.core.submitPasscode
import kotlinx.coroutines.delay
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class LockActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        setShowWhenLocked(true)
        logEvent(this, "LockActivity shown")
        setContent { ScreenRoot(dark = true) { LockScreen() } }
    }

    @Deprecated("Back must not dismiss the lock")
    override fun onBackPressed() = Unit

    private fun open(intent: Intent) = startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

    @Composable
    private fun LockScreen() {
        val config = remember { loadConfig(this) }
        var state by remember { mutableStateOf(loadLockState(this)) }
        var entering by remember { mutableStateOf(state.passcodeRequestedAt != null) }
        var code by remember { mutableStateOf("") }
        var message by remember { mutableStateOf("") }
        val nowMs by produceState(System.currentTimeMillis()) {
            while (true) {
                value = System.currentTimeMillis()
                delay(500)
            }
        }
        val zone = ZoneId.systemDefault()
        val clock = LocalDateTime.now()
        LaunchedEffect(nowMs) {
            if (!isLockRequired(clock, zone, config.schedule, loadLockState(this@LockActivity), isConfigured(config))) finish()
        }

        fun update(next: LockState) {
            state = next
            saveLockState(this, next)
        }

        fun submit(input: String) {
            when (val outcome = submitPasscode(state, config.passcode, input, nowMs)) {
                is PasscodeOutcome.Unlocked -> {
                    update(outcome.state)
                    finish()
                }
                is PasscodeOutcome.TooSoon -> message = "Wait ${formatCountdown(outcome.waitMs)}"
                is PasscodeOutcome.Rejected -> {
                    update(outcome.state)
                    message = when (val r = outcome.result) {
                        is CheckResult.LockedOut -> "Too many tries. Wait ${formatCountdown(r.waitMs)}"
                        is CheckResult.Wrong -> "Wrong passcode. ${r.attemptsLeft} tries left"
                        is CheckResult.Ok -> ""
                    }
                    code = ""
                }
            }
        }

        val delayMs = passcodeDelayRemainingMs(state.passcodeRequestedAt, nowMs)
        Column(Modifier.fillMaxSize().padding(horizontal = 28.dp, vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.weight(0.6f))
            Text("SLEEP HOURS", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            Text(clock.format(DateTimeFormatter.ofPattern("HH:mm")), style = MaterialTheme.typography.displayLarge)
            Text("Locked until ${config.schedule.end}", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.weight(0.6f))

            when {
                !entering -> {
                    if (graceAvailable(clock, zone, config.schedule, state)) {
                        BigButton("One More Minute", {
                            update(grantGrace(state, nowMs))
                            finish()
                        })
                    }
                    if (passcodeAvailable(clock, zone, config.schedule, state)) {
                        Spacer(Modifier.height(12.dp))
                        OutlineBigButton("Enter passcode", {
                            update(requestPasscode(state, nowMs))
                            entering = true
                        })
                    }
                }
                delayMs > 0 -> {
                    Text(formatCountdown(delayMs), style = MaterialTheme.typography.displayMedium)
                    Text("Take a breath. You can enter the passcode when this ends.", color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(16.dp))
                    QuietButton("Cancel", { entering = false })
                }
                else -> {
                    PasscodeDots(code.length)
                    Spacer(Modifier.height(20.dp))
                    Keypad(
                        onDigit = {
                            if (code.length < 4) code += it
                            if (code.length == 4) submit(code)
                        },
                        onBackspace = { code = code.dropLast(1) },
                    )
                    QuietButton("Cancel", { entering = false; code = "" })
                }
            }
            if (message.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text(message, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
            }

            Spacer(Modifier.weight(0.4f))
            if (!entering || delayMs > 0) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    FilledTonalButton(
                        onClick = { open(Intent(Intent.ACTION_DIAL)) },
                        modifier = Modifier.weight(1f).height(48.dp),
                    ) { Text("Phone") }
                    FilledTonalButton(
                        onClick = { open(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:"))) },
                        modifier = Modifier.weight(1f).height(48.dp),
                    ) { Text("Messages") }
                }
            }
        }
    }
}

@Composable
private fun PasscodeDots(filled: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        repeat(4) { index ->
            Box(
                Modifier.size(16.dp).clip(CircleShape).background(
                    if (index < filled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                ),
            )
        }
    }
}

@Composable
private fun Keypad(onDigit: (String) -> Unit, onBackspace: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        listOf("123", "456", "789").forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                row.forEach { KeyButton(it.toString()) { onDigit(it.toString()) } }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            Spacer(Modifier.size(68.dp))
            KeyButton("0") { onDigit("0") }
            KeyButton("⌫", onClick = onBackspace)
        }
    }
}

@Composable
private fun KeyButton(label: String, onClick: () -> Unit) {
    Box(
        Modifier.size(68.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = MaterialTheme.typography.headlineMedium)
    }
}
