package om.hisn.core.vision

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val BAD = 0xFFD9A07A.toInt()   // لون "محتوى خطر" في الاختبار (ولونه بشرة)
private const val SKIN_OK = 0xFFE0AC90.toInt() // لون بشرة عادي (وجه مثلاً)
private const val W = 360
private const val H = 780

/** صفحة طويلة وهمية: أسطر نص رمادية، ومنطقة "خطرة" بين 600 و900. */
private fun page(len: Int = 2400, badTop: Int = 600, badBottom: Int = 900, seed: Int = 7, faceTop: Int = -1): IntArray {
    val r = Random(seed)
    val rowShade = IntArray(len) { 150 + r.nextInt(100) }
    val px = IntArray(W * len)
    for (y in 0 until len) for (x in 0 until W) {
        val v = if ((x / 6 + y / 3) % 5 == 0) rowShade[y] - 120 else rowShade[y]
        var c = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        if (y in badTop until badBottom && x in 20 until 340) c = BAD
        if (faceTop >= 0 && y in faceTop until faceTop + 250 && x in 20 until 340) c = SKIN_OK
        px[y * W + x] = c
    }
    return px
}

private fun window(page: IntArray, offset: Int, covers: List<Box> = emptyList()): Pixels {
    val a = IntArray(W * H) { page[(it / W + offset) * W + it % W] }
    // التغطيات تنرسم فوق الشاشة وتظهر في الالتقاط (أسود)
    for (c in covers) for (y in maxOf(0, c.top) until minOf(H, c.bottom)) for (x in maxOf(0, c.left) until minOf(W, c.right)) a[y * W + x] = 0xFF101010.toInt()
    return Pixels(W, H, a)
}

private class FakeModel(val minBad: Double = 0.3) : TileClassifier {
    var calls = 0
    override fun classify(px: Pixels, region: Box): FloatArray {
        calls++
        var n = 0; var bad = 0
        for (y in region.top until region.bottom step 2) for (x in region.left until region.right step 2) { n++; if (px.at(x, y) == BAD) bad++ }
        val p = if (n > 0 && bad.toDouble() / n > minBad) 0.92f else 0.02f
        return floatArrayOf(0.01f, 0.01f, 1f - p - 0.02f, p, 0f)
    }
}

class VisionTest {
    @Test fun boxes() {
        val a = Box(0, 0, 10, 10); val b = Box(5, 5, 20, 20)
        assertEquals(25L, a.intersect(b).area)
        assertEquals(Box(0, 0, 20, 20), a.union(b))
        assertEquals(1, mergeBoxes(listOf(a, b, Box(19, 19, 30, 30))).size)
        assertEquals(2, mergeBoxes(listOf(a, Box(50, 50, 60, 60))).size)
        assertEquals(Box(0, 0, 30, 41), Box(0, 0, 10, 13).scale(3.0, 3.1))
    }

    @Test fun tilesCoverWholeScreen() {
        val t = Tiler.tiles(W, H)
        for (y in 0 until H step 7) for (x in 0 until W step 7) assertTrue(t.any { it.contains(x, y) }, "($x,$y)")
        assertTrue(t.any { it.right == W && it.bottom == H })
        assertTrue(t.size in 10..40, "tiles=${t.size}")
    }

    @Test fun skinRule() {
        assertTrue(Skin.isSkin(SKIN_OK)); assertTrue(Skin.isSkin(BAD))
        assertFalse(Skin.isSkin(0xFF2050C0.toInt())); assertFalse(Skin.isSkin(0xFFFFFFFF.toInt())); assertFalse(Skin.isSkin(0xFF000000.toInt()))
        assertEquals(1.0, Skin.ratio(Pixels.solid(30, 30, SKIN_OK), Box(0, 0, 30, 30)))
    }

    @Test fun preprocess() {
        val out = FloatArray(224 * 224 * 3)
        Preprocess.toInput(Pixels.solid(50, 80, 0xFF336699.toInt()), Box(0, 0, 50, 80), 224, out)
        assertEquals(0x33 / 255f, out[0], 1e-5f); assertEquals(0x66 / 255f, out[1], 1e-5f); assertEquals(0x99 / 255f, out[2], 1e-5f)
        assertEquals(0x99 / 255f, out.last(), 1e-5f)
        // تدرّج: يسار أسود ويمين أبيض
        val g = Pixels(100, 10, IntArray(1000) { val v = (it % 100) * 255 / 99; (0xFF shl 24) or (v shl 16) or (v shl 8) or v })
        Preprocess.toInput(g, Box(0, 0, 100, 10), 10, out)
        assertTrue(out[0] < 0.1f); assertTrue(out[9 * 3] > 0.9f)
    }

    @Test fun scoreBySensitivity() {
        val sexy = floatArrayOf(0f, 0f, 0.4f, 0.05f, 0.55f)
        assertFalse(NsfwScore.isUnsafe(sexy, Sensitivity.LIGHT))
        assertFalse(NsfwScore.isUnsafe(sexy, Sensitivity.BALANCED))
        assertTrue(NsfwScore.isUnsafe(sexy, Sensitivity.STRICT))
        val porn = floatArrayOf(0f, 0.1f, 0.1f, 0.8f, 0f)
        for (s in Sensitivity.values()) assertTrue(NsfwScore.isUnsafe(porn, s))
        val neutral = floatArrayOf(0.05f, 0f, 0.93f, 0.01f, 0.01f)
        for (s in Sensitivity.values()) assertFalse(NsfwScore.isUnsafe(neutral, s))
    }

