package app.focus.android

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.AlarmClock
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.TextButton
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
import app.focus.core.LockState
import app.focus.core.formatCountdown
import app.focus.core.graceAvailable
import app.focus.core.grantGrace
import app.focus.core.UnlockResult
import app.focus.core.grantUnlock
import app.focus.core.isConfigured
import app.focus.core.requestUnlock
import app.focus.core.unlockAvailable
import app.focus.core.unlockDelayRemainingMs
import app.focus.core.isLockRequired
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
        val allowedApps = remember { sleepHomeApps(this, config.extraAllowed) }
        var state by remember { mutableStateOf(loadLockState(this)) }
        var entering by remember { mutableStateOf(false) }
        var scanning by remember { mutableStateOf(false) }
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

        fun scan() {
            if (scanning) return
            scanning = true
            confirmWithFingerprint(this, "Unlock for 15 minutes", "Once a night") { ok ->
                scanning = false
                if (!ok) {
                    message = "Fingerprint not recognised."
                    return@confirmWithFingerprint
                }
                when (val result = grantUnlock(state, System.currentTimeMillis())) {
                    is UnlockResult.Granted -> {
                        update(result.state)
                        finish()
                    }
                    is UnlockResult.TooSoon -> message = "Wait ${formatCountdown(result.waitMs)}"
                }
            }
        }

        val delayMs = unlockDelayRemainingMs(state.unlockRequestedAt, nowMs)
        val home = !entering
        LaunchedEffect(entering, delayMs <= 0) {
            if (entering && delayMs <= 0) scan()
        }
        Column(Modifier.fillMaxSize().padding(horizontal = 28.dp, vertical = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.height(if (home) 16.dp else 8.dp))
            Text("SLEEP HOURS", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            Text(
                clock.format(DateTimeFormatter.ofPattern("HH:mm")),
                style = MaterialTheme.typography.displayLarge,
                modifier = Modifier
                    .clip(MaterialTheme.shapes.large)
                    .clickable(enabled = home) { open(Intent(AlarmClock.ACTION_SHOW_ALARMS)) }
                    .padding(horizontal = 20.dp, vertical = 4.dp),
            )
            Text("Locked until ${config.schedule.end}", color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (home) Text("Tap the clock for alarms", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

            if (home) {
                Spacer(Modifier.height(24.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    FilledTonalButton(
                        onClick = { open(Intent(Intent.ACTION_DIAL)) },
                        modifier = Modifier.weight(1f).height(56.dp),
                    ) { Text("Phone", maxLines = 1) }
                    FilledTonalButton(
                        onClick = { open(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:"))) },
                        modifier = Modifier.weight(1f).height(56.dp),
                    ) { Text("Messages", maxLines = 1) }
                }
                LazyColumn(
                    Modifier.weight(1f).fillMaxWidth().padding(top = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    items(allowedApps) { app ->
                        TextButton(onClick = { launchApp(app.packageName) }, Modifier.height(48.dp)) {
                            Text(app.label, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }
                if (graceAvailable(clock, zone, config.schedule, state)) {
                    BigButton("One More Minute", {
                        update(grantGrace(state, nowMs))
                        finish()
                    })
                }
                if (unlockAvailable(clock, zone, config.schedule, state)) {
                    Spacer(Modifier.height(8.dp))
                    OutlineBigButton("Unlock with fingerprint", {
                        update(requestUnlock(state, nowMs))
                        entering = true
                    })
                }
            } else {
                Spacer(Modifier.weight(1f))
                if (delayMs > 0) {
                    Text(formatCountdown(delayMs), style = MaterialTheme.typography.displayMedium)
                    Text("Take a breath. You can unlock with your fingerprint when this ends.", color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(16.dp))
                } else {
                    Text("Touch the fingerprint sensor", style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(16.dp))
                    BigButton("Scan fingerprint", { scan() })
                }
                QuietButton("Cancel", { entering = false; message = "" })
                if (message.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text(message, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
                }
                Spacer(Modifier.weight(1f))
            }
            if (home && message.isNotEmpty()) {
                Text(message, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
            }
        }
    }

    private fun launchApp(packageName: String) {
        packageManager.getLaunchIntentForPackage(packageName)?.let { open(it) }
    }
}
