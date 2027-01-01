package app.focus.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val URL_ = "https://codes.example.com"
private const val PUBLIC_KEY = "dh2I7IMEE5Gd/p1NHVbxfmU8jJlAgt9bE3uQoK5u33Q="
private const val PRIVATE_KEY = "L605/v1/o+IAqcYm7vWZ5hotBVxIqCiKTn5MS8o5KPg="
private const val PASSPHRASE = "7K4M-Q2XN-9RTD-H5WB"

/** [PRIVATE_KEY] locked with [PASSPHRASE] by libsodium in the Mac app. */
private const val WRAPPED = """{"salt":"b8VcthJmB3h3oqg42bEKXQ==","opslimit":4,"memlimit":67108864,"alg":2,"nonce":"QJc0tNj2V95t1DZcyGU+147XrMJd+1Qn","ciphertext":"ZjkMHjcyePvtRvJsiRaOb2aXTw9pkoAs5d3RPgW5TUzHUDt5AUHN26ZZHtmLewMV"}"""

/** Answers like the relay in relay/lib/routes.js. */
private class FakeRelay(var bundle: JSONObject? = null) {
    val tokens = mutableMapOf<String, JSONObject>()
    val devices = mutableListOf<JSONObject>()
    val mailboxes = mutableListOf<JSONObject>()
    val calls = mutableListOf<String>()
    var failOn = ""
    private var made = 0

    fun admin(token: String = "setup") = RelayAdmin(URL_, token, ::answer)

    private fun answer(method: String, path: String, token: String, body: String?): String {
        calls += "$method $path"
        if (failOn.isNotEmpty() && "$method $path".startsWith(failOn)) throw RelayException(503)
        if (path == "/mailboxes" && method == "GET" && (token == "setup" || token in tokens)) return JSONObject().put("mailboxes", JSONArray(mailboxes)).toString()
        if (token != "setup" && tokens[token]?.optJSONArray("scopes")?.contains("admin") != true) throw RelayException(401, "invalid_token")
        val data = body?.let(::JSONObject)
        return when ("$method ${path.substringBeforeLast("/").ifEmpty { path }}") {
            "GET /keybundle" -> (bundle ?: throw RelayException(404, "not_provisioned")).toString()
            "PUT /keybundle" -> "{}".also { bundle = data }
            "GET /tokens" -> JSONObject().put("tokens", JSONArray(tokens.values)).toString()
            "GET /devices" -> JSONObject().put("devices", JSONArray(devices)).toString()
            "POST /tokens" -> data!!.put("id", "t${++made}").also { tokens["secret-$made"] = it }.let { JSONObject().put("token", "secret-$made").put("id", "t$made").toString() }
            "POST /devices" -> data!!.also(devices::add).let { JSONObject(it.toString()).put("secret", "device-secret").toString() }
            "DELETE /tokens" -> if (tokens.values.removeIf { path.endsWith("/${it.getString("id")}") }) "{}" else throw RelayException(404, "not_found")
            "DELETE /devices" -> if (devices.removeIf { path.endsWith("/${it.getString("id")}") }) "{}" else throw RelayException(404, "not_found")
            else -> error("$method $path")
        }
    }
}

private fun problem(block: () -> Unit) = assertFailsWith<SetupException> { block() }.problem

class RelayAdminTest {
    private fun bundle(publicKey: String = PUBLIC_KEY) = JSONObject().put("public_key", publicKey).put("wrapped_private_key", JSONObject(WRAPPED))

    @Test
    fun completesTheAddress() {
        assertEquals("https://codes.example.com", parseRelayUrl(" Codes.example.com/ "))
        assertEquals("https://example.com:8443/otp", parseRelayUrl("https://example.com:8443/otp/"))
        assertEquals("http://127.0.0.1:3000", parseRelayUrl("http://127.0.0.1:3000"))
        listOf("http://codes.example.com", "http://localhost.example.com", "https://a:b@example.com", "codes", "", "ftp://example.com", "a b.com").forEach { assertNull(parseRelayUrl(it), it) }
    }

    @Test
    fun opensAKeyTheMacLocked() {
        assertEquals(PRIVATE_KEY, Base64.getEncoder().encodeToString(unwrapPrivateKey(JSONObject(WRAPPED), "7k4m q2xn 9rtd h5wb")))
        assertNull(unwrapPrivateKey(JSONObject(WRAPPED), "7K4M-Q2XN-9RTD-H5WC"))
    }

    @Test
    fun opensItsOwnLockAndRefusesExcessiveWork() {
        val key = ByteArray(32) { it.toByte() }
        val wrapped = wrapPrivateKey(key, PASSPHRASE)
        assertContentEquals(key, unwrapPrivateKey(wrapped, PASSPHRASE))
        assertNull(unwrapPrivateKey(JSONObject(wrapped.toString()).put("memlimit", Int.MAX_VALUE), PASSPHRASE))
        assertNull(unwrapPrivateKey(JSONObject(wrapped.toString()).put("opslimit", 1_000_000), PASSPHRASE))
        assertTrue(Regex("([0-9A-HJKMNP-TV-Z]{4}-){3}[0-9A-HJKMNP-TV-Z]{4}").matches(newPassphrase()))
    }

