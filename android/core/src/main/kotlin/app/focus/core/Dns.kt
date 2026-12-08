package app.focus.core

class DnsPacket(val srcIp: ByteArray, val dstIp: ByteArray, val srcPort: Int, val dstPort: Int, val payload: ByteArray)

private const val IP_HEADER = 20
private const val UDP_HEADER = 8
private const val DNS_HEADER = 12
private const val UDP = 17

private fun ByteArray.u8(i: Int) = this[i].toInt() and 0xff
private fun ByteArray.u16(i: Int) = (u8(i) shl 8) or u8(i + 1)

fun parseDnsPacket(packet: ByteArray, length: Int): DnsPacket? {
    if (length < IP_HEADER + UDP_HEADER + DNS_HEADER || packet.u8(0) shr 4 != 4) return null
    val ihl = (packet.u8(0) and 0x0f) * 4
    if (ihl < IP_HEADER || packet.u8(9) != UDP || length < ihl + UDP_HEADER + DNS_HEADER) return null
    val dstPort = packet.u16(ihl + 2)
    if (dstPort != 53) return null
    val end = minOf(length, packet.u16(2), ihl + packet.u16(ihl + 4))
    if (end < ihl + UDP_HEADER + DNS_HEADER) return null
    return DnsPacket(
        srcIp = packet.copyOfRange(12, 16),
        dstIp = packet.copyOfRange(16, 20),
        srcPort = packet.u16(ihl),
        dstPort = dstPort,
        payload = packet.copyOfRange(ihl + UDP_HEADER, end),
    )
}

private fun questionEnd(dns: ByteArray): Int? {
    var i = DNS_HEADER
    while (i < dns.size) {
        val len = dns.u8(i)
        if (len == 0) return (i + 5).takeIf { it <= dns.size }
        if (len and 0xc0 != 0) return null
        i += len + 1
    }
    return null
}

fun dnsQuestionName(dns: ByteArray): String? {
    if (dns.size < DNS_HEADER || dns.u16(4) < 1) return null
    val end = questionEnd(dns) ?: return null
    val labels = mutableListOf<String>()
    var i = DNS_HEADER
    while (dns.u8(i) != 0) {
        val len = dns.u8(i)
        labels += String(dns, i + 1, len, Charsets.US_ASCII)
        i += len + 1
    }
    return labels.joinToString(".").lowercase().takeIf { it.isNotEmpty() && end > i }
}

fun nxdomainFor(query: ByteArray): ByteArray? = errorReplyFor(query, 3)

fun servfailFor(query: ByteArray): ByteArray? = errorReplyFor(query, 2)

private fun errorReplyFor(query: ByteArray, rcode: Int): ByteArray? {
    val end = questionEnd(query) ?: return null
    val reply = query.copyOfRange(0, end)
    reply[2] = (0x80 or (query.u8(2) and 0x79)).toByte()
    reply[3] = (0x80 or rcode).toByte()
    for (i in 6..11) reply[i] = 0
    reply[5] = 1
    return reply
}

private fun checksum(bytes: ByteArray, from: Int, to: Int): Int {
    var sum = 0
    var i = from
    while (i < to) {
        sum += (bytes.u8(i) shl 8) or (if (i + 1 < to) bytes.u8(i + 1) else 0)
        i += 2
    }
    while (sum shr 16 != 0) sum = (sum and 0xffff) + (sum shr 16)
    return sum.inv() and 0xffff
}

fun udpReply(request: DnsPacket, payload: ByteArray): ByteArray {
    val total = IP_HEADER + UDP_HEADER + payload.size
    val out = ByteArray(total)
    out[0] = 0x45
    out[2] = (total shr 8).toByte(); out[3] = total.toByte()
    out[6] = 0x40
    out[8] = 64
    out[9] = UDP.toByte()
    request.dstIp.copyInto(out, 12)
    request.srcIp.copyInto(out, 16)
    val sum = checksum(out, 0, IP_HEADER)
    out[10] = (sum shr 8).toByte(); out[11] = sum.toByte()
    out[20] = (request.dstPort shr 8).toByte(); out[21] = request.dstPort.toByte()
    out[22] = (request.srcPort shr 8).toByte(); out[23] = request.srcPort.toByte()
    val udpLength = UDP_HEADER + payload.size
    out[24] = (udpLength shr 8).toByte(); out[25] = udpLength.toByte()
    payload.copyInto(out, IP_HEADER + UDP_HEADER)
    return out
}
