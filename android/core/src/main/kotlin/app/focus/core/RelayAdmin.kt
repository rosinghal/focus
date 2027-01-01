package app.focus.core

import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import org.bouncycastle.math.ec.rfc7748.X25519
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.security.SecureRandom
import java.util.Base64

private const val WRAP_PASSES = 4
private const val WRAP_MEMORY = 64 * 1024 * 1024
private const val ARGON2ID = 2
private const val KEY_SIZE = 32
private const val SALT_SIZE = 16
private const val NONCE_SIZE = 24
// The relay says how much work opening the key takes; a hostile one could ask for more than a phone has.
private const val MAX_PASSES = 10
private const val MAX_MEMORY = 128 * 1024 * 1024
/** No I, L, O or U, so nothing is ambiguous when read off a screen. */
private const val PASSPHRASE_LETTERS = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"

const val INVITE_MS = 60 * 60_000L

/** [reason] is the relay's own word for what went wrong. */
class RelayException(val status: Int, val reason: String = "") : IOException("relay returned $status")

enum class SetupProblem(val text: String) {
    ADDRESS("Enter the relay address, starting with https://."),
    NO_KEY("Enter the setup key."),
    ALREADY_SET_UP("This relay is already set up. Enter its recovery passphrase, or start over and add your devices again."),
    WRONG_PASSPHRASE("That passphrase doesn't open this relay."),
    WRONG_KEY("This relay's key doesn't match its passphrase, so Focus didn't connect. Someone may have changed the relay."),
    REFUSED("The relay refused that setup key."),
    BUSY("Too many tries. Wait a minute and try again."),
    NOT_A_RELAY("That address answers, but it isn't a relay."),
    UNREACHABLE("Could not reach the relay. Check the address and your connection."),
}

class SetupException(val problem: SetupProblem) : Exception(problem.name)

fun setupProblem(error: Throwable): SetupProblem = when {
    error is SetupException -> error.problem
    error is RelayException && error.status in setOf(401, 403) -> SetupProblem.REFUSED
    error is RelayException && error.status == 429 -> SetupProblem.BUSY
    error is RelayException && error.status in 300..499 || error is JSONException -> SetupProblem.NOT_A_RELAY
    else -> SetupProblem.UNREACHABLE
}

private fun random(size: Int) = ByteArray(size).also { SecureRandom().nextBytes(it) }
private fun encode(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)
private fun decode(text: String): ByteArray = Base64.getDecoder().decode(text)

fun newPassphrase(): String = SecureRandom().let { random -> List(16) { PASSPHRASE_LETTERS[random.nextInt(PASSPHRASE_LETTERS.length)] } }
    .joinToString("").chunked(4).joinToString("-")

private fun wrappingKey(passphrase: String, salt: ByteArray, passes: Int, memory: Int): ByteArray {
    val parameters = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id).withVersion(Argon2Parameters.ARGON2_VERSION_13)
        .withIterations(passes).withMemoryAsKB(memory / 1024).withParallelism(1).withSalt(salt).build()
    val typed = passphrase.uppercase().filter { it in '0'..'9' || it in 'A'..'Z' }.toByteArray()
    return ByteArray(KEY_SIZE).also { Argon2BytesGenerator().apply { init(parameters) }.generateBytes(typed, it) }
}

/** The private key, locked with the passphrase the way the Mac does it, so either can open the other's. */
fun wrapPrivateKey(privateKey: ByteArray, passphrase: String): JSONObject {
    val salt = random(SALT_SIZE)
    val nonce = random(NONCE_SIZE)
    return JSONObject().put("salt", encode(salt)).put("opslimit", WRAP_PASSES).put("memlimit", WRAP_MEMORY).put("alg", ARGON2ID)
        .put("nonce", encode(nonce)).put("ciphertext", encode(SecretBox.lock(wrappingKey(passphrase, salt, WRAP_PASSES, WRAP_MEMORY), nonce, privateKey)))
}

