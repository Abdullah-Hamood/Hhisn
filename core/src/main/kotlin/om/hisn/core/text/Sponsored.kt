package om.hisn.core.text

/**
 * المنشورات الممولة (إعلانات داخل الخلاصة) في تويتر/إكس، إنستقرام، تيك توك، سناب، يوتيوب، فيسبوك…
 * التطبيقات تكتب على المنشور كلمة قصيرة لحالها مثل «Sponsored» أو «مُموَّل» أو «إعلان».
 * نتعرف على الكلمة لو كانت سطر لحاله (مو داخل جملة)، عشان ما نغطي منشور عادي فيه كلمة «إعلان».
 * التطبيقات تغيّر واجهتها أحيانًا، فممكن تحتاج القائمة تحديث.
 */
object Sponsored {
    private val LABELS: Set<String> = setOf(
        // English
        "ad", "ads", "sponsored", "promoted", "promoted post", "paid partnership", "paid promotion",
        "sponsored content", "promotional content", "advertisement", "ad · sponsored", "sponsored · ad",
        // العربية (إنستقرام، فيسبوك، يوتيوب، إكس، تيك توك…)
        "إعلان", "اعلان", "إعلان ممول", "ممول", "مموّل", "مُموَّل", "مُموّل", "محتوى ممول", "محتوى مُموَّل",
        "شراكة مدفوعة", "ترويج مدفوع", "مروج", "مُروَّج", "مروّج", "منشور مروج", "محتوى ترويجي", "برعاية",
    ).map { key(it) }.toSet()

    /** «Promoted by X» و «Sponsored · X» وأمثالها. */
    private val PREFIXES: List<String> = listOf("promoted by", "sponsored by", "sponsored ·", "ad ·", "إعلان ·", "مُموَّل ·", "برعاية ")
        .map { key(it) }

    private fun key(s: String): String =
        TextNorm.normalize(s).lowercase().replace('•', '·').replace(Regex("\\s+"), " ").trim()

    /** هل هذا السطر (عنصر نص لحاله) علامة «ممول»؟ */
    fun isLabel(text: String): Boolean {
        val t = text.trim()
        if (t.isEmpty() || t.length > 40) return false
        val k = key(t)
        if (k in LABELS) return true
        return PREFIXES.any { k.startsWith(it) && k.length - it.length <= 30 }
    }

    /** منشور (أكثر من سطر، أو فيه صورة/مقطع) عليه علامة «ممول». */
    fun isSponsored(g: TextGroup): Boolean =
        (g.blocks.size >= 2 || g.media.isNotEmpty()) && g.blocks.any { isLabel(it.text) }
}
