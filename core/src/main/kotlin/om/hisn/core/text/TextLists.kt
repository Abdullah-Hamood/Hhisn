package om.hisn.core.text

/** نوع الكلمة في القائمة. */
enum class Cat {
    ACT,     // أفعال جنسية صريحة
    BODY,    // أعضاء (أحيانًا تجي في كلام طبي)
    PORN,    // كلمات صناعة الإباحية والمواقع
    DESC,    // وصف مثير (ضعيف لحاله)
    STORY,   // علامات قصة/سرد (سياق فقط، وزنها صفر)
    NEG,     // كلام طبي/توعوي/أخبار يخفّف الدرجة
    NAME,    // اسم ممثلة إباحية
    BRAND,   // اسم موقع أو شركة إباحية
    TAG,     // هاشتاق إباحي
}

/** مدخل واحد. weak = ما يحسب إلا مع سياق إباحي ثاني (للأسماء والمواقع والهاشتاقات اللي ممكن تكون عادية). */
class Term(val cat: Cat, val weight: Int, val words: List<String>, val prefix: Boolean, val weak: Boolean, val label: String,
           /** «search»: اسم كامل ضعيف في النص، بس لو انكتب في خانة البحث يكفي لحاله. */
           val searchHard: Boolean = false) {
    val key get() = label
}

/**
 * القوائم: كلمات وعبارات + أسماء + مواقع + هاشتاقات. تنقرأ من ملف نصي بسيط (assets/text/lists.txt)
 * عشان تتحدث بدون تغيير الكود.
 *
 * الصيغة:
 * ```
 * [lexicon]           cat<TAB>weight<TAB>عبارة     (weight: weak=2 med=4 strong=7 max=10 أو رقم; كلمة تنتهي بـ * = بداية كلمة)
 * [names] / [brands] / [tags]   strong|search|weak<TAB>اسم ; بديل ; بديل
 *   strong = يكفي لحاله في أي مكان، search = يكفي لحاله في البحث بس، weak = يحتاج سياق
 * [tagsub]            كلمة تنحسب لو جت داخل هاشتاق أو اسم حساب مضغوط
 * ```
 */
class TextLists private constructor(
    val terms: List<Term>,
    /** شكل مضغوط → مدخل (للهاشتاق والحسابات والمواقع). */
    val compactIndex: Map<String, Term>,
    val tagSubstrings: List<Pair<String, Term>>,
    /** هاشتاقات عادية فيها كلمة من tagsub (مثل foodporn). */
    val tagAllow: Set<String>,
    val version: String,
    /** أسماء مشاهير (مو ممثلين إباحيين) ينطقون مثل اسم في القائمة: ما تنطابق بالنطق. */
    val famous: List<String> = emptyList(),
) {
    /** أول كلمة (بعد التوحيد) → المدخلات اللي تبدأ فيها. */
    val firstIndex: Map<String, List<Term>> = terms.filter { !it.words.first().endsWith("*") }.groupBy { it.words.first() }
    val prefixTerms: List<Term> = terms.filter { it.words.first().endsWith("*") }

    val size get() = terms.size

    companion object {
        fun weightOf(s: String): Int = when (s.trim().lowercase()) {
            "weak" -> 2; "med" -> 4; "strong" -> 7; "max" -> 10
            else -> s.trim().toIntOrNull() ?: 4
        }

        fun parse(text: String): TextLists {
            val terms = ArrayList<Term>()
            val compact = HashMap<String, Term>()
            val subs = ArrayList<Pair<String, Term>>()
            val allow = HashSet<String>()
            val famous = ArrayList<String>()
            var section = ""
            var version = ""
            for (raw in text.lineSequence()) {
                val line = raw.trim()
                if (line.startsWith("#!version")) { version = line.removePrefix("#!version").trim(); continue }
                if (line.isEmpty() || line.startsWith("#")) continue
                if (line.startsWith("[") && line.endsWith("]")) { section = line.trim('[', ']').lowercase(); continue }
                when (section) {
                    "lexicon" -> {
                        val f = line.split('\t').map { it.trim() }.filter { it.isNotEmpty() }
                        if (f.size < 3) continue
                        val cat = runCatching { Cat.valueOf(f[0].uppercase()) }.getOrNull() ?: continue
                        val w = weightOf(f[1])
                        addPhrase(terms, compact, cat, w, f[2], weak = false, label = f[2], toCompact = cat != Cat.NEG && cat != Cat.STORY)
                    }
                    "names", "brands", "tags" -> {
                        val f = line.split('\t').map { it.trim() }.filter { it.isNotEmpty() }
                        if (f.size < 2) continue
                        val level = f[0].lowercase()
                        val weak = level == "weak" || level == "search"
                        val searchHard = level == "search"
                        val cat = when (section) { "names" -> Cat.NAME; "brands" -> Cat.BRAND; else -> Cat.TAG }
                        val w = if (weak) 4 else 10
                        val forms = f[1].split(';').map { it.trim().removePrefix("#") }.filter { it.isNotEmpty() }
                        val label = forms.first()
                        if (cat == Cat.TAG) {
                            // الهاشتاق يطابق بس لما ينكتب هاشتاق (#...) مو ككلمة عادية
                            val t = Term(cat, w, listOf(TextNorm.compact(label)), false, weak, "#$label")
                            for (form in forms) { val c = TextNorm.compact(form); if (c.length >= 2) compact[c] = t }
                        } else for (form in forms) addPhrase(terms, compact, cat, w, form.replace('_', ' '), weak, label, toCompact = true, searchHard = searchHard)
                    }
                    "tagallow" -> { val c = TextNorm.compact(line); if (c.isNotEmpty()) allow += c }
                    "famous" -> famous += line
                    "tagsub" -> {
                        val c = TextNorm.compact(line)
                        if (c.length >= 3) subs += c to Term(Cat.TAG, 10, listOf(c), false, false, "#*$c*")
                    }
                }
            }
            return TextLists(terms, compact, subs, allow, version, famous)
        }

        private fun addPhrase(terms: MutableList<Term>, compact: MutableMap<String, Term>, cat: Cat, w: Int, phrase: String,
                              weak: Boolean, label: String, toCompact: Boolean, searchHard: Boolean = false) {
            val prefix = phrase.endsWith("*")
            val words = TextNorm.tokens(phrase.removeSuffix("*")).toMutableList()
            if (words.isEmpty()) return
            if (prefix) words[words.lastIndex] = words.last() + "*"
            val t = Term(cat, w, words, prefix, weak, label, searchHard)
            terms += t
            if (toCompact && !prefix) {
                val c = TextNorm.compact(phrase)
                // كلمة قصيرة مضغوطة (مثل «كس») تطابق أشياء كثيرة غلط، فنخليها للمطابقة العادية بس
                if (c.length >= 4 || (words.size == 1 && c.length >= 3 && w >= 7)) {
                    val old = compact[c]
                    if (old == null || old.weight < t.weight) compact[c] = t
                }
            }
        }
    }
}
