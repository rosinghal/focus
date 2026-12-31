package app.focus.android

import android.util.Base64
import app.focus.core.CodeEntry
import app.focus.core.RELAY_API
import app.focus.core.RelayAdmin
import app.focus.core.RelayConnection
import app.focus.core.RelayException
import app.focus.core.SealedBox
import app.focus.core.fromCodePayload
import app.focus.core.isRelayUrl
import app.focus.core.relaySignature
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom

private const val WAIT_S = 50
private const val KEY_BYTES = 32

/** Reads the text behind the QR code the Mac shows when adding an Android phone. */
fun parsePairing(text: String): Result<RelayConnection> = runCatching {
    val data = JSONObject(String(Base64.decode(text.trim(), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)))
    require(data.getInt("v") == 1)
    check(data.optString("kind") != "mac") { "That invite is for a Mac. On the Mac, choose Add an Android phone instead." }
    val connection = RelayConnection(
        data.getString("url"), data.getString("device_id"), data.getString("device_secret"),
        data.getString("token"), data.getString("public_key"), data.getString("private_key"),
    )
    require(isRelayUrl(connection.url))
    // RelayClient decodes these on every start, so a bad key must never be saved.
    require(listOf(connection.publicKey, connection.privateKey).all { Base64.decode(it, Base64.DEFAULT).size == KEY_BYTES })
    connection
}.recoverCatching { error ->
    throw if (error is IllegalStateException) error else IllegalArgumentException("That isn't a Focus code. Open Focus on the Mac, then Settings › Codes › Add an Android phone.")
}

/** One call to a relay. Redirects aren't followed, so keys can't be sent on to another address. */
private fun call(url: String, timeoutS: Int = 15, onOpen: (HttpURLConnection) -> Unit = {}, prepare: HttpURLConnection.() -> Unit): String {
    val connection = URL(url).openConnection() as HttpURLConnection
    onOpen(connection)
    try {
        connection.instanceFollowRedirects = false
        connection.connectTimeout = 15_000
        connection.readTimeout = timeoutS * 1000
        connection.prepare()
        val status = connection.responseCode
        if (status !in 200..299) {
            val reason = runCatching { JSONObject(connection.errorStream.bufferedReader().use { it.readText() }).optString("error") }.getOrDefault("")
            throw RelayException(status, reason)
        }
        return connection.inputStream.bufferedReader().use { it.readText() }
    } finally {
        connection.disconnect()
    }
}

fun relayAdmin(url: String, token: String) = RelayAdmin(url, token) { method, path, bearer, body ->
    call(url + RELAY_API + path) {
        requestMethod = method
        setRequestProperty("Authorization", "Bearer $bearer")
        if (body != null) {
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            outputStream.use { it.write(body.toByteArray()) }
        }
    }
}

/** Blocking calls: run them off the main thread. */
class RelayClient(private val relay: RelayConnection) {
    private val publicKey = Base64.decode(relay.publicKey, Base64.DEFAULT)
    private val privateKey = Base64.decode(relay.privateKey, Base64.DEFAULT)

    @Volatile
    private var waiting: HttpURLConnection? = null

    data class Batch(val entries: List<CodeEntry>, val latest: Long)

    private fun request(path: String, timeoutS: Int = 15, prepare: HttpURLConnection.() -> Unit = {}): JSONObject {
        var mine: HttpURLConnection? = null
        try {
            return JSONObject(call(relay.url + RELAY_API + path, timeoutS, { mine = it; if (timeoutS > WAIT_S) waiting = it }, prepare))
        } finally {
            if (waiting === mine) waiting = null
        }
    }

    private fun read(path: String, timeoutS: Int = 15) = request(path, timeoutS) { setRequestProperty("Authorization", "Bearer ${relay.token}") }

    fun codes(after: Long, nowMs: Long): Batch {
        val result = read("/otps?limit=50")
        val sealed = result.getJSONArray("otps")
        val entries = (sealed.length() - 1 downTo 0).map(sealed::getJSONObject).filter { it.getLong("seq") > after }.mapNotNull { open(it.getString("ciphertext"), nowMs) }
        return Batch(entries, result.optLong("latest_seq"))
    }

    // Anything sealed to another key, such as before the relay was reset, is skipped.
    private fun open(ciphertext: String, nowMs: Long): CodeEntry? = runCatching {
        val payload = JSONObject(SealedBox.open(publicKey, privateKey, Base64.decode(ciphertext, Base64.DEFAULT))!!.decodeToString())
        fromCodePayload(payload.optString("code"), payload.optString("sender"), payload.optString("source"), payload.optString("message"), payload.optLong("received_at"), nowMs)
    }.getOrNull()

    /** Returns when something newer than [after] arrives, or after 50 seconds. */
    fun waitForNew(after: Long) {
        read("/otps/wait?timeout=$WAIT_S&after_seq=$after", WAIT_S + 15)
    }

    /** After the screen was off the open request may be dead, so start a new one. */
    fun interruptWait() {
        waiting?.disconnect()
    }

    fun send(entry: CodeEntry) {
        val payload = JSONObject().put("code", entry.code).put("sender", entry.from).put("source", entry.source.id).put("received_at", entry.at / 1000)
        val sealed = Base64.encodeToString(SealedBox.seal(publicKey, payload.toString().toByteArray()), Base64.NO_WRAP)
        val body = JSONObject().put("ciphertext", sealed).toString().toByteArray()
        val timestamp = System.currentTimeMillis() / 1000
        val nonce = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        request("/ingest") {
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("X-Device-Id", relay.deviceId)
            setRequestProperty("X-Timestamp", "$timestamp")
            setRequestProperty("X-Nonce", nonce)
            setRequestProperty("X-Signature", relaySignature(relay.deviceSecret, "$RELAY_API/ingest", timestamp, nonce, body))
            outputStream.use { it.write(body) }
        }
    }
}