/** Null when the passphrase is wrong or the relay sent something no Focus made. */
fun unwrapPrivateKey(wrapped: JSONObject, passphrase: String): ByteArray? = runCatching {
    val passes = wrapped.getInt("opslimit")
    val memory = wrapped.getInt("memlimit")
    val salt = decode(wrapped.getString("salt"))
    require(wrapped.getInt("alg") == ARGON2ID && passes in 1..MAX_PASSES && memory in 8 * 1024..MAX_MEMORY && salt.size == SALT_SIZE)
    SecretBox.open(wrappingKey(passphrase, salt, passes, memory), decode(wrapped.getString("nonce")), decode(wrapped.getString("ciphertext")))
}.getOrNull()?.takeIf { it.size == KEY_SIZE }

enum class DeviceKind(val id: String, val title: String, val label: String) {
    ANDROID("android", "Android", "Android phone"),
    MAC("mac", "Mac", "Mac"),
    IPHONE("iphone", "iPhone", "iPhone"),
    OTHER("other", "", "Other device"),
}

/** [seen] is false until the device first used the relay; [lastAt] is when it last sent a code, or 0. */
data class RelayDevice(val id: String, val kind: DeviceKind, val name: String, val lastAt: Long, val seen: Boolean)

/** The relay keeps one label per device: `Focus <kind>: <name>`. */
fun relayDevice(id: String, label: String, lastAt: Long, seen: Boolean): RelayDevice {
    val (title, name) = Regex("^Focus (Mac|Android|iPhone)(?:: (.*))?$").find(label)?.destructured ?: return RelayDevice(id, DeviceKind.OTHER, label, lastAt, seen)
    return RelayDevice(id, DeviceKind.entries.first { it.title == title }, name, lastAt, seen)
}

fun deviceTitle(device: RelayDevice): String = device.name.ifBlank { device.kind.label }

/** What a named device is, since its title no longer says so. */
fun deviceDetail(device: RelayDevice, invited: Boolean, now: Long): String {
    val state = deviceState(device, invited, now)
    return if (device.name.isBlank() || device.kind == DeviceKind.OTHER) state else "${device.kind.label} · $state"
}

fun deviceState(device: RelayDevice, invited: Boolean, now: Long): String {
    val minutes = (now - device.lastAt) / 60_000
    return when {
        invited -> "Invited, not joined yet"
        device.lastAt <= 0 -> if (device.kind == DeviceKind.IPHONE) "Waiting for its first text" else "Connected, no codes yet"
        minutes < 1 -> "Last code just now"
        minutes < 60 -> "Last code $minutes minute${if (minutes == 1L) "" else "s"} ago"
        minutes < 24 * 60 -> "Last code ${minutes / 60} h ago"
        else -> "Last code ${minutes / (24 * 60)} d ago"
    }
}

/** An email account the relay reads for codes. */
data class RelayMailbox(val id: String, val address: String, val status: String)

fun mailboxState(mailbox: RelayMailbox): String = when (mailbox.status) {
    "on" -> "Checked by the relay"
    "connecting" -> "Connecting…"
    "rejected" -> "The password stopped working. Remove it and add it again on a Mac."
    else -> "Offline, the relay keeps trying"
}

/** [mailboxes] is null until the relay has answered. */
fun mailboxSummary(mailboxes: List<RelayMailbox>?): String {
    val broken = mailboxes.orEmpty().count { it.status == "rejected" }
    return when {
        mailboxes == null -> "Which mailboxes the relay checks for codes"
        mailboxes.isEmpty() -> "None yet. Add them on a Mac."
        broken > 0 -> "$broken of ${mailboxes.size} stopped working"
        else -> "${mailboxes.size} checked by the relay"
    }
}

/** An invite nobody has used; the phone that made it takes it back at [until]. */
data class OpenInvite(val id: String, val until: Long)

fun formatInvites(invites: List<OpenInvite>): String = invites.joinToString(",") { "${it.id}:${it.until}" }

fun parseInvites(text: String): List<OpenInvite> = text.split(",").mapNotNull { part ->
    val (id, until) = part.split(":").takeIf { it.size == 2 } ?: return@mapNotNull null
    until.toLongOrNull()?.let { OpenInvite(id, it) }
}

