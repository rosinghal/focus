package app.focus.android

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.focus.core.DEFAULT_SESSION_MINUTES
import app.focus.core.MAX_SESSION_MINUTES
import app.focus.core.MIN_SESSION_MINUTES
import app.focus.core.SESSION_PRESET_MINUTES
import app.focus.core.formatCountdown
import app.focus.core.EventKind
import app.focus.core.breakUntilMs
import app.focus.core.sessionUntil
import kotlinx.coroutines.delay

class BlockActivity : ComponentActivity() {
    private var confirming = false

    override fun onStop() {
        super.onStop()
        if (!confirming && !isChangingConfigurations) finish()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        recreate()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val pkg = intent.getStringExtra(EXTRA_PACKAGE).orEmpty()
        val kind = intent.getStringExtra(EXTRA_KIND) ?: KIND_OFFER
        val label = intent.getStringExtra(EXTRA_LABEL) ?: appLabel(this, pkg)
        logEvent(this, "BlockActivity $kind shown for $pkg")
        setContent {
            var message by remember { mutableStateOf("") }
            ScreenRoot {
                if (kind == KIND_NOTICE) {
                    NoticeScreen(
                        label = label,
                        sessionUntil = loadSessionUntil(this),
                        onEnd = {
                            saveSessionUntil(this, 0)
                            endEvent(this, setOf(EventKind.SESSION), System.currentTimeMillis())
                            logEvent(this, "session ended from notice")
                            goHome()
                        },
                        onHome = ::goHome,
                    )
                } else {
                    OfferScreen(
                        label = label,
                        breakUntil = breakUntilMs(loadHistory(this)),
                        message = message,
                        onStart = { minutes ->
                            if (breakUntilMs(loadHistory(this)) > System.currentTimeMillis()) {
                                message = "Take your break first."
                            } else if (!authAvailable(this)) {
                                message = "Set up a screen lock or fingerprint in Android settings to start Entertainment mode."
                            } else {
                                confirming = true
                                confirmWithPhoneLock(this, "Start Entertainment mode", "$label for $minutes min") { ok ->
                                    confirming = false
                                    if (!ok) {
                                        message = "Not confirmed."
                                        return@confirmWithPhoneLock
                                    }
                                    val startedAt = System.currentTimeMillis()
                                    sessionUntil(startedAt, minutes)?.let {
                                        saveSessionUntil(this, it)
                                        recordEvent(this, EventKind.SESSION, startedAt, it)
                                    }
                                    logEvent(this, "session started for $minutes min, returning to $pkg")
                                    packageManager.getLaunchIntentForPackage(pkg)?.let { startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                                    finish()
                                }
                            }
                        },
                        onDecline = ::goHome,
                    )
                }
            }
        }
    }

    private fun goHome() {
        startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }

    @Deprecated("Back must not return to the blocked app")
    override fun onBackPressed() = Unit

    companion object {
        const val EXTRA_PACKAGE = "package"
        const val EXTRA_KIND = "kind"
        const val EXTRA_LABEL = "label"
        const val KIND_OFFER = "offer"
        const val KIND_NOTICE = "notice"
    }
}

@Composable
fun NoticeScreen(label: String, sessionUntil: Long, onEnd: () -> Unit, onHome: () -> Unit) {
    val nowMs by produceState(System.currentTimeMillis()) {
        while (true) {
            value = System.currentTimeMillis()
            delay(500)
        }
    }
    Column(Modifier.fillMaxSize().padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.weight(1f))
        Text("ENTERTAINMENT MODE", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(24.dp))
        Text(formatCountdown(sessionUntil - nowMs), style = MaterialTheme.typography.displayLarge)
        Text("left", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(32.dp))
        Text("$label isn't available right now", style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(
            "Only entertainment apps and essentials like Phone and Messages open until the timer ends.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.weight(1f))
        BigButton("Go home", onHome)
        QuietButton("End Entertainment mode", onEnd)
    }
}

@Composable
fun OfferScreen(label: String, breakUntil: Long, message: String, onStart: (Int) -> Unit, onDecline: () -> Unit) {
    var minutes by remember { mutableIntStateOf(DEFAULT_SESSION_MINUTES) }
    val nowMs by produceState(System.currentTimeMillis()) {
        while (true) {
            value = System.currentTimeMillis()
            delay(500)
        }
    }
    if (breakUntil > nowMs) {
        BreakScreen(label, breakUntil - nowMs, onDecline)
        return
    }
    Column(Modifier.fillMaxSize().padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.weight(1f))
        Text("ENTERTAINMENT MODE", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(12.dp))
        Text(label, style = MaterialTheme.typography.headlineLarge, textAlign = TextAlign.Center)
        Text("How long do you want?", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(40.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text("$minutes", style = MaterialTheme.typography.displayLarge)
            Text("  min", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(bottom = 14.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Slider(
            value = minutes.toFloat(),
            onValueChange = { minutes = it.toInt() },
            valueRange = MIN_SESSION_MINUTES.toFloat()..MAX_SESSION_MINUTES.toFloat(),
            colors = SliderDefaults.colors(inactiveTrackColor = MaterialTheme.colorScheme.outline),
        )
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SESSION_PRESET_MINUTES.forEach { preset ->
                FilterChip(
                    selected = minutes == preset,
                    onClick = { minutes = preset },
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
        Spacer(Modifier.weight(1f))
        if (message.isNotEmpty()) {
            Text(message, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
            Spacer(Modifier.height(8.dp))
        }
        BigButton("Start $minutes min", { onStart(minutes) })
        QuietButton("Not now", onDecline)
    }
}

@Composable
private fun BreakScreen(label: String, leftMs: Long, onHome: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.weight(1f))
        Text("BREAK", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(24.dp))
        Text(formatCountdown(leftMs), style = MaterialTheme.typography.displayLarge)
        Text("until you can start again", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(32.dp))
        Text("Take a short break before $label", style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(
            "Entertainment mode can start again 5 minutes after the last one ended. Stretch, drink water, look away from the screen.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.weight(1f))
        BigButton("Go home", onHome)
    }
}
