package om.hisn.core.vision

/** مستطيل بالبكسل: [left, right) × [top, bottom). */
data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width get() = right - left
    val height get() = bottom - top
    val area get() = if (width <= 0 || height <= 0) 0L else width.toLong() * height
    val isEmpty get() = width <= 0 || height <= 0
    val centerY get() = (top + bottom) / 2

    fun intersect(o: Box) = Box(maxOf(left, o.left), maxOf(top, o.top), minOf(right, o.right), minOf(bottom, o.bottom))
    fun union(o: Box) = Box(minOf(left, o.left), minOf(top, o.top), maxOf(right, o.right), maxOf(bottom, o.bottom))
    fun overlaps(o: Box) = !intersect(o).isEmpty
    /** نسبة الجزء المشترك من هذا المستطيل. */
    fun coveredBy(o: Box): Double = if (area == 0L) 0.0 else intersect(o).area.toDouble() / area
    fun offset(dx: Int, dy: Int) = Box(left + dx, top + dy, right + dx, bottom + dy)
    fun expand(m: Int) = Box(left - m, top - m, right + m, bottom + m)
    fun clamp(w: Int, h: Int) = Box(left.coerceIn(0, w), top.coerceIn(0, h), right.coerceIn(0, w), bottom.coerceIn(0, h))
    fun contains(x: Int, y: Int) = x in left until right && y in top until bottom
    /** تكبير/تصغير كل الإحداثيات (من دقة الالتقاط لدقة الشاشة). */
    fun scale(sx: Double, sy: Double) = Box(
        Math.floor(left * sx).toInt(), Math.floor(top * sy).toInt(),
        Math.ceil(right * sx).toInt(), Math.ceil(bottom * sy).toInt())
}

/** صورة الشاشة بدقة مصغّرة: كل بكسل ARGB في Int. */
class Pixels(val width: Int, val height: Int, val argb: IntArray) {
    init { require(argb.size >= width * height) { "pixels too small" } }
    fun at(x: Int, y: Int) = argb[y * width + x]
    val full get() = Box(0, 0, width, height)

    companion object {
        fun luma(c: Int): Int {
            val r = (c shr 16) and 0xFF; val g = (c shr 8) and 0xFF; val b = c and 0xFF
            return (r * 77 + g * 150 + b * 29) shr 8
        }
        fun solid(w: Int, h: Int, color: Int) = Pixels(w, h, IntArray(w * h) { color })
    }
}

/** يدمج المستطيلات المتداخلة (أو القريبة بمسافة gap) لين ما يبقى تداخل. */
fun mergeBoxes(input: List<Box>, gap: Int = 0): List<Box> {
    val out = input.filter { !it.isEmpty }.toMutableList()
    var changed = true
    while (changed) {
        changed = false
        loop@ for (i in out.indices) for (j in i + 1 until out.size) {
            if (out[i].expand(gap).overlaps(out[j])) {
                out[i] = out[i].union(out[j]); out.removeAt(j); changed = true; break@loop
            }
        }
    }
    return out
}
