package app.focus.android

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.PersistableBundle
import android.os.PowerManager
import android.provider.Telephony
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.focus.core.CODE_FRESH_MS
import app.focus.core.CODE_MERGE_WINDOW_MS
import app.focus.core.CODE_TTL_MS
import app.focus.core.CodeEntry
import app.focus.core.CodeSource
import app.focus.core.INVITE_MS
import app.focus.core.OpenInvite
import app.focus.core.RelayAdmin
import app.focus.core.RelayConnection
import app.focus.core.RelayDevice
import app.focus.core.RelayException
import app.focus.core.RelayMailbox
import app.focus.core.SetupException
import app.focus.core.SetupProblem
import app.focus.core.SharedCode
import app.focus.core.addCodeEntry
import app.focus.core.codeSources
import app.focus.core.formatCode
import app.focus.core.formatInvites
import app.focus.core.mergeCodes
import app.focus.core.parseInvites
import app.focus.core.parseRelayUrl
import app.focus.core.setupProblem
import app.focus.core.toCodeEntry
import org.json.JSONObject
import java.security.KeyStore
import java.security.SecureRandom
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

const val CODES_CHANNEL = "codes"
private const val CODE_NOTIFICATION_ID = 4
private const val KEY_ALIAS = "codes"
private const val EXTRA_CODE = "code"
private const val RECEIVER_LIMIT_MS = 8_000L
private val RETRY_MS = longArrayOf(3_000, 10_000, 30_000, 60_000)
private val SEND_RETRY_MS = longArrayOf(0, 3_000, 15_000, 60_000)

data class CodeSettings(val share: Boolean = true, val notify: Boolean = true, val onHome: Boolean = true, val autoCopy: Boolean = false)

enum class RelayStatus { OFFLINE, CONNECTED, REMOVED }

private fun prefs(context: Context) = context.getSharedPreferences("codes", Context.MODE_PRIVATE)

fun loadCodeSettings(context: Context): CodeSettings = prefs(context).run {
    CodeSettings(getBoolean("share", true), getBoolean("notify", true), getBoolean("onHome", true), getBoolean("autoCopy", false))
}

fun saveCodeSettings(context: Context, settings: CodeSettings) {
    prefs(context).edit().putBoolean("share", settings.share).putBoolean("notify", settings.notify)
        .putBoolean("onHome", settings.onHome).putBoolean("autoCopy", settings.autoCopy).apply()
    CodesHub.onHome = settings.onHome
}

private fun storeKey(): SecretKey {
    val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
    return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
        init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build(),
        )
    }.generateKey()
}

private fun loadConnection(context: Context): RelayConnection? = runCatching {
    val (iv, locked) = prefs(context).getString("relay", null)!!.split(":").map { Base64.decode(it, Base64.NO_WRAP) }
    val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, storeKey(), GCMParameterSpec(128, iv)) }
    val data = JSONObject(cipher.doFinal(locked).decodeToString())
    fun field(name: String) = data.getString(name)
    RelayConnection(field("url"), field("deviceId"), field("deviceSecret"), field("token"), field("publicKey"), field("privateKey"),
        data.optString("passphrase").ifEmpty { null })
}.getOrNull()

private fun saveConnection(context: Context, connection: RelayConnection?) {
    if (connection == null) return prefs(context).edit().remove("relay").apply()
    val data = JSONObject().put("url", connection.url).put("deviceId", connection.deviceId).put("deviceSecret", connection.deviceSecret)
        .put("token", connection.token).put("publicKey", connection.publicKey).put("privateKey", connection.privateKey)
        .putOpt("passphrase", connection.passphrase)
    val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, storeKey()) }
    val locked = cipher.doFinal(data.toString().toByteArray())
    prefs(context).edit().putString("relay", listOf(cipher.iv, locked).joinToString(":") { Base64.encodeToString(it, Base64.NO_WRAP) }).apply()
}

fun canReadTexts(context: Context) = context.checkSelfPermission(Manifest.permission.RECEIVE_SMS) == PackageManager.PERMISSION_GRANTED

