package om.hisn.core.text

/**
 * مطابقة الأسماء «بالنطق»: الناس يكتبون أسماء الممثلات بالعربي بأكثر من شكل (لانا رودس / لانا رودز)
 * أو يغلطون حرف (انجلينا وايت بدل انجيلا وايت). نحول الاسم الإنجليزي والكتابة العربية لنفس «هيكل الحروف»
 * (الحروف الساكنة بس، والحروف المتشابهة بالنطق تصير حرف واحد)، ونقارن.
 *
 * يُستخدم في خانة البحث بس، وللأسماء الكاملة بس (كلمتين أو أكثر)، وبحد أدنى لطول الهيكل،
 * عشان ما يطابق كلام عادي.
 */
object NameSound {

    /** هيكل كلمة إنجليزية. */
    fun latin(word: String): String {
        val w = word.lowercase().filter { it in 'a'..'z' }
        if (w.isEmpty()) return ""
        val sb = StringBuilder()
        var i = 0
        fun at(k: Int) = if (k < w.length) w[k] else ' '
        while (i < w.length) {
            val c = w[i]; val n = at(i + 1)
            var adv = 1
            val out: Char? = when {
                c == 's' && n == 'c' && at(i + 2) == 'h' -> { adv = 3; 'X' }
                (c == 's' || c == 'c') && n == 'h' -> { adv = 2; 'X' }
                c == 't' && n == 'h' -> { adv = 2; 'T' }
                c == 'p' && n == 'h' -> { adv = 2; 'F' }
                c == 'k' && n == 'h' -> { adv = 2; 'K' }
                c == 'g' && n == 'h' -> { adv = 2; if (i == 0) 'J' else null }
                c == 'c' && n == 'k' -> { adv = 2; 'K' }
                c == 'q' && n == 'u' -> { adv = 2; 'K' }
                c == 'x' -> { sb.append('K'); 'S' }
                c == 'c' -> if (n == 'e' || n == 'i' || n == 'y') 'S' else 'K'
                c == 'k' || c == 'q' -> 'K'
                c == 'g' || c == 'j' -> 'J'
                c == 's' || c == 'z' -> 'S'
                c == 't' -> 'T'
                c == 'd' -> 'D'
                c == 'f' || c == 'v' -> 'F'
                c == 'b' || c == 'p' -> 'B'
                c == 'm' -> 'M'
                c == 'n' -> 'N'
                c == 'l' -> 'L'
                c == 'r' -> 'R'
                c == 'h' -> if (i == 0) 'H' else null
                c == 'w' -> if (i == 0) 'W' else null
                c == 'y' -> if (i == 0 && n !in "aeiou") null else if (i == 0) 'Y' else null
                else -> null // حروف العلة
            }
            if (out != null && (sb.isEmpty() || sb.last() != out)) sb.append(out)
            i += adv
        }
        return sb.toString()
    }

    /** هيكل كلمة عربية (بعد TextNorm). */
    fun arabic(word: String): String {
        val w = word.filter { TextNorm.isArabic(it) }
        if (w.isEmpty()) return ""
        val sb = StringBuilder()
        var i = 0
        while (i < w.length) {
            val c = w[i]; val n = if (i + 1 < w.length) w[i + 1] else ' '
            var adv = 1
            val out: Char? = when (c) {
                'ت' -> if (n == 'ش') { adv = 2; 'X' } else 'T'
                'ط', 'ث', 'ذ' -> 'T'
                'د', 'ض', 'ظ' -> 'D'
                'ش', 'چ' -> 'X'
                'س', 'ص', 'ز' -> 'S'
                'ك', 'ق', 'خ' -> 'K'
                'ج', 'غ' -> 'J'
                'ف', 'ڤ' -> 'F'
                'ب', 'پ' -> 'B'
                'م' -> 'M'
                'ن' -> 'N'
                'ل' -> 'L'
                'ر' -> 'R'
                'ه', 'ح' -> if (i == 0) 'H' else null
                'و' -> if (i == 0) 'W' else null
                'ي' -> if (i == 0) 'Y' else null
                else -> null // ا ء ع ة ...
            }
            if (out != null && (sb.isEmpty() || sb.last() != out)) sb.append(out)
            i += adv
        }
        return sb.toString()
    }

    fun word(w: String): String = if (w.any { TextNorm.isArabic(it) }) arabic(w) else latin(w)

    /** مفتاح اسم كامل: هيكل كل كلمة بمسافة. null لو قصير (خطر يطابق كلام عادي). */
    fun key(words: List<String>): String? {
        if (words.size !in 2..3) return null
        val parts = words.map { word(it) }
        if (parts.any { it.isEmpty() }) return null
        if (parts.sumOf { it.length } < MIN_LEN) return null
        return parts.joinToString(" ")
    }

    const val MIN_LEN = 5

    /** فرق حرف واحد بين هيكلين (حذف/إضافة/تبديل)، والكلمات بنفس العدد ونفس أول حرف. */
    fun nearlySame(a: String, b: String): Boolean {
        val wa = a.split(' '); val wb = b.split(' ')
        if (wa.size != wb.size) return false
        if (wa.indices.any { wa[it].first() != wb[it].first() }) return false
        return editDistanceAtMost1(a, b)
    }

    private fun editDistanceAtMost1(a: String, b: String): Boolean {
        if (a == b) return true
        if (kotlin.math.abs(a.length - b.length) > 1) return false
        var i = 0; var j = 0; var diff = 0
        while (i < a.length && j < b.length) {
            if (a[i] == b[j]) { i++; j++; continue }
            if (++diff > 1) return false
            when {
                a.length > b.length -> i++
                a.length < b.length -> j++
                else -> { i++; j++ }
            }
        }
        return diff + (a.length - i) + (b.length - j) <= 1
    }
}
