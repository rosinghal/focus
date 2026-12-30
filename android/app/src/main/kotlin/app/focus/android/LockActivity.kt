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
import androidx.compose.foundation.lazy.LazyRow
import app.focus.core.activeMode
import app.focus.core.skipModeChoices
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.sp
import app.focus.core.categoriesOf
import app.focus.core.categoryOf
import app.focus.core.minutesUntilEnd
import app.focus.core.plural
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
import app.focus.core.EventKind
import app.focus.core.UnlockResult
import app.focus.core.lockCovers
import app.focus.core.sleepBlockedPackages
import app.focus.core.isConfigured
import app.focus.core.requestUnlock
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
        logEvent(this, "LockActivity shown")
        setContent { ScreenRoot(dark = true) { LockScreen() } }
    }

    @Deprecated("Back must not dismiss the lock")
    override fun onBackPressed() = Unit

    private fun open(intent: Intent) = startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

    @Composable
    private fun LockScreen() {
        val config = remember { loadConfig(this) }
        val allowedApps = remember { sleepHomeApps(this, sleepBlockedPackages(launchableApps(this), config, essentialApps(this) + config.extraAllowed), config.homeApps, config.homeNames) }
        val moreApps = remember {
            val everything = launchableApps(this).map { it.packageName }.toSet()
            val blocked = sleepBlockedPackages(launchableApps(this), config, essentialApps(this) + config.extraAllowed)
            sleepHomeApps(this, blocked, everything - config.homeApps, config.homeNames)
        }
        val googleAllowed = remember {
            val essential = essentialApps(this) + config.extraAllowed
            packageManager.getLaunchIntentForPackage(GOOGLE_APP) != null &&
                !lockCovers(GOOGLE_APP, sleepBlockedPackages(launchableApps(this), config, essential), essential)
        }
        val clones = remember { cloneApps(this) }
        val allowedPackages = remember { (allowedApps + moreApps).map { it.packageName }.toSet() }
        val shownApps = remember { (allowedApps + pickedClones(clones, allowedPackages, { it in config.homeApps }, config.homeNames)).sortedBy { it.label.lowercase() } }
        val moreShown = remember { (moreApps + pickedClones(clones, allowedPackages, { it !in config.homeApps }, emptyMap())).sortedBy { it.label.lowercase() } }
        var moreOpen by remember { mutableStateOf(false) }
        val defaults = remember {
            defaultApps(this).also { logEvent(this, "sleep home defaults phone=${it.phone} messages=${it.messages} camera=${it.camera}") }
        }
        var state by remember { mutableStateOf(loadLockState(this)) }
        var entering by remember { mutableStateOf(false) }
        var scanning by remember { mutableStateOf(false) }
        var choosingSkip by remember { mutableStateOf(false) }
        var skipMinutes by remember { mutableStateOf(0) }
        var pendingSkip by remember { mutableStateOf(0) }
        var skipMode by remember { mutableStateOf<String?>(null) }
        var pendingMode by remember { mutableStateOf<String?>(null) }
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
            confirmWithPhoneLock(this, "Skip sleep mode for $skip minutes", "Up to 2 hours a night") { ok ->
                scanning = false
                if (!ok) {
                    message = "Not confirmed."
                    return@confirmWithPhoneLock
                }
                val now = System.currentTimeMillis()
                when (val result = grantSkip(state, now, skip, skipRemainingMs(loadHistory(this), LocalDateTime.now(), config.schedule, zone))) {
                    is UnlockResult.Granted -> {
                        update(result.state)
                        recordEvent(this, EventKind.SKIP, now, result.state.bypassUntil)
                        startSkipMode(pendingMode, skip)
                        finish()
                    }
                    is UnlockResult.TooSoon -> message = "Wait ${formatCountdown(result.waitMs)}"
                    is UnlockResult.Invalid -> {
                        message = "That is more than tonight's skip time."
                        entering = false
                        pendingSkip = 0
                        pendingMode = null
                    }
                }
            }
        }

        val delayMs = unlockDelayRemainingMs(state.unlockRequestedAt, nowMs)
        val home = !entering && !choosingSkip && !moreOpen
        val skipLeftMs = skipRemainingMs(loadHistory(this), clock, config.schedule, zone)
        LaunchedEffect(entering, delayMs <= 0) {
            if (entering && delayMs <= 0) scan()
        }
        val untilEnd = minutesUntilEnd(clock, config.schedule)
        val left = if (untilEnd >= 60) "${untilEnd / 60}h ${untilEnd % 60}m" else "${untilEnd}m"
        Box(
            Modifier.fillMaxSize().background(SleepBackdrop).swipes(
                canPullDown = { home },
                onLeft = if (home) ({ moreOpen = true }) else null,
                onRight = if (moreOpen) ({ moreOpen = false }) else if (home && googleAllowed) ({ launchApp(GOOGLE_APP) }) else null,
                onDown = { expandNotifications(this@LockActivity) },
            ),
        ) {
            Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                if (!moreOpen) {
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
                }

                if (home) {
                    CodeChip()
                    val total = (toMinutes(config.schedule.end) - toMinutes(config.schedule.start) + MINUTES_PER_DAY) % MINUTES_PER_DAY
                    val passed = (1f - untilEnd.toFloat() / total.coerceAtLeast(1)).coerceIn(0f, 1f)
                    Spacer(Modifier.height(14.dp))
                    LinearProgressIndicator(
                        progress = { passed },
                        modifier = Modifier.fillMaxWidth(0.5f).height(4.dp).clip(CircleShape),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = Color.White.copy(alpha = 0.1f),
                    )
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth().padding(bottom = 12.dp),
                        reverseLayout = true,
                        horizontalAlignment = Alignment.Start,
                    ) {
                        items(shownApps.reversed()) { app ->
                            AppName(app.label) { launchApp(app.packageName) }
                        }
                    }
                    Text("Swipe left for all apps", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f), modifier = Modifier.padding(bottom = 10.dp))
                    Dock(defaults, config.showMessages) { action, pkg -> openDefault(action, pkg) }
                    if (isPreviewActive(clock, nowMs, config.schedule, loadPreviewUntil(this@LockActivity))) {
                        TextButton(
                            onClick = {
                                savePreviewUntil(this@LockActivity, 0)
                                finish()
                            },
                            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                        ) { Text("End preview", color = MaterialTheme.colorScheme.onSurfaceVariant) }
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
            } else if (moreOpen) {
                CategorizedApps(shownApps + moreShown, config.definitions, rememberLazyListState(), ::launchApp, Modifier.weight(1f).fillMaxWidth())
                Text("Swipe right to go back", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f), modifier = Modifier.padding(vertical = 10.dp))
            } else if (choosingSkip) {
                val maxMinutes = maxSkipMinutes(skipLeftMs).coerceAtLeast(SKIP_MIN_MINUTES)
                Spacer(Modifier.weight(1f))
                Text("Skip sleep mode", style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
                Text(
                    "Up to 2 hours a night. ${maxMinutes} minutes left tonight. You will wait 30 seconds, then confirm with your phone lock.",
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
                val modeChoices = skipModeChoices(config.modes, loadHistory(this@LockActivity), nowMs)
                if (modeChoices.isNotEmpty() && activeMode(config.modes, loadSessionMode(this@LockActivity), nowMs, loadSessionUntil(this@LockActivity)) == null) {
                    Text("Start a mode with it (optional)", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 16.dp, bottom = 4.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        item { FilterChip(selected = skipMode == null, onClick = { skipMode = null }, label = { Text("None") }, shape = MaterialTheme.shapes.medium) }
                        items(modeChoices) { mode ->
                            FilterChip(selected = skipMode == mode.id, onClick = { skipMode = mode.id }, label = { Text(mode.name) }, shape = MaterialTheme.shapes.medium)
                        }
                    }
                    if (skipMode != null) Text("Runs for the same $skipMinutes minutes.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                }
                Spacer(Modifier.height(20.dp))
                BigButton("Continue", {
                    pendingSkip = skipMinutes
                    pendingMode = skipMode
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
                    Text("Take a breath. You can skip when this ends.", color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(16.dp))
                } else {
                    Text("Confirm it is you", style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(16.dp))
                    BigButton("Confirm", { scan() })
                }
                QuietButton("Cancel", { entering = false; pendingSkip = 0; pendingMode = null; message = "" })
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

    private fun startSkipMode(modeId: String?, minutes: Int) {
        if (modeId == null) return
        val config = loadConfig(this)
        val now = System.currentTimeMillis()
        val mode = skipModeChoices(config.modes, loadHistory(this), now).firstOrNull { it.id == modeId } ?: return
        if (activeMode(config.modes, loadSessionMode(this), now, loadSessionUntil(this)) != null) return
        beginSession(this, mode, minutes)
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
        if (launchClone(this, packageName)) return
        packageManager.getLaunchIntentForPackage(packageName)?.let { open(it) }
    }
}
