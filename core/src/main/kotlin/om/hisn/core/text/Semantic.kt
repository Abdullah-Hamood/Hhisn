package om.hisn.core.text

import om.hisn.core.vision.Sensitivity

/** يحوّل النص لمتجه معنى (طوله 1). التطبيق يشغّله بنموذج على الجهاز. */
interface TextEncoder {
    fun encode(text: String): FloatArray
    fun close() {}
}

object Pooling {
    /** متوسط متجهات الكلمات (مع القناع) ثم تطبيع لطول 1. hidden = [seq*dim] مسطّح. */
    fun meanPool(hidden: FloatArray, mask: IntArray, dim: Int): FloatArray {
        val out = FloatArray(dim)
        var n = 0
        for (t in mask.indices) {
            if (mask[t] == 0) continue
            n++
            val o = t * dim
            for (d in 0 until dim) out[d] += hidden[o + d]
        }
        if (n > 0) for (d in 0 until dim) out[d] /= n
        return l2(out)
    }

    fun l2(v: FloatArray): FloatArray {
        var s = 0.0
        for (x in v) s += x * x
        val n = Math.sqrt(s).toFloat()
        if (n > 0f) for (i in v.indices) v[i] /= n
        return v
    }

    fun dot(a: FloatArray, b: FloatArray): Float {
        var s = 0f
        for (i in 0 until minOf(a.size, b.size)) s += a[i] * b[i]
        return s
    }
}

/** نتيجة النموذج: قرب النص من أمثلة إباحية مقابل أمثلة عادية تشبهها. */
data class SemanticScore(val pos: Float, val neg: Float) {
    val margin get() = pos - neg
}

/**
 * الطبقة الثانية (بالمعنى): نقارن النص بجمل وصفية (مو نصوص إباحية) عن المحتوى الإباحي،
 * وبجمل عادية قريبة منها (طب، توعية، أخبار، غزل، دين). النموذج متعدد اللغات، فيفهم
 * العربي والإنجليزي والخليط، وحتى لو ما فيه ولا كلمة من القائمة.
 *
 * الحدود (minPos و margin) تقديرية وتحتاج ضبط على جهاز وبيانات حقيقية: **غير مؤكدة**.
 */
class SemanticJudge(
    private val encoder: TextEncoder,
    positives: List<String> = DEFAULT_POSITIVES,
    negatives: List<String> = DEFAULT_NEGATIVES,
) {
    private val pos: List<FloatArray> by lazy { positives.map { encoder.encode(it) } }
    private val neg: List<FloatArray> by lazy { negatives.map { encoder.encode(it) } }

    fun score(text: String): SemanticScore {
        val v = encoder.encode(text)
        val p = pos.maxOf { Pooling.dot(v, it) }
        val n = neg.maxOf { Pooling.dot(v, it) }
        return SemanticScore(p, n)
    }

    /** إباحي بالمعنى؟ الحساسية تغيّر الحدود. */
    fun isExplicit(s: SemanticScore, sens: Sensitivity): Boolean {
        val (minPos, margin) = when (sens) {
            Sensitivity.LIGHT -> 0.55f to 0.10f
            Sensitivity.BALANCED -> 0.48f to 0.06f
            Sensitivity.STRICT -> 0.42f to 0.03f
        }
        return s.pos >= minPos && s.margin >= margin
    }

    fun warmUp() { pos.size; neg.size }

    fun close() = encoder.close()

    companion object {
        /** جمل وصفية، مو محتوى إباحي. */
        val DEFAULT_POSITIVES = listOf(
            "قصة جنسية صريحة تصف ممارسة الجنس بالتفصيل",
            "قصص سكس ومحارم",
            "نص إباحي يصف جسد امرأة عارية ورغبة جنسية",
            "رابط فيلم إباحي ومقاطع سكس",
            "صور عارية ومحتوى جنسي للكبار فقط",
            "رسالة جنسية فاضحة بين شخصين",
            "an explicit sex story describing intercourse in detail",
            "erotic story about two people having sex",
            "pornographic text describing naked bodies and sexual acts",
            "link to porn videos and adult content",
            "nude photos and sexual content for adults only",
            "dirty sexting message describing what they want to do in bed",
        )

        /** كلام عادي قريب في الموضوع (عشان ما نحجبه). */
        val DEFAULT_NEGATIVES = listOf(
            "مقال طبي عن الصحة الجنسية والحمل والولادة",
            "التوعية بخطر الإدمان على الإباحية وطريقة التعافي منه",
            "نصيحة دينية عن غض البصر والعفة والزواج",
            "خبر عن قضية في المحكمة والقبض على متهم",
            "قصيدة غزل وحب رومانسي",
            "صور عرس وفستان العروس",
            "medical article about sexual health and pregnancy",
            "awareness about porn addiction and how to recover",
            "sex education for parents and teenagers",
            "news report about a court case and an arrest",
            "a romantic love poem",
            "fitness workout and beach holiday photos",
            "football match result",
            "cooking recipe for dinner",
        )
    }
}