/** One request to the relay under `/api/v1`; answers with the body or throws [RelayException]. */
typealias RelayCall = (method: String, path: String, token: String, body: String?) -> String

/** What a device with an admin token can do on the relay. The same steps as `src/relay.js`. */
class RelayAdmin(private val url: String, private val token: String, private val call: RelayCall) {
    private fun request(method: String, path: String, data: JSONObject? = null) = JSONObject(call(method, path, token, data?.toString()))

    private fun ignoringMissing(block: () -> Unit) {
        try {
            block()
        } catch (error: RelayException) {
            if (error.status != 404) throw error
        }
    }

    // The token is labelled with the device's id, so any admin can take both back together.
    private fun tokenLabel(deviceId: String) = "Focus $deviceId"

    private fun addDevice(kind: DeviceKind): JSONObject = request(
        "POST", "/devices",
        JSONObject().put("id", "focus-${kind.id}-${random(3).joinToString("") { "%02x".format(it) }}").put("label", "Focus ${kind.title}"),
    )

    private fun addToken(deviceId: String): JSONObject =
        request("POST", "/tokens", JSONObject().put("label", tokenLabel(deviceId)).put("scopes", JSONArray(listOf("read", "admin"))))

    private fun keybundle(): JSONObject? = try {
        request("GET", "/keybundle")
    } catch (error: RelayException) {
        // Any website answers 404; only a relay says it has no keys yet.
        if (error.status != 404 || error.reason != "not_provisioned") throw error
        null
    }

    private class Keys(val publicKey: String, val privateKey: String, val passphrase: String)

    private fun openKeys(bundle: JSONObject, passphrase: String): Keys {
        if (passphrase.isBlank()) throw SetupException(SetupProblem.ALREADY_SET_UP)
        val privateKey = unwrapPrivateKey(bundle.getJSONObject("wrapped_private_key"), passphrase) ?: throw SetupException(SetupProblem.WRONG_PASSPHRASE)
        val publicKey = encode(publicKeyOf(privateKey))
        // A tampered relay could offer its own public key here and read every code sealed with it.
        if (publicKey != bundle.getString("public_key")) throw SetupException(SetupProblem.WRONG_KEY)
        return Keys(publicKey, encode(privateKey), passphrase)
    }

    private fun publicKeyOf(privateKey: ByteArray) = ByteArray(KEY_SIZE).also { X25519.scalarMultBase(privateKey, 0, it, 0) }

    /**
     * With the setup key as token. It only makes this phone's own keys, so it can be removed from the relay afterwards.
     * The relay's keys are saved last: failing before that leaves the relay as it was, instead of set up with a
     * passphrase nobody saw.
     */
    fun connect(passphrase: String, replace: Boolean): RelayConnection {
        val bundle = keybundle()
        val existing = if (bundle != null && !replace) openKeys(bundle, passphrase) else null
        val keys = existing ?: ByteArray(KEY_SIZE).also { X25519.generatePrivateKey(SecureRandom(), it) }
            .let { Keys(encode(publicKeyOf(it)), encode(it), newPassphrase()) }
        val wrapped = if (existing == null) wrapPrivateKey(decode(keys.privateKey), keys.passphrase) else null
        val device = addDevice(DeviceKind.ANDROID)
        val id = device.getString("id")
        try {
            val own = addToken(id)
            // Starting over: the old devices have the old key, so none of them may stay.
            val old = if (bundle != null && wrapped != null) allBut(id, own.getString("id")) else emptyList()
            if (wrapped != null) saveKeys(keys.publicKey, wrapped)
            oldAccess = revoke(old)
            return RelayConnection(url, id, device.getString("secret"), own.getString("token"), keys.publicKey, keys.privateKey, keys.passphrase)
        } catch (error: Exception) {
            runCatching { removeDevice(id) }
            throw error
        }
    }

    /** What starting over couldn't take off the relay, for [revoke] to try again. */
    var oldAccess = emptyList<String>()
        private set

