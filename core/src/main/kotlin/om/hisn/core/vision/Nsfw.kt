package om.hisn.core.vision

/** مستوى الحساسية اللي يختاره المستخدم. */
enum class Sensitivity { LIGHT, BALANCED, STRICT }

/**
 * تفسير مخرجات النموذج (NSFWJS بخمس فئات بهالترتيب):
 * 0 رسم عادي، 1 رسم إباحي (هنتاي)، 2 عادي، 3 إباحي، 4 مثير/عاري جزئيًا.
 */
object NsfwScore {
    const val DRAWING = 0; const val HENTAI = 1; const val NEUTRAL = 2; const val PORN = 3; const val SEXY = 4
    val LABELS = listOf("drawing", "hentai", "neutral", "porn", "sexy")

    /** درجة الخطر 0..1 حسب الحساسية. */
    fun unsafe(p: FloatArray, s: Sensitivity): Double {
        require(p.size >= 5) { "expected 5 classes" }
        val porn = p[PORN].toDouble(); val hentai = p[HENTAI].toDouble(); val sexy = p[SEXY].toDouble()
        return when (s) {
            Sensitivity.LIGHT -> porn + hentai
            Sensitivity.BALANCED -> porn + hentai + 0.5 * sexy
            Sensitivity.STRICT -> porn + hentai + sexy
        }.coerceIn(0.0, 1.0)
    }

    fun threshold(s: Sensitivity) = when (s) {
        Sensitivity.LIGHT -> 0.70
        Sensitivity.BALANCED -> 0.55
        Sensitivity.STRICT -> 0.45
    }

    fun isUnsafe(p: FloatArray, s: Sensitivity) = unsafe(p, s) >= threshold(s)
}

/** يجهّز مدخل النموذج: يقص المنطقة ويصغّرها (bilinear) لـ size×size، والقيم 0..1 بترتيب RGB. */
object Preprocess {
    fun toInput(px: Pixels, r: Box, size: Int, out: FloatArray) {
        require(out.size >= size * size * 3)
        val b = r.clamp(px.width, px.height)
        require(!b.isEmpty) { "empty box" }
        val sx = b.width.toDouble() / size; val sy = b.height.toDouble() / size
        var o = 0
        for (oy in 0 until size) {
            val fy = (b.top + (oy + 0.5) * sy - 0.5).coerceIn(b.top.toDouble(), (b.bottom - 1).toDouble())
            val y0 = fy.toInt(); val y1 = minOf(y0 + 1, b.bottom - 1); val wy = fy - y0
            for (ox in 0 until size) {
                val fx = (b.left + (ox + 0.5) * sx - 0.5).coerceIn(b.left.toDouble(), (b.right - 1).toDouble())
                val x0 = fx.toInt(); val x1 = minOf(x0 + 1, b.right - 1); val wx = fx - x0
                val c00 = px.at(x0, y0); val c10 = px.at(x1, y0); val c01 = px.at(x0, y1); val c11 = px.at(x1, y1)
                for (sh in intArrayOf(16, 8, 0)) {
                    val v = ((c00 shr sh) and 0xFF) * (1 - wx) * (1 - wy) + ((c10 shr sh) and 0xFF) * wx * (1 - wy) +
                            ((c01 shr sh) and 0xFF) * (1 - wx) * wy + ((c11 shr sh) and 0xFF) * wx * wy
                    out[o++] = (v / 255.0).toFloat()
                }
            }
        }
    }
}

/** أي نموذج تصنيف: يرجّع احتمالات الفئات الخمس لمنطقة من الشاشة. */
fun interface TileClassifier {
    fun classify(px: Pixels, region: Box): FloatArray
}
