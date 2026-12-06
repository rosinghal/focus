package app.focus.android

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import app.focus.core.Verdict
import app.focus.core.hostOf
import app.focus.core.isConfigured
import app.focus.core.isLockRequired
import app.focus.core.siteVerdict
import java.time.LocalDateTime
import java.time.ZoneId

val URL_BAR_IDS: Map<String, List<String>> = mapOf(
    "com.android.chrome" to listOf("com.android.chrome:id/url_bar"),
    "com.chrome.beta" to listOf("com.chrome.beta:id/url_bar"),
    "com.chrome.dev" to listOf("com.chrome.dev:id/url_bar"),
    "org.mozilla.firefox" to listOf("org.mozilla.firefox:id/mozac_browser_toolbar_url_view", "org.mozilla.firefox:id/url_bar_title"),
    "org.mozilla.fenix" to listOf("org.mozilla.fenix:id/mozac_browser_toolbar_url_view"),
    "com.brave.browser" to listOf("com.brave.browser:id/url_bar"),
    "com.microsoft.emmx" to listOf("com.microsoft.emmx:id/url_bar"),
    "com.sec.android.app.sbrowser" to listOf("com.sec.android.app.sbrowser:id/location_bar_edit_text"),
    "com.opera.browser" to listOf("com.opera.browser:id/url_field"),
    "com.vivaldi.browser" to listOf("com.vivaldi.browser:id/url_bar"),
    "com.duckduckgo.mobile.android" to listOf("com.duckduckgo.mobile.android:id/omnibarTextInput"),
)

private const val RELAUNCH_GAP_MS = 1500L
private const val TICK_MS = 1000L

class SiteWatcherService : AccessibilityService() {
    private val handler = Handler(Looper.getMainLooper())
    private var lastLaunchAt = 0L
    private var lastSeen = ""

    private val tick = object : Runnable {
        override fun run() {
            check()
            handler.postDelayed(this, TICK_MS)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        logEvent(this, "site watcher connected")
        handler.post(tick)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = check()

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        logEvent(this, "site watcher stopped")
        super.onDestroy()
    }

    private fun check() {
        runCatching {
            val root = rootInActiveWindow ?: return
            val pkg = root.packageName?.toString() ?: return
            val ids = URL_BAR_IDS[pkg] ?: return
            val config = loadConfig(this)
            val sites = config.entertainment.sites
            if (sites.isEmpty()) return
            val url = ids.firstNotNullOfOrNull { root.findAccessibilityNodeInfosByViewId(it).firstOrNull()?.text?.toString() } ?: return
            val now = System.currentTimeMillis()
            if (isLockRequired(LocalDateTime.now(), ZoneId.systemDefault(), config.schedule, loadLockState(this), isConfigured(config))) return
            val verdict = siteVerdict(url, sites, now, loadSessionUntil(this))
            val seen = "$pkg $url $verdict"
            if (seen != lastSeen) {
                lastSeen = seen
                logEvent(this, "page $url in $pkg -> $verdict")
            }
            if (verdict == Verdict.ALLOW || now - lastLaunchAt < RELAUNCH_GAP_MS) return
            lastLaunchAt = now
            val kind = if (verdict == Verdict.NOTICE) BlockActivity.KIND_NOTICE else BlockActivity.KIND_OFFER
            startActivity(
                Intent(this, BlockActivity::class.java)
                    .putExtra(BlockActivity.EXTRA_PACKAGE, pkg)
                    .putExtra(BlockActivity.EXTRA_LABEL, hostOf(url) ?: url)
                    .putExtra(BlockActivity.EXTRA_KIND, kind)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            )
        }.onFailure { logEvent(this, "ERROR site watcher: $it") }
    }
}
