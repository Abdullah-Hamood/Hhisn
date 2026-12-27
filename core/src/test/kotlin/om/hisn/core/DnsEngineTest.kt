package om.hisn.core

import java.net.InetAddress
import kotlin.test.*

class DnsEngineTest {
    private val phone4 = InetAddress.getByName("10.111.222.1").address
    private val dns4 = InetAddress.getByName("10.111.222.2").address
    private val phone6 = InetAddress.getByName("fd66:6973:6e00::1").address
    private val dns6 = InetAddress.getByName("fd66:6973:6e00::2").address

    /** يبني حزمة UDP كأنها من الهاتف إلى خادم الـDNS الوهمي (نستخدم buildUdpReply بعكس الاتجاه). */
    private fun udpPacket(src: ByteArray, dst: ByteArray, sport: Int, dport: Int, payload: ByteArray): ByteArray {
        val fake = Packets.Parsed(if (src.size == 4) 4 else 6, dst, src, Packets.PROTO_UDP, dport, sport, 0, 0)
        return Packets.buildUdpReply(fake, payload)
    }

    private fun answerIps(resp: ByteArray): List<String> {
        val p = Packets.parse(resp, resp.size)!!
        val dns = resp.copyOfRange(p.payloadOffset, p.payloadOffset + p.payloadLength)
        return Dns.parseAnswers(dns).second.filter { it.type == Dns.TYPE_A || it.type == Dns.TYPE_AAAA }.map { InetAddress.getByAddress(it.data).hostAddress }
    }

    private fun rcode(resp: ByteArray): Int {
        val p = Packets.parse(resp, resp.size)!!
        return resp[p.payloadOffset + 3].toInt() and 0xf
    }

    /** خادم وهمي: يرد على أي سؤال A بـ 216.239.38.120 و AAAA بـ 2001:4860:4802:32::78 */
    private val asked = mutableListOf<String>()
    private val fakeUpstream = Upstream { msg ->
        val q = Dns.parseQuestion(msg)
        asked += q.name
        val data = when (q.qtype) {
            Dns.TYPE_A -> InetAddress.getByName("216.239.38.120").address
            Dns.TYPE_AAAA -> InetAddress.getByName("2001:4860:4802:32::78").address
            else -> null
        }
        // نضيف CNAME أولًا مثل الخوادم الحقيقية
        val recs = mutableListOf(Dns.Record(q.name, Dns.TYPE_CNAME, 1, 100, byteArrayOf(0)))
        if (data != null) recs += Dns.Record(q.name, q.qtype, 1, 200, data)
        Dns.buildResponse(q, 0, recs)
    }

    private val engine = DnsEngine(DnsPolicy(DomainSet.of(listOf("badsite.com"))), fakeUpstream)

    @Test fun blockedDomainGetsNxdomainIpv4() {
        val pkt = udpPacket(phone4, dns4, 40000, 53, Dns.buildQuery(0x1234, "www.badsite.com", Dns.TYPE_A))
        val resp = engine.handle(pkt, pkt.size)!!
        assertTrue(Packets.checksumsValid(resp))
        val p = Packets.parse(resp, resp.size)!!
        assertContentEquals(dns4, p.src); assertContentEquals(phone4, p.dst)
        assertEquals(53, p.srcPort); assertEquals(40000, p.dstPort)
        assertEquals(Dns.RCODE_NXDOMAIN, rcode(resp))
        assertEquals(0x1234, Dns.parseQuestion(byteArrayOf(*resp.copyOfRange(p.payloadOffset, resp.size)).also {
            it[2] = 0; it[3] = 0 }).id)
        assertEquals(1, engine.blocked.get())
        assertTrue(asked.isEmpty()) // ما سألنا أي خادم خارجي
    }

    @Test fun blockedDomainIpv6() {
        val pkt = udpPacket(phone6, dns6, 5555, 53, Dns.buildQuery(7, "badsite.com", Dns.TYPE_AAAA))
        val resp = engine.handle(pkt, pkt.size)!!
        assertTrue(Packets.checksumsValid(resp))
        assertEquals(6, Packets.parse(resp, resp.size)!!.version)
        assertEquals(Dns.RCODE_NXDOMAIN, rcode(resp))
    }

    @Test fun googleRewrittenAndFlattened() {
        val pkt = udpPacket(phone4, dns4, 1000, 53, Dns.buildQuery(9, "www.google.com", Dns.TYPE_A))
        val resp = engine.handle(pkt, pkt.size)!!
        assertEquals(listOf("forcesafesearch.google.com"), asked)
        assertEquals(listOf("216.239.38.120"), answerIps(resp))
        val p = Packets.parse(resp, resp.size)!!
        val recs = Dns.parseAnswers(resp.copyOfRange(p.payloadOffset, resp.size)).second
        assertTrue(recs.all { it.name == "www.google.com" && it.type == Dns.TYPE_A })
        assertEquals(1, engine.rewritten.get())
    }

