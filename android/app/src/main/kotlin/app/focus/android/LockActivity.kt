package app.focus.android

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.focus.core.CheckResult
import app.focus.core.LockState
import app.focus.core.PasscodeOutcome
import app.focus.core.formatCountdown
import app.focus.core.isConfigured
import app.focus.core.isLockRequired
import app.focus.core.graceAvailable
import app.focus.core.grantGrace
import app.focus.core.passcodeAvailable
import app.focus.core.passcodeDelayRemainingMs
import app.focus.core.requestPasscode
import app.focus.core.submitPasscode
import kotlinx.coroutines.delay
import java.time.LocalDateTime
import java.time.ZoneId

class LockActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        logEvent(this, "LockActivity shown")
        setContent { MaterialTheme { LockScreen() } }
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
        Column(
            Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("Sleep hours", style = MaterialTheme.typography.headlineLarge)
            Text("Locked until ${config.schedule.end}")
            if (!entering) {
                if (graceAvailable(clock, zone, config.schedule, state)) {
                    Button(onClick = {
                        update(grantGrace(state, nowMs))
                        finish()
                    }) { Text("One More Minute") }
                }
                if (passcodeAvailable(clock, zone, config.schedule, state)) {
                    OutlinedButton(onClick = {
                        update(requestPasscode(state, nowMs))
                        entering = true
                    }) { Text("Enter passcode") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(onClick = { open(Intent(Intent.ACTION_DIAL)) }) { Text("Phone") }
                    OutlinedButton(onClick = { open(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:"))) }) { Text("Messages") }
                }
            } else if (delayMs > 0) {
                Text("You can enter the passcode in ${formatCountdown(delayMs)}")
                OutlinedButton(onClick = { entering = false }) { Text("Cancel") }
            } else {
                Text("•".repeat(code.length).padEnd(4, '·'), style = MaterialTheme.typography.headlineMedium)
                Keypad(
                    onDigit = {
                        if (code.length < 4) code += it
                        if (code.length == 4) submit(code)
                    },
                    onBackspace = { code = code.dropLast(1) },
                )
                OutlinedButton(onClick = { entering = false; code = "" }) { Text("Cancel") }
            }
            if (message.isNotEmpty()) Text(message, color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun Keypad(onDigit: (String) -> Unit, onBackspace: () -> Unit) {
    val rows = listOf("123", "456", "789")
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        rows.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { OutlinedButton(onClick = { onDigit(it.toString()) }) { Text(it.toString()) } }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onBackspace) { Text("⌫") }
            OutlinedButton(onClick = { onDigit("0") }) { Text("0") }
        }
    }
}
