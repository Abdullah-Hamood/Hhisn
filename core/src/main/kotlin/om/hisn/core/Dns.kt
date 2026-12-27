package om.hisn.core

import java.io.ByteArrayOutputStream

/** قراءة وكتابة رسائل DNS بالحد اللي نحتاجه: السؤال الأول، والإجابات A/AAAA. */
object Dns {
    const val TYPE_A = 1
    const val TYPE_CNAME = 5
    const val TYPE_AAAA = 28
    const val CLASS_IN = 1
    const val RCODE_NOERROR = 0
    const val RCODE_SERVFAIL = 2
    const val RCODE_NXDOMAIN = 3

    class Question(val id: Int, val flags: Int, val name: String, val qtype: Int, val qclass: Int,
                   /** نهاية قسم السؤال داخل الرسالة */ val questionEnd: Int)

    class Record(val name: String, val type: Int, val cls: Int, val ttl: Long, val data: ByteArray)

    class ParseException(msg: String) : Exception(msg)

    private fun u16(b: ByteArray, o: Int): Int {
        if (o + 1 >= b.size) throw ParseException("رسالة قصيرة")
        return ((b[o].toInt() and 0xff) shl 8) or (b[o + 1].toInt() and 0xff)
    }

    private fun u32(b: ByteArray, o: Int): Long = (u16(b, o).toLong() shl 16) or u16(b, o + 2).toLong()

    /** يقرأ اسمًا (مع دعم الضغط). يرجع الاسم وموضع ما بعده في مكانه الأصلي. */
    fun readName(b: ByteArray, start: Int): Pair<String, Int> {
        val sb = StringBuilder()
        var pos = start
        var end = -1
        var jumps = 0
        while (true) {
            if (pos >= b.size) throw ParseException("اسم مقطوع")
            val len = b[pos].toInt() and 0xff
            when {
                len == 0 -> { pos += 1; break }
                (len and 0xc0) == 0xc0 -> {
                    if (pos + 1 >= b.size) throw ParseException("مؤشر مقطوع")
                    if (++jumps > 32) throw ParseException("حلقة مؤشرات")
                    if (end < 0) end = pos + 2
                    pos = ((len and 0x3f) shl 8) or (b[pos + 1].toInt() and 0xff)
                }
                (len and 0xc0) != 0 -> throw ParseException("نوع تسمية غير مدعوم")
                else -> {
                    if (pos + 1 + len > b.size) throw ParseException("تسمية مقطوعة")
                    if (sb.isNotEmpty()) sb.append('.')
                    for (i in 0 until len) sb.append((b[pos + 1 + i].toInt() and 0xff).toChar())
                    pos += 1 + len
                    if (sb.length > 255) throw ParseException("اسم طويل")
                }
            }
        }
        return sb.toString() to (if (end >= 0) end else pos)
    }

    fun parseQuestion(b: ByteArray, len: Int = b.size): Question {
        val m = if (len == b.size) b else b.copyOf(len)
        if (m.size < 12) throw ParseException("رأس قصير")
        val id = u16(m, 0)
        val flags = u16(m, 2)
        if (flags and 0x8000 != 0) throw ParseException("ليست سؤالًا")
        val qd = u16(m, 4)
        if (qd < 1) throw ParseException("بدون سؤال")
        val (name, p) = readName(m, 12)
        val qtype = u16(m, p)
        val qclass = u16(m, p + 2)
        return Question(id, flags, name, qtype, qclass, p + 4)
    }

    fun writeName(out: ByteArrayOutputStream, name: String) {
        if (name.isNotEmpty()) for (label in name.split('.')) {
            val bytes = label.toByteArray(Charsets.ISO_8859_1)
            require(bytes.size in 1..63) { "تسمية غير صالحة" }
            out.write(bytes.size); out.write(bytes)
        }
        out.write(0)
    }

