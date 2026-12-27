package om.hisn.core.ads

import om.hisn.core.BlocklistParser
import om.hisn.core.DomainSet
import om.hisn.core.Domains
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream

/** قوائم الإعلانات بعد القراءة: نطاقات تنحجب + استثناءات (@@) تنفتح للإعلانات بس. */
class AdRuleSet(val block: DomainSet, val allow: DomainSet) {
    fun union(o: AdRuleSet) = AdRuleSet(block.union(o.block), allow.union(o.allow))

    fun writeTo(out: OutputStream) {
        val d = DataOutputStream(out)
        d.writeInt(MAGIC)
        d.flush()
        block.writeTo(out)
        allow.writeTo(out)
    }

    companion object {
        private const val MAGIC = 0x48534e41 // "HSNA"
        val EMPTY = AdRuleSet(DomainSet.EMPTY, DomainSet.EMPTY)

        fun readFrom(input: InputStream): AdRuleSet {
            val d = DataInputStream(input.buffered())
            require(d.readInt() == MAGIC) { "ملف الإعلانات تالف" }
            val b = DomainSet.readData(d)
            val a = DomainSet.readData(d)
            return AdRuleSet(b, a)
        }
    }
}

/**
 * يقرأ قوائم الإعلانات بأشكالها:
 *  - AdBlock/AdGuard:  ||ads.example.com^   و  @@||ok.example.com^  (استثناء)
 *  - hosts:            0.0.0.0 ads.example.com
 *  - مختصر (اللي نضمّنه): ads.example.com  و  @@ok.example.com
 *
 * بتحفّظ: أي قاعدة ما نقدر نطبقها كاملة بالـDNS نتجاهلها بدل ما نحجب زيادة:
 * التعبيرات النمطية، النجمة *، أجزاء الروابط (/ أو :)، قواعد التجميل (##)، والمعدِّلات ($) إلا important.
 * القاعدة مع $badfilter تلغي حجب نفس النطاق.
 */
object AdRules {
    enum class Kind { BLOCK, ALLOW, BADFILTER }
    data class Rule(val domain: String, val kind: Kind)

    private val COSMETIC = listOf("##", "#@#", "#$#", "#?#", "#%#")
    private val OK_MODIFIERS = setOf("important")

    fun parseLine(raw: String): Rule? {
        var s = raw.trim()
        if (s.isEmpty() || s[0] == '!' || s[0] == '#' || s[0] == '[') return null
        if (COSMETIC.any { s.contains(it) }) return null
        val exception = s.startsWith("@@")
        if (exception) s = s.substring(2).trim()
        if (s.isEmpty() || s[0] == '/') return null // تعبير نمطي

        val adblock = s.startsWith("|") || s.startsWith(".") || s.contains('^') || s.contains('$')
        if (!adblock) {
            // hosts أو نطاق فقط
            val d = if (exception) cleanDomain(s.substringBefore('#').trim()) else BlocklistParser.parseLine(s)
            return d?.let { Rule(it, if (exception) Kind.ALLOW else Kind.BLOCK) }
        }

        var badfilter = false
        val dollar = s.indexOf('$')
        if (dollar >= 0) {
            val mods = s.substring(dollar + 1).split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() }
            for (m in mods) {
                when {
                    m == "badfilter" -> badfilter = true
                    m in OK_MODIFIERS -> {}
                    else -> return null // معدِّل ما نفهمه بالـDNS: نتجاهل القاعدة
                }
            }
            s = s.substring(0, dollar)
        }
        s = when {
            s.startsWith("||") -> s.substring(2)
            s.startsWith("|") -> return null // بداية رابط كامل، مو نطاق
            s.startsWith(".") -> s.substring(1)
            else -> s
        }
        if (s.endsWith("^|")) s = s.dropLast(2) else if (s.endsWith("^")) s = s.dropLast(1)
        if (s.isEmpty() || s.any { it == '*' || it == '/' || it == ':' || it == '^' || it == '|' }) return null
        val d = cleanDomain(s) ?: return null
        val kind = when {
            badfilter && exception -> return null // إلغاء استثناء: نادر، نتجاهله
            badfilter -> Kind.BADFILTER
            exception -> Kind.ALLOW
            else -> Kind.BLOCK
        }
        return Rule(d, kind)
    }

    private fun cleanDomain(s: String): String? {
        val d = Domains.normalize(s) ?: return null
        if (!d.contains('.') || d.all { it.isDigit() || it == '.' }) return null
        return d
    }

    /** يبني المجموعات مباشرة من البصمات (بدون تخزين النصوص، عشان ذاكرة الجوال). */
    fun build(lines: Sequence<String>): AdRuleSet {
        val block = Grow(); val allow = Grow(); val bad = Grow()
        for (l in lines) {
            val r = parseLine(l) ?: continue
            val h = Domains.hash64(r.domain)
            when (r.kind) {
                Kind.BLOCK -> block.add(h)
                Kind.ALLOW -> allow.add(h)
                Kind.BADFILTER -> bad.add(h)
            }
        }
        val b = DomainSet.fromHashes(block.arr, block.n).minus(DomainSet.fromHashes(bad.arr, bad.n))
        return AdRuleSet(b, DomainSet.fromHashes(allow.arr, allow.n))
    }

    /**
     * الشكل المختصر اللي نضمّنه داخل التطبيق: نطاق بكل سطر، والاستثناءات تبدأ بـ@@.
     * يطبّق $badfilter مسبقًا، ويرتّب، ويشيل المكرر.
     */
    fun compact(lines: Sequence<String>): List<String> {
        val block = HashSet<String>(); val allow = HashSet<String>(); val bad = HashSet<String>()
        for (l in lines) {
            val r = parseLine(l) ?: continue
            when (r.kind) {
                Kind.BLOCK -> block.add(r.domain)
                Kind.ALLOW -> allow.add(r.domain)
                Kind.BADFILTER -> bad.add(r.domain)
            }
        }
        block.removeAll(bad)
        return block.sorted() + allow.sorted().map { "@@$it" }
    }

    private class Grow {
        var arr = LongArray(1 shl 14); var n = 0
        fun add(h: Long) { if (n == arr.size) arr = arr.copyOf(arr.size * 2); arr[n++] = h }
    }
}
