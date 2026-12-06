package app.focus.android

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import app.focus.core.Config
import app.focus.core.blockedPackages
import app.focus.core.isConfigured
import app.focus.core.isLockRequired
import app.focus.core.isSessionActive
import app.focus.core.lockCovers
import app.focus.core.shouldBlockApp
import java.time.LocalDateTime
import java.time.ZoneId

private const val CHANNEL = "enforcement"
private const val NOTIFICATION_ID = 1
private const val TICK_MS = 1000L
private const val RELAUNCH_GAP_MS = 1500L
private const val CACHE_MS = 30_000L
private const val INITIAL_LOOKBACK_MS = 60 * 60_000L
private const val ACTION_END = "app.focus.android.END_SESSION"

class EnforcementService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private var blocked: Set<String> = emptySet()
    private var allowed: Set<String> = emptySet()
    private var cachedAt = 0L
    private var current: String? = null
    private var lastQueryAt = 0L
    private var lastLaunchAt = 0L
    private var shownSessionUntil = -1L

    private val tick = object : Runnable {
        override fun run() {
            runCatching { enforce() }
            handler.postDelayed(this, TICK_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "Focus", NotificationManager.IMPORTANCE_LOW))
        startForeground(NOTIFICATION_ID, notification(0))
        handler.post(tick)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        cachedAt = 0
        return START_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun refreshCache(config: Config, now: Long) {
        if (now - cachedAt < CACHE_MS) return
        cachedAt = now
        allowed = essentialApps(this) + config.extraAllowed
        blocked = blockedPackages(launchableApps(this), config.entertainment, allowed)
    }

    private fun trackForeground(now: Long) {
        val from = if (lastQueryAt == 0L) now - INITIAL_LOOKBACK_MS else lastQueryAt - TICK_MS
        lastQueryAt = now
        val found = foregroundApp(this, from, now) ?: return
        val isOwnSettings = found.packageName == packageName && !found.className.endsWith("LockActivity")
        current = if (isOwnSettings) "$packageName/ui" else found.packageName
    }

    private fun enforce() {
        val now = System.currentTimeMillis()
        val config = loadConfig(this)
        val sessionUntil = loadSessionUntil(this)
        updateNotification(if (isSessionActive(now, sessionUntil)) sessionUntil else 0L)
        if (!hasUsageAccess(this) || !hasOverlayAccess(this)) return
        refreshCache(config, now)
        trackForeground(now)
        val foreground = current ?: return
        val clock = LocalDateTime.now()
        val lockNeeded = isLockRequired(clock, ZoneId.systemDefault(), config.schedule, loadLockState(this), isConfigured(config))
        val covered = if (lockNeeded) lockCovers(foreground, allowed) else shouldBlockApp(foreground, blocked, now, sessionUntil)
        if (!covered || now - lastLaunchAt < RELAUNCH_GAP_MS) return
        lastLaunchAt = now
        val target = if (lockNeeded) LockActivity::class.java else BlockActivity::class.java
        startActivity(
            Intent(this, target)
                .putExtra(BlockActivity.EXTRA_PACKAGE, foreground)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        )
    }

    private fun updateNotification(sessionUntil: Long) {
        if (sessionUntil == shownSessionUntil) return
        shownSessionUntil = sessionUntil
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(sessionUntil))
    }

    private fun notification(sessionUntil: Long): Notification {
        val builder = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
            .setOngoing(true)
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
        if (sessionUntil > 0) {
            val end = PendingIntent.getBroadcast(this, 0, Intent(this, EndSessionReceiver::class.java).setAction(ACTION_END), PendingIntent.FLAG_IMMUTABLE)
            builder.setContentTitle("Entertainment mode")
                .setWhen(sessionUntil)
                .setUsesChronometer(true)
                .setChronometerCountDown(true)
                .addAction(Notification.Action.Builder(null, "End now", end).build())
        } else {
            builder.setContentTitle("Focus is on")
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
        saveSessionUntil(context, 0)
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) EnforcementService.start(context)
    }
}