    private fun ByteArrayOutputStream.w16(v: Int) { write((v shr 8) and 0xff); write(v and 0xff) }
    private fun ByteArrayOutputStream.w32(v: Long) { w16(((v shr 16) and 0xffff).toInt()); w16((v and 0xffff).toInt()) }

    /** يبني سؤالًا جديدًا (نستخدمه لسؤال هدف البحث الآمن). */
    fun buildQuery(id: Int, name: String, qtype: Int): ByteArray {
        val o = ByteArrayOutputStream()
        o.w16(id); o.w16(0x0100) // RD
        o.w16(1); o.w16(0); o.w16(0); o.w16(0)
        writeName(o, name); o.w16(qtype); o.w16(CLASS_IN)
        return o.toByteArray()
    }

    /** يبني ردًا على سؤال q بإجابات معطاة (كلها باسم السؤال الأصلي). */
    fun buildResponse(q: Question, rcode: Int, answers: List<Record> = emptyList()): ByteArray {
        val o = ByteArrayOutputStream()
        o.w16(q.id)
        val rd = q.flags and 0x0100
        o.w16(0x8000 or rd or 0x0080 or (rcode and 0xf)) // QR + RD(نسخ) + RA
        o.w16(1); o.w16(answers.size); o.w16(0); o.w16(0)
        writeName(o, q.name); o.w16(q.qtype); o.w16(q.qclass)
        for (r in answers) {
            writeName(o, r.name); o.w16(r.type); o.w16(r.cls); o.w32(r.ttl)
            o.w16(r.data.size); o.write(r.data)
        }
        return o.toByteArray()
    }

    /** رد الحجب: "النطاق غير موجود". */
    fun blockedResponse(q: Question): ByteArray = buildResponse(q, RCODE_NXDOMAIN)

    fun servfail(q: Question): ByteArray = buildResponse(q, RCODE_SERVFAIL)

    /** يقرأ رد خادم ويرجع رمز الرد وسجلات الإجابة. */
    fun parseAnswers(b: ByteArray, len: Int = b.size): Pair<Int, List<Record>> {
        val m = if (len == b.size) b else b.copyOf(len)
        if (m.size < 12) throw ParseException("رأس قصير")
        val rcode = u16(m, 2) and 0xf
        val qd = u16(m, 4); val an = u16(m, 6)
        var p = 12
        repeat(qd) { p = readName(m, p).second + 4 }
        val out = ArrayList<Record>(an)
        repeat(an) {
            val (name, np) = readName(m, p)
            val type = u16(m, np); val cls = u16(m, np + 2); val ttl = u32(m, np + 4)
            val rdl = u16(m, np + 8)
            val ds = np + 10
            if (ds + rdl > m.size) throw ParseException("سجل مقطوع")
            out.add(Record(name, type, cls, ttl, m.copyOfRange(ds, ds + rdl)))
            p = ds + rdl
        }
        return rcode to out
    }

    /**
     * "تسطيح" رد هدف البحث الآمن: ناخذ عناوين A/AAAA من الرد ونرجعها باسم السؤال الأصلي.
     * لأي نوع سؤال آخر (مثل HTTPS) نرجع رد فاضي حتى ما يتسرب عنوان بديل.
     */
    fun flattenedResponse(original: Question, upstream: ByteArray, len: Int = upstream.size): ByteArray {
        if (original.qtype != TYPE_A && original.qtype != TYPE_AAAA) return buildResponse(original, RCODE_NOERROR)
        val (rcode, recs) = parseAnswers(upstream, len)
        if (rcode != RCODE_NOERROR) return buildResponse(original, rcode)
        val wanted = recs.filter { it.type == original.qtype && it.cls == CLASS_IN &&
            it.data.size == (if (it.type == TYPE_A) 4 else 16) }
        val ttl = (wanted.minOfOrNull { it.ttl } ?: 300L).coerceIn(30L, 3600L)
        return buildResponse(original, RCODE_NOERROR,
            wanted.map { Record(original.name, it.type, CLASS_IN, ttl, it.data) })
    }
}
