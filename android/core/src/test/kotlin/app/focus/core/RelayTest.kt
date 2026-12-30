package app.focus.core

import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private fun bytes(text: String) = Base64.getDecoder().decode(text)

class RelayTest {
    // Made with libsodium in the Mac app, so both apps can open each other's codes.
    private val publicKey = bytes("dh2I7IMEE5Gd/p1NHVbxfmU8jJlAgt9bE3uQoK5u33Q=")
    private val privateKey = bytes("L605/v1/o+IAqcYm7vWZ5hotBVxIqCiKTn5MS8o5KPg=")
    private val sealed = bytes(
        "ZW3q9MDvyUVSQCQ/pJEY6qwAJd7dOGEGuzxFT7+lERbr+IHug62ZSqhFSv4muZ/gqya/L99dNn4JCt1LNoFhOHcVjSA2RJYgeiYI6vEqj8Oeg1895KUV" +
            "hDzCpwsTeypd/lfh0un1umEZw2TMILkKgWObn3hsc0VPnmYNEpI=",
    )

    @Test
    fun opensACodeSealedByLibsodium() {
        val message = SealedBox.open(publicKey, privateKey, sealed)!!.decodeToString()
        assertEquals("""{"code":"482913","sender":"GitHub","source":"email","received_at":1798000000}""", message)
    }

    @Test
    fun opensItsOwnCodesAndNothingElse() {
        val message = "x".repeat(200).toByteArray()
        val locked = SealedBox.seal(publicKey, message)
        System.getenv("FOCUS_SEALED_OUT")?.let { java.io.File(it).writeText(Base64.getEncoder().encodeToString(locked)) }
        assertContentEquals(message, SealedBox.open(publicKey, privateKey, locked))
        assertNull(SealedBox.open(publicKey, privateKey, locked.also { it[60] = (it[60] + 1).toByte() }))
        assertNull(SealedBox.open(publicKey, ByteArray(32) { 9 }, sealed))
        assertNull(SealedBox.open(publicKey, privateKey, ByteArray(10)))
    }

    /** The same value as test/relay.test.js, worked out with openssl. */
    @Test
    fun signsLikeTheMac() {
        assertEquals(
            "6cad8ead4b402c5434feb2e26bcf3e0ceb9fd74371790e5514f87026a5e51dda",
            relaySignature("test-secret", "/api/v1/ingest", 1786086775, "00112233445566778899aabbccddeeff", "{}".toByteArray()),
        )
    }

    @Test
    fun acceptsOnlySecureAddresses() {
        assertTrue(isRelayUrl("https://codes.example.com"))
        assertTrue(isRelayUrl("http://127.0.0.1:8080"))
        listOf("http://codes.example.com", "codes.example.com", "https://me@codes.example.com", "").forEach { assertFalse(isRelayUrl(it), it) }
    }
}