    @Test
    fun setsUpANewRelayAndSavesItsKeysLast() {
        val relay = FakeRelay()
        val phone = relay.admin().connect("", replace = false)
        assertEquals("PUT /keybundle", relay.calls.last())
        assertEquals(phone.publicKey, relay.bundle!!.getString("public_key"))
        assertEquals(phone.privateKey, Base64.getEncoder().encodeToString(unwrapPrivateKey(relay.bundle!!.getJSONObject("wrapped_private_key"), phone.passphrase!!)))
        assertFalse(phone.privateKey in relay.bundle.toString())
        assertNotEquals("setup", phone.token)
        assertEquals(listOf(DeviceKind.ANDROID), relay.admin(phone.token).devices().map { it.kind })
    }

    @Test
    fun leavesNothingBehindWhenSetupFails() {
        val relay = FakeRelay().apply { failOn = "PUT /keybundle" }
        assertFailsWith<RelayException> { relay.admin().connect("", replace = false) }
        assertNull(relay.bundle)
        assertTrue(relay.devices.isEmpty() && relay.tokens.isEmpty())
    }

    @Test
    fun joinsARelayThatIsSetUpOnlyWithItsPassphrase() {
        val relay = FakeRelay(bundle())
        assertEquals(SetupProblem.ALREADY_SET_UP, problem { relay.admin().connect("", replace = false) })
        assertEquals(SetupProblem.WRONG_PASSPHRASE, problem { relay.admin().connect("nope", replace = false) })
        assertTrue(relay.devices.isEmpty())
        assertEquals(PRIVATE_KEY, relay.admin().connect(PASSPHRASE, replace = false).privateKey)
        assertEquals(PUBLIC_KEY, relay.bundle!!.getString("public_key"))
    }

    @Test
    fun refusesAPublicKeyTheRelaySwapped() {
        val relay = FakeRelay(bundle(publicKey = Base64.getEncoder().encodeToString(ByteArray(32) { 7 })))
        assertEquals(SetupProblem.WRONG_KEY, problem { relay.admin().connect(PASSPHRASE, replace = false) })
        assertTrue(relay.devices.isEmpty())
    }

    @Test
    fun startingOverRemovesTheOldDevices() {
        val relay = FakeRelay()
        val old = relay.admin().connect("", replace = false)
        val phone = relay.admin().connect("", replace = true)
        assertNotEquals(old.publicKey, phone.publicKey)
        assertEquals(listOf(phone.deviceId), relay.admin(phone.token).devices().map { it.id })
        assertFalse(old.token in relay.tokens)
    }

    @Test
    fun invitesAndRemovesAMac() {
        val relay = FakeRelay()
        val phone = relay.admin().connect("", replace = false)
        val admin = relay.admin(phone.token)
        val (id, text) = admin.inviteMac(phone)
        val invite = JSONObject(String(Base64.getUrlDecoder().decode(text)))
        assertEquals("mac", invite.getString("kind"))
        assertEquals(phone.passphrase, invite.getString("passphrase"))
        assertNotEquals(phone.token, invite.getString("token"))
        admin.removeDevice(id)
        admin.removeDevice(id)
        assertFalse(invite.getString("token") in relay.tokens)
        assertEquals(listOf(phone.deviceId), admin.devices().map { it.id })
    }

    @Test
    fun aRemovalThatWasCutOffCanBeRepeated() {
        val relay = FakeRelay()
        val phone = relay.admin().connect("", replace = false)
        val admin = relay.admin(phone.token)
        val (id, _) = admin.inviteMac(phone)
        relay.failOn = "DELETE /tokens"
        assertFailsWith<RelayException> { admin.removeDevice(id) }
        assertTrue(admin.devices().any { it.id == id })
        // The Mac takes an invite's device off first, so its token can be what is left.
        relay.failOn = ""
        relay.devices.removeIf { it.getString("id") == id }
        assertEquals(DeviceKind.MAC, admin.devices().single { it.id == id }.kind)
        admin.removeDevice(id)
        assertEquals(listOf(phone.deviceId), admin.devices().map { it.id })
        admin.removeDevice(phone.deviceId, itself = true)
        assertTrue(relay.tokens.isEmpty() && relay.devices.isEmpty())
    }

    @Test
    fun retriesOldAccessThatStartingOverLeft() {
        val relay = FakeRelay()
        relay.admin().connect("", replace = false)
        relay.failOn = "DELETE /tokens"
        val setup = relay.admin()
        val phone = setup.connect("", replace = true)
        assertEquals(1, setup.oldAccess.size)
        val admin = relay.admin(phone.token)
        assertEquals(setup.oldAccess, admin.revoke(setup.oldAccess))
        relay.failOn = ""
        assertTrue(admin.revoke(setup.oldAccess).isEmpty())
        assertEquals(setOf(phone.token), relay.tokens.keys)
    }