    private fun saveKeys(publicKey: String, wrapped: JSONObject) {
        try {
            request("PUT", "/keybundle", JSONObject().put("public_key", publicKey).put("wrapped_private_key", wrapped))
        } catch (error: RelayException) {
            throw error
        } catch (error: IOException) {
            // The answer may have been lost after the relay saved them.
            if (runCatching { keybundle()?.getString("public_key") }.getOrNull() != publicKey) throw error
        }
    }

    /** The relay's paths for every token and device but one's own. */
    private fun allBut(deviceId: String, tokenId: String): List<String> =
        tokens().map { it.getString("id") }.filter { it != tokenId }.map { "/tokens/$it" } +
            devices().map { it.id }.filter { it != deviceId }.map { "/devices/$it" }

    /** Tries every one of [paths] and answers with those still there. */
    fun revoke(paths: List<String>): List<String> = paths.filterNot { path -> runCatching { ignoringMissing { request("DELETE", path) } }.isSuccess }

    /** Everything a Mac needs to join. The Mac swaps it for keys of its own, which uses it up. */
    fun inviteMac(relay: RelayConnection): Pair<String, String> {
        val device = addDevice(DeviceKind.MAC)
        val id = device.getString("id")
        val invited = try {
            addToken(id).getString("token")
        } catch (error: Exception) {
            runCatching { removeDevice(id) }
            throw error
        }
        val data = JSONObject().put("v", 1).put("kind", "mac").put("url", relay.url).put("device_id", id).put("device_secret", device.getString("secret"))
            .put("token", invited).put("public_key", relay.publicKey).put("private_key", relay.privateKey).put("name", "").put("passphrase", relay.passphrase)
        return id to Base64.getUrlEncoder().withoutPadding().encodeToString(data.toString().toByteArray())
    }

    private fun tokens(): List<JSONObject> = request("GET", "/tokens").getJSONArray("tokens").let { list ->
        (0 until list.length()).map(list::getJSONObject).filterNot { it.optBoolean("revoked") }
    }

    fun devices(): List<RelayDevice> {
        val tokens = tokens()
        val used = tokens.filter { it.optLong("last_used_at") > 0 }.map { it.optString("label") }.toSet()
        val list = request("GET", "/devices").getJSONArray("devices")
        val devices = (0 until list.length()).map(list::getJSONObject).filterNot { it.optBoolean("revoked") }.map {
            val id = it.getString("id")
            val last = it.optLong("last_seen_at")
            relayDevice(id, it.optString("label"), last * 1000, last > 0 || tokenLabel(id) in used)
        }
        return devices + halfRemoved(tokens.map { it.optString("label") }, devices.map { it.id }.toSet())
    }

    /** The one call here that needs no admin token. */
    fun mailboxes(): List<RelayMailbox> = request("GET", "/mailboxes").getJSONArray("mailboxes").let { list ->
        (0 until list.length()).map(list::getJSONObject).map { RelayMailbox(it.getString("id"), it.getString("address"), it.optString("status")) }
    }

    /** Devices whose removal was cut off while their token still works. Listed, so they can be removed again. */
    private fun halfRemoved(labels: List<String>, listed: Set<String>): List<RelayDevice> =
        labels.mapNotNull { Regex("^Focus (focus-([a-z]+)-[0-9a-f]+)$").find(it)?.destructured }.distinctBy { it.component1() }
            .filter { (id) -> id !in listed }
            .map { (id, kind) -> RelayDevice(id, DeviceKind.entries.firstOrNull { it.id == kind } ?: DeviceKind.OTHER, "", 0, seen = true) }

    /**
     * Another device loses its token first: if that is cut off, it is still listed and can be removed again.
     * One removing [itself] needs its token until the end.
     */
    fun removeDevice(id: String, itself: Boolean = false) {
        val owned = tokens().filter { it.optString("label") == tokenLabel(id) }
        fun revoke() = owned.forEach { token -> ignoringMissing { request("DELETE", "/tokens/${token.getString("id")}") } }
        if (!itself) revoke()
        ignoringMissing { request("DELETE", "/devices/$id") }
        if (itself) revoke()
    }
}
