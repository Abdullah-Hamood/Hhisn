package om.hisn.core.text

/**
 * مقسّم SentencePiece من نوع Unigram (نفس طريقة XLM-R والنماذج متعددة اللغات).
 * يقرا ملف vocab.tsv اللي يطلعه tools/textmodel/build_text_model.py:
 * ```
 * #hisn-vocab bos=0 pad=1 eos=2 unk=3
 * <piece>\t<score>          (رقم السطر بعد الرأس = رقم القطعة)
 * ```
 * ملاحظة: التوحيد هنا NFKC + دمج المسافات، قريب من «nmt_nfkc» في SentencePiece بس مو مطابق 100%.
 */
class UnigramTokenizer(
    pieces: List<Pair<String, Float>>,
    val bos: Int, val pad: Int, val eos: Int, val unk: Int,
) {
    private val ids = HashMap<String, Int>(pieces.size * 2)
    private val scores = FloatArray(pieces.size)
    private val maxLen: Int
    private val unkScore: Float

    init {
        var ml = 1
        var minScore = 0f
        pieces.forEachIndexed { i, (p, s) ->
            scores[i] = s
            if (i != bos && i != eos && i != pad && i != unk && p.isNotEmpty()) {
                if (!ids.containsKey(p)) ids[p] = i
                ml = maxOf(ml, p.length)
                if (s < minScore) minScore = s
            }
        }
        maxLen = ml
        unkScore = minScore - 10f // نفس فكرة SentencePiece: الحرف المجهول أغلى من أي قطعة
    }

    val vocabSize get() = scores.size

    /** يحوّل النص لأرقام: <s> ... </s> بطول أقصى maxTokens. */
    fun encode(text: String, maxTokens: Int = 128): IntArray {
        val out = ArrayList<Int>()
        out += bos
        val norm = java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFKC)
            .replace(Regex("\\s+"), " ").trim()
        if (norm.isNotEmpty()) {
            for (word in norm.split(' ')) {
                if (out.size >= maxTokens - 1) break
                encodeWord("▁$word", out)
            }
        }
        while (out.size > maxTokens - 1) out.removeAt(out.size - 1)
        out += eos
        return out.toIntArray()
    }

    /** Viterbi: أحسن تقسيم للكلمة حسب درجات القطع. */
    private fun encodeWord(w: String, out: MutableList<Int>) {
        val n = w.length
        val best = FloatArray(n + 1) { Float.NEGATIVE_INFINITY }
        val from = IntArray(n + 1) { -1 }
        val piece = IntArray(n + 1) { -1 }
        best[0] = 0f
        for (i in 0 until n) {
            if (best[i] == Float.NEGATIVE_INFINITY) continue
            // لا نقسم بين نصفي حرف مركّب (surrogate)
            if (Character.isLowSurrogate(w[i])) continue
            val charLen = if (Character.isHighSurrogate(w[i]) && i + 1 < n) 2 else 1
            var singleMatched = false
            val lim = minOf(n, i + maxLen)
            for (j in i + 1..lim) {
                val id = ids[w.substring(i, j)] ?: continue
                if (j - i == charLen) singleMatched = true
                val s = best[i] + scores[id]
                if (s > best[j]) { best[j] = s; from[j] = i; piece[j] = id }
            }
            if (!singleMatched) {
                // حرف مو موجود في القطع: «مجهول» (مع الـ surrogate pair كامل)
                val j = i + charLen
                val s = best[i] + unkScore
                if (s > best[j]) { best[j] = s; from[j] = i; piece[j] = unk }
            }
        }
        val seq = ArrayList<Int>()
        var k = n
        while (k > 0) { seq += piece[k]; k = from[k] }
        seq.reverse()
        // دمج المجاهيل المتتالية (fuse_unk)
        var prevUnk = false
        for (id in seq) {
            if (id == unk && prevUnk) continue
            out += id
            prevUnk = id == unk
        }
    }

    companion object {
        fun parse(text: String): UnigramTokenizer {
            var bos = 0; var pad = 1; var eos = 2; var unk = 3
            val pieces = ArrayList<Pair<String, Float>>()
            for (line in text.lineSequence()) {
                if (line.startsWith("#hisn-vocab")) {
                    for (kv in line.split(' ').drop(1)) {
                        val (k, v) = kv.split('=').let { it[0] to it.getOrNull(1)?.toIntOrNull() }
                        when (k) { "bos" -> bos = v ?: bos; "pad" -> pad = v ?: pad; "eos" -> eos = v ?: eos; "unk" -> unk = v ?: unk }
                    }
                    continue
                }
                if (line.isEmpty()) continue
                val tab = line.lastIndexOf('\t')
                if (tab < 0) continue
                pieces += line.substring(0, tab) to (line.substring(tab + 1).toFloatOrNull() ?: 0f)
            }
            return UnigramTokenizer(pieces, bos, pad, eos, unk)
        }
    }
}

/**
 * مشفّر كامل: مقسّم + نموذج (يشغّله التطبيق) + متوسط. runner يرجع مخرجات آخر طبقة [seq*dim].
 */
class TransformerTextEncoder(
    private val tok: UnigramTokenizer,
    private val dim: Int,
    private val maxTokens: Int = 128,
    private val runner: (ids: IntArray, mask: IntArray) -> FloatArray,
    private val onClose: () -> Unit = {},
) : TextEncoder {
    override fun encode(text: String): FloatArray {
        val ids = tok.encode(text, maxTokens)
        val mask = IntArray(ids.size) { 1 }
        val hidden = runner(ids, mask)
        return Pooling.meanPool(hidden, mask, dim)
    }
    override fun close() = onClose()
}
