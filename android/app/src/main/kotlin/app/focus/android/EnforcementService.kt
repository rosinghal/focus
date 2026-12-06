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
import app.focus.core.blockedPackages
import app.focus.core.isSessionActive
import app.focus.core.shouldBlockApp

private const val CHANNEL = "enforcement"
private const val NOTIFICATION_ID = 1
private const val TICK_MS = 1000L
private const val ACTION_END = "app.focus.android.END_SESSION"

class EnforcementService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private var blocked: Set<String> = emptySet()
    private var lastBlockedAt = 0L
    private var shownSessionUntil = -1L

    private val tick = object : Runnable {
        override fun run() {
            enforce()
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
        blocked = blockedPackages(launchableApps(this), loadEntertainment(this))
        return START_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun enforce() {
        val now = System.currentTimeMillis()
        val sessionUntil = loadSessionUntil(this)
        val active = if (isSessionActive(now, sessionUntil)) sessionUntil else 0L
        if (active != shownSessionUntil) {
            shownSessionUntil = active
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(active))
        }
        if (!hasUsageAccess(this) || !hasOverlayAccess(this)) return
        val current = foregroundPackage(this, now) ?: return
        if (shouldBlockApp(current, blocked, now, sessionUntil) && now - lastBlockedAt > 1500) {
            lastBlockedAt = now
            startActivity(
                Intent(this, BlockActivity::class.java)
                    .putExtra(BlockActivity.EXTRA_PACKAGE, current)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            )
        }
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
