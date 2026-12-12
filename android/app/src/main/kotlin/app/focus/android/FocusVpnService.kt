package app.focus.android

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.DnsResolver
import android.net.NetworkCapabilities
import android.net.VpnService
import android.os.ParcelFileDescriptor
import app.focus.core.DnsPacket
import app.focus.core.dnsQuestionName
import app.focus.core.servfailFor
import app.focus.core.isConfigured
import app.focus.core.isLockShown
import app.focus.core.nxdomainFor
import app.focus.core.parseDnsPacket
import app.focus.core.Entertainment
import app.focus.core.Mode
import app.focus.core.modeSites
import app.focus.core.activeMode
import app.focus.core.siteCategoryOf
import app.focus.core.visitedSite
import app.focus.core.siteNeedsCategory
import app.focus.core.addVisit
import app.focus.core.siteBlockedHere
import app.focus.core.siteOfferMode
import app.focus.core.udpReply
import java.io.FileInputStream
import java.io.FileOutputStream
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.Executors

private const val DNS_ADDRESS = "10.111.111.1"
private const val CONFIG_TTL_MS = 3_000L
private const val OFFER_GAP_MS = 3_000L
private const val CATEGORY_GAP_MS = 60_000L

@Volatile
var foregroundPackage: String? = null

fun vpnPermitted(context: Context): Boolean = VpnService.prepare(context) == null

class FocusVpnService : VpnService() {
    private var tunnel: ParcelFileDescriptor? = null
    private var reader: Thread? = null
    private val workers = Executors.newCachedThreadPool()
    private val resolverExecutor = Executors.newCachedThreadPool()
    private var cachedAt = 0L
    private var modes = emptyList<Mode>()
    private var definitions = Entertainment()
    private var anySites = false
    private var browsers = emptySet<String>()

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!loadConfig(this).websiteBlocking) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (tunnel != null && browserPackages(this) - packageName != browsers) close()
        if (tunnel == null) open()
        return START_STICKY
    }

    private fun close() {
        running = false
        reader?.interrupt()
        runCatching { tunnel?.close() }
        tunnel = null
    }

    private fun open() {
        val covered = browserPackages(this).filter { it != packageName }.toSet()
        if (covered.isEmpty()) {
            logEvent(this, "no browser installed, website blocking not started")
            stopSelf()
            return
        }
        val fd = runCatching {
            Builder()
                .setSession("Focus")
                .apply { covered.forEach { runCatching { addAllowedApplication(it) } } }
                .addAddress("10.111.111.2", 32)
                .addDnsServer(DNS_ADDRESS)
                .addRoute(DNS_ADDRESS, 32)
                .setBlocking(true)
                .establish()
        }.getOrNull()
        if (fd == null) {
            logEvent(this, "ERROR vpn not established")
            stopSelf()
            return
        }
        tunnel = fd
        running = true
        browsers = covered
        tunnelBrowsers = covered
        logEvent(this, "vpn started for ${covered.size} browsers")
        reader = Thread({ readLoop(fd) }, "focus-dns").also { it.start() }
    }

    private fun readLoop(fd: ParcelFileDescriptor) {
        val input = FileInputStream(fd.fileDescriptor)
        val output = FileOutputStream(fd.fileDescriptor)
        val buffer = ByteArray(32_767)
        runCatching {
            while (!Thread.currentThread().isInterrupted) {
                val length = input.read(buffer)
                if (length < 0) break
                val request = parseDnsPacket(buffer, length) ?: continue
                workers.execute { runCatching { answer(request, output) }.onFailure { logEvent(this, "ERROR dns: $it") } }
            }
        }
    }

    private fun answer(request: DnsPacket, output: FileOutputStream) {
        val name = dnsQuestionName(request.payload)
        val blocked = name != null && isBlocked(name)
        if (name != null && !blocked) noteVisit(name)
        if (name != null && blocked) {
            offerSession(name)
            nxdomainFor(request.payload)?.let { reply -> synchronized(output) { output.write(udpReply(request, reply)) } }
        } else {
            forward(request, name, output)
        }
    }

    private fun isBlocked(host: String): Boolean {
        val now = System.currentTimeMillis()
        if (now - cachedAt > CONFIG_TTL_MS) {
            cachedAt = now
            val config = loadConfig(this)
            modes = config.modes
            definitions = config.definitions
            anySites = modes.any { modeSites(it, definitions).isNotEmpty() }
        }
        return anySites && siteBlockedHere(host, modes, definitions, activeMode(modes, loadSessionMode(this), now, loadSessionUntil(this)))
    }

    private var visits: Map<String, List<Long>>? = null
    private var lastCategoryAt = 0L

    /** Remembers sites opened in a browser; one you keep coming back to has to be given a category. */
    private fun noteVisit(host: String) {
        val now = System.currentTimeMillis()
        if (addressBarWatched(this)) return
        val browser = foregroundPackage?.takeIf { it in browsers } ?: return
        val site = visitedSite(host) ?: return
        if (site in definitions.knownSites || siteCategoryOf(site, definitions) != null) return
        val needed = synchronized(this) {
            val before = visits ?: loadSiteVisits(this)
            val after = addVisit(before, site, now)
            visits = after
            if (after != before) saveSiteVisits(this, after)
            siteNeedsCategory(after, site, now, definitions, loadSiteSnoozedUntil(this, site))
        }
        if (!needed || now - lastCategoryAt < CATEGORY_GAP_MS) return
        val config = loadConfig(this)
        if (!isConfigured(config) || isLockShown(LocalDateTime.now(), ZoneId.systemDefault(), config.schedule, loadLockState(this), true, loadPreviewUntil(this))) return
        lastCategoryAt = now
        logEvent(this, "asking for a category for $site in $browser")
        runCatching {
            startActivity(
                Intent(this, CategorizeActivity::class.java)
                    .putExtra(CategorizeActivity.EXTRA_SITE, site)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NO_USER_ACTION),
            )
        }.onFailure { logEvent(this, "ERROR category prompt: $it") }
    }

    private fun offerSession(host: String) {
        if (addressBarWatched(this)) return
        val browser = foregroundPackage?.takeIf { it in browsers } ?: return
        offerBlockedSite(this, host, browser)
    }

    private fun upstream(): android.net.Network? {
        val cm = getSystemService(ConnectivityManager::class.java)
        val usable = cm.allNetworks.filter { network ->
            cm.getNetworkCapabilities(network)?.let { it.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) && !it.hasTransport(NetworkCapabilities.TRANSPORT_VPN) } == true
        }
        return usable.firstOrNull { cm.getNetworkCapabilities(it)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true } ?: usable.firstOrNull()
    }

    private fun forward(request: DnsPacket, name: String?, output: FileOutputStream) {
        fun send(reply: ByteArray?) {
            if (reply != null) synchronized(output) { output.write(udpReply(request, reply)) }
        }
        val network = upstream() ?: return send(servfailFor(request.payload))
        DnsResolver.getInstance().rawQuery(network, request.payload, DnsResolver.FLAG_EMPTY, resolverExecutor, null, object : DnsResolver.Callback<ByteArray> {
            override fun onAnswer(answer: ByteArray, rcode: Int) = send(answer)
            override fun onError(error: DnsResolver.DnsException) {
                logEvent(this@FocusVpnService, "dns $name failed: $error")
                send(servfailFor(request.payload))
            }
        })
    }

    override fun onDestroy() {
        close()
        workers.shutdownNow()
        resolverExecutor.shutdownNow()
        logEvent(this, "vpn stopped")
        super.onDestroy()
    }

    override fun onRevoke() {
        logEvent(this, "vpn revoked, website blocking switched off")
        saveConfig(this, loadConfig(this).copy(websiteBlocking = false))
        stopSelf()
    }

    companion object {
        @Volatile
        var running = false
            private set

        @Volatile
        private var tunnelBrowsers = emptySet<String>()

        fun browsersChanged(context: Context): Boolean = browserPackages(context) - context.packageName != tunnelBrowsers

        fun start(context: Context) {
            context.startService(Intent(context, FocusVpnService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, FocusVpnService::class.java))
        }
    }
}

