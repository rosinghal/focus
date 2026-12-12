package app.focus.android

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import app.focus.core.SITE_SNOOZE_MS
import app.focus.core.activeMode
import app.focus.core.addSiteTime
import app.focus.core.siteBlockedHere
import app.focus.core.hostOf
import app.focus.core.isConfigured
import app.focus.core.isLockShown
import app.focus.core.siteTimeNeedsCategory
import app.focus.core.visitedSite
import java.time.LocalDateTime
import java.time.ZoneId

private const val POLL_MS = 3_000L
private const val CATEGORY_GAP_MS = 60_000L

/** Read-only: while a browser is in front it reads the address bar every few seconds and adds up time per site. */
class SiteWatcher : AccessibilityService() {
    private val handler = Handler(Looper.getMainLooper())
    private var times: Map<String, Map<Long, Long>> = emptyMap()
    private var lastAskAt = 0L
    private var lastPollAt = 0L

    private val poll = object : Runnable {
        override fun run() {
            runCatching { check() }.onFailure { logEvent(this@SiteWatcher, "ERROR site watcher: $it") }
            handler.postDelayed(this, POLL_MS)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        serviceInfo = serviceInfo?.apply { packageNames = browserPackages(this@SiteWatcher).toTypedArray() }
        times = loadSiteTimes(this)
        lastPollAt = System.currentTimeMillis()
        logEvent(this, "site watcher connected")
        handler.post(poll)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        handler.removeCallbacks(poll)
        super.onDestroy()
    }

    private fun check() {
        val now = System.currentTimeMillis()
        val delta = (now - lastPollAt).coerceIn(0, 2 * POLL_MS)
        lastPollAt = now
        val browser = foregroundPackage ?: return
        if (!getSystemService(PowerManager::class.java).isInteractive) return
        if (browser !in browserPackages(this)) return
        val host = addressBarText(browser)?.let(::hostOf) ?: return
        val site = visitedSite(host) ?: return
        val config = loadConfig(this)
        if (!isConfigured(config)) return
        val active = activeMode(config.modes, loadSessionMode(this), now, loadSessionUntil(this))
        if (siteBlockedHere(host, config.modes, config.definitions, active)) return offerBlockedSite(this, host, browser)
        times = addSiteTime(times, site, now, delta)
        saveSiteTimes(this, times)
        if (now - lastAskAt < CATEGORY_GAP_MS) return
        if (!siteTimeNeedsCategory(times, site, now, config.definitions, loadSiteSnoozedUntil(this, site))) return
        if (isLockShown(LocalDateTime.now(), ZoneId.systemDefault(), config.schedule, loadLockState(this), true, loadPreviewUntil(this))) return
        lastAskAt = now
        logEvent(this, "$site used for 5 minutes, asking for a category")
        startActivity(
            Intent(this, CategorizeActivity::class.java)
                .putExtra(CategorizeActivity.EXTRA_SITE, site)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NO_USER_ACTION),
        )
    }

    private fun addressBarText(browser: String): String? {
        val root = rootInActiveWindow ?: return null
        if (root.packageName?.toString() != browser) return null
        val ids = listOf("$browser:id/url_bar", "$browser:id/mozac_browser_toolbar_url_view", "$browser:id/location_bar_edit_text", "$browser:id/url")
        return ids.firstNotNullOfOrNull { id -> root.findAccessibilityNodeInfosByViewId(id).firstNotNullOfOrNull { it.text?.toString()?.takeIf(String::isNotBlank) } }
    }

    companion object {
        val component: (Context) -> ComponentName = { ComponentName(it, SiteWatcher::class.java) }
    }
}

fun canWriteSecureSettings(context: Context): Boolean =
    context.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") == PackageManager.PERMISSION_GRANTED

fun siteWatcherEnabled(context: Context): Boolean = enabledServices(context).contains(SiteWatcher.component(context).flattenToString())

private fun enabledServices(context: Context): List<String> =
    Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty().split(':').filter { it.isNotBlank() }

/**
 * Turns the watcher on or off without Android's settings page. Needs the one-time adb grant. It is on only while a
 * browser is in front, because payment apps refuse to run next to an enabled accessibility service.
 */
fun setSiteWatcher(context: Context, enabled: Boolean) {
    if (!canWriteSecureSettings(context)) return
    val name = SiteWatcher.component(context).flattenToString()
    val current = enabledServices(context)
    if (enabled == current.contains(name)) return
    val next = if (enabled) current + name else current - name
    runCatching {
        Settings.Secure.putString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, next.joinToString(":"))
        Settings.Secure.putInt(context.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, if (next.isEmpty()) 0 else 1)
        logEvent(context, "site watcher ${if (enabled) "enabled" else "disabled"}")
    }.onFailure { logEvent(context, "ERROR site watcher switch: $it") }
}
