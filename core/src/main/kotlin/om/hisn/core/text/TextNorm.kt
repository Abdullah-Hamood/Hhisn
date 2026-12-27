package om.hisn.core.text

/**
 * توحيد النص قبل المطابقة: الحروف العربية، التشكيل، المد، الأرقام،
 * والتحايل (مثل s.e.x أو س-ك-س أو p0rn).
 */
object TextNorm {

    /** حرف واحد: يوحّد الهمزات والتاء المربوطة والياء، ويصغّر الإنجليزي. 0 = يتشال. */
    fun mapChar(c: Char): Char = when (c) {
        'أ', 'إ', 'آ', 'ٱ', 'ٲ', 'ٳ' -> 'ا'
        'ة' -> 'ه'
        'ى', 'ئ', 'ی', 'ې' -> 'ي'
        'ؤ' -> 'و'
        'ک', 'ڪ' -> 'ك'
        'ڤ' -> 'ف'
        'گ' -> 'ك'
        'ـ' -> '\u0000' // تطويل
        in '\u064B'..'\u065F', '\u0670' -> '\u0000' // تشكيل
        in '٠'..'٩' -> '0' + (c - '٠')
        in '۰'..'۹' -> '0' + (c - '۰')
        '\u200c', '\u200d', '\u200e', '\u200f', '\u00ad', '\u2060', '\ufeff' -> '\u0000' // حروف مخفية
        else -> c.lowercaseChar()
    }

    fun isArabic(c: Char) = c in '\u0600'..'\u06FF' || c in '\u0750'..'\u077F' || c in '\uFB50'..'\uFDFF' || c in '\uFE70'..'\uFEFF'
    fun isLatin(c: Char) = c in 'a'..'z'

