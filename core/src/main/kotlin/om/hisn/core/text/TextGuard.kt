package om.hisn.core.text

import om.hisn.core.vision.Box
import om.hisn.core.vision.Sensitivity

/** نص عنصر واحد على الشاشة (من خدمة إمكانية الوصول) ومكانه. */
class TextBlock(val text: String, val box: Box)

/**
 * منشور واحد (عنصر في قائمة/خلاصة) أو نص لحاله. box = مكان المنشور كامل.
 * media = أماكن الصور والمقاطع داخل المنشور (لو فيه).
 */
class TextGroup(val box: Box, val blocks: List<TextBlock>, val media: List<Box> = emptyList()) {
    val text: String by lazy { blocks.joinToString("\n") { it.text } }
}

/** ad = منشور ممول (إعلان)، مو إباحي. */
/** [search] = صورة في نتائج بحث إباحي ظاهر على الشاشة (مو منشور إباحي بنفسه): ما تنحسب ولا تشغّل «تنظيف الصفحة». */
data class TextCover(val id: Int, val box: Box, val ad: Boolean = false, val search: Boolean = false)

data class TextGuardResult(
    val covers: List<TextCover>,
    /** صفحة كاملة إباحية (قصة طويلة): غطاء ملء الشاشة. */
    val fullScreen: Boolean,
    /** منشورات جديدة انحجبت (ما انحجبت قبل). */
    val newHits: Int,
    val modelRuns: Int,
    /** فيه نصوص ما لحقنا نفحصها بالنموذج: افحص مرة ثانية قريب. */
    val pending: Boolean,
    /** منشورات ممولة جديدة (ما انحسبت قبل). */
    val newAds: Int = 0,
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
    /** أكبر غطاء لمنشور بدون صورة/مقطع (نسبة من الشاشة). أكبر من كذا نغطي الأسطر الإباحية بس. */
    var maxPlainCoverFraction = 0.25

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
        // والإشارة لازم تكون لها وزن (نص درجته نص الحد على الأقل)، مو كلمة وصف ضعيفة مثل «hot» أو «مثير» لحالها.
        val enoughLex = lex.anySignal && lex.score >= scorer.threshold(sensitivity) * 0.5
        val semExplicit = sem != null && j!!.isExplicit(sem, sensitivity) &&
            (enoughLex || (sensitivity == Sensitivity.STRICT && sem.margin >= 0.15f))
        val v = lex.copy(explicit = lex.explicit || semExplicit, semantic = sem?.margin?.toDouble())
        cache[key] = v
        return v
    }

    fun searchAction(text: String): SearchAction = scorer.searchAction(text, sensitivity)

    /**
     * [explicitSearch]: خانة البحث الظاهرة على الشاشة الحين فيها بحث إباحي واضح (مثل نتائج بحث في تويتر):
     * نغبّش صور ومقاطع النتائج، حتى لو المنشور نفسه ما فيه كلمة صريحة. ما تنحسب كمنشورات محجوبة.
     */
    fun analyze(groups: List<TextGroup>, screenW: Int, screenH: Int, hideAds: Boolean = false,
                explicitSearch: Boolean = false): TextGuardResult {
        budgetLeft = modelBudget; pending = false; runs = 0
        val screen = Box(0, 0, screenW, screenH)
        val covers = ArrayList<TextCover>()
        var full = false
        var newHits = 0
        var newAds = 0
        // المنشورات اللي فوق (أقرب للعين) أول
        for (g in groups.sortedBy { it.box.top }) {
            if (g.blocks.isEmpty()) continue
            val text = g.text
            if (text.isBlank()) continue
            val gh = hash(text)
            // منشور ممول: نغبّشه كامل (هو إعلان، مو جزء منه)، بس لو حجمه معقول (مو صفحة كاملة)
            if (hideAds && Sponsored.isSponsored(g)) {
                val box = g.box.intersect(screen)
                if (!box.isEmpty && box.area <= largeGroupFraction * screen.area) {
                    covers += TextCover(idOf(gh xor 0x5A5A5A5AL), box, ad = true)
                    if (flagged.put(gh xor 0x5A5A5A5AL, true) == null) newAds++
                }
                continue
            }
            val v = verdictBudgeted(text) ?: continue
            if (!v.explicit) {
                if (explicitSearch && g.media.isNotEmpty()) {
                    for ((i, m) in g.media.withIndex()) {
                        val mb = m.intersect(g.box).intersect(screen)
                        if (!mb.isEmpty) covers += TextCover(idOf(gh xor (0x2545F4914F6CDD1DL * (i + 1))), mb, search = true)
                    }
                }
                continue
            }
            if (flagged.put(gh, true) == null) newHits++
            val box = g.box.intersect(screen)
            if (box.isEmpty) continue
            val large = box.area > largeGroupFraction * screen.area
            if (!large) {
                // مرتب: نغبّش الصورة/المقطع اللي في المنشور + الأسطر اللي فيها الكلام الإباحي بس، مو المنشور كامل
                val parts = precise(g, gh, screen)
                if (parts.isNotEmpty()) { covers += parts; continue }
                // ما لقينا جزء محدد (الكلام موزع): نغطي المنشور لو صغير، وإلا ما نغطي صندوق كبير
                if (box.area <= maxPlainCoverFraction * screen.area) covers += TextCover(idOf(gh), box)
                continue
            }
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
        return TextGuardResult(covers, full, newHits, runs, pending, newAds)
    }

    /** أجزاء المنشور اللي تنغطى: كل صورة/مقطع فيه، والأسطر اللي فيها إشارة من القوائم. */
    private fun precise(g: TextGroup, gh: Long, screen: Box): List<TextCover> {
        val out = ArrayList<TextCover>()
        for ((i, m) in g.media.withIndex()) {
            val mb = m.intersect(g.box).intersect(screen)
            if (!mb.isEmpty) out += TextCover(idOf(gh xor (0x9E3779B97F4A7C15uL.toLong() * (i + 1))), mb)
        }
        for (b in g.blocks) {
            val bb = b.box.intersect(screen)
            if (bb.isEmpty) continue
            val lv = scorer.score(b.text, sensitivity)
            if (lv.explicit || (lv.anySignal && lv.score > 0)) out += TextCover(idOf(hash(b.text) xor gh), bb)
        }
        return out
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
