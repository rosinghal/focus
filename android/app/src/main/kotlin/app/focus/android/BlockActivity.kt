package app.focus.android

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.focus.core.DEFAULT_SESSION_MINUTES
import app.focus.core.MAX_SESSION_MINUTES
import app.focus.core.MIN_SESSION_MINUTES
import app.focus.core.SESSION_PRESET_MINUTES
import app.focus.core.sessionUntil

class BlockActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pkg = intent.getStringExtra(EXTRA_PACKAGE).orEmpty()
        val kind = intent.getStringExtra(EXTRA_KIND) ?: KIND_OFFER
        val label = appLabel(this, pkg)
        logEvent(this, "BlockActivity $kind shown for $pkg")
        setContent {
            MaterialTheme {
                if (kind == KIND_NOTICE) {
                    NoticeScreen(
                        label = label,
                        sessionUntil = loadSessionUntil(this),
                        onEnd = {
                            saveSessionUntil(this, 0)
                            logEvent(this, "session ended from notice")
                            goHome()
                        },
                        onHome = ::goHome,
                    )
                } else {
                    OfferScreen(
                        label = label,
                        onStart = { minutes ->
                            sessionUntil(System.currentTimeMillis(), minutes)?.let { saveSessionUntil(this, it) }
                            logEvent(this, "session started for $minutes min, returning to $pkg")
                            packageManager.getLaunchIntentForPackage(pkg)?.let { startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                            finish()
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
        const val KIND_OFFER = "offer"
        const val KIND_NOTICE = "notice"
    }
}

@androidx.compose.runtime.Composable
fun NoticeScreen(label: String, sessionUntil: Long, onEnd: () -> Unit, onHome: () -> Unit) {
    val nowMs by androidx.compose.runtime.produceState(System.currentTimeMillis()) {
        while (true) {
            value = System.currentTimeMillis()
            kotlinx.coroutines.delay(500)
        }
    }
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, androidx.compose.ui.Alignment.CenterVertically),
    ) {
        Text("Entertainment mode is on", style = MaterialTheme.typography.headlineMedium)
        Text("$label isn't available now. Only entertainment apps and essentials like Phone and Messages are.")
        Text("${app.focus.core.formatCountdown(sessionUntil - nowMs)} left")
        Button(onClick = onHome) { Text("Go home") }
        OutlinedButton(onClick = onEnd) { Text("End Entertainment mode") }
    }
}

@androidx.compose.runtime.Composable
fun OfferScreen(label: String, onStart: (Int) -> Unit, onDecline: () -> Unit) {
    var minutes by remember { mutableIntStateOf(DEFAULT_SESSION_MINUTES) }
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, androidx.compose.ui.Alignment.CenterVertically),
    ) {
        Text("$label is blocked", style = MaterialTheme.typography.headlineMedium)
        Text("Start Entertainment mode for how long? (minutes)")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SESSION_PRESET_MINUTES.forEach { preset ->
                FilterChip(
                    selected = minutes == preset,
                    onClick = { minutes = preset },
                    label = { Text("$preset", maxLines = 1) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
        Slider(
            value = minutes.toFloat(),
            onValueChange = { minutes = it.toInt() },
            valueRange = MIN_SESSION_MINUTES.toFloat()..MAX_SESSION_MINUTES.toFloat(),
        )
        Text("$minutes minutes")
        Button(onClick = { onStart(minutes) }) { Text("Start for $minutes min") }
        OutlinedButton(onClick = onDecline) { Text("Not now") }
    }
}