    @Test
    fun aPhoneThatOnlyReadsCodesSeesTheMailboxes() {
        val relay = FakeRelay()
        relay.tokens["reader"] = JSONObject().put("id", "t0").put("scopes", JSONArray(listOf("read")))
        val phone = relay.admin("reader")
        assertTrue(phone.mailboxes().isEmpty())
        relay.mailboxes += JSONObject().put("id", "a").put("address", "you@example.com").put("status", "on")
        relay.mailboxes += JSONObject().put("id", "b").put("address", "work@example.com").put("status", "rejected")
        assertEquals(listOf("you@example.com", "work@example.com"), phone.mailboxes().map { it.address })
        assertEquals("Checked by the relay", mailboxState(phone.mailboxes().first()))
        assertEquals("1 of 2 stopped working", mailboxSummary(phone.mailboxes()))
        assertEquals("1 checked by the relay", mailboxSummary(phone.mailboxes().take(1)))
        assertTrue("password" in mailboxState(phone.mailboxes().last()))
        assertFailsWith<RelayException> { phone.devices() }
    }

    @Test
    fun explainsWhatWentWrong() {
        assertEquals(SetupProblem.REFUSED, setupProblem(RelayException(401)))
        assertEquals(SetupProblem.BUSY, setupProblem(RelayException(429)))
        assertEquals(SetupProblem.NOT_A_RELAY, setupProblem(RelayException(404)))
        assertEquals(SetupProblem.UNREACHABLE, setupProblem(RelayException(502)))
        assertEquals(SetupProblem.UNREACHABLE, setupProblem(java.io.IOException()))
    }

    @Test
    fun namesDevices() {
        val now = 100 * 60 * 60_000L
        assertEquals("Priya", deviceTitle(relayDevice("a", "Focus iPhone: Priya", 0, false)))
        assertEquals("iPhone · Waiting for its first text", deviceDetail(relayDevice("a", "Focus iPhone: Priya", 0, false), false, now))
        assertEquals("Connected, no codes yet", deviceDetail(relayDevice("a", "Focus Mac", 0, true), false, now))
        assertEquals("Mac", deviceTitle(relayDevice("a", "Focus Mac", 0, false)))
        assertEquals("Old reader", deviceTitle(relayDevice("a", "Old reader", 0, false)))
        val mac = relayDevice("a", "Focus Mac", 0, true)
        assertEquals("Invited, not joined yet", deviceState(mac, true, now))
        assertEquals("Connected, no codes yet", deviceState(mac, false, now))
        assertEquals("Last code 1 minute ago", deviceState(mac.copy(lastAt = now - 60_000), false, now))
        assertEquals("Last code 3 h ago", deviceState(mac.copy(lastAt = now - 3 * 60 * 60_000), false, now))
    }

    @Test
    fun remembersInvites() {
        val invites = listOf(OpenInvite("focus-mac-1", 5), OpenInvite("focus-mac-2", 6))
        assertEquals(invites, parseInvites(formatInvites(invites)))
        assertTrue(parseInvites("").isEmpty())
    }

    /** Off unless FOCUS_RELAY_URL names a running relay whose setup key is FOCUS_RELAY_KEY; writes an invite for the Mac's code to join with. */
    @Test
    fun worksWithARealRelay() {
        val url = System.getenv("FOCUS_RELAY_URL") ?: return
        fun admin(token: String) = RelayAdmin(url, token) { method, path, bearer, body ->
            val connection = URL(url + RELAY_API + path).openConnection() as HttpURLConnection
            connection.requestMethod = method
            connection.setRequestProperty("Authorization", "Bearer $bearer")
            if (body != null) {
                connection.doOutput = true
                connection.outputStream.use { it.write(body.toByteArray()) }
            }
            if (connection.responseCode !in 200..299) throw RelayException(connection.responseCode, JSONObject(connection.errorStream.reader().readText()).optString("error"))
            connection.inputStream.reader().readText()
        }
        val setup = admin(System.getenv("FOCUS_RELAY_KEY"))
        val phone = setup.connect("", replace = false)
        assertEquals(SetupProblem.ALREADY_SET_UP, problem { setup.connect("", replace = false) })
        val (id, text) = admin(phone.token).inviteMac(phone)
        assertNotNull(admin(phone.token).devices().firstOrNull { it.id == id && !it.seen })
        assertEquals(401, assertFailsWith<RelayException> { admin("wrong").devices() }.status)
        System.getenv("FOCUS_INVITE_OUT")?.let { File(it).writeText(JSONObject().put("invite", text).put("passphrase", phone.passphrase).put("phone", phone.deviceId).toString()) }
    }
}