private var lastOfferAt = 0L

/** With the address-bar watcher on, the offer follows the page in front, so DNS lookups a browser makes by itself are never mistaken for a visit. */
fun addressBarWatched(context: Context): Boolean = loadSiteWatcherOn(context) && (canWriteSecureSettings(context) || siteWatcherEnabled(context))

fun offerBlockedSite(context: Context, host: String, browser: String) {
    val now = System.currentTimeMillis()
    if (now - lastOfferAt < OFFER_GAP_MS) return
    val config = loadConfig(context)
    if (isLockShown(LocalDateTime.now(), ZoneId.systemDefault(), config.schedule, loadLockState(context), isConfigured(config), loadPreviewUntil(context))) return
    lastOfferAt = now
    val active = activeMode(config.modes, loadSessionMode(context), now, loadSessionUntil(context))
    val offer = if (active == null) siteOfferMode(host, config.modes, config.definitions) else null
    logEvent(context, "blocked $host in $browser")
    runCatching {
        context.startActivity(
            Intent(context, BlockActivity::class.java)
                .putExtra(BlockActivity.EXTRA_PACKAGE, browser)
                .putExtra(BlockActivity.EXTRA_LABEL, host.removePrefix("www."))
                .putExtra(BlockActivity.EXTRA_KIND, if (active == null) BlockActivity.KIND_OFFER else BlockActivity.KIND_NOTICE)
                .putExtra(BlockActivity.EXTRA_MODE, offer?.id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NO_USER_ACTION),
        )
    }.onFailure { logEvent(context, "ERROR offer: $it") }
}
