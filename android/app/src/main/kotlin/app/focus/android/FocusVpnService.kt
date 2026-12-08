package app.focus.android

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.VpnService
import android.os.ParcelFileDescriptor
import app.focus.core.dnsQuestionName
import app.focus.core.isConfigured
import app.focus.core.isLockShown
import app.focus.core.nxdomainFor
import app.focus.core.parseDnsPacket
import app.focus.core.siteBlockedNow
import app.focus.core.udpReply
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.Executors

private const val DNS_ADDRESS = "10.111.111.1"
private const val FALLBACK_DNS = "8.8.8.8"
private const val CONFIG_TTL_MS = 3_000L
private const val OFFER_GAP_MS = 3_000L
private const val UPSTREAM_TIMEOUT_MS = 4_000

@Volatile
var foregroundPackage: String? = null

fun vpnPermitted(context: Context): Boolean = VpnService.prepare(context) == null

class FocusVpnService : VpnService() {
    private var tunnel: ParcelFileDescriptor? = null
    private var reader: Thread? = null
    private val workers = Executors.newFixedThreadPool(4)
    private var cachedAt = 0L
    private var sites = emptySet<String>()
    private var lastOfferAt = 0L
    private var browsers = emptySet<String>()

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (tunnel == null) open()
        return START_STICKY
    }

    private fun open() {
        val fd = runCatching {
            Builder()
                .setSession("Focus")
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
        browsers = browserPackages(this)
        logEvent(this, "vpn started")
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

    private fun answer(request: app.focus.core.DnsPacket, output: FileOutputStream) {
        val name = dnsQuestionName(request.payload)
        val reply = if (name != null && isBlocked(name)) {
            offerSession(name)
            nxdomainFor(request.payload)
        } else {
            forward(request.payload, name)
        } ?: return
        synchronized(output) { output.write(udpReply(request, reply)) }
    }

    private fun isBlocked(host: String): Boolean {
        val now = System.currentTimeMillis()
        if (now - cachedAt > CONFIG_TTL_MS) {
            cachedAt = now
            sites = loadConfig(this).entertainment.sites
        }
        return sites.isNotEmpty() && siteBlockedNow(host, sites, now, loadSessionUntil(this))
    }

    private fun offerSession(host: String) {
        val now = System.currentTimeMillis()
        val browser = foregroundPackage?.takeIf { it in browsers } ?: return
        if (now - lastOfferAt < OFFER_GAP_MS) return
        val config = loadConfig(this)
        if (isLockShown(LocalDateTime.now(), ZoneId.systemDefault(), config.schedule, loadLockState(this), isConfigured(config), loadPreviewUntil(this))) return
        lastOfferAt = now
        logEvent(this, "blocked $host in $browser")
        runCatching {
            startActivity(
                Intent(this, BlockActivity::class.java)
                    .putExtra(BlockActivity.EXTRA_PACKAGE, browser)
                    .putExtra(BlockActivity.EXTRA_LABEL, host.removePrefix("www."))
                    .putExtra(BlockActivity.EXTRA_KIND, BlockActivity.KIND_OFFER)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            )
        }.onFailure { logEvent(this, "ERROR offer: $it") }
    }

    private fun upstream(): Pair<android.net.Network, List<InetAddress>>? {
        val cm = getSystemService(ConnectivityManager::class.java)
        val usable = cm.allNetworks.filter { network ->
            cm.getNetworkCapabilities(network)?.let { it.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) && !it.hasTransport(NetworkCapabilities.TRANSPORT_VPN) } == true
        }
        val network = usable.firstOrNull { cm.getNetworkCapabilities(it)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true } ?: usable.firstOrNull() ?: return null
        val servers = cm.getLinkProperties(network)?.dnsServers.orEmpty()
        return network to servers.ifEmpty { listOf(InetAddress.getByName(FALLBACK_DNS)) }
    }

    private fun forward(query: ByteArray, name: String?): ByteArray? {
        val (network, servers) = upstream() ?: return null
        for (server in servers) {
            val reply = runCatching {
                DatagramSocket().use { socket ->
                    network.bindSocket(socket)
                    socket.soTimeout = UPSTREAM_TIMEOUT_MS
                    socket.send(DatagramPacket(query, query.size, server, 53))
                    val buffer = ByteArray(4_096)
                    val response = DatagramPacket(buffer, buffer.size)
                    socket.receive(response)
                    buffer.copyOf(response.length)
                }
            }.getOrNull()
            if (reply != null) return reply
            logEvent(this, "dns $name failed via ${server.hostAddress}")
        }
        return null
    }

    override fun onDestroy() {
        running = false
        reader?.interrupt()
        runCatching { tunnel?.close() }
        tunnel = null
        workers.shutdownNow()
        logEvent(this, "vpn stopped")
        super.onDestroy()
    }

    override fun onRevoke() {
        logEvent(this, "vpn revoked")
        stopSelf()
    }

    companion object {
        @Volatile
        var running = false
            private set

        fun start(context: Context) {
            context.startService(Intent(context, FocusVpnService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, FocusVpnService::class.java))
        }
    }
}
