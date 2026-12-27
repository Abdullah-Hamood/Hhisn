package om.hisn.core.feed

import om.hisn.core.vision.Box
import kotlin.random.Random

/** سحبة بإصبع واحد: من (x, fromY) إلى (x, toY). */
data class Swipe(val x: Int, val fromY: Int, val toY: Int, val durationMs: Long) {
    val distance get() = fromY - toY
    /** نفس السحبة بالعكس (نرجّع المنشور عشان البلاغ). */
    fun reversed() = Swipe(x, toY, fromY, durationMs)
}

/**
 * يحسب سحبة تطلّع المنشور من الشاشة. السحبة بطيئة شوي (مو «قذف») عشان المسافة تكون مضبوطة،
 * وفيها اختلاف بسيط عشوائي في المكان والسرعة مثل اليد.
 */
object ScrollPlanner {
    /** المنشور اللي ياخذ أكثر من هالنسبة من القائمة = صفحة كاملة (ريلز/فيديو قصير): نروح للي بعده. */
    const val FULL_PAGE = 0.7

    fun past(post: Box, list: Box, rnd: Random = Random.Default): Swipe? {
        val area = list
        if (area.isEmpty || post.isEmpty) return null
        if (post.intersect(area).height > FULL_PAGE * area.height) return nextPage(area, rnd)
        val margin = maxOf(8, area.height / 50)
        var dist = post.bottom - area.top + margin
        if (dist <= 0) return null // طالع أصلًا
        val maxDist = (area.height * 0.8).toInt()
        dist = minOf(dist, maxDist)
        val x = jitterX(area, rnd)
        val bottomLimit = area.bottom - area.height / 12
        val fromY = minOf(bottomLimit, area.top + area.height / 12 + dist)
        val toY = fromY - dist
        val dur = (maxOf(450.0, dist * 1.1) * (0.9 + rnd.nextDouble() * 0.25)).toLong().coerceAtMost(1200)
        return Swipe(x, fromY, toY, dur)
    }

    fun nextPage(area: Box, rnd: Random = Random.Default): Swipe {
        val x = jitterX(area, rnd)
        val fromY = area.top + (area.height * (0.72 + rnd.nextDouble() * 0.06)).toInt()
        val toY = area.top + (area.height * (0.22 + rnd.nextDouble() * 0.06)).toInt()
        return Swipe(x, fromY, toY, 220L + rnd.nextLong(0, 90))
    }

    private fun jitterX(area: Box, rnd: Random): Int {
        val cx = (area.left + area.right) / 2
        val j = maxOf(1, area.width / 12)
        return (cx + rnd.nextInt(-j, j + 1)).coerceIn(area.left + 4, area.right - 4)
    }
}
