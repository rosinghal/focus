package app.focus.core

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DnsTest {
    private fun query(name: String, id: Int = 0x1234): ByteArray {
        val labels = name.split('.').flatMap { listOf(it.length.toByte()) + it.toByteArray().toList() }
        return (listOf((id shr 8).toByte(), id.toByte(), 0x01, 0x00, 0, 1, 0, 0, 0, 0, 0, 0) + labels + listOf(0, 0, 1, 0, 1)).toByteArray()
    }

    private fun packet(dns: ByteArray, dstPort: Int = 53): ByteArray {
        val total = 28 + dns.size
        val p = ByteArray(total)
        p[0] = 0x45; p[2] = (total shr 8).toByte(); p[3] = total.toByte(); p[9] = 17
        byteArrayOf(10, 0, 0, 2).copyInto(p, 12)
        byteArrayOf(10, 0, 0, 1).copyInto(p, 16)
        p[20] = 0x9c.toByte(); p[21] = 0x40
        p[22] = (dstPort shr 8).toByte(); p[23] = dstPort.toByte()
        val udp = 8 + dns.size
        p[24] = (udp shr 8).toByte(); p[25] = udp.toByte()
        dns.copyInto(p, 28)
        return p
    }

    @Test
    fun `reads the name from a DNS query packet`() {
        val raw = packet(query("WWW.YouTube.com"))
        val parsed = parseDnsPacket(raw, raw.size)!!
        assertEquals("www.youtube.com", dnsQuestionName(parsed.payload))
        assertEquals(0x9c40, parsed.srcPort)
    }

    @Test
    fun `ignores packets that are not DNS over UDP`() {
        val raw = packet(query("a.com"), dstPort = 443)
        assertNull(parseDnsPacket(raw, raw.size))
        assertNull(parseDnsPacket(ByteArray(10), 10))
    }

    @Test
    fun `answers a blocked name with NXDOMAIN keeping the id and question`() {
        val q = query("youtube.com", id = 0xbeef)
        val r = nxdomainFor(q)!!
        assertEquals(0xbe, r[0].toInt() and 0xff)
        assertEquals(0xef, r[1].toInt() and 0xff)
        assertEquals(0x81, r[2].toInt() and 0xff)
        assertEquals(0x83, r[3].toInt() and 0xff)
        assertEquals(q.size, r.size)
        assertEquals("youtube.com", dnsQuestionName(r))
    }

    @Test
    fun `server failure reply carries rcode 2`() {
        val r = servfailFor(query("github.com"))!!
        assertEquals(0x82, r[3].toInt() and 0xff)
    }

    @Test
    fun `reply swaps addresses and ports and has a valid header checksum`() {
        val raw = packet(query("a.com"))
        val parsed = parseDnsPacket(raw, raw.size)!!
        val out = udpReply(parsed, byteArrayOf(1, 2, 3))
        assertContentEquals(byteArrayOf(10, 0, 0, 1), out.copyOfRange(12, 16))
        assertContentEquals(byteArrayOf(10, 0, 0, 2), out.copyOfRange(16, 20))
        assertEquals(53, ((out[20].toInt() and 0xff) shl 8) or (out[21].toInt() and 0xff))
        assertEquals(0x9c40, ((out[22].toInt() and 0xff) shl 8) or (out[23].toInt() and 0xff))
        var sum = 0
        for (i in 0 until 20 step 2) sum += ((out[i].toInt() and 0xff) shl 8) or (out[i + 1].toInt() and 0xff)
        while (sum shr 16 != 0) sum = (sum and 0xffff) + (sum shr 16)
        assertEquals(0xffff, sum)
        assertEquals(31, out.size)
    }

    @Test
    fun `blocks listed sites and their subdomains outside a session only`() {
        val sites = setOf("youtube.com")
        assertTrue(siteBlockedNow("m.youtube.com", sites, 1_000, 0))
        assertTrue(siteBlockedNow("youtube.com.", sites, 1_000, 0))
        assertFalse(siteBlockedNow("notyoutube.com", sites, 1_000, 0))
        assertFalse(siteBlockedNow("youtube.com", sites, 1_000, 5_000))
    }
}
