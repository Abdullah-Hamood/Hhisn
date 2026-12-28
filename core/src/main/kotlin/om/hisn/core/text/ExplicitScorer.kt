package om.hisn.core.text

import om.hisn.core.vision.Sensitivity

/** نتيجة فحص نص. */
data class TextVerdict(
    val score: Double,
    val explicit: Boolean,
    /** أسماء المدخلات اللي طابقت (للاختبار والسجل، ما تنعرض للمستخدم). */
    val hits: List<String>,
    /** فيه اسم/موقع/هاشتاق ضعيف ينتظر سياق (النموذج ممكن يحسمه). */
    val pendingWeak: Boolean,
    /** طابق شي من القائمة أصلًا. */
    val anySignal: Boolean,
    /** أعلى وزن مطابق (للبحث). */
    val maxWeight: Int,
    /** درجة النموذج لو اشتغل (null = ما اشتغل). */
    val semantic: Double? = null,
) {
    companion object { val NONE = TextVerdict(0.0, false, emptyList(), false, false, 0) }
}

/** ماذا نسوي بخانة البحث. */
enum class SearchAction { NONE, WARN, CLEAR }

/**
 * الطبقة الأولى: درجة من القوائم، مع فهم للسياق:
 * - نوع الكلمات (فعل + عضو + سرد = قصة صريحة) يرفع الدرجة.
 * - كلام طبي/توعوي/أخبار ينزّلها.
 * - النص الطويل يحتاج كثافة أعلى (مقال فيه كلمة وحدة ما ينحجب).
 * - الأسماء العادية (ممكن تكون لشخص عادي) ما تحسب إلا مع سياق إباحي.
 */
class ExplicitScorer(val lists: TextLists) {

    /** الحد المطلوب حسب الحساسية. */
    fun threshold(s: Sensitivity): Double = when (s) {
        Sensitivity.LIGHT -> 12.0
        Sensitivity.BALANCED -> 9.0
        Sensitivity.STRICT -> 6.0
    }

    private class Hit(val term: Term, var count: Int)

    private fun match(tokens: List<String>, handles: List<String>): Map<String, Hit> {
        val hits = LinkedHashMap<String, Hit>()
        fun add(t: Term) { hits.getOrPut(t.key) { Hit(t, 0) }.count++ }
        val stems = tokens.map { TextNorm.stems(it) }
        var i = 0
        while (i < tokens.size) {
            var advance = 1
            for (st in stems[i]) {
                val cands = lists.firstIndex[st] ?: continue
                for (t in cands) {
                    val n = t.words.size
                    if (n == 1) { add(t); continue }
                    if (i + n > tokens.size) continue
                    var ok = true
                    for (k in 1 until n) {
                        val w = t.words[k]
                        ok = if (w.endsWith("*")) stems[i + k].any { it.startsWith(w.dropLast(1)) }
                             else w in stems[i + k]
                        if (!ok) break
                    }
                    if (ok) { add(t); advance = maxOf(advance, n) }
                }
            }
            for (t in lists.prefixTerms) {
                val p = t.words.first().dropLast(1)
                if (p.length >= 3 && stems[i].any { it.startsWith(p) }) add(t)
            }
            i += 1
        }
        // الهاشتاقات والحسابات والمواقع: الشكل المضغوط
        for (h in handles) {
            val t = lists.compactIndex[h]
            if (t != null) { add(t); continue }
            if (h in lists.tagAllow) continue
            for ((sub, st) in lists.tagSubstrings) if (h.contains(sub)) { add(st); break }
        }
        return hits
    }

