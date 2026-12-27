package om.hisn.core

/**
 * قراءة وبناء حزم IP (الإصدار 4 و6) فوق UDP و TCP، بالحد اللي يحتاجه نفق DNS:
 * نقرأ سؤال DNS من حزمة UDP، ونبني حزمة الرد بعناوين معكوسة، ونبني TCP RST لرفض اتصال.
 */
object Packets {
    const val PROTO_TCP = 6
    const val PROTO_UDP = 17

    class Parsed(
        val version: Int,
        val src: ByteArray, val dst: ByteArray,
        val protocol: Int,
        val srcPort: Int, val dstPort: Int,
        /** موضع بداية الحمولة (بعد رأس UDP/TCP) وطولها */
        val payloadOffset: Int, val payloadLength: Int,
        // لـ TCP فقط
        val tcpSeq: Long = 0, val tcpAck: Long = 0, val tcpFlags: Int = 0,
    ) {
        val isSyn get() = protocol == PROTO_TCP && (tcpFlags and 0x02) != 0 && (tcpFlags and 0x10) == 0
    }

    private fun u8(b: ByteArray, o: Int) = b[o].toInt() and 0xff
    private fun u16(b: ByteArray, o: Int) = (u8(b, o) shl 8) or u8(b, o + 1)
    private fun u32(b: ByteArray, o: Int) = (u16(b, o).toLong() shl 16) or u16(b, o + 2).toLong()

    /** يرجع null لو الحزمة مو IPv4/IPv6 أو مقطوعة أو مجزأة. */
    fun parse(b: ByteArray, len: Int): Parsed? {
        if (len < 20) return null
        val version = u8(b, 0) shr 4
        val src: ByteArray; val dst: ByteArray; val proto: Int; val l4: Int; val total: Int
        when (version) {
            4 -> {
                val ihl = (u8(b, 0) and 0x0f) * 4
                if (ihl < 20 || len < ihl) return null
                total = minOf(u16(b, 2), len)
                val frag = u16(b, 6)
                if ((frag and 0x1fff) != 0 || (frag and 0x2000) != 0) return null // مجزأة
                proto = u8(b, 9)
                src = b.copyOfRange(12, 16); dst = b.copyOfRange(16, 20)
                l4 = ihl
            }
            6 -> {
                if (len < 40) return null
                total = minOf(40 + u16(b, 4), len)
                proto = u8(b, 6) // لا ندعم رؤوس الامتداد (نادرة لـ DNS)
                src = b.copyOfRange(8, 24); dst = b.copyOfRange(24, 40)
                l4 = 40
            }
            else -> return null
        }
        return when (proto) {
            PROTO_UDP -> {
                if (total < l4 + 8) return null
                val ulen = minOf(u16(b, l4 + 4), total - l4)
                if (ulen < 8) return null
                Parsed(version, src, dst, proto, u16(b, l4), u16(b, l4 + 2), l4 + 8, ulen - 8)
            }
            PROTO_TCP -> {
                if (total < l4 + 20) return null
                val doff = (u8(b, l4 + 12) shr 4) * 4
                if (doff < 20 || total < l4 + doff) return null
                Parsed(version, src, dst, proto, u16(b, l4), u16(b, l4 + 2), l4 + doff, total - l4 - doff,
                    u32(b, l4 + 4), u32(b, l4 + 8), u8(b, l4 + 13))
            }
            else -> Parsed(version, src, dst, proto, 0, 0, l4, total - l4)
        }
    }

    private fun sum16(b: ByteArray, off: Int, len: Int, init: Long = 0): Long {
        var s = init
        var i = off
        while (i + 1 < off + len) { s += u16(b, i); i += 2 }
        if (i < off + len) s += u8(b, i) shl 8
        return s
    }

    private fun fold(s0: Long): Int {
        var s = s0
        while (s shr 16 != 0L) s = (s and 0xffff) + (s shr 16)
        return (s.inv() and 0xffff).toInt()
    }

    private fun put16(b: ByteArray, o: Int, v: Int) { b[o] = (v shr 8).toByte(); b[o + 1] = v.toByte() }
    private fun put32(b: ByteArray, o: Int, v: Long) { put16(b, o, (v shr 16).toInt() and 0xffff); put16(b, o + 2, (v and 0xffff).toInt()) }

