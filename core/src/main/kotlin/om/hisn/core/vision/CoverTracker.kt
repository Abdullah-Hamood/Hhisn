package om.hisn.core.vision

/** تغطية وحدة فوق محتوى مكشوف (بإحداثيات صورة الالتقاط). */
data class Cover(val id: Int, val box: Box, val createdAt: Long, val lastHitAt: Long)

/**
 * يحفظ التغطيات ويحرّكها مع سحب الصفحة.
 *
 * ملاحظة مهمة: صورة الشاشة اللي نلتقطها فيها تغطياتنا نفسها، فالنموذج ما يشوف اللي تحتها.
 * عشان كذا ما نشيل التغطية لأن "النموذج ما كشف شي"، نشيلها بس لما:
 * - يتغيّر المشهد كامل (صفحة أو تطبيق ثاني)،
 * - أو تطلع التغطية من الشاشة بالسحب،
 * - أو تنطفي الشاشة / يتغيّر التطبيق اللي قدام.
 */
class CoverTracker(private val margin: Int = 6, private val minVisible: Double = 0.25) {
    private var nextId = 1
    var covers: List<Cover> = emptyList()
        private set

    fun clear() { covers = emptyList() }

    /** يحرّك كل التغطيات مع السحب ويشيل اللي طلعت من الشاشة. */
    fun shift(dy: Int, w: Int, h: Int) {
        if (dy == 0) return
        covers = covers.mapNotNull { c ->
            val moved = c.box.offset(0, dy)
            val vis = moved.clamp(w, h)
            if (vis.area < moved.area * minVisible) null else c.copy(box = moved)
        }
    }

    /** يضيف المناطق المكشوفة الجديدة (يدمجها مع اللي متداخلة). */
    fun add(found: List<Box>, w: Int, h: Int, now: Long) {
        if (found.isEmpty()) return
        val list = covers.toMutableList()
        for (f0 in mergeBoxes(found)) {
            val f = f0.expand(margin).clamp(w, h)
            if (f.isEmpty) continue
            val i = list.indexOfFirst { it.box.expand(margin).overlaps(f) }
            if (i >= 0) {
                list[i] = list[i].copy(box = list[i].box.union(f), lastHitAt = now)
            } else {
                list.add(Cover(nextId++, f, now, now))
            }
        }
        // دمج التغطيات اللي صارت متداخلة بعد التكبير
        var merged = true
        while (merged) {
            merged = false
            outer@ for (a in list.indices) for (b in a + 1 until list.size) {
                if (list[a].box.overlaps(list[b].box)) {
                    list[a] = list[a].copy(box = list[a].box.union(list[b].box), lastHitAt = maxOf(list[a].lastHitAt, list[b].lastHitAt))
                    list.removeAt(b); merged = true; break@outer
                }
            }
        }
        covers = list
    }

    /** نسبة الشاشة المغطاة. */
    fun coveredFraction(w: Int, h: Int): Double {
        val screen = w.toLong() * h
        if (screen == 0L) return 0.0
        // تقدير بسيط (التغطيات ما تتداخل بعد الدمج)
        return covers.sumOf { it.box.clamp(w, h).area }.toDouble() / screen
    }
}