    @Test fun scrollEstimate() {
        val p = page()
        val a = Scroll.rowProfile(window(p, 300), emptyList())
        val b = Scroll.rowProfile(window(p, 340), emptyList())
        val r = Scroll.estimate(a, b, 300)
        assertEquals(-40, r.dy); assertTrue(r.error < 0.5); assertTrue(r.errorAtZero > 5)
    }

    @Test fun coversFollowScrollAndClearOnSceneChange() {
        val m = FakeModel(); val an = FrameAnalyzer(m)
        val p = page()
        val r1 = an.analyze(window(p, 300), 0)       // المنطقة الخطرة في الشاشة بين 300 و600
        assertEquals(1, r1.covers.size, "covers=${r1.covers}")
        val c = r1.covers[0].box
        assertTrue(c.top <= 300 && c.bottom >= 600 && c.left <= 20 && c.right >= 340, "cover=$c")
        assertTrue(c.height <= 400, "cover too big (hides the caption): $c")

        // نفس الشاشة: ولا تشغيل للنموذج
        val calls = m.calls
        val r2 = an.analyze(window(p, 300, r1.covers.map { it.box }), 10)
        assertFalse(r2.changed); assertEquals(calls, m.calls)

        // سحب 60 بكسل لتحت في الصفحة: التغطية تطلع 60 فوق
        val r3 = an.analyze(window(p, 360, r1.covers.map { it.box }), 20)
        assertEquals(-60, r3.dy)
        assertEquals(c.top - 60, r3.covers[0].box.top)
        assertTrue(r3.covers[0].box.top <= 240 && r3.covers[0].box.bottom >= 540)

        // صفحة ثانية كاملة: التغطيات تنمسح
        val other = page(seed = 99, badTop = 3000, badBottom = 3000)
        val r4 = an.analyze(window(other, 0, r3.covers.map { it.box }), 30)
        assertTrue(r4.sceneChanged); assertTrue(r4.covers.isEmpty())
    }

    @Test fun coverLeavesScreen() {
        val an = FrameAnalyzer(FakeModel()); val p = page(badTop = 100, badBottom = 300)
        var covers = an.analyze(window(p, 0), 0).covers
        assertEquals(1, covers.size)
        covers = an.analyze(window(p, 280, covers.map { it.box }), 10).covers
        assertTrue(covers.isEmpty(), "$covers")
    }

    @Test fun smallImageStillCovered() {
        // صورة صغيرة (110×110) داخل صفحة: المربع الكبير وحده يكشفها، ولازم تتغطى كاملة
        val a = IntArray(W * H) { 0xFFF0F0F0.toInt() }
        for (y in 400 until 510) for (x in 200 until 310) a[y * W + x] = BAD
        val r = FrameAnalyzer(FakeModel(FrameAnalyzer.Config().let { 0.2 })).analyze(Pixels(W, H, a), 0)
        assertEquals(1, r.covers.size, "${r.covers}")
        val c = r.covers[0].box
        assertTrue(c.left <= 200 && c.top <= 400 && c.right >= 310 && c.bottom >= 510, "cover=$c")
    }

    @Test fun noSkinNoModel() {
        val m = FakeModel(); val an = FrameAnalyzer(m)
        val r = an.analyze(window(page(badTop = 0, badBottom = 0), 0), 0)
        assertEquals(0, m.calls); assertTrue(r.covers.isEmpty()); assertTrue(r.skippedBySkin > 0)
    }

    @Test fun safeFaceNotCovered() {
        val m = FakeModel(); val an = FrameAnalyzer(m)
        val r = an.analyze(window(page(badTop = 0, badBottom = 0, faceTop = 200), 0), 0)
        assertTrue(m.calls > 0); assertTrue(r.covers.isEmpty())
    }

    @Test fun fullScreenContent() {
        val an = FrameAnalyzer(FakeModel())
        val r = an.analyze(Pixels.solid(W, H, BAD), 0)
        assertTrue(r.fullScreen, "covers=${r.covers}")
    }

    @Test fun budgetCarriesOver() {
        val m = FakeModel(); val an = FrameAnalyzer(m, FrameAnalyzer.Config(maxClassifyPerFrame = 3))
        val a = IntArray(W * H) { i -> val x = i % W; val y = i / W
            if (((x / 40) + (y / 40)) % 2 == 0) SKIN_OK else 0xFFE8B4A0.toInt() }
        val px = Pixels(W, H, a)
        val r1 = an.analyze(px, 0)
        assertTrue(r1.pending); assertTrue(m.calls <= 3)
        val r2 = an.analyze(px, 10)
        assertTrue(r2.changed, "pending work continues even if screen did not change")
    }

    @Test fun analyzerSpeed() {
        val m = FakeModel(); val an = FrameAnalyzer(m); val p = page()
        val t0 = System.nanoTime(); var off = 0; var covers = emptyList<Box>()
        repeat(60) { off = (off + 23) % 1500; covers = an.analyze(window(p, off, covers), it * 300L).covers.map { c -> c.box } }
        val ms = (System.nanoTime() - t0) / 1e6 / 60
        println("analyzer (without model) per frame: %.2f ms, model calls %d".format(ms, m.calls))
        assertTrue(ms < 60, "too slow: $ms ms")
    }

    @Test fun policy() {
        assertTrue(ScanPolicy.intervalMs(true, false) > ScanPolicy.intervalMs(false, false))
        assertTrue(ScanPolicy.intervalMs(false, true) <= ScanPolicy.intervalMs(false, false))
    }
}
