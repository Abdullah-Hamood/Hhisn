package om.hisn.core.vision

/**
 * يقدّر كم سحب المستخدم الصفحة (عموديًا) بين صورتين، بمقارنة متوسط إضاءة كل سطر.
 * الأسطر اللي تحت تغطياتنا نتجاهلها لأنها رسمنا احنا، مو محتوى التطبيق.
 */
object Scroll {
    /** متوسط إضاءة كل سطر؛ -1 للسطر المستبعد. */
    fun rowProfile(px: Pixels, exclude: List<Box>, step: Int = 2): IntArray {
        val out = IntArray(px.height)
        for (y in 0 until px.height) {
            var s = 0L; var n = 0
            var x = 0
            while (x < px.width) {
                if (exclude.none { it.contains(x, y) }) { s += Pixels.luma(px.at(x, y)); n++ }
                x += step
            }
            out[y] = if (n < px.width / (step * 4)) -1 else (s / n).toInt()
        }
        return out
    }

    data class Result(val dy: Int, val error: Double, val errorAtZero: Double)

    /** يرجّع dy: موجب = المحتوى نزل لتحت، سالب = طلع لفوق (سحب عادي في الصفحة). */
    fun estimate(prev: IntArray, cur: IntArray, maxShift: Int): Result {
        var best = 0; var bestErr = Double.MAX_VALUE; var zeroErr = Double.MAX_VALUE
        // أقل عدد أسطر مشتركة نقبله (التغطيات الكبيرة تقلل الأسطر الصالحة)
        val minRows = maxOf(16, cur.count { it >= 0 } / 4)
        for (dy in -maxShift..maxShift) {
            var s = 0L; var n = 0
            for (y in cur.indices) {
                val py = y - dy
                if (py < 0 || py >= prev.size) continue
                val a = cur[y]; val b = prev[py]
                if (a < 0 || b < 0) continue
                s += Math.abs(a - b); n++
            }
            if (n < minRows) continue
            val e = s.toDouble() / n
            if (dy == 0) zeroErr = e
            if (e < bestErr - 1e-9 || (Math.abs(e - bestErr) < 1e-9 && Math.abs(dy) < Math.abs(best))) { bestErr = e; best = dy }
        }
        return Result(best, bestErr, zeroErr)
    }
}