    fun score(text: String, s: Sensitivity = Sensitivity.BALANCED): TextVerdict {
        if (text.isBlank()) return TextVerdict.NONE
        val tokens = TextNorm.tokens(text)
        val handles = TextNorm.handles(text)
        if (tokens.isEmpty() && handles.isEmpty()) return TextVerdict.NONE
        val hits = match(tokens, handles)
        if (hits.isEmpty()) return TextVerdict.NONE

        val cats = HashSet<Cat>()
        var context = false
        for (h in hits.values) {
            val t = h.term
            if (t.cat in setOf(Cat.ACT, Cat.BODY, Cat.PORN, Cat.DESC) && (t.weight >= 4 || h.count >= 2)) context = true
            if ((t.cat == Cat.NAME || t.cat == Cat.BRAND || t.cat == Cat.TAG) && !t.weak) context = true
        }
        var sum = 0.0
        var maxW = 0
        var decisive = 0.0
        var negs = 0
        var story = false
        var pendingWeak = false
        for (h in hits.values) {
            val t = h.term
            when (t.cat) {
                Cat.NEG -> { negs += h.count; continue }
                Cat.STORY -> { story = true; continue }
                else -> {}
            }
            if (t.weak && !context) { pendingWeak = true; continue }
            val w = t.weight * (1.0 + 0.5 * minOf(h.count - 1, 2))
            sum += w
            maxW = maxOf(maxW, t.weight)
            if (t.weight >= 10) decisive = maxOf(decisive, w)
            if (t.weight >= 4 || h.count >= 2) cats += t.cat
        }
        var bonus = 0.0
        if (Cat.ACT in cats && Cat.BODY in cats) bonus += 3.0
        if (story && (Cat.ACT in cats || Cat.BODY in cats)) bonus += 3.0
        val strongKinds = hits.values.count { it.term.cat !in setOf(Cat.NEG, Cat.STORY) && it.term.weight >= 4 && !(it.term.weak && !context) }
        if (strongKinds >= 3) bonus += 2.0
        val neg = if (decisive > 0) 0.0 else minOf(6.0, 2.0 * negs)
        val n = tokens.size
        val lengthFactor = if (n > 60) Math.sqrt(n / 60.0) else 1.0
        val score = maxOf(decisive, (sum + bonus - neg) / lengthFactor)
        val anyCounted = sum > 0
        return TextVerdict(
            score = score,
            explicit = anyCounted && score >= threshold(s),
            hits = hits.keys.toList(),
            pendingWeak = pendingWeak,
            // اسم ضعيف (ممكن يكون لشخص عادي) بدون سياق ما يعتبر إشارة: ما نخلي النموذج يحكم عليه لحاله
            anySignal = hits.values.any { h ->
                val t = h.term
                t.cat != Cat.NEG && t.cat != Cat.STORY && !(t.cat == Cat.NAME && t.weak && !context)
            },
            maxWeight = maxW,
        )
    }

    /**
     * خانة البحث أو العنوان: كلمة صريحة وحدة تكفي (الناس تكتب كلمة أو كلمتين).
     * اسم ممثلة «عادي» أو كلمة متوسطة = تحذير بس.
     */
    /** هيكل النطق لكل اسم ممثلة/ممثل كامل (للبحث بكتابة ثانية أو بغلطة حرف). */
    private val soundIndex: Map<String, Term> by lazy {
        val m = HashMap<String, Term>()
        for (t in lists.terms) {
            if (t.cat != Cat.NAME || (t.weak && !t.searchHard)) continue
            val k = NameSound.key(t.words) ?: continue
            m.putIfAbsent(k, t)
        }
        // أسماء مشاهير ثانيين ينطقون نفس الشي (James Dean / James Deen): ما نطابقهم بالنطق
        for (k in famousKeys) m.remove(k)
        m
    }
    private val famousKeys: Set<String> by lazy {
        lists.famous.mapNotNull { NameSound.key(TextNorm.tokens(it)) }.toHashSet()
    }

    /** اسم كامل في البحث بالنطق. يرجع الاسم اللي طابق (للسجل)، أو null. */
    fun soundMatch(tokens: List<String>): String? {
        // بالعربي بس: الإنجليزي ينكتب بالحروف نفسها فالمطابقة العادية تكفي، والنطق يخلط أسماء عادية
        if (tokens.none { w -> w.any { TextNorm.isArabic(it) } }) return null
        for (n in 3 downTo 2) for (i in 0..tokens.size - n) {
            val part = tokens.subList(i, i + n)
            if (part.any { w -> w.none { TextNorm.isArabic(it) } }) continue
            val k = NameSound.key(part) ?: continue
            if (k in famousKeys) continue
            soundIndex[k]?.let { return it.label }
        }
        return null
    }

    fun searchAction(text: String, s: Sensitivity = Sensitivity.BALANCED): SearchAction {
        if (text.isBlank()) return SearchAction.NONE
        val tokens = TextNorm.tokens(text)
        val handles = TextNorm.handles(text) + listOf(TextNorm.compact(text)).filter { it.length >= 4 }
        val hits = match(tokens, handles).values.filter { it.term.cat != Cat.NEG && it.term.cat != Cat.STORY }
        if (hits.isEmpty()) return if (soundMatch(tokens) != null) SearchAction.CLEAR else SearchAction.NONE
        val hard = hits.any { !it.term.weak && it.term.weight >= 7 } ||
            hits.any { it.term.searchHard } ||
            (hits.count { it.term.weight >= 4 } >= 2) ||
            (s == Sensitivity.STRICT && hits.any { it.term.weight >= 4 })
        if (hard) return SearchAction.CLEAR
        if (s == Sensitivity.LIGHT && hits.all { it.term.weight < 4 }) return SearchAction.NONE
        return SearchAction.WARN
    }
}
