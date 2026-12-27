package om.hisn.core.text

import om.hisn.core.vision.Box
import om.hisn.core.vision.Sensitivity

/** نص عنصر واحد على الشاشة (من خدمة إمكانية الوصول) ومكانه. */
class TextBlock(val text: String, val box: Box)

/** منشور واحد (عنصر في قائمة/خلاصة) أو نص لحاله. box = مكان المنشور كامل. */
class TextGroup(val box: Box, val blocks: List<TextBlock>) {
    val text: String by lazy { blocks.joinToString("\n") { it.text } }
}

data class TextCover(val id: Int, val box: Box)

data class TextGuardResult(
    val covers: List<TextCover>,
    /** صفحة كاملة إباحية (قصة طويلة): غطاء ملء الشاشة. */
    val fullScreen: Boolean,
    /** منشورات جديدة انحجبت (ما انحجبت قبل). */
    val newHits: Int,
    val modelRuns: Int,
    /** فيه نصوص ما لحقنا نفحصها بالنموذج: افحص مرة ثانية قريب. */
    val pending: Boolean,
)

/**
 * يقرر أي منشورات نغطيها. ما يحتاج أندرويد (ينختبر على الكمبيوتر).
 * - الطبقة الأولى (القوائم) لكل نص.
 * - الطبقة الثانية (النموذج بالمعنى) لو موجود، بحد أقصى [modelBudget] نص جديد كل مرة، والنتائج تنحفظ.
 */
class TextGuard(val scorer: ExplicitScorer, var judge: SemanticJudge? = null) {
    var sensitivity: Sensitivity = Sensitivity.BALANCED
        set(v) { if (v != field) { field = v; cache.clear() } }
    var modelBudget = 3
    /** النموذج ما يشتغل على نص أقصر من كذا (أسماء أزرار، أوقات…). */
    var minModelChars = 40
    /** المنشور اللي يغطي أكثر من هالنسبة من الشاشة نتعامل مع فقراته وحدة وحدة. */
    var largeGroupFraction = 0.6

    private val cache = object : LinkedHashMap<Long, TextVerdict>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, TextVerdict>?) = size > 800
    }
    private val flagged = object : LinkedHashMap<Long, Boolean>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, Boolean>?) = size > 400
    }
    var modelRunsTotal = 0L; private set

    fun reset() { flagged.clear() }

    private var budgetLeft = 0
    private var pending = false
    private var runs = 0

    /** قرار نص واحد (مع الحفظ)، والنموذج يشتغل لو لزم. */
    fun verdict(text: String): TextVerdict = verdictBudgeted(text, unlimited = true)!!

    /** null = يحتاج النموذج وما بقى له وقت هالمرة. */
    private fun verdictBudgeted(text: String, unlimited: Boolean = false): TextVerdict? {
        val key = hash(text)
        cache[key]?.let { return it }
        val lex = scorer.score(text, sensitivity)
        val j = judge
        val wantModel = j != null && !lex.explicit && text.length >= minModelChars
        if (!wantModel) { cache[key] = lex; return lex }
        if (!unlimited && budgetLeft <= 0) { pending = true; return null }
        if (!unlimited) budgetLeft--; runs++; modelRunsTotal++
        val sem = try { j!!.score(text) } catch (_: Exception) { null }
        // النموذج «يأكد» بس: لازم يكون في إشارة من القوائم (كلمة/اسم/موقع) عشان يغطي.
        // لحاله (بدون أي إشارة) ما يغطي إلا في الحساسية «شديدة» وبهامش واضح، لأنه يخطي على كلام عربي عادي.
        val semExplicit = sem != null && j!!.isExplicit(sem, sensitivity) &&
            (lex.anySignal || (sensitivity == Sensitivity.STRICT && sem.margin >= 0.15f))
        val v = lex.copy(explicit = lex.explicit || semExplicit, semantic = sem?.margin?.toDouble())
        cache[key] = v
        return v
    }

    fun searchAction(text: String): SearchAction = scorer.searchAction(text, sensitivity)

    fun analyze(groups: List<TextGroup>, screenW: Int, screenH: Int): TextGuardResult {
        budgetLeft = modelBudget; pending = false; runs = 0
        val screen = Box(0, 0, screenW, screenH)
        val covers = ArrayList<TextCover>()
        var full = false
        var newHits = 0
        // المنشورات اللي فوق (أقرب للعين) أول
        for (g in groups.sortedBy { it.box.top }) {
            if (g.blocks.isEmpty()) continue
            val text = g.text
            if (text.isBlank()) continue
            val gh = hash(text)
            val v = verdictBudgeted(text) ?: continue
            if (!v.explicit) continue
            if (flagged.put(gh, true) == null) newHits++
            val box = g.box.intersect(screen)
            if (box.isEmpty) continue
            val large = box.area > largeGroupFraction * screen.area
            if (!large) { covers += TextCover(idOf(gh), box); continue }
            // صفحة كبيرة: نغطي الفقرات الإباحية بس
            var n = 0
            for (b in g.blocks) {
                val bb = b.box.intersect(screen)
                if (bb.isEmpty) continue
                val bv = verdictBudgeted(b.text) ?: continue
                if (bv.explicit || (bv.anySignal && v.score >= 2 * scorer.threshold(sensitivity))) {
                    covers += TextCover(idOf(hash(b.text) xor gh), bb); n++
                }
            }
            if (n == 0 || n >= 3) full = true
        }
        return TextGuardResult(covers, full, newHits, runs, pending)
    }

    companion object {
        fun hash(s: String): Long {
            var h = -0x340d631b7bdddcdbL // FNV-1a 64
            for (c in s) { h = h xor c.code.toLong(); h *= 0x100000001b3L }
            return h
        }
        fun idOf(h: Long): Int = (h xor (h ushr 32)).toInt() or 0x40000000 // بعيد عن أرقام تغطيات الصور
    }
}
