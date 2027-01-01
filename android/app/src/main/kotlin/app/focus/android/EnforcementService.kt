package app.focus.android

import android.app.Notification
import android.app.KeyguardManager
import android.app.NotificationChannel
import android.os.PowerManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import app.focus.core.epochMs
import app.focus.core.clockTime
import app.focus.core.Config
import app.focus.core.EventKind
import app.focus.core.windDownKey
import app.focus.core.windDownMinutes
import app.focus.core.isInBlockWindow
import app.focus.core.isBypassActive
import app.focus.core.InstalledApp
import app.focus.core.ModePlan
import app.focus.core.activeMode
import app.focus.core.browsersIn
import app.focus.core.vpnWanted
import app.focus.core.webAppShown
import app.focus.core.modeSites
import app.focus.core.buildPlan
import app.focus.core.planVerdict
import app.focus.core.isConfigured
import app.focus.core.isMorningPromptDue
import app.focus.core.PomodoroPhase
import app.focus.core.isFocusing
import app.focus.core.isPomodoroActive
import app.focus.core.lockCovers
import app.focus.core.needsCategory
import app.focus.core.sleepBlockedPackages
import app.focus.core.Verdict
import java.time.LocalDateTime
import java.time.ZoneId

private const val CHANNEL = "enforcement"
private const val NOTIFICATION_ID = 1
private const val WIND_DOWN_ID = 2
private const val WIND_DOWN_CHANNEL = "wind_down"
private const val POMODORO_CHANNEL = "pomodoro"
private const val POMODORO_ALERT_ID = 3
private const val TICK_MS = 250L
private const val RELAUNCH_GAP_MS = 1500L
private const val CACHE_MS = 30_000L
private const val VPN_RETRY_MS = 3_000L
private const val BEAT_MS = 30_000L
private const val INITIAL_LOOKBACK_MS = 6 * 60 * 60_000L
private const val ACTION_END = "app.focus.android.END_SESSION"
private const val ACTION_LOCK = "app.focus.android.LOCK_NOW"
private const val ACTION_POMODORO = "app.focus.android.STOP_POMODORO"

data class Banner(val kind: Kind, val until: Long, val label: String = "", val sleepNext: Boolean = false) {
    enum class Kind { IDLE, SESSION, UNLOCKED, POMODORO }
}