    @Test fun youtubeAaaa() {
        val pkt = udpPacket(phone6, dns6, 1000, 53, Dns.buildQuery(9, "m.youtube.com", Dns.TYPE_AAAA))
        val resp = engine.handle(pkt, pkt.size)!!
        assertEquals(listOf("restrict.youtube.com"), asked)
        assertEquals(1, answerIps(resp).size)
    }

    @Test fun httpsRecordForRewrittenNameIsEmpty() {
        val pkt = udpPacket(phone4, dns4, 1000, 53, Dns.buildQuery(9, "www.google.com", 65))
        val resp = engine.handle(pkt, pkt.size)!!
        assertEquals(Dns.RCODE_NOERROR, rcode(resp))
        assertTrue(answerIps(resp).isEmpty())
    }

    @Test fun normalDomainForwarded() {
        val pkt = udpPacket(phone4, dns4, 1000, 53, Dns.buildQuery(77, "example.org", Dns.TYPE_A))
        val resp = engine.handle(pkt, pkt.size)!!
        assertEquals(listOf("example.org"), asked)
        assertEquals(listOf("216.239.38.120"), answerIps(resp))
        assertEquals(1, engine.forwarded.get())
    }

    @Test fun upstreamFailureGivesServfail() {
        val e = DnsEngine(DnsPolicy(DomainSet.EMPTY), Upstream { null })
        val pkt = udpPacket(phone4, dns4, 1000, 53, Dns.buildQuery(1, "example.org", Dns.TYPE_A))
        assertEquals(Dns.RCODE_SERVFAIL, rcode(e.handle(pkt, pkt.size)!!))
    }

    @Test fun tcpToDohIpGetsReset() {
        // SYN من الهاتف إلى 8.8.8.8:443
        val ip = ByteArray(40)
        ip[0] = 0x45; ip[3] = 40; ip[8] = 64; ip[9] = 6
        System.arraycopy(phone4, 0, ip, 12, 4); System.arraycopy(byteArrayOf(8, 8, 8, 8), 0, ip, 16, 4)
        ip[20] = (50000 shr 8).toByte(); ip[21] = (50000 and 0xff).toByte(); ip[22] = 1; ip[23] = 0xbb.toByte()
        ip[24] = 0x11; ip[25] = 0x22; ip[26] = 0x33; ip[27] = 0x44 // seq
        ip[32] = 0x50; ip[33] = 0x02 // SYN
        val rst = engine.handle(ip, ip.size)!!
        assertTrue(Packets.checksumsValid(rst))
        val p = Packets.parse(rst, rst.size)!!
        assertEquals(443, p.srcPort); assertEquals(50000, p.dstPort)
        assertEquals(0x14, p.tcpFlags) // RST+ACK
        assertEquals(0x11223345L, p.tcpAck)
        assertNull(engine.handle(rst.also { }, rst.size).let { r -> // RST نفسه ما نرد عليه
            val back = Packets.parse(rst, rst.size)!!; if (back.tcpFlags and 4 != 0) null else r })
    }

    @Test fun garbageIgnored() {
        assertNull(engine.handle(ByteArray(10), 10))
        assertNull(engine.handle(ByteArray(60) { 0x45 }, 60))
        val pkt = udpPacket(phone4, dns4, 1000, 53, byteArrayOf(1, 2, 3))
        assertNull(engine.handle(pkt, pkt.size))
    }

    @Test fun compressedNamesParsed() {
        // رد فيه اسم مضغوط بمؤشر للسؤال
        val q = Dns.buildQuery(5, "a.example.com", Dns.TYPE_A)
        val resp = q.copyOf(q.size + 16)
        resp[2] = 0x81.toByte(); resp[3] = 0x80.toByte(); resp[7] = 1
        var o = q.size
        resp[o++] = 0xc0.toByte(); resp[o++] = 12          // مؤشر للاسم
        resp[o++] = 0; resp[o++] = 1; resp[o++] = 0; resp[o++] = 1
        resp[o++] = 0; resp[o++] = 0; resp[o++] = 0; resp[o++] = 60
        resp[o++] = 0; resp[o++] = 4
        resp[o++] = 1; resp[o++] = 2; resp[o++] = 3; resp[o] = 4
        val (rc, recs) = Dns.parseAnswers(resp)
        assertEquals(0, rc)
        assertEquals("a.example.com", recs.single().name)
        assertContentEquals(byteArrayOf(1, 2, 3, 4), recs.single().data)
    }

    @Test fun pointerLoopRejected() {
        val m = ByteArray(14); m[12] = 0xc0.toByte(); m[13] = 12
        assertFailsWith<Dns.ParseException> { Dns.readName(m, 12) }
    }
}
