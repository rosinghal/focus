package app.focus.android

import android.accessibilityservice.AccessibilityService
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
import app.focus.core.Config
import app.focus.core.BlockedPage
import app.focus.core.activeMode
import app.focus.core.addSiteTime
import app.focus.core.afterBlockedRead
import app.focus.core.blockedEntryFor
import app.focus.core.blockedSites
import app.focus.core.browsersIn
import app.focus.core.hostOf
import app.focus.core.isConfigured
import app.focus.core.isLockShown
import app.focus.core.isPrivateLabel
import app.focus.core.siteOfHost
import app.focus.core.siteTimeNeedsCategory
import java.time.LocalDateTime
import java.time.ZoneId

private const val POLL_MS = 3_000L
private const val EVENT_READ_MS = 250L
private const val CATEGORY_GAP_MS = 60_000L
private const val BROWSERS_TTL_MS = 30_000L
private const val CONFIG_TTL_MS = 2_000L
private const val MAX_NODES = 400

/**
 * The blocked site the address bar last showed, shared with the VPN in this process. It outlives the browser leaving
 * the front, so the page is refused again as soon as you return to it.
 */
object SeenPage {
    @Volatile
    var blockedEntry: String? = null
        set(value) {
            if (value != field) offeredFor = null
            field = value
        }

    /** Offered once per visit: browsers retry a refused page on their own, and that must not bring the offer back. */
    @Volatile
    var offeredFor: String? = null
}

/** Read-only: while a browser is in front it reads the address bar to block the page you see and add up time per site. */
class SiteWatcher : AccessibilityService() {
    private val handler = Handler(Looper.getMainLooper())
    private var times: Map<String, Map<Long, Long>> = emptyMap()
    private var lastAskAt = 0L
    private var lastPollAt = 0L
    private var browsers = emptySet<String>()
    private var browsersAt = 0L
    private var config = Config()
    private var configAt = 0L
    private var readPending = false
    private var blockedPage: BlockedPage? = null

    private val poll = object : Runnable {
        override fun run() {
            runCatching { read(countTime = true) }.onFailure { logEvent(this@SiteWatcher, "ERROR site watcher: $it") }
            handler.postDelayed(this, POLL_MS)
        }
    }

    private val eventRead = Runnable {
        readPending = false
        runCatching { read(countTime = false) }.onFailure { logEvent(this, "ERROR site watcher: $it") }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        refreshBrowsers(System.currentTimeMillis())
        times = loadSiteTimes(this)
        lastPollAt = System.currentTimeMillis()
        logEvent(this, "site watcher connected")
        handler.post(poll)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.packageName?.toString() !in browsers || readPending) return
        readPending = true
        handler.postDelayed(eventRead, EVENT_READ_MS)
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        handler.removeCallbacks(poll)
        handler.removeCallbacks(eventRead)
        super.onDestroy()
    }

    private fun refreshBrowsers(now: Long) {
        if (now - configAt > CONFIG_TTL_MS) {
            config = loadConfig(this)
            configAt = now
        }
        if (now - browsersAt < BROWSERS_TTL_MS) return
        browsersAt = now
        val next = browsersIn(launchableApps(this), config.definitions)
        if (next == browsers) return
        browsers = next
        serviceInfo = serviceInfo?.apply { packageNames = next.toTypedArray() }
    }

    private fun read(countTime: Boolean) {
        val now = System.currentTimeMillis()
        val delta = if (countTime) (now - lastPollAt).coerceIn(0, 2 * POLL_MS) else 0L
        if (countTime) lastPollAt = now
        refreshBrowsers(now)
        val browser = foregroundPackage?.takeIf { it in browsers } ?: return
        if (!getSystemService(PowerManager::class.java).isInteractive || !isConfigured(config)) return
        val root = rootInActiveWindow?.takeIf { it.packageName?.toString() == browser } ?: return
        // While you type, the bar holds your text and suggestions, not the page you are on.
        val bar = addressBar(root, browser)?.takeIf { !it.isFocused } ?: return
        val host = bar.text?.toString()?.let(::hostOf)
        val active = activeMode(config.modes, loadSessionMode(this), now, loadSessionUntil(this))
        val blocked = host?.let { blockedEntryFor(it, blockedSites(config.modes, config.definitions, active)) }
        SeenPage.blockedEntry = blocked
        val (page, offer) = afterBlockedRead(blockedPage, blocked, now)
        blockedPage = page
        if (host == null) return
        if (blocked != null) {
            if (offer) {
                SeenPage.offeredFor = null
                offerBlockedSite(this, host, browser)
            }
            return
        }
        if (!countTime || isPrivate(root)) return
        val site = siteOfHost(host)
        times = addSiteTime(times, site, now, delta)
        saveSiteTimes(this, times)
        askCategory(site, now)
    }

    private fun askCategory(site: String, now: Long) {
        if (now - lastAskAt < CATEGORY_GAP_MS) return
        if (!siteTimeNeedsCategory(times, site, now, config.definitions, loadSiteSnoozedUntil(this, site))) return
        if (isLockShown(LocalDateTime.now(), ZoneId.systemDefault(), config.schedule, loadLockState(this), true, loadPreviewUntil(this))) return
        lastAskAt = now
        logEvent(this, "$site used for 15 minutes, asking for a category")
        startActivity(
            Intent(this, CategorizeActivity::class.java)
                .putExtra(CategorizeActivity.EXTRA_SITE, site)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NO_USER_ACTION),
        )
    }

    private fun addressBar(root: AccessibilityNodeInfo, browser: String): AccessibilityNodeInfo? {
        val ids = listOf("$browser:id/url_bar", "$browser:id/mozac_browser_toolbar_url_view", "$browser:id/location_bar_edit_text", "$browser:id/url")
        return ids.firstNotNullOfOrNull { id -> root.findAccessibilityNodeInfosByViewId(id).firstOrNull { !it.text.isNullOrBlank() } }
    }

    /** Looks at the browser's own controls only, never inside the page, for an incognito or private marker. */
    private fun isPrivate(root: AccessibilityNodeInfo): Boolean {
        val queue = ArrayDeque(listOf(root))
        var seen = 0
        while (queue.isNotEmpty() && seen < MAX_NODES) {
            val node = queue.removeFirst()
            seen++
            if (node.className?.toString() == "android.webkit.WebView") continue
            val labels = listOfNotNull(node.viewIdResourceName, node.contentDescription?.toString(), node.text?.toString())
            if (labels.any(::isPrivateLabel)) return true
            for (i in 0 until node.childCount) node.getChild(i)?.let(queue::addLast)
        }
        return false
    }

    companion object {
        val component: (Context) -> ComponentName = { ComponentName(it, SiteWatcher::class.java) }
    }
}

fun canWriteSecureSettings(context: Context): Boolean =
    context.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") == PackageManager.PERMISSION_GRANTED

fun siteWatcherEnabled(context: Context): Boolean = enabledServices(context).contains(SiteWatcher.component(context).flattenToString())

/** Focus can read the address bar: it switches the reader itself (adb grant) or you turned it on in Accessibility settings. */
fun addressBarReadable(context: Context): Boolean = canWriteSecureSettings(context) || siteWatcherEnabled(context)

private fun enabledServices(context: Context): List<String> =
    Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty().split(':').filter { it.isNotBlank() }

/**
 * Turns the reader on or off without Android's settings page. Needs the one-time adb grant. It is on only while a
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
        logEvent(context, "address bar reader ${if (enabled) "enabled" else "disabled"}")
    }.onFailure { logEvent(context, "ERROR address bar reader switch: $it") }
}