class EnforcementService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private var apps: List<InstalledApp> = emptyList()
    private var plan = ModePlan(null, emptyMap(), emptySet(), emptySet(), emptySet())
    private var planKey = ""
    private var allowed: Set<String> = emptySet()
    private var essential: Set<String> = emptySet()
    private var sleepBlocked: Set<String> = emptySet()
    private var exempt: Set<String> = emptySet()
    private var neverCover: Set<String> = emptySet()
    private var browsers: Set<String> = emptySet()
    private var cachedAt = 0L
    private var current: String? = null
    private var visible: Set<String> = emptySet()
    private var currentClass = ""
    private var lastWebApp: String? = null
    private var lastQueryAt = 0L
    private var lastLaunchAt = 0L
    private var lastCategoryAt = 0L
    private var shownBanner: Banner? = null
    private var anchor: View? = null
    private var lastPerms = ""
    private var lastDecision = ""
    private var lastBeatAt = 0L
    private var lastBrowserAt = 0L
    private var lastVpnStartAt = 0L
    private var vpnModeId: String? = null
    private var vpnOk = false
    private var anySites = false

    private val tick = object : Runnable {
        override fun run() {
            runCatching { enforce() }.onFailure { logEvent(this@EnforcementService, "ERROR tick: $it") }
            handler.postDelayed(this, TICK_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java)
            .apply {
                createNotificationChannel(NotificationChannel(CHANNEL, "Focus", NotificationManager.IMPORTANCE_LOW))
                createNotificationChannel(NotificationChannel(WIND_DOWN_CHANNEL, "Sleep hours reminder", NotificationManager.IMPORTANCE_DEFAULT))
                createNotificationChannel(NotificationChannel(CODES_CHANNEL, "Sign-in codes", NotificationManager.IMPORTANCE_HIGH))
                createNotificationChannel(NotificationChannel(POMODORO_CHANNEL, "Pomodoro", NotificationManager.IMPORTANCE_HIGH))
            }
        startForeground(NOTIFICATION_ID, notification(Banner(Banner.Kind.IDLE, 0L)))
        lastWebApp = loadLastWebApp(this)
        logEvent(this, "service created")
        CodesHub.start(this)
        handler.post(tick)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        cachedAt = 0
        logEvent(this, "service start command")
        return START_STICKY
    }

    override fun onDestroy() {
        logEvent(this, "service destroyed")
        handler.removeCallbacks(tick)
        CodesHub.stop(this)
        anchor?.let { getSystemService(WindowManager::class.java).removeView(it) }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun ensureAnchor() {
        if (anchor != null) return
        val params = WindowManager.LayoutParams(
            1, 1, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.START }
        val view = View(this)
        runCatching { getSystemService(WindowManager::class.java).addView(view, params) }
            .onSuccess { anchor = view; logEvent(this, "overlay anchor added") }
            .onFailure { logEvent(this, "ERROR overlay anchor: $it") }
    }

    private var launcherPackage: String? = null

    private fun refreshCache(config: Config, now: Long) {
        if (now - cachedAt < CACHE_MS) return
        cachedAt = now
        essential = essentialApps(this)
        apps = launchableApps(this)
        sleepBlocked = sleepBlockedPackages(apps, config, essential + config.extraAllowed)
        allowed = essential + config.extraAllowed
        val launcher = launcherPackage(this)
        sleepBlocked += setOfNotNull(launcher)
        launcherPackage = launcher
        anySites = config.modes.any { modeSites(it, config.definitions).isNotEmpty() }
        vpnOk = vpnPermitted(this)
        browsers = browsersIn(apps, config.definitions)
        neverCover = allowed + setOfNotNull(launcher, "$packageName/ui")
        exempt = neverCover
    }

    private fun trackForeground(now: Long) {
        val from = if (lastQueryAt == 0L) now - INITIAL_LOOKBACK_MS else lastQueryAt - TICK_MS
        lastQueryAt = now
        val scan = foregroundApp(this, from, now, visible, lastWebApp)
        visible = scan.visible
        if (scan.lastWebApp != lastWebApp) {
            lastWebApp = scan.lastWebApp
            saveLastWebApp(this, lastWebApp)
        }
        val found = scan.latest ?: return
        if (isCredentialPrompt(found.packageName, found.className)) return
        val isOwnSettings = found.packageName == packageName && !found.className.endsWith("LockActivity")
        val next = if (isOwnSettings) "$packageName/ui" else found.packageName
        if (next != current) logEvent(this, "foreground ${found.packageName}/${found.className.substringAfterLast('.')}")
        current = next
        currentClass = found.className
        foregroundPackage = next
    }

    private fun visiblePackages(): List<String> = visible.filter { it.substringBefore('/') != launcherPackage && !isCredentialPrompt(it.substringBefore('/'), it.substringAfter('/')) }.map { activity ->
        val pkg = activity.substringBefore('/')
        if (pkg == packageName && !activity.endsWith("LockActivity")) "$pkg/ui" else pkg
    }.distinct()

    /** Web apps on screen. Kept apart from the packages above, because their browser is still the app the VPN has to cover. */
    private fun visibleWebApps(): List<String> =
        (listOf(currentClass) + visible.map { it.substringAfter('/') }).mapNotNull { webAppShown(it, lastWebApp) }.distinct()

    // Fingerprint and PIN prompts (Google Pay, banking apps) are drawn by Settings, which Sleep may block.
    private fun isCredentialPrompt(pkg: String, activity: String) =
        pkg == "com.android.settings" && activity.substringAfterLast('.').startsWith("ConfirmDeviceCredential")

    private fun enforce() {
        val now = System.currentTimeMillis()
        val config = loadConfig(this)
        pomodoroTick(now)
        val pomodoro = loadPomodoro(this)?.takeIf { isPomodoroActive(it, now) }
        val sessionUntil = loadSessionUntil(this)
        val active = activeMode(config.modes, loadSessionMode(this), now, sessionUntil)
        val bypassUntil = loadLockState(this).bypassUntil
        val unlocked = isBypassActive(now, bypassUntil) && isInBlockWindow(LocalDateTime.now(), config.schedule)
        updateNotification(
            when {
                unlocked -> Banner(Banner.Kind.UNLOCKED, bypassUntil)
                active != null -> Banner(Banner.Kind.SESSION, sessionUntil, active.name, sleepNext = lockHeldUntil(this, config) > 0)
                pomodoro != null -> Banner(Banner.Kind.POMODORO, pomodoro.until, if (pomodoro.phase == PomodoroPhase.FOCUS) "Focus" else "Break")
                else -> Banner(Banner.Kind.IDLE, 0L)
            },
        )
        windDown(config)
        maybeAutoUpdate(this, now)
        val perms = "usage=${hasUsageAccess(this)} overlay=${hasOverlayAccess(this)}"
        if (perms != lastPerms) logEvent(this, "permissions $perms").also { lastPerms = perms }
        if (now - lastBeatAt > BEAT_MS) {
            lastBeatAt = now
            logEvent(this, "alive fg=$current gated=${plan.gatedBy.size} allowed=${allowed.size} anchor=${anchor != null}")
        }
        if (!hasUsageAccess(this) || !hasOverlayAccess(this)) return
        ensureAnchor()
        refreshCache(config, now)
        val key = "${active?.id}|$cachedAt"
        if (key != planKey) {
            planKey = key
            plan = buildPlan(apps, config.modes, config.definitions, active, neverCover + browsers, exempt + browsers)
        }
        trackForeground(now)
        syncBrowsing(config, now, active?.id)
        val latest = current ?: return
        val clock = LocalDateTime.now()
        val lockNeeded = lockShown(this, config, clock)
        fun needsCover(pkg: String) = if (lockNeeded) lockCovers(pkg, sleepBlocked, allowed) else planVerdict(pkg, plan) != Verdict.ALLOW
        val foreground = (visibleWebApps() + latest + visiblePackages()).firstOrNull(::needsCover) ?: latest
        val verdict = planVerdict(foreground, plan)
        val covered = if (lockNeeded) lockCovers(foreground, sleepBlocked, allowed) else verdict != Verdict.ALLOW
        morningPrompt(now, clock, config, lockNeeded || active != null || isPomodoroActive(loadPomodoro(this), now))
        val decision = "fg=$foreground lock=$lockNeeded gatedBy=${plan.gatedBy[foreground]} inAllowed=${foreground in allowed} session=${active?.id} covered=$covered verdict=$verdict"
        if (decision != lastDecision) logEvent(this, "decision $decision").also { lastDecision = decision }
        if (!covered && !lockNeeded) return askCategory(foreground, config, now)
        if (!covered || now - lastLaunchAt < RELAUNCH_GAP_MS) return
        lastLaunchAt = now
        val target = if (lockNeeded) LockActivity::class.java else BlockActivity::class.java
        val focusing = isFocusing(loadPomodoro(this), now)
        // A notice with no running mode sends the app home without a prompt, so offers stay quiet while focusing.
        val kind = if (verdict == Verdict.NOTICE || (focusing && !lockNeeded)) BlockActivity.KIND_NOTICE else BlockActivity.KIND_OFFER
        logEvent(this, "launching ${target.simpleName} over $foreground")
        runCatching {
            startActivity(
                Intent(this, target)
                    .putExtra(BlockActivity.EXTRA_PACKAGE, foreground)
                    .putExtra(BlockActivity.EXTRA_KIND, kind)
                    .putExtra(BlockActivity.EXTRA_MODE, plan.gatedBy[foreground])
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NO_USER_ACTION),
            )
        }.onFailure { logEvent(this, "ERROR startActivity: $it") }
    }

    /** The address-bar reader and the VPN run only while a browser is in front, and only with Website blocking on. */
    private fun syncBrowsing(config: Config, now: Long, activeId: String?) {
        val browserInFront = (listOfNotNull(current) + visiblePackages()).any { it in browsers }
        if (browserInFront) lastBrowserAt = now
        val on = config.websiteBlocking && isConfigured(config)
        setSiteWatcher(this, on && browserInFront)
        val wanted = on && vpnOk && anySites && vpnWanted(lastBrowserAt, now)
        // Browsers cache lookups, so a mode starting or ending restarts the VPN and with it their cache.
        if (activeId != vpnModeId && FocusVpnService.running) {
            vpnModeId = activeId
            return FocusVpnService.stop(this)
        }
        vpnModeId = activeId
        val tunnelStale = FocusVpnService.running && FocusVpnService.tunnelBrowsers != browsers - packageName
        if (wanted && (!FocusVpnService.running || tunnelStale)) {
            if (now - lastVpnStartAt < VPN_RETRY_MS) return
            lastVpnStartAt = now
            FocusVpnService.start(this)
        } else if (!wanted && FocusVpnService.running) FocusVpnService.stop(this)
    }

    private fun askCategory(foreground: String, config: Config, now: Long) {
        if (!isConfigured(config) || now - lastCategoryAt < RELAUNCH_GAP_MS) return
        val app = apps.firstOrNull { it.packageName == foreground } ?: return
        if (!needsCategory(app, config.definitions, neverCover + browsers)) return
        lastCategoryAt = now
        logEvent(this, "asking for a category for $foreground")
        runCatching {
            startActivity(
                Intent(this, CategorizeActivity::class.java)
                    .putExtra(CategorizeActivity.EXTRA_PACKAGE, foreground)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NO_USER_ACTION),
            )
        }.onFailure { logEvent(this, "ERROR startActivity: $it") }
    }

    private fun morningPrompt(now: Long, clock: LocalDateTime, config: Config, busy: Boolean) {
        if (!isConfigured(config) || !loadMorningPromptOn(this)) return
        val prompted = loadMorningPromptedAt(this)
        // The first run only records the time, so installing mid-day doesn't open it.
        if (prompted == 0L) return saveMorningPromptedAt(this, now)
        val inUse = getSystemService(PowerManager::class.java).isInteractive && !getSystemService(KeyguardManager::class.java).isKeyguardLocked
        if (!isMorningPromptDue(clock, ZoneId.systemDefault(), config.schedule, prompted, inUse, busy)) return
        saveMorningPromptedAt(this, now)
        logEvent(this, "morning prompt")
        runCatching {
            startActivity(
                Intent(this, MainActivity::class.java).putExtra(EXTRA_TAB, SettingsTab.POMODORO.name)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            )
        }.onFailure { logEvent(this, "ERROR morning prompt: $it") }
    }

    private fun pomodoroTick(now: Long) {
        val ended = advanceFocus(this, now) ?: return
        val (title, text) = if (ended == PomodoroPhase.FOCUS) {
            val today = loadPomodoroSummary(this)?.today
            "Focus done" to "Take a real 5-minute break: stand up, stretch, look away from the screen." + (today?.let { " Today: ${it.count} pomodoro${if (it.count == 1) "" else "s"}." } ?: "")
        } else {
            "Break is over" to "Start another pomodoro when you are ready."
        }
        getSystemService(NotificationManager::class.java).notify(
            POMODORO_ALERT_ID,
            Notification.Builder(this, POMODORO_CHANNEL)
                .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
                .setContentTitle(title)
                .setContentText(text)
                .setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(this, 3, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
                .build(),
        )
    }

    private fun windDown(config: Config) {
        val clock = LocalDateTime.now()
        val key = windDownKey(clock, config.schedule) ?: return
        if (!isConfigured(config) || key == loadWindDownKey(this)) return
        saveWindDownKey(this, key)
        val minutes = windDownMinutes(clock, config.schedule)
        val zone = ZoneId.systemDefault()
        val sessionUntil = loadSessionUntil(this)
        val running = activeMode(config.modes, loadSessionMode(this), epochMs(clock, zone), sessionUntil)
            ?.takeIf { sessionUntil > epochMs(clock.plusMinutes(minutes.toLong()), zone) }
        val lockText = if (running == null) "at ${config.schedule.start}" else "at ${clockTime(sessionUntil, zone)}, when ${running.name} ends"
        getSystemService(NotificationManager::class.java).notify(
            WIND_DOWN_ID,
            Notification.Builder(this, WIND_DOWN_CHANNEL)
                .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
                .setContentTitle("Sleep hours in $minutes min")
                .setContentText("Wrap up what you are doing. Focus locks $lockText.")
                .setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(this, 2, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
                .build(),
        )
        logEvent(this, "wind-down reminder shown, $minutes min left")
    }

    private fun updateNotification(banner: Banner) {
        if (banner == shownBanner) return
        shownBanner = banner
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(banner))
    }

    private fun notification(banner: Banner): Notification {
        val builder = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
            .setOngoing(true)
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
        fun action(label: String, code: Int, name: String) =
            Notification.Action.Builder(null, label, PendingIntent.getBroadcast(this, code, Intent(this, EndSessionReceiver::class.java).setAction(name), PendingIntent.FLAG_IMMUTABLE)).build()
        when (banner.kind) {
            Banner.Kind.SESSION -> builder.setContentTitle(banner.label)
                .setContentText("Until ${clockTime(banner.until, ZoneId.systemDefault())}${if (banner.sleepNext) ", then sleep hours start" else ""}")
                .setWhen(banner.until).setUsesChronometer(true).setChronometerCountDown(true)
                .addAction(action("End now", 0, ACTION_END))
            Banner.Kind.UNLOCKED -> builder.setContentTitle("Unlocked for sleep hours")
                .setWhen(banner.until).setUsesChronometer(true).setChronometerCountDown(true)
                .addAction(action("Lock now", 1, ACTION_LOCK))
            Banner.Kind.POMODORO -> builder.setContentTitle(banner.label)
                .setWhen(banner.until).setUsesChronometer(true).setChronometerCountDown(true)
                .addAction(action(if (banner.label == "Focus") "Stop" else "End break", 2, ACTION_POMODORO))
            Banner.Kind.IDLE -> builder.setContentTitle("Focus is on")
        }
        return builder.build()
    }

    companion object {
        fun start(context: Context) {
            context.startForegroundService(Intent(context, EnforcementService::class.java))
        }
    }
}

class EndSessionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_POMODORO) {
            stopFocus(context)
            logEvent(context, "pomodoro stopped from the notification")
        } else if (intent.action == ACTION_LOCK) {
            saveLockState(context, loadLockState(context).copy(bypassUntil = 0))
            endEvent(context, setOf(EventKind.UNLOCK, EventKind.GRACE, EventKind.SKIP), System.currentTimeMillis())
            logEvent(context, "unlock ended early from the notification")
        } else {
            endSession(context, "ended from the notification")
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) EnforcementService.start(context)
    }
}
