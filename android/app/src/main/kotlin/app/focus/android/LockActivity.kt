package app.focus.android

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.AlarmClock
import android.provider.MediaStore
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
import androidx.compose.foundation.Image
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import app.focus.core.minutesUntilEnd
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
        val defaults = remember {
            defaultApps(this).also { logEvent(this, "sleep home defaults phone=${it.phone} messages=${it.messages} camera=${it.camera}") }
        }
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
            confirmWithPhoneLock(this, "Unlock for 15 minutes", "Once a night") { ok ->
                scanning = false
                if (!ok) {
                    message = "Not confirmed."
                    return@confirmWithPhoneLock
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
        val untilEnd = minutesUntilEnd(clock, config.schedule)
        val left = if (untilEnd >= 60) "${untilEnd / 60}h ${untilEnd % 60}m" else "${untilEnd}m"
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(listOf(Color(0xFF0B0F19), Color(0xFF141A3B), Color(0xFF0B0F19))),
            ),
        ) {
            Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Spacer(Modifier.height(if (home) 20.dp else 8.dp))
                StatusPill("Sleep hours", false)
                Text(
                    clock.format(DateTimeFormatter.ofPattern("HH:mm")),
                    style = MaterialTheme.typography.displayLarge.copy(fontSize = 88.sp),
                    modifier = Modifier
                        .clip(MaterialTheme.shapes.large)
                        .clickable(enabled = home) { openClock() }
                        .padding(horizontal = 20.dp, vertical = 4.dp),
                )
                Text(clock.format(DateTimeFormatter.ofPattern("EEEE, d MMMM")), color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("$left left · until ${config.schedule.end}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)

                if (home) {
                    Text("Tap the time for alarms", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f))
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(4),
                        modifier = Modifier.weight(1f).fillMaxWidth().padding(top = 28.dp),
                        verticalArrangement = Arrangement.spacedBy(18.dp),
                    ) {
                        items(allowedApps) { app ->
                            AppTile(app.label, app.packageName) { launchApp(app.packageName) }
                        }
                    }
                    val canGrace = graceAvailable(clock, zone, config.schedule, state)
                    val canUnlock = unlockAvailable(clock, zone, config.schedule, state)
                    if (canGrace || canUnlock) {
                        Row(Modifier.fillMaxWidth().padding(bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (canGrace) {
                                BigButton("One More Minute", {
                                    update(grantGrace(state, nowMs))
                                    finish()
                                }, Modifier.weight(1f))
                            }
                            if (canUnlock) {
                                OutlineBigButton("Unlock", {
                                    update(requestUnlock(state, nowMs))
                                    entering = true
                                }, Modifier.weight(1f))
                            }
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).background(Color.White.copy(alpha = 0.07f)).padding(vertical = 14.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                    ) {
                        AppTile("Phone", defaults.phone, DefaultAction.PHONE, large = true) { openDefault(DefaultAction.PHONE, defaults.phone) }
                        AppTile("Messages", defaults.messages, DefaultAction.MESSAGES, large = true) { openDefault(DefaultAction.MESSAGES, defaults.messages) }
                        if (defaults.camera != null) {
                            AppTile("Camera", defaults.camera, DefaultAction.CAMERA, large = true) { openDefault(DefaultAction.CAMERA, defaults.camera) }
                        }
                    }
            } else {
                Spacer(Modifier.weight(1f))
                if (delayMs > 0) {
                    Text(formatCountdown(delayMs), style = MaterialTheme.typography.displayMedium)
                    Text("Take a breath. You can unlock when this ends.", color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(16.dp))
                } else {
                    Text("Confirm it is you", style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(16.dp))
                    BigButton("Confirm", { scan() })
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
    }

    @Composable
    private fun AppTile(label: String, packageName: String?, action: DefaultAction? = null, large: Boolean = false, onClick: () -> Unit) {
        Column(
            Modifier.clip(MaterialTheme.shapes.medium).clickable(onClick = onClick).padding(horizontal = if (large) 8.dp else 0.dp, vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val icon = remember(packageName, action) {
                if (action != null) actionIcon(this@LockActivity, action, packageName) else packageName?.let { appIcon(this@LockActivity, it) }
            }
            val size = if (large) 60.dp else 52.dp
            if (icon != null) Image(icon, null, Modifier.size(size))
            else Box(Modifier.size(size).clip(CircleShape).background(Color.White.copy(alpha = 0.12f)))
            Text(
                label,
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }

    private fun openClock() {
        val viaIntent = runCatching { open(Intent(AlarmClock.ACTION_SHOW_ALARMS)) }
        if (viaIntent.isSuccess) return logEvent(this, "clock opened with the alarms intent")
        val fallback = listOf("com.google.android.deskclock", "com.android.deskclock", "com.oneplus.deskclock", "com.coloros.alarmclock", "com.heytap.alarmclock")
            .firstOrNull { packageManager.getLaunchIntentForPackage(it) != null }
        logEvent(this, "ERROR alarms intent failed (${viaIntent.exceptionOrNull()}), fallback=$fallback")
        fallback?.let { launchApp(it) }
    }

    private fun openDefault(action: DefaultAction, packageName: String?) {
        val scoped = actionIntent(action, packageName)
        open(if (packageManager.resolveActivity(scoped, 0) != null) scoped else Intent(action.intent))
    }

    private fun launchApp(packageName: String) {
        packageManager.getLaunchIntentForPackage(packageName)?.let { open(it) }
    }
}
