package om.hisn.core

/** أدوات أسماء النطاقات: تنظيف الاسم، البصمة، والآباء (example.com ← a.example.com). */
object Domains {
    /** يحوّل الاسم لحروف صغيرة ويشيل النقطة الأخيرة والمسافات. يرجع null لو الاسم غير صالح. */
    fun normalize(raw: String): String? {
        var s = raw.trim().lowercase()
        while (s.endsWith(".")) s = s.dropLast(1)
        while (s.startsWith("*.")) s = s.drop(2)
        while (s.startsWith(".")) s = s.drop(1)
        if (s.isEmpty() || s.length > 253) return null
        for (c in s) {
            val ok = (c in 'a'..'z') || (c in '0'..'9') || c == '-' || c == '.' || c == '_'
            if (!ok) return null
        }
        if (s.contains("..")) return null
        return s
    }

    /** بصمة FNV-1a بطول 64 بت. ثابتة بين الأجهزة والإصدارات (لا تغيّرها وإلا لازم ترفع رقم نسخة الذاكرة المؤقتة). */
    fun hash64(s: String): Long {
        var h = -0x340d631b7bdddcdbL // 0xcbf29ce484222325
        for (ch in s) {
            h = h xor (ch.code.toLong() and 0xff)
            h *= 0x100000001b3L
        }
        return h
    }

    /** الاسم نفسه ثم كل آبائه، مثال: a.b.c.com ← b.c.com ← c.com ← com */
    fun selfAndParents(domain: String): Sequence<String> = sequence {
        var d = domain
        while (true) {
            yield(d)
            val i = d.indexOf('.')
            if (i < 0) break
            d = d.substring(i + 1)
        }
    }
}
