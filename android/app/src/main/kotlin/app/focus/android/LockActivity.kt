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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.sp
import app.focus.core.minutesUntilEnd
import app.focus.core.toMinutes
import app.focus.core.MINUTES_PER_DAY
import androidx.compose.material3.LinearProgressIndicator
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
import app.focus.core.EventKind
import app.focus.core.GRACE_MS
import app.focus.core.grantGrace
import app.focus.core.UnlockResult
import app.focus.core.grantUnlock
import app.focus.core.sleepBlockedPackages
import app.focus.core.isConfigured
import app.focus.core.requestUnlock
import app.focus.core.unlockAvailable
import app.focus.core.unlockDelayRemainingMs
import app.focus.core.SKIP_MIN_MINUTES
import app.focus.core.SKIP_PRESET_MINUTES
import app.focus.core.grantSkip
import app.focus.core.maxSkipMinutes
import app.focus.core.skipAvailable
import app.focus.core.skipRemainingMs
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import app.focus.core.isLockShown
import app.focus.core.isPreviewActive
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
        val allowedApps = remember { sleepHomeApps(this, sleepBlockedPackages(launchableApps(this), config, essentialApps(this)), config.homeApps, config.homeNames) }
        val defaults = remember {
            defaultApps(this).also { logEvent(this, "sleep home defaults phone=${it.phone} messages=${it.messages} camera=${it.camera}") }
        }
        var state by remember { mutableStateOf(loadLockState(this)) }
        var entering by remember { mutableStateOf(false) }
        var scanning by remember { mutableStateOf(false) }
        var choosingSkip by remember { mutableStateOf(false) }
        var skipMinutes by remember { mutableStateOf(0) }
        var pendingSkip by remember { mutableStateOf(0) }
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
            if (!isLockShown(clock, zone, config.schedule, loadLockState(this@LockActivity), isConfigured(config), loadPreviewUntil(this@LockActivity))) finish()
        }

        fun update(next: LockState) {
            state = next
            saveLockState(this, next)
        }

        fun scan() {
            if (scanning) return
            scanning = true
            val skip = pendingSkip
            val title = if (skip > 0) "Skip sleep mode for $skip minutes" else "Unlock for 15 minutes"
            confirmWithPhoneLock(this, title, if (skip > 0) "Up to 4 hours a night" else "Once a night") { ok ->
                scanning = false
                if (!ok) {
                    message = "Not confirmed."
                    return@confirmWithPhoneLock
                }
                val now = System.currentTimeMillis()
                val result = if (skip > 0) {
                    grantSkip(state, now, skip, skipRemainingMs(loadHistory(this), LocalDateTime.now(), config.schedule, zone))
                } else {
                    grantUnlock(state, now)
                }
                when (result) {
                    is UnlockResult.Granted -> {
                        update(result.state)
                        if (skip > 0) recordEvent(this, EventKind.SKIP, now, result.state.bypassUntil)
                        else recordEvent(this, EventKind.UNLOCK, result.state.unlockUsedAt, result.state.bypassUntil)
                        finish()
                    }
                    is UnlockResult.TooSoon -> message = "Wait ${formatCountdown(result.waitMs)}"
                    is UnlockResult.Invalid -> {
                        message = "That is more than tonight's skip time."
                        entering = false
                        pendingSkip = 0
                    }
                }
            }
        }

        val delayMs = unlockDelayRemainingMs(state.unlockRequestedAt, nowMs)
        val home = !entering && !choosingSkip
        val skipLeftMs = skipRemainingMs(loadHistory(this), clock, config.schedule, zone)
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
                StatusPill(if (isPreviewActive(clock, nowMs, config.schedule, loadPreviewUntil(this@LockActivity))) "Preview" else "Sleep hours", false)
                Text(
                    clock.format(DateTimeFormatter.ofPattern("HH:mm")),
                    style = MaterialTheme.typography.displayLarge.copy(fontSize = 84.sp),
                    modifier = Modifier
                        .clip(MaterialTheme.shapes.large)
                        .clickable(enabled = home) { openClock() }
                        .padding(horizontal = 20.dp, vertical = 4.dp),
                )
                Text(clock.format(DateTimeFormatter.ofPattern("EEEE, d MMMM")), color = MaterialTheme.colorScheme.onSurfaceVariant)
                val previewLeft = loadPreviewUntil(this@LockActivity) - nowMs
                val previewing = isPreviewActive(clock, nowMs, config.schedule, loadPreviewUntil(this@LockActivity))
                Text(if (previewing) "Preview ends in ${formatCountdown(previewLeft)}" else "$left left · until ${config.schedule.end}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)

                if (home) {
                    val total = (toMinutes(config.schedule.end) - toMinutes(config.schedule.start) + MINUTES_PER_DAY) % MINUTES_PER_DAY
                    val passed = (1f - untilEnd.toFloat() / total.coerceAtLeast(1)).coerceIn(0f, 1f)
                    Spacer(Modifier.height(14.dp))
                    LinearProgressIndicator(
                        progress = { passed },
                        modifier = Modifier.fillMaxWidth(0.5f).height(4.dp).clip(CircleShape),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = Color.White.copy(alpha = 0.1f),
                    )
                    Spacer(Modifier.height(10.dp))
                    Text("Tap the time for alarms", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f))
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth().padding(bottom = 12.dp),
                        reverseLayout = true,
                        horizontalAlignment = Alignment.Start,
                    ) {
                        items(allowedApps.reversed()) { app ->
                            AppName(app.label, large = false) { launchApp(app.packageName) }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        DockButton("Phone", DockIcon.PHONE, Modifier.weight(1f)) { openDefault(DefaultAction.PHONE, defaults.phone) }
                        if (config.showMessages) {
                            DockButton("Messages", DockIcon.MESSAGES, Modifier.weight(1f)) { openDefault(DefaultAction.MESSAGES, defaults.messages) }
                        }
                        if (defaults.camera != null) {
                            DockButton("Camera", DockIcon.CAMERA, Modifier.weight(1f)) { openDefault(DefaultAction.CAMERA, defaults.camera) }
                        }
                    }
                    val canGrace = graceAvailable(clock, zone, config.schedule, state)
                    val canUnlock = unlockAvailable(clock, zone, config.schedule, state)
                    if (isPreviewActive(clock, nowMs, config.schedule, loadPreviewUntil(this@LockActivity))) {
                        TextButton(
                            onClick = {
                                savePreviewUntil(this@LockActivity, 0)
                                finish()
                            },
                            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                        ) { Text("End preview", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    } else if (canGrace || canUnlock) {
                        Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.Center) {
                            if (canGrace) {
                                TextButton(onClick = {
                                    update(grantGrace(state, nowMs))
                                    recordEvent(this@LockActivity, EventKind.GRACE, nowMs, nowMs + GRACE_MS)
                                    finish()
                                }) { Text("One more minute", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            }
                            if (canUnlock) {
                                TextButton(onClick = {
                                    pendingSkip = 0
                                    update(requestUnlock(state, nowMs))
                                    entering = true
                                }) { Text("Unlock for 15 min", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            }
                        }
                    }
                    if (skipAvailable(skipLeftMs) && !isPreviewActive(clock, nowMs, config.schedule, loadPreviewUntil(this@LockActivity))) {
                        TextButton(
                            onClick = {
                                skipMinutes = minOf(60, maxSkipMinutes(skipLeftMs))
                                choosingSkip = true
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Skip sleep mode", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
            } else if (choosingSkip) {
                val maxMinutes = maxSkipMinutes(skipLeftMs).coerceAtLeast(SKIP_MIN_MINUTES)
                Spacer(Modifier.weight(1f))
                Text("Skip sleep mode", style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
                Text(
                    "Up to 4 hours a night. ${maxMinutes} minutes left tonight. You will wait 30 seconds, then confirm with your phone lock.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
                Text("$skipMinutes min", style = MaterialTheme.typography.displayMedium)
                Slider(
                    value = skipMinutes.toFloat(),
                    onValueChange = { skipMinutes = it.toInt().coerceIn(SKIP_MIN_MINUTES, maxMinutes) },
                    valueRange = SKIP_MIN_MINUTES.toFloat()..maxMinutes.toFloat().coerceAtLeast(SKIP_MIN_MINUTES + 1f),
                    colors = SliderDefaults.colors(inactiveTrackColor = MaterialTheme.colorScheme.outline),
                )
                Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SKIP_PRESET_MINUTES.filter { it <= maxMinutes }.forEach { preset ->
                        FilterChip(
                            selected = skipMinutes == preset,
                            onClick = { skipMinutes = preset },
                            label = { Text(if (preset >= 60) "${preset / 60}h" else "${preset}m", Modifier.fillMaxWidth(), textAlign = TextAlign.Center, maxLines = 1) },
                            modifier = Modifier.weight(1f),
                            shape = MaterialTheme.shapes.medium,
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primary,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                            ),
                        )
                    }
                }
                Spacer(Modifier.height(20.dp))
                BigButton("Continue", {
                    pendingSkip = skipMinutes
                    update(requestUnlock(state, nowMs))
                    choosingSkip = false
                    entering = true
                })
                QuietButton("Cancel", { choosingSkip = false })
                Spacer(Modifier.weight(1f))
            } else {
                Spacer(Modifier.weight(1f))
                if (delayMs > 0) {
                    Text(formatCountdown(delayMs), style = MaterialTheme.typography.displayMedium)
                    Text(if (pendingSkip > 0) "Take a breath. You can skip when this ends." else "Take a breath. You can unlock when this ends.", color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(16.dp))
                } else {
                    Text("Confirm it is you", style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(16.dp))
                    BigButton("Confirm", { scan() })
                }
                QuietButton("Cancel", { entering = false; pendingSkip = 0; message = "" })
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
    private fun AppName(label: String, large: Boolean, onClick: () -> Unit) {
        Text(
            label,
            style = MaterialTheme.typography.bodyLarge.copy(fontSize = 26.sp, fontWeight = FontWeight.Light),
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.9f),
            maxLines = 1,
            modifier = Modifier
                .clip(MaterialTheme.shapes.medium)
                .clickable(onClick = onClick)
                .padding(horizontal = 6.dp, vertical = 9.dp),
        )
    }

    @Composable
    private fun DockButton(label: String, icon: DockIcon, modifier: Modifier, onClick: () -> Unit) {
        Box(
            modifier
                .height(52.dp)
                .clip(MaterialTheme.shapes.large)
                .background(Color.White.copy(alpha = 0.08f))
                .clickable(onClick = onClick)
                .semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) { DockGlyph(icon, Modifier.size(24.dp)) }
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

enum class DockIcon { PHONE, MESSAGES, CAMERA }

@Composable
private fun DockGlyph(icon: DockIcon, modifier: Modifier) {
    val tint = Color.White.copy(alpha = 0.45f)
    androidx.compose.foundation.Canvas(modifier) {
        val w = size.width
        val h = size.height
        val stroke = androidx.compose.ui.graphics.drawscope.Stroke(width = w * 0.09f, cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round)
        when (icon) {
            DockIcon.PHONE -> {
                val path = androidx.compose.ui.graphics.Path().apply {
                    moveTo(w * 0.22f, h * 0.10f)
                    lineTo(w * 0.40f, h * 0.10f)
                    lineTo(w * 0.47f, h * 0.34f)
                    lineTo(w * 0.36f, h * 0.44f)
                    cubicTo(w * 0.44f, h * 0.60f, w * 0.52f, h * 0.68f, w * 0.68f, h * 0.76f)
                    lineTo(w * 0.78f, h * 0.65f)
                    lineTo(w * 0.92f, h * 0.72f)
                    lineTo(w * 0.92f, h * 0.88f)
                    cubicTo(w * 0.52f, h * 1.00f, w * 0.0f, h * 0.48f, w * 0.22f, h * 0.10f)
                }
                drawPath(path, tint, style = stroke)
            }
            DockIcon.MESSAGES -> {
                val path = androidx.compose.ui.graphics.Path().apply {
                    addRoundRect(androidx.compose.ui.geometry.RoundRect(w * 0.06f, h * 0.12f, w * 0.94f, h * 0.74f, w * 0.18f, w * 0.18f))
                    moveTo(w * 0.28f, h * 0.74f)
                    lineTo(w * 0.24f, h * 0.94f)
                    lineTo(w * 0.50f, h * 0.74f)
                }
                drawPath(path, tint, style = stroke)
            }
            DockIcon.CAMERA -> {
                val body = androidx.compose.ui.graphics.Path().apply {
                    addRoundRect(androidx.compose.ui.geometry.RoundRect(w * 0.04f, h * 0.26f, w * 0.96f, h * 0.88f, w * 0.14f, w * 0.14f))
                    moveTo(w * 0.32f, h * 0.26f)
                    lineTo(w * 0.40f, h * 0.12f)
                    lineTo(w * 0.60f, h * 0.12f)
                    lineTo(w * 0.68f, h * 0.26f)
                }
                drawPath(body, tint, style = stroke)
                drawCircle(tint, radius = w * 0.2f, center = androidx.compose.ui.geometry.Offset(w * 0.5f, h * 0.57f), style = stroke)
            }
        }
    }
}
