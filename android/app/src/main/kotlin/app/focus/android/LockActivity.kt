package app.focus.android

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.AlarmClock
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableIntStateOf
import app.focus.core.Config
import app.focus.core.usageLabel
import kotlin.math.roundToInt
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
import app.focus.core.isPreviewActive
import kotlinx.coroutines.delay
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private enum class SleepStep { HOME, CHOOSE_SKIP, WAIT }

private const val HISTORY_REFRESH_MS = 10_000L

class LockActivity : ComponentActivity() {
    private var homePresses by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        // Back must never dismiss the lock; the pages inside handle it first.
        onBackPressedDispatcher.addCallback(this) {}
        logEvent(this, "LockActivity shown")
        setContent { ScreenRoot(dark = true) { LockScreen() } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        homePresses++
    }

    private fun open(intent: Intent) = startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

    @Composable
    private fun LockScreen() {
        val config = remember { loadConfig(this) }
        val essential = remember { essentialApps(this) + config.extraAllowed }
        val launchable = remember { launchableApps(this) }
        val blocked = remember { sleepBlockedPackages(launchable, config, essential) }
        val allowedApps = remember { sleepHomeApps(this, blocked, config.homeApps, config.homeNames) }
        val moreApps = remember { sleepHomeApps(this, blocked, launchable.map { it.packageName }.toSet() - config.homeApps, config.homeNames) }
        val googleAllowed = remember { packageManager.getLaunchIntentForPackage(GOOGLE_APP) != null && !lockCovers(GOOGLE_APP, blocked, essential) }
        val clones = remember { cloneApps(this) }
        val allowedPackages = remember { (allowedApps + moreApps).map { it.packageName }.toSet() }
        val shownApps = remember { (allowedApps + pickedClones(clones, allowedPackages, { it in config.homeApps }, config.homeNames)).sortedBy { it.label.lowercase() } }
        val moreShown = remember { (moreApps + pickedClones(clones, allowedPackages, { it !in config.homeApps }, emptyMap())).sortedBy { it.label.lowercase() } }
        val allApps = remember { shownApps + moreShown }
        val pages = rememberHomePages()
        LaunchedEffect(homePresses) { if (homePresses > 0) pages.animateScrollToPage(0) }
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
            if (!lockShown(this@LockActivity, config, clock)) finish()
        }

        fun update(next: LockState) {
            state = next
            saveLockState(this, next)
        }

