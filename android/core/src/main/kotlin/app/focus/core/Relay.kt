package app.focus.core

import org.bouncycastle.crypto.digests.Blake2bDigest
import org.bouncycastle.crypto.engines.Salsa20Engine
import org.bouncycastle.crypto.engines.XSalsa20Engine
import org.bouncycastle.crypto.macs.Poly1305
import org.bouncycastle.crypto.params.KeyParameter
import org.bouncycastle.crypto.params.ParametersWithIV
import org.bouncycastle.math.ec.rfc7748.X25519
import java.net.URI
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

private const val KEY_BYTES = 32
private const val MAC_BYTES = 16
private const val NONCE_BYTES = 24
const val RELAY_API = "/api/v1"

/**
 * This phone's own keys for the relay, and the account's keys for the codes. Only a phone that connected with the setup
 * key has the [passphrase]; its token can add and remove devices.
 */
data class RelayConnection(
    val url: String,
    val deviceId: String,
    val deviceSecret: String,
    val token: String,
    val publicKey: String,
    val privateKey: String,
    val passphrase: String? = null,
)

/** Codes and keys may only travel over HTTPS; plain HTTP is for a relay on this machine. */
fun isRelayUrl(url: String): Boolean {
    val uri = runCatching { URI(url) }.getOrNull() ?: return false
    if (uri.host == null || uri.userInfo != null) return false
    return uri.scheme == "https" || (uri.scheme == "http" && uri.host in setOf("localhost", "127.0.0.1"))
}

/** The address as typed, made complete; null when it isn't one codes may travel to. */
fun parseRelayUrl(input: String): String? {
    val text = input.trim()
    val uri = runCatching { URI(if (Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(text)) text else "https://$text") }.getOrNull() ?: return null
    val host = uri.host?.lowercase() ?: return null
    val port = if (uri.port == -1) "" else ":${uri.port}"
    val url = "${uri.scheme.lowercase()}://$host$port${uri.rawPath.orEmpty().trimEnd('/')}"
    return url.takeIf { uri.userInfo == null && ("." in host || host == "localhost") && isRelayUrl(it) }
}

private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }

fun relaySignature(secret: String, path: String, timestamp: Long, nonce: String, body: ByteArray): String {
    val digest = hex(MessageDigest.getInstance("SHA-256").digest(body))
    val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(secret.toByteArray(), "HmacSHA256")) }
    return hex(mac.doFinal(listOf("v1", "POST", path, "$timestamp", nonce, digest).joinToString("\n").toByteArray()))
}

private fun cipher(key: ByteArray, nonce: ByteArray): Pair<XSalsa20Engine, Poly1305> {
    val stream = XSalsa20Engine().apply { init(true, ParametersWithIV(KeyParameter(key), nonce)) }
    val macKey = ByteArray(KEY_BYTES).also { stream.processBytes(it, 0, it.size, it, 0) }
    return stream to Poly1305().apply { init(KeyParameter(macKey)) }
}

private fun tag(mac: Poly1305, data: ByteArray) = ByteArray(MAC_BYTES).also {
    mac.update(data, 0, data.size)
    mac.doFinal(it, 0)
}

/** libsodium's `crypto_box_seal`: anyone can lock a message for the account, only its private key opens it. */
object SealedBox {
    private fun littleEndian(bytes: ByteArray, at: Int) =
        (0..3).fold(0) { word, i -> word or ((bytes[at + i].toInt() and 0xff) shl (8 * i)) }

    /** HSalsa20 with a zero nonce, which turns the shared secret into the box key. */
    private fun boxKey(privateKey: ByteArray, publicKey: ByteArray): ByteArray {
        val shared = ByteArray(KEY_BYTES)
        require(X25519.calculateAgreement(privateKey, 0, publicKey, 0, shared, 0)) { "weak key" }
        val constants = "expand 32-byte k".toByteArray()
        val input = IntArray(16)
        for (i in 0..3) {
            input[i * 5] = littleEndian(constants, i * 4)
            input[1 + i] = littleEndian(shared, i * 4)
            input[11 + i] = littleEndian(shared, 16 + i * 4)
        }
        val output = IntArray(16)
        Salsa20Engine.salsaCore(20, input, output)
        val key = ByteArray(KEY_BYTES)
        // salsaCore adds the input back at the end, which HSalsa20 doesn't.
        intArrayOf(0, 5, 10, 15, 6, 7, 8, 9).forEachIndexed { index, word ->
            val value = output[word] - input[word]
            for (i in 0..3) key[index * 4 + i] = (value ushr (8 * i)).toByte()
        }
        return key
    }

    private fun nonce(ephemeral: ByteArray, publicKey: ByteArray) = ByteArray(NONCE_BYTES).also { out ->
        Blake2bDigest(NONCE_BYTES * 8).apply {
            update(ephemeral, 0, ephemeral.size)
            update(publicKey, 0, publicKey.size)
            doFinal(out, 0)
        }
    }

    fun seal(publicKey: ByteArray, message: ByteArray): ByteArray {
        val secret = ByteArray(KEY_BYTES).also { X25519.generatePrivateKey(SecureRandom(), it) }
        val ephemeral = ByteArray(KEY_BYTES).also { X25519.scalarMultBase(secret, 0, it, 0) }
        val (stream, mac) = cipher(boxKey(secret, publicKey), nonce(ephemeral, publicKey))
        val locked = ByteArray(message.size).also { stream.processBytes(message, 0, message.size, it, 0) }
        return ephemeral + tag(mac, locked) + locked
    }

    fun open(publicKey: ByteArray, privateKey: ByteArray, sealed: ByteArray): ByteArray? {
        if (sealed.size < KEY_BYTES + MAC_BYTES) return null
        val ephemeral = sealed.copyOfRange(0, KEY_BYTES)
        val expected = sealed.copyOfRange(KEY_BYTES, KEY_BYTES + MAC_BYTES)
        val locked = sealed.copyOfRange(KEY_BYTES + MAC_BYTES, sealed.size)
        val key = runCatching { boxKey(privateKey, ephemeral) }.getOrNull() ?: return null
        val (stream, mac) = cipher(key, nonce(ephemeral, publicKey))
        if (!MessageDigest.isEqual(expected, tag(mac, locked))) return null
        return ByteArray(locked.size).also { stream.processBytes(locked, 0, locked.size, it, 0) }
    }
}

/** libsodium's `crypto_secretbox_easy`: the same key locks and opens. */
object SecretBox {
    fun lock(key: ByteArray, nonce: ByteArray, message: ByteArray): ByteArray {
        val (stream, mac) = cipher(key, nonce)
        val locked = ByteArray(message.size).also { stream.processBytes(message, 0, message.size, it, 0) }
        return tag(mac, locked) + locked
    }

    fun open(key: ByteArray, nonce: ByteArray, box: ByteArray): ByteArray? {
        if (box.size < MAC_BYTES || nonce.size != NONCE_BYTES) return null
        val locked = box.copyOfRange(MAC_BYTES, box.size)
        val (stream, mac) = cipher(key, nonce)
        if (!MessageDigest.isEqual(box.copyOfRange(0, MAC_BYTES), tag(mac, locked))) return null
        return ByteArray(locked.size).also { stream.processBytes(locked, 0, locked.size, it, 0) }
    }
}