    /** يوحّد النص كامل (بدون تقسيم). */
    fun normalize(s: String): String {
        val n = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFKC)
        val sb = StringBuilder(n.length)
        for (c in n) { val m = mapChar(c); if (m != '\u0000') sb.append(m) }
        return sb.toString()
    }

    private val leet = mapOf('0' to 'o', '1' to 'i', '3' to 'e', '4' to 'a', '5' to 's', '7' to 't', '@' to 'a', '$' to 's', '!' to 'i')

    /** p0rn → porn (بس في الكلمات اللي فيها حروف إنجليزية). */
    fun deLeet(w: String): String {
        if (w.none { isLatin(it) }) return w
        if (w.none { it in leet }) return w
        if (w.all { it.isDigit() || it in leet }) return w
        return buildString { for (c in w) append(leet[c] ?: c) }
    }

    /** سكسسسس → سكس ، pooorn → porn (x يبقى عشان xxx). */
    fun squeeze(w: String): String {
        val sb = StringBuilder(w.length)
        var i = 0
        while (i < w.length) {
            val c = w[i]; var j = i
            while (j < w.length && w[j] == c) j++
            val run = j - i
            if (run >= 3 && c != 'x') sb.append(c) else repeat(run) { sb.append(c) }
            i = j
        }
        return sb.toString()
    }

    private fun isWordChar(c: Char) = c.isLetterOrDigit() || Character.getType(c) == Character.NON_SPACING_MARK.toInt()

    private fun isSymbolToken(cp: Int): Boolean {
        val t = Character.getType(cp)
        return t == Character.OTHER_SYMBOL.toInt() || cp == 0x1F51E
    }

    /**
     * يقسم النص لكلمات موحّدة. الإيموجي كل وحدة كلمة.
     * الحروف المفردة المفصولة بنقط أو شرطات (s.e.x / س-ك-س) تنضم لكلمة وحدة.
     */
    fun tokens(raw: String): List<String> {
        val s = normalize(raw)
        val out = ArrayList<String>()
        // نجمع: كلمات + فواصل بين كلمات
        data class Piece(val text: String, val sepBefore: String)
        val pieces = ArrayList<Piece>()
        var sep = StringBuilder()
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i); val len = Character.charCount(cp)
            if (len == 1 && isWordChar(s[i])) {
                var j = i
                while (j < s.length) {
                    if (isWordChar(s[j])) { j++; continue }
                    // رمز بين حرفين (p@rn / s$x / h!nt) يحسب جزء من الكلمة
                    if (s[j] in "@$!" && j > i && j + 1 < s.length && s[j + 1].isLetterOrDigit()) { j++; continue }
                    break
                }
                pieces += Piece(s.substring(i, j), sep.toString()); sep = StringBuilder(); i = j; continue
            }
            if (isSymbolToken(cp)) {
                pieces += Piece(String(Character.toChars(cp)), sep.toString()); sep = StringBuilder()
            } else sep.append(s, i, i + len)
            i += len
        }
        // ضم الحروف المفردة: 3 حروف أو أكثر بفواصل قصيرة (. - _ * | مسافة)
        var k = 0
        while (k < pieces.size) {
            val p = pieces[k]
            if (p.text.length == 1 && p.text[0].isLetter()) {
                var m = k + 1
                val sb = StringBuilder(p.text)
                var anyPunct = false
                while (m < pieces.size && pieces[m].text.length == 1 && pieces[m].text[0].isLetter() &&
                    pieces[m].sepBefore.length in 1..3 && pieces[m].sepBefore.all { it in ".-_*| ~+" }) {
                    if (pieces[m].sepBefore.any { it != ' ' }) anyPunct = true
                    sb.append(pieces[m].text); m++
                }
                val n = m - k
                // بالمسافات بس: نقبل الإنجليزي فقط (العربي فيه حروف عطف مفردة مثل «و»)
                val latin = sb.all { isLatin(it) }
                if (n >= 3 && (anyPunct || latin)) { out += squeeze(sb.toString()); k = m; continue }
            }
            out += squeeze(deLeet(p.text)); k++
        }
        return out
    }

    /** شكل مضغوط بدون فواصل (للهاشتاق والحسابات والمواقع): «#Mia_Khalifa» → «miakhalifa». */
    fun compact(raw: String): String {
        val s = normalize(raw)
        val sb = StringBuilder()
        for (c in s) if (c.isLetterOrDigit()) sb.append(c)
        return squeeze(deLeet(sb.toString()))
    }

    private val arPrefixes = listOf("وبال", "وال", "بال", "فال", "كال", "ولل", "لل", "ال", "و", "ف", "ب", "ل")
    private val arSuffixes = listOf("هما", "كما", "ات", "ين", "ون", "ها", "هم", "هن", "كم", "كن", "نا", "ني", "يه", "ه", "ي", "ك")

    /** كل أشكال الكلمة المحتملة (بدون السوابق واللواحق العربية والجمع الإنجليزي). */
    fun stems(w: String): List<String> {
        val out = LinkedHashSet<String>()
        out += w
        if (w.any { isArabic(it) }) {
            val bases = LinkedHashSet<String>(); bases += w
            for (p in arPrefixes) if (w.length - p.length >= 2 && w.startsWith(p)) { bases += w.substring(p.length) }
            for (b in bases) {
                out += b
                for (sf in arSuffixes) if (b.length - sf.length >= 2 && b.endsWith(sf)) out += b.substring(0, b.length - sf.length)
            }
        } else if (w.length > 3 && w.all { isLatin(it) }) {
            if (w.endsWith("es") && w.length > 4) out += w.dropLast(2)
            if (w.endsWith("s")) out += w.dropLast(1)
        }
        return out.toList()
    }

    /** هاشتاقات وحسابات (@) ومواقع في النص الأصلي، بالشكل المضغوط. */
    fun handles(raw: String): List<String> {
        val out = ArrayList<String>()
        val s = normalize(raw)
        Regex("[#@＃]([\\p{L}\\p{N}_.]{2,60})").findAll(s).forEach { out += compact(it.groupValues[1]) }
        Regex("([a-z0-9-]{2,40})\\.(com|net|org|tv|xxx|porn|sex|adult|me|io|co|cc|to|info|club|vip)\\b").findAll(s)
            .forEach { out += compact(it.groupValues[1]) }
        return out.filter { it.length >= 2 }
    }
}
