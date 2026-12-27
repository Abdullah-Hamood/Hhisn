package om.hisn.core.feed

import om.hisn.core.text.TextNorm
import om.hisn.core.vision.Box

/**
 * نسخة بسيطة من عنصر على الشاشة (تنبني من خدمة إمكانية الوصول في التطبيق).
 * ما تحتاج أندرويد، فكل منطق «تنظيف الصفحة» ينختبر على الكمبيوتر.
 * handle = العنصر الأصلي في أندرويد (عشان نضغطه)، والاختبارات تخليه null.
 */
class Snap(
    val text: String? = null,
    val desc: String? = null,
    val viewId: String? = null,
    val box: Box = Box(0, 0, 0, 0),
    val clickable: Boolean = false,
    /** قائمة/خلاصة (قابلة للسحب أو فيها collectionInfo): كل ولد فيها = منشور. */
    val isList: Boolean = false,
    val handle: Any? = null,
) {
    val children = ArrayList<Snap>()
    var parent: Snap? = null
        private set

    fun add(vararg c: Snap): Snap { for (x in c) { x.parent = this; children += x }; return this }

    fun walk(): Sequence<Snap> = sequence {
        yield(this@Snap)
        for (c in children) yieldAll(c.walk())
    }

    /** النص الظاهر أو الوصف (للأزرار اللي بدون نص). */
    val labels: List<String> get() = listOfNotNull(text?.trim()?.takeIf { it.isNotEmpty() }, desc?.trim()?.takeIf { it.isNotEmpty() })

    /** أقرب عنصر ينضغط (هو نفسه أو أحد آبائه، بحد أقصى 3 مستويات). */
    fun clickTarget(): Snap? {
        var n: Snap? = this; var d = 0
        while (n != null && d <= 3) { if (n.clickable) return n; n = n.parent; d++ }
        return null
    }

    /** كل النص تحت هالعنصر (محدود). */
    fun allText(limit: Int = 2000): String {
        val sb = StringBuilder()
        for (n in walk()) {
            for (l in n.labels) { if (sb.length >= limit) break; sb.append(l).append('\n') }
            if (sb.length >= limit) break
        }
        return sb.toString().take(limit)
    }
}

/**
 * مجموعة كلمات زر (مثل «غير مهتم» أو «Not interested»). المطابقة بعد توحيد الحروف:
 * - كلمة عادية: لازم تطابق النص كامل («Block» ما تطابق «Unblock» ولا «Block and report»).
 * - كلمة تنتهي بـ * : بداية النص («Block @*» تطابق «Block @ali»).
 */
class LabelSet(patterns: List<String>) {
    private val exact = HashSet<String>()
    private val prefix = ArrayList<String>()

    init {
        for (p0 in patterns) {
            val p = p0.trim()
            if (p.isEmpty()) continue
            if (p.endsWith("*")) {
                val raw = p.dropLast(1)
                val n = norm(raw)
                if (n.isNotEmpty()) prefix += if (raw.endsWith(" ")) "$n " else n
            } else norm(p).takeIf { it.isNotEmpty() }?.let { exact += it }
        }
    }

    val isEmpty get() = exact.isEmpty() && prefix.isEmpty()

    fun matches(s: String?): Boolean {
        if (s == null) return false
        val n = norm(s)
        if (n.isEmpty()) return false
        if (n in exact) return true
        return prefix.any { n.startsWith(it) }
    }

    fun matches(n: Snap): Boolean = n.labels.any { matches(it) }

    companion object {
        private val space = Regex("\\s+")
        private val trailing = Regex("[\\s.…:؟?!،,]+$")
        fun norm(s: String): String = TextNorm.normalize(s).replace(space, " ").replace(trailing, "").trim()
        fun of(vararg p: String) = LabelSet(p.toList())
    }
}