private fun loadInvites(context: Context) = parseInvites(prefs(context).getString("invites", "").orEmpty())

private fun saveInvites(context: Context, invites: List<OpenInvite>) = prefs(context).edit().putString("invites", formatInvites(invites)).apply()

fun copyCode(context: Context, code: String) = copySecret(context, "Code", code)

/** Marked sensitive, so Android doesn't show it in the clipboard preview. */
fun copySecret(context: Context, label: String, text: String) {
    val clip = ClipData.newPlainText(label, text)
    if (Build.VERSION.SDK_INT >= 33) clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
}

/**
 * Codes live in memory only: the relay keeps them for 10 minutes, so a restart reads them again.
 * New ones are fetched only while the screen is on, and right after it turns on.
 */
object CodesHub {
    private val lock = Object()
    private var entries = emptyList<CodeEntry>()
    private val announced = HashMap<String, Long>()
    private val ownCodes = HashSet<String>()
    private var client: RelayClient? = null
    private var listener: Thread? = null
    private var sender: ExecutorService = Executors.newCachedThreadPool()
    private var loaded = false

    var connection by mutableStateOf<RelayConnection?>(null)
        private set
    var status by mutableStateOf(RelayStatus.OFFLINE)
        private set
    var codes by mutableStateOf(emptyList<SharedCode>())
        private set
    /** Observed by the home and sleep screens, which stay open behind settings. */
    var onHome by mutableStateOf(true)

    /** Null until the relay has answered. Only filled while a screen asks for it. */
    var devices by mutableStateOf<List<RelayDevice>?>(null)
        private set
    /** Null until the relay has answered. */
    var mailboxes by mutableStateOf<List<RelayMailbox>?>(null)
        private set
    var invites by mutableStateOf(emptyList<OpenInvite>())
        private set
    /** The passphrase was just made and its screen hasn't been closed yet. */
    var passphraseIsNew by mutableStateOf(false)
    /** The setup screen should ask for the SMS permission. Kept here because the screen may be recreated while connecting. */
    var askForTexts by mutableStateOf(false)
    /** What starting over couldn't take off the relay yet; tried again until it's gone. */
    var oldAccess by mutableStateOf(emptyList<String>())
        private set
    var settingUp by mutableStateOf(false)
        private set

