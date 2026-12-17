package app.focus.android

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.DnsResolver
import android.net.NetworkCapabilities
import android.net.VpnService
import android.os.ParcelFileDescriptor
import app.focus.core.DnsPacket
import app.focus.core.BURST_GAP_MS
import app.focus.core.LOOKUP_HOLD_MS
import app.focus.core.LookupGuess
import app.focus.core.guessAfterLookup
import app.focus.core.siteOfHost
import app.focus.core.activeMode
import app.focus.core.blockedEntryFor
import app.focus.core.blockedSites
import app.focus.core.browsersIn
import app.focus.core.dnsQuestionName
import app.focus.core.isConfigured
import app.focus.core.isLockShown
import app.focus.core.nxdomainFor
import app.focus.core.parseDnsPacket
import app.focus.core.refusesLookup
import app.focus.core.servfailFor
import app.focus.core.siteOfferMode
import app.focus.core.udpReply
import java.io.FileInputStream
import java.io.FileOutputStream
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.Executors

private const val DNS_ADDRESS = "10.111.111.1"
private const val CONFIG_TTL_MS = 1_000L
private const val OFFER_GAP_MS = 3_000L
private const val HOLD_STEP_MS = 100L
private const val ACTION_STOP = "app.focus.android.STOP_VPN"

@Volatile
var foregroundPackage: String? = null

fun vpnPermitted(context: Context): Boolean = VpnService.prepare(context) == null

fun browserApps(context: Context): Set<String> = browsersIn(launchableApps(context), loadConfig(context).definitions) - context.packageName

/**
 * Runs only while a browser is in front (EnforcementService starts and stops it) and only for browsers. It refuses
 * lookups for the blocked site in the address bar ([SeenPage]) and forwards everything else, so pages that embed a
 * blocked site keep working.
 */
class FocusVpnService : VpnService() {
    private var tunnel: ParcelFileDescriptor? = null
    private var reader: Thread? = null
    private val workers = Executors.newCachedThreadPool()
    private val resolverExecutor = Executors.newCachedThreadPool()
    private var cachedAt = 0L
    private var blocked = emptySet<String>()
    @Volatile
    private var readerOn = false
    private var guess = LookupGuess()
    @Volatile
    private var lastRefused: String? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP || !loadConfig(this).websiteBlocking) {
            // The system stays bound to a VpnService while its tunnel is open, so only closing it ends the VPN.
            if (tunnel != null) logEvent(this, "vpn down")
            close()
            stopSelf()
            return START_NOT_STICKY
        }
        val wanted = browserApps(this)
        if (tunnel != null && wanted != tunnelBrowsers) close()
        if (tunnel == null) open(wanted)
        return START_NOT_STICKY
    }

    private fun close() {
        running = false
        reader?.interrupt()
        runCatching { tunnel?.close() }
        tunnel = null
    }

    private fun open(covered: Set<String>) {
        if (covered.isEmpty()) {
            logEvent(this, "no app in the Browsers category, website blocking not started")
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
        guess = LookupGuess()
        running = true
        tunnelBrowsers = covered
        logEvent(this, "vpn up for ${covered.size} browsers")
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
        val name = dnsQuestionName(request.payload) ?: return forward(request, null, output)
        val blockedNow = currentBlocked()
        val refuse = if (readerOn) refused(name, hold = blockedEntryFor(name, blockedNow) != null) else guessed(name, blockedNow)
        if (refuse) {
            if (name != lastRefused) logEvent(this, "refused $name").also { lastRefused = name }
            nxdomainFor(request.payload)?.let { reply -> synchronized(output) { output.write(udpReply(request, reply)) } }
        } else {
            forward(request, name, output)
        }
    }

    /** Without the address-bar reader, the page you opened is guessed from the order of lookups. */
    private fun guessed(name: String, blockedNow: Set<String>): Boolean {
        val now = System.currentTimeMillis()
        val (before, after) = synchronized(this) {
            val before = guess
            guess = guessAfterLookup(before, name, blockedNow, now)
            before to guess
        }
        SeenPage.blockedEntry = after.seen
        val opened = after.seen != null && siteOfHost(name) == after.seen && now - before.lastLookupAtMs >= BURST_GAP_MS
        if (opened) foregroundPackage?.takeIf { it in tunnelBrowsers }?.let { offerBlockedSite(this, name.trimEnd('.'), it) }
        return refusesLookup(name, after.seen)
    }

    /** A lookup for a blocked site waits briefly: when you type an address, the bar shows it a moment after the lookup. */
    private fun refused(name: String, hold: Boolean): Boolean {
        val deadline = System.currentTimeMillis() + if (hold) LOOKUP_HOLD_MS else 0L
        while (true) {
            val seen = SeenPage.blockedEntry?.takeIf { it in currentBlocked() }
            if (refusesLookup(name, seen)) return true
            if (System.currentTimeMillis() >= deadline) return false
            Thread.sleep(HOLD_STEP_MS)
        }
    }

    private fun currentBlocked(): Set<String> {
        val now = System.currentTimeMillis()
        synchronized(this) {
            if (now - cachedAt > CONFIG_TTL_MS) {
                cachedAt = now
                val config = loadConfig(this)
                blocked = blockedSites(config.modes, config.definitions, activeMode(config.modes, loadSessionMode(this), now, loadSessionUntil(this)))
                readerOn = addressBarReadable(this)
            }
            return blocked
        }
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
        var tunnelBrowsers = emptySet<String>()
            private set

        fun start(context: Context) {
            context.startService(Intent(context, FocusVpnService::class.java))
        }

        fun stop(context: Context) {
            context.startService(Intent(context, FocusVpnService::class.java).setAction(ACTION_STOP))
        }
    }
}

private var lastOfferAt = 0L

fun offerBlockedSite(context: Context, host: String, browser: String) {
    val now = System.currentTimeMillis()
    if (now - lastOfferAt < OFFER_GAP_MS) return
    val config = loadConfig(context)
    if (isLockShown(LocalDateTime.now(), ZoneId.systemDefault(), config.schedule, loadLockState(context), isConfigured(config), loadPreviewUntil(context))) return
    val entry = SeenPage.blockedEntry
    if (entry != null && entry == SeenPage.offeredFor) return
    SeenPage.offeredFor = entry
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
