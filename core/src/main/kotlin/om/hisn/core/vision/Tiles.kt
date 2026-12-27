package om.hisn.core.vision

/**
 * يقسّم الشاشة لمربعات متداخلة. المربع = نص عرض الشاشة، والخطوة = ربع العرض،
 * فأي صورة بحجم نص الشاشة أو أكبر تقع كاملة تقريبًا في مربع واحد على الأقل.
 */
object Tiler {
    fun tiles(w: Int, h: Int, size: Int = maxOf(16, minOf(w, h) / 2), stride: Int = maxOf(8, size / 2)): List<Box> {
        val xs = positions(w, size, stride)
        val ys = positions(h, size, stride)
        val out = ArrayList<Box>(xs.size * ys.size)
        for (y in ys) for (x in xs) out.add(Box(x, y, minOf(w, x + size), minOf(h, y + size)))
        return out
    }

    private fun positions(len: Int, size: Int, stride: Int): List<Int> {
        if (len <= size) return listOf(0)
        val p = ArrayList<Int>()
        var v = 0
        while (v + size < len) { p.add(v); v += stride }
        p.add(len - size) // آخر مربع ملاصق للحافة
        return p.distinct()
    }
}

/** بصمة صغيرة (8×8 متوسط إضاءة) لمنطقة: نعرف فيها هل تغيّرت المنطقة. */
object Signature {
    const val N = 8
    fun of(px: Pixels, r: Box): IntArray {
        val out = IntArray(N * N)
        val b = r.clamp(px.width, px.height)
        if (b.isEmpty) return out
        for (gy in 0 until N) for (gx in 0 until N) {
            val x0 = b.left + gx * b.width / N; val x1 = maxOf(x0 + 1, b.left + (gx + 1) * b.width / N)
            val y0 = b.top + gy * b.height / N; val y1 = maxOf(y0 + 1, b.top + (gy + 1) * b.height / N)
            var sum = 0L; var n = 0
            // عيّنات متباعدة تكفي (أسرع)
            val sx = maxOf(1, (x1 - x0) / 4); val sy = maxOf(1, (y1 - y0) / 4)
            var y = y0
            while (y < minOf(y1, b.bottom)) {
                var x = x0
                while (x < minOf(x1, b.right)) { sum += Pixels.luma(px.at(x, y)); n++; x += sx }
                y += sy
            }
            out[gy * N + gx] = if (n == 0) 0 else (sum / n).toInt()
        }
        return out
    }

    /** متوسط الفرق المطلق (0..255). */
    fun diff(a: IntArray, b: IntArray): Double {
        var s = 0L
        for (i in a.indices) s += Math.abs(a[i] - b[i])
        return s.toDouble() / a.size
    }
}

/** نسبة بكسلات بلون البشرة في منطقة (قاعدة YCbCr معروفة). فلتر سريع قبل النموذج. */
object Skin {
    fun isSkin(c: Int): Boolean {
        val r = (c shr 16) and 0xFF; val g = (c shr 8) and 0xFF; val b = c and 0xFF
        val y = 0.299 * r + 0.587 * g + 0.114 * b
        if (y < 35) return false
        val cb = 128 - 0.168736 * r - 0.331264 * g + 0.5 * b
        val cr = 128 + 0.5 * r - 0.418688 * g - 0.081312 * b
        return cb in 77.0..127.0 && cr in 133.0..173.0
    }

    fun ratio(px: Pixels, r: Box, step: Int = 3): Double {
        val b = r.clamp(px.width, px.height)
        if (b.isEmpty) return 0.0
        var n = 0; var s = 0
        var y = b.top
        while (y < b.bottom) {
            var x = b.left
            while (x < b.right) { if (isSkin(px.at(x, y))) s++; n++; x += step }
            y += step
        }
        return if (n == 0) 0.0 else s.toDouble() / n
    }

    /** أصغر مستطيل يحوي كل بكسلات البشرة في المنطقة (أو null). */
    fun bounds(px: Pixels, r: Box, step: Int = 2): Box? {
        val b = r.clamp(px.width, px.height)
        var l = Int.MAX_VALUE; var t = Int.MAX_VALUE; var rr = -1; var bb = -1
        var y = b.top
        while (y < b.bottom) {
            var x = b.left
            while (x < b.right) {
                if (isSkin(px.at(x, y))) { if (x < l) l = x; if (y < t) t = y; if (x > rr) rr = x; if (y > bb) bb = y }
                x += step
            }
            y += step
        }
        if (rr < 0) return null
        return Box(l, t, minOf(b.right, rr + step), minOf(b.bottom, bb + step))
    }
}