    private val screenOn = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            client?.let { sender.execute { it.interruptWait() } }
            synchronized(lock) { lock.notifyAll() }
            refresh()
        }
    }

    fun isOwn(code: SharedCode) = code.code in ownCodes

    /** Drops expired codes; screens call it as time passes. */
    fun refresh() = synchronized(lock) { codes = mergeCodes(entries, System.currentTimeMillis()) }

    private fun load(context: Context) {
        if (loaded) return
        loaded = true
        onHome = loadCodeSettings(context).onHome
        connection = loadConnection(context)
        invites = loadInvites(context)
        oldAccess = prefs(context).getString("oldAccess", "").orEmpty().split(",").filter { it.isNotEmpty() }
        client = connection?.let(::RelayClient)
    }

    fun start(context: Context) {
        val app = context.applicationContext
        app.registerReceiver(screenOn, IntentFilter(Intent.ACTION_SCREEN_ON))
        load(app)
        listen(app)
    }

    fun stop(context: Context) {
        runCatching { context.applicationContext.unregisterReceiver(screenOn) }
        listener?.interrupt()
        listener = null
    }

    fun connect(context: Context, next: RelayConnection?) {
        val app = context.applicationContext
        saveConnection(app, next)
        loaded = true
        client?.let { old -> sender.execute { old.interruptWait() } }
        connection = next
        devices = null
        mailboxes = null
        keepOldAccess(app, emptyList())
        keepInvites(app, emptyList())
        synchronized(lock) {
            client = next?.let(::RelayClient)
            entries = emptyList()
            codes = emptyList()
            announced.clear()
            ownCodes.clear()
        }
        app.getSystemService(NotificationManager::class.java).run {
            activeNotifications.filter { it.id == CODE_NOTIFICATION_ID }.forEach { cancel(it.tag, it.id) }
        }
        status = RelayStatus.OFFLINE
        listen(app)
    }

    private fun keepOldAccess(app: Context, paths: List<String>) {
        oldAccess = paths
        prefs(app).edit().putString("oldAccess", paths.joinToString(",")).apply()
    }

    private fun keepInvites(app: Context, next: List<OpenInvite>) {
        invites = next
        saveInvites(app, next)
    }

    /** Saves the connection itself, so closing the screen halfway can't lose the new passphrase. */
    fun setUp(context: Context, address: String, setupKey: String, passphrase: String, replace: Boolean, done: (SetupProblem?) -> Unit) {
        val app = context.applicationContext
        val key = setupKey.trim()
        val url = parseRelayUrl(address) ?: return done(SetupProblem.ADDRESS)
        if (key.isEmpty()) return done(SetupProblem.NO_KEY)
        if (settingUp) return
        settingUp = true
        sender.execute {
            val result = runCatching {
                if (key.any { it !in '!'..'~' }) throw SetupException(SetupProblem.REFUSED)
                val admin = relayAdmin(url, key)
                admin.connect(passphrase.trim(), replace) to admin.oldAccess
            }
            app.mainExecutor.execute {
                settingUp = false
                result.onSuccess { (made, left) ->
                    connect(app, made)
                    passphraseIsNew = made.passphrase != passphrase.trim()
                    askForTexts = !passphraseIsNew
                    keepOldAccess(app, left)
                    EnforcementService.start(app)
                    logEvent(app, "codes: connected with the setup key")
                    done(null)
                }.onFailure {
                    val problem = setupProblem(it)
                    logEvent(app, "codes: setup failed, $problem")
                    done(problem)
                }
            }
        }
    }

    /** Runs [work] on the relay as an admin; [done] gets null when it failed or the phone isn't one. */
    private fun <T : Any> manage(context: Context, work: (RelayAdmin, RelayConnection) -> T, done: (T?) -> Unit) =
        if (connection?.passphrase == null) done(null) else ask(context, work, done)

    /** Runs [work] off the main thread; [done] gets null when it failed. */
    private fun <T : Any> ask(context: Context, work: (RelayAdmin, RelayConnection) -> T, done: (T?) -> Unit) {
        val app = context.applicationContext
        val relay = connection ?: return done(null)
        sender.execute {
            val result = runCatching { work(relayAdmin(relay.url, relay.token), relay) }
                .onFailure { logEvent(app, "codes: relay request failed, ${it.javaClass.simpleName}") }.getOrNull()
            app.mainExecutor.execute { done(result.takeIf { connection === relay }) }
        }
    }

    fun refreshDevices(context: Context, done: (Boolean) -> Unit = {}) = invites.let { asked ->
        manage(context, { admin, _ -> admin.devices() }) { listed ->
            if (listed != null) {
                devices = listed
                // A Mac that joined has swapped its invite for keys of its own; a half-finished one is still listed. One made since asking isn't listed yet.
                val used = asked.filter { invite -> listed.none { it.id == invite.id } }
                if (used.isNotEmpty()) keepInvites(context.applicationContext, invites - used.toSet())
            }
            done(listed != null)
        }
    }

    fun refreshMailboxes(context: Context, done: (Boolean) -> Unit = {}) = ask(context, { admin, _ -> admin.mailboxes() }) { listed ->
        if (listed != null) mailboxes = listed
        done(listed != null)
    }

    fun inviteMac(context: Context, done: (OpenInvite?, String) -> Unit) = manage(context, { admin, relay -> admin.inviteMac(relay) }) { made ->
        if (made == null) return@manage done(null, "")
        val invite = OpenInvite(made.first, System.currentTimeMillis() + INVITE_MS)
        keepInvites(context.applicationContext, invites + invite)
        refreshDevices(context)
        done(invite, made.second)
    }

    fun removeDevice(context: Context, id: String, done: (Boolean) -> Unit) = manage(context, { admin, _ -> admin.removeDevice(id) }) { removed ->
        if (removed != null) {
            keepInvites(context.applicationContext, invites.filter { it.id != id })
            devices = devices?.filter { it.id != id }
        }
        done(removed != null)
    }

    /**
     * A phone that manages the relay first takes its unused invites and itself off it. [done] gets false when that
     * failed: nothing is forgotten then, because only this phone knows which invites and old devices still have access.
     */
    fun disconnect(context: Context, evenIfUnreachable: Boolean, done: (Boolean) -> Unit) {
        val open = invites
        val old = oldAccess
        if (connection?.passphrase == null || status == RelayStatus.REMOVED || evenIfUnreachable) {
            connect(context, null)
            return done(true)
        }
        manage(context, { admin, relay ->
            check(admin.revoke(old).isEmpty()) { "old access left" }
            open.forEach { admin.removeDevice(it.id) }
            admin.removeDevice(relay.deviceId, itself = true)
        }) { removed ->
            if (removed != null) connect(context, null)
            done(removed != null)
        }
    }

    private fun sweepOldAccess(app: Context, relay: RelayConnection) {
        if (oldAccess.isEmpty()) return
        val left = relayAdmin(relay.url, relay.token).revoke(oldAccess)
        app.mainExecutor.execute { if (connection === relay) keepOldAccess(app, left) }
    }

    /** Invites nobody used stop working after an hour. */
    private fun sweepInvites(app: Context, relay: RelayConnection) {
        val expired = invites.filter { it.until <= System.currentTimeMillis() }
        if (expired.isEmpty()) return
        val admin = relayAdmin(relay.url, relay.token)
        expired.forEach { invite ->
            runCatching { admin.removeDevice(invite.id) }.onSuccess {
                app.mainExecutor.execute { keepInvites(app, invites.filter { it.id != invite.id }) }
            }
        }
    }

    private fun listen(app: Context) {
        listener?.interrupt()
        val relay = client ?: return
        listener = Thread { runCatching { loop(app, relay) } }.apply { isDaemon = true; name = "codes"; start() }
    }

    private fun loop(app: Context, relay: RelayClient) {
        val power = app.getSystemService(PowerManager::class.java)
        var seen = -1L
        var failures = 0
        while (client === relay && !Thread.currentThread().isInterrupted) {
            connection?.let { sweepInvites(app, it); sweepOldAccess(app, it) }
            if (!power.isInteractive) {
                synchronized(lock) { if (!power.isInteractive) lock.wait(CODE_TTL_MS) }
                continue
            }
            try {
                val batch = relay.codes(seen, System.currentTimeMillis())
                if (client !== relay) return
                seen = batch.latest
                failures = 0
                status = RelayStatus.CONNECTED
                batch.entries.forEach { add(app, it, relay) }
                relay.waitForNew(seen)
            } catch (error: InterruptedException) {
                return
            } catch (error: Exception) {
                if (client !== relay) return
                if (error is RelayException && error.status in setOf(401, 403)) {
                    status = RelayStatus.REMOVED
                    logEvent(app, "codes: this phone was removed from the relay")
                    return
                }
                status = if (failures == 0) status else RelayStatus.OFFLINE
                // The first retry is immediate: it is usually only the open request being cut off.
                if (failures > 0) synchronized(lock) { lock.wait(RETRY_MS[minOf(failures - 1, RETRY_MS.lastIndex)]) }
                failures++
            }
        }
    }

    private fun add(app: Context, entry: CodeEntry, relay: RelayClient) {
        val now = System.currentTimeMillis()
        val fresh = synchronized(lock) {
            // Disconnected while this one was on its way.
            if (client !== relay) return
            entries = addCodeEntry(entries, entry, now)
            codes = mergeCodes(entries, now)
            val code = codes.firstOrNull { it.code == entry.code.uppercase() } ?: return
            if (now - code.lastAt >= CODE_FRESH_MS) return
            val before = announced[code.code]
            val isNew = before == null || code.lastAt - before > CODE_MERGE_WINDOW_MS
            if (isNew) announced[code.code] = code.lastAt
            code to isNew
        }
        val (code, isNew) = fresh
        val settings = loadCodeSettings(app)
        if (isNew && settings.autoCopy) copyCode(app, code.code)
        if (settings.notify && !isOwn(code)) notify(app, code, now)
    }

    private fun notify(app: Context, code: SharedCode, now: Long) {
        val manager = app.getSystemService(NotificationManager::class.java)
        code.replaces?.let { manager.cancel(it, CODE_NOTIFICATION_ID) }
        val copy = PendingIntent.getBroadcast(
            app, code.code.hashCode(), Intent(app, CopyCodeReceiver::class.java).putExtra(EXTRA_CODE, code.code),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val open = PendingIntent.getActivity(app, 5, Intent(app, MainActivity::class.java).putExtra(EXTRA_CODES, true), PendingIntent.FLAG_IMMUTABLE)
        fun builder() = Notification.Builder(app, CODES_CHANNEL).setSmallIcon(android.R.drawable.ic_lock_idle_lock)
        manager.notify(
            code.code, CODE_NOTIFICATION_ID,
            builder()
                .setContentTitle(formatCode(code.code) + if (code.from.isEmpty()) "" else " for ${code.from}")
                .setContentText(codeSources(code) + (code.replaces?.let { " · replaces ${formatCode(it)}" } ?: ""))
                .setContentIntent(open)
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .setTimeoutAfter((code.lastAt + CODE_TTL_MS - now).coerceAtLeast(1_000))
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setPublicVersion(builder().setContentTitle("New sign-in code").build())
                .addAction(Notification.Action.Builder(null, "Copy code", copy).build())
                .build(),
        )
    }

    private fun share(app: Context, entry: CodeEntry): Boolean {
        for (delay in SEND_RETRY_MS) {
            Thread.sleep(delay)
            val relay = client ?: return false
            try {
                relay.send(entry)
                return true
            } catch (error: Exception) {
                if (error is RelayException && error.status == 409) return true
                logEvent(app, "codes: could not send, ${error.javaClass.simpleName}")
            }
        }
        return false
    }

    fun receiveText(context: Context, from: String, text: String, at: Long, done: () -> Unit) {
        val app = context.applicationContext
        load(app)
        val now = System.currentTimeMillis()
        val relay = client ?: return done()
        val entry = if (loadCodeSettings(app).share && now - at < CODE_TTL_MS) toCodeEntry(CodeSource.ANDROID, from, text, minOf(at, now)) else null
        if (entry == null) return done()
        synchronized(lock) { ownCodes += entry.code.uppercase() }
        add(app, entry, relay)
        val sending = sender.submit { share(app, entry) }
        // Android gives a receiver about 10 seconds; the enforcement service keeps later tries alive.
        sender.execute {
            runCatching { sending.get(RECEIVER_LIMIT_MS, TimeUnit.MILLISECONDS) }
            done()
        }
    }

    fun sendTest(context: Context, done: (Boolean) -> Unit) {
        val app = context.applicationContext
        val code = "%06d".format(SecureRandom().nextInt(1_000_000))
        sender.execute {
            val sent = runCatching { client!!.send(CodeEntry(code, CodeSource.ANDROID, "Focus test", System.currentTimeMillis())) }.isSuccess
            app.mainExecutor.execute { done(sent) }
        }
    }
}

class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent).orEmpty().filterNotNull().ifEmpty { return }
        val pending = goAsync()
        CodesHub.receiveText(context, parts[0].displayOriginatingAddress.orEmpty(), parts.joinToString("") { it.displayMessageBody.orEmpty() }, parts[0].timestampMillis) { pending.finish() }
    }
}

class CopyCodeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val code = intent.getStringExtra(EXTRA_CODE) ?: return
        copyCode(context, code)
        context.getSystemService(NotificationManager::class.java).cancel(code, CODE_NOTIFICATION_ID)
    }
}
