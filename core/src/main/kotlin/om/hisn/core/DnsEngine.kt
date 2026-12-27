package om.hisn.core

import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random

/** يرسل رسالة DNS لخادم خارجي ويرجع الرد، أو null عند الفشل. (في التطبيق: مقبس UDP محمي من النفق) */
fun interface Upstream {
    fun query(message: ByteArray): ByteArray?
}

/**
 * قلب "حِصن": ياخذ حزمة خرجت من النفق ويرجع الحزمة اللي نكتبها للنفق (أو null).
 *  - DNS على UDP/53: يطبّق السياسة (حجب / بحث آمن / تمرير)
 *  - TCP لعناوين DoH: يرد RST حتى يرجع التطبيق للـDNS العادي
 *  - غير ذلك: يُسقط
 * لا يعرف شيئًا عن أندرويد، حتى نقدر نختبره على الكمبيوتر.
 */
class DnsEngine(@Volatile var policy: DnsPolicy, private val upstream: Upstream) {
    val blocked = AtomicLong()
    val rewritten = AtomicLong()
    val forwarded = AtomicLong()
    val rejectedTcp = AtomicLong()

    /** تنبيه اختياري عند كل حجب (لعداد الواجهة). */
    @Volatile var onBlocked: ((String, Decision.Reason) -> Unit)? = null

    fun handle(packet: ByteArray, len: Int): ByteArray? {
        val p = Packets.parse(packet, len) ?: return null
        return when {
            p.protocol == Packets.PROTO_UDP && p.dstPort == 53 -> handleDns(packet, p)
            p.protocol == Packets.PROTO_TCP -> { rejectedTcp.incrementAndGet(); Packets.buildTcpReset(p) }
            else -> null
        }
    }

    private fun handleDns(packet: ByteArray, p: Packets.Parsed): ByteArray? {
        val msg = packet.copyOfRange(p.payloadOffset, p.payloadOffset + p.payloadLength)
        val q = try { Dns.parseQuestion(msg) } catch (e: Dns.ParseException) { return null }
        val answer: ByteArray = when (val d = policy.decide(q.name)) {
            is Decision.Block -> {
                blocked.incrementAndGet()
                onBlocked?.invoke(q.name, d.reason)
                Dns.blockedResponse(q)
            }
            is Decision.Rewrite -> {
                rewritten.incrementAndGet()
                val sub = Dns.buildQuery(Random.nextInt(0, 0x10000), d.target, q.qtype)
                val r = upstream.query(sub)
                if (r == null) Dns.servfail(q)
                else try { Dns.flattenedResponse(q, r) } catch (e: Dns.ParseException) { Dns.servfail(q) }
            }
            Decision.Forward -> {
                forwarded.incrementAndGet()
                upstream.query(msg) ?: Dns.servfail(q)
            }
        }
        return Packets.buildUdpReply(p, answer)
    }
}