    /** مجموع الرأس الوهمي لحساب checksum الخاص بـ UDP/TCP. */
    private fun pseudo(version: Int, src: ByteArray, dst: ByteArray, proto: Int, l4len: Int): Long {
        var s = sum16(src, 0, src.size) + sum16(dst, 0, dst.size)
        s += proto.toLong()
        s += if (version == 4) l4len.toLong() else (l4len.toLong() shr 16) + (l4len.toLong() and 0xffff)
        return s
    }

    private fun ipHeader(version: Int, src: ByteArray, dst: ByteArray, proto: Int, l4len: Int): ByteArray {
        return if (version == 4) {
            val h = ByteArray(20)
            h[0] = 0x45; put16(h, 2, 20 + l4len); put16(h, 6, 0x4000) // DF
            h[8] = 64; h[9] = proto.toByte()
            System.arraycopy(src, 0, h, 12, 4); System.arraycopy(dst, 0, h, 16, 4)
            put16(h, 10, fold(sum16(h, 0, 20)))
            h
        } else {
            val h = ByteArray(40)
            h[0] = 0x60; put16(h, 4, l4len); h[6] = proto.toByte(); h[7] = 64
            System.arraycopy(src, 0, h, 8, 16); System.arraycopy(dst, 0, h, 24, 16)
            h
        }
    }

    /** يبني حزمة UDP رد: من (عنوان الوجهة الأصلي:منفذه) إلى (المرسل الأصلي:منفذه). */
    fun buildUdpReply(req: Parsed, payload: ByteArray): ByteArray {
        val l4len = 8 + payload.size
        val ip = ipHeader(req.version, req.dst, req.src, PROTO_UDP, l4len)
        val out = ByteArray(ip.size + l4len)
        System.arraycopy(ip, 0, out, 0, ip.size)
        val u = ip.size
        put16(out, u, req.dstPort); put16(out, u + 2, req.srcPort); put16(out, u + 4, l4len)
        System.arraycopy(payload, 0, out, u + 8, payload.size)
        var c = fold(sum16(out, u, l4len, pseudo(req.version, req.dst, req.src, PROTO_UDP, l4len)))
        if (c == 0) c = 0xffff
        put16(out, u + 6, c)
        return out
    }

    /** يبني TCP RST+ACK ردًا على حزمة TCP (حتى يفشل الاتصال فورًا بدل ما يعلق). */
    fun buildTcpReset(req: Parsed): ByteArray? {
        if (req.protocol != PROTO_TCP || (req.tcpFlags and 0x04) != 0) return null // لا نرد على RST
        val ip = ipHeader(req.version, req.dst, req.src, PROTO_TCP, 20)
        val out = ByteArray(ip.size + 20)
        System.arraycopy(ip, 0, out, 0, ip.size)
        val t = ip.size
        put16(out, t, req.dstPort); put16(out, t + 2, req.srcPort)
        var segLen = req.payloadLength.toLong()
        if ((req.tcpFlags and 0x02) != 0) segLen++ // SYN
        if ((req.tcpFlags and 0x01) != 0) segLen++ // FIN
        val hasAck = (req.tcpFlags and 0x10) != 0
        put32(out, t + 4, if (hasAck) req.tcpAck else 0L)
        put32(out, t + 8, (req.tcpSeq + segLen) and 0xffffffffL)
        out[t + 12] = 0x50 // طول الرأس 20
        out[t + 13] = (0x04 or 0x10).toByte() // RST + ACK
        put16(out, t + 16, fold(sum16(out, t, 20, pseudo(req.version, req.dst, req.src, PROTO_TCP, 20))))
        return out
    }

    /** للتحقق في الاختبارات: هل checksum الحزمة سليم؟ */
    fun checksumsValid(b: ByteArray): Boolean {
        val p = parse(b, b.size) ?: return false
        val l4 = if (p.version == 4) (u8(b, 0) and 0x0f) * 4 else 40
        if (p.version == 4 && fold(sum16(b, 0, l4)) != 0) return false
        val l4len = b.size - l4
        return fold(sum16(b, l4, l4len, pseudo(p.version, p.src, p.dst, p.protocol, l4len))) == 0
    }
}