        fun cancelSkip() {
            choosingSkip = false
            entering = false
            pendingSkip = 0
            pendingMode = null
            message = ""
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
                        cancelSkip()
                        message = "That is more than tonight's skip time."
                        choosingSkip = true
                    }
                }
            }
        }

        val delayMs = unlockDelayRemainingMs(state.unlockRequestedAt, nowMs)
        val step = if (choosingSkip) SleepStep.CHOOSE_SKIP else if (entering) SleepStep.WAIT else SleepStep.HOME
        val history = remember(state, nowMs / HISTORY_REFRESH_MS) { loadHistory(this) }
        val skipLeftMs = skipRemainingMs(history, clock, config.schedule, zone)
        val previewLeft = loadPreviewUntil(this) - nowMs
        val previewing = isPreviewActive(clock, nowMs, config.schedule, loadPreviewUntil(this))
        LaunchedEffect(entering, delayMs <= 0) {
            if (entering && delayMs <= 0) scan()
        }
        val untilEnd = minutesUntilEnd(clock, config.schedule)
        val left = usageLabel(untilEnd * 60_000L)
        val header: @Composable () -> Unit = {
            Spacer(Modifier.height(20.dp))
            Text(if (previewing) "PREVIEW" else "SLEEP HOURS", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            Text(
                clock.format(DateTimeFormatter.ofPattern("HH:mm")),
                style = MaterialTheme.typography.displayLarge.copy(fontSize = 84.sp, fontFeatureSettings = "tnum"),
                modifier = Modifier
                    .clip(MaterialTheme.shapes.large)
                    .clickable(enabled = step == SleepStep.HOME, onClickLabel = "Open alarms") { openClock() }
                    .padding(horizontal = 20.dp, vertical = 4.dp),
            )
            Text(clock.format(DateTimeFormatter.ofPattern("EEEE, d MMMM")), color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                if (previewing) "Preview ends in ${formatCountdown(previewLeft)}" else "$left left · until ${config.schedule.end}",
                style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        val page = Modifier.fillMaxSize().padding(horizontal = 24.dp)
        Crossfade(step, Modifier.fillMaxSize().background(SleepBackdrop), label = "sleep step") { shown ->
            if (shown != SleepStep.HOME) BackHandler { cancelSkip() }
            when (shown) {
                SleepStep.HOME -> HomePager(
                    pages,
                    onPullRight = if (googleAllowed) ({ launchApp(GOOGLE_APP) }) else null,
                    home = { list, showApps ->
                        Column(page.padding(bottom = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            header()
                            if (!previewing) NightProgress(config, untilEnd)
                            CodeChip()
                            LazyColumn(
                                state = list,
                                modifier = Modifier.weight(1f).fillMaxWidth().padding(vertical = 12.dp),
                                reverseLayout = true,
                                horizontalAlignment = Alignment.Start,
                            ) {
                                items(shownApps.reversed(), key = { it.packageName }) { app -> AppName(app.label) { launchApp(app.packageName) } }
                            }
                            PageHint("Swipe left for all apps", 0, showApps, Modifier.padding(bottom = 10.dp))
                            Dock(defaults, config.showMessages) { action, pkg -> openDefault(action, pkg) }
                            if (previewing) {
                                QuietButton("End preview", {
                                    savePreviewUntil(this@LockActivity, 0)
                                    finish()
                                })
                            } else if (skipAvailable(skipLeftMs)) {
                                QuietButton("Skip sleep mode", {
                                    skipMinutes = minOf(60, maxSkipMinutes(skipLeftMs))
                                    choosingSkip = true
                                })
                            }
                        }
                    },
                    apps = { list, active, goBack ->
                        Column(page.imePadding(), horizontalAlignment = Alignment.CenterHorizontally) {
                            CategorizedApps(allApps, config.definitions, list, ::launchApp, active, Modifier.weight(1f).fillMaxWidth().padding(top = 8.dp))
                            PageHint("Swipe right to go back", 1, goBack, Modifier.padding(vertical = 10.dp))
                        }
                    },
                )
                SleepStep.CHOOSE_SKIP -> Column(page.padding(bottom = 12.dp).verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
                    header()
                    Spacer(Modifier.height(40.dp))
                    val maxMinutes = maxSkipMinutes(skipLeftMs).coerceAtLeast(SKIP_MIN_MINUTES)
                    Text("Skip sleep mode", style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
                    Text(
                        "You have ${usageLabel(maxMinutes * 60_000L)} left tonight. After a 30-second wait, you confirm with your phone lock.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 8.dp, bottom = 20.dp),
                    )
                    Text("$skipMinutes min", style = MaterialTheme.typography.displayMedium.copy(fontFeatureSettings = "tnum"))
                    Slider(
                        value = skipMinutes.toFloat(),
                        onValueChange = { skipMinutes = it.roundToInt().coerceIn(SKIP_MIN_MINUTES, maxMinutes) },
                        valueRange = SKIP_MIN_MINUTES.toFloat()..maxMinutes.toFloat().coerceAtLeast(SKIP_MIN_MINUTES + 1f),
                        colors = SliderDefaults.colors(inactiveTrackColor = MaterialTheme.colorScheme.outline),
                    )
                    Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SKIP_PRESET_MINUTES.filter { it <= maxMinutes }.forEach { preset ->
                            ChoiceButton(if (preset >= 60) "${preset / 60} h" else "$preset min", skipMinutes == preset, { skipMinutes = preset }, Modifier.weight(1f))
                        }
                    }
                    val modeChoices = skipModeChoices(config.modes, history, nowMs)
                    if (modeChoices.isNotEmpty() && activeMode(config.modes, loadSessionMode(this@LockActivity), nowMs, loadSessionUntil(this@LockActivity)) == null) {
                        Text("Start a mode with it (optional)", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 20.dp, bottom = 4.dp))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            item { FilterChip(selected = skipMode == null, onClick = { skipMode = null }, label = { Text("None") }, shape = MaterialTheme.shapes.medium, colors = choiceColors()) }
                            items(modeChoices) { mode ->
                                FilterChip(selected = skipMode == mode.id, onClick = { skipMode = mode.id }, label = { Text(mode.name) }, shape = MaterialTheme.shapes.medium, colors = choiceColors())
                            }
                        }
                        if (skipMode != null) Text("Runs for the same $skipMinutes minutes.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                    }
                    if (message.isNotEmpty()) Text(message, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 12.dp))
                    Spacer(Modifier.height(28.dp))
                    BigButton("Continue", {
                        pendingSkip = skipMinutes
                        pendingMode = skipMode
                        message = ""
                        update(requestUnlock(state, nowMs))
                        choosingSkip = false
                        entering = true
                    })
                    QuietButton("Cancel", ::cancelSkip)
                }
                SleepStep.WAIT -> Column(page.padding(bottom = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    header()
                    Spacer(Modifier.weight(1f))
                    if (delayMs > 0) {
                        Text(formatCountdown(delayMs), style = MaterialTheme.typography.displayMedium.copy(fontFeatureSettings = "tnum"))
                        Text("Take a breath. You can skip when this ends.", color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                    } else {
                        Text("Confirm it is you", style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
                        if (message.isNotEmpty()) Text(message, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp))
                    }
                    Spacer(Modifier.weight(1f))
                    if (delayMs <= 0) BigButton("Confirm", { scan() })
                    QuietButton("Cancel", ::cancelSkip)
                }
            }
        }
    }

    @Composable
    private fun NightProgress(config: Config, untilEnd: Int) {
        val total = (toMinutes(config.schedule.end) - toMinutes(config.schedule.start) + MINUTES_PER_DAY) % MINUTES_PER_DAY
        val passed = (1f - untilEnd.toFloat() / total.coerceAtLeast(1)).coerceIn(0f, 1f)
        Box(Modifier.padding(top = 14.dp).fillMaxWidth(0.5f).height(4.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.1f))) {
            Box(Modifier.fillMaxWidth(passed).fillMaxHeight().clip(CircleShape).background(MaterialTheme.colorScheme.primary))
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
