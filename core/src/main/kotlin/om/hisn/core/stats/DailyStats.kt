package om.hisn.core.stats

/**
 * عدّاد «تم حجب اليوم» للشاشة الرئيسية: مواقع، صور، إعلانات.
 * يتصفّر لحاله أول ما يتغير اليوم (التاريخ المحلي، مثل 2026-12-26). على الجهاز بس.
 */
enum class StatKind { SITES, IMAGES, ADS }

class DailyStats(day: String = "") {
    var day: String = day
        private set
    private val counts = LongArray(StatKind.values().size)

    /** يزيد العداد؛ لو اليوم تغيّر يبدأ من صفر. */
    @Synchronized fun add(kind: StatKind, n: Long, today: String) {
        if (n <= 0) return
        roll(today)
        counts[kind.ordinal] += n
    }

    /** قيمة اليوم (صفر لو المحفوظ من يوم قبل). */
    @Synchronized fun get(kind: StatKind, today: String): Long = if (today == day) counts[kind.ordinal] else 0

    @Synchronized private fun roll(today: String) {
        if (today != day) { day = today; counts.fill(0) }
    }

    /** حفظ بسطر وحد: اليوم|مواقع|صور|إعلانات */
    @Synchronized fun serialize(): String = buildString {
        append(day); for (c in counts) append('|').append(c)
    }

    companion object {
        fun parse(s: String?): DailyStats {
            val out = DailyStats()
            if (s.isNullOrBlank()) return out
            val p = s.split('|')
            if (p.size != StatKind.values().size + 1 || p[0].isBlank()) return out
            val nums = p.drop(1).map { it.toLongOrNull()?.takeIf { v -> v >= 0 } ?: return out }
            out.day = p[0]
            nums.forEachIndexed { i, v -> out.counts[i] = v }
            return out
        }
    }
}
