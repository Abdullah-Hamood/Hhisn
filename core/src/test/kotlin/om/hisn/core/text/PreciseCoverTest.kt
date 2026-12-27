package om.hisn.core.text

import om.hisn.core.vision.Box
import kotlin.test.*

/** الشكل المرتب: نغبّش المقطع/الصورة والسطر الإباحي بس، والإعلانات الممولة. */
class PreciseCoverTest {
    private val scorer = TextTest.scorer
    private val W = 1080; private val H = 2400

    private fun post(top: Int, h: Int, lines: List<String>, media: List<Box> = emptyList()): TextGroup {
        val box = Box(0, top, W, top + h)
        val blocks = lines.mapIndexed { i, t -> TextBlock(t, Box(0, top + i * 60, W, top + i * 60 + 50)) }
        return TextGroup(box, blocks, media)
    }

    @Test fun explicitPostCoversOnlyMediaAndBadLine() {
        val g = TextGuard(scorer)
        val clip = Box(0, 520, W, 1100)
        val p = post(400, 800, listOf("@someone", "افلام سكس جديدة", "منذ ساعة"), listOf(clip))
        val r = g.analyze(listOf(p), W, H)
        val boxes = r.covers.map { it.box }.toSet()
        assertTrue(clip in boxes, "المقطع ينغطى")
        assertTrue(Box(0, 460, W, 510) in boxes, "السطر الإباحي ينغطى")
        assertFalse(Box(0, 400, W, 450) in boxes, "اسم الحساب ما ينغطى")
        assertFalse(p.box in boxes, "المنشور كامل ما ينغطى")
        assertEquals(1, r.newHits)
    }

    @Test fun bigPlainBoxNeverCoveredForSpreadSignal() {
        val g = TextGuard(scorer).apply { maxPlainCoverFraction = 0.25 }
        // مجموعة كبيرة (40% من الشاشة) والكلام موزع بدون سطر فيه إشارة لحاله: ما نغطي صندوق كبير
        val p = TextGroup(Box(0, 0, W, 960), listOf(TextBlock("سطر عادي", Box(0, 0, W, 100))))
        val r = g.analyze(listOf(p), W, H)
        assertTrue(r.covers.isEmpty())
    }

    @Test fun sponsoredPostsBlurredWhenEnabled() {
        val g = TextGuard(scorer)
        val ad = post(300, 700, listOf("Brand", "Sponsored", "اشترِ الحين"), listOf(Box(0, 450, W, 950)))
        val adAr = post(1100, 600, listOf("متجر", "مُموَّل", "عرض خاص"))
        val normal = post(1800, 500, listOf("فلان", "خبر اليوم: إعلان نتائج الامتحانات"))
        val r = g.analyze(listOf(ad, adAr, normal), W, H, hideAds = true)
        val ads = r.covers.filter { it.ad }.map { it.box }
        assertEquals(listOf(ad.box, adAr.box), ads)
        assertEquals(2, r.newAds)
        // بدون الخيار: ولا شي
        assertTrue(TextGuard(scorer).analyze(listOf(ad, adAr, normal), W, H, hideAds = false).covers.isEmpty())
    }

    @Test fun labelRules() {
        for (t in listOf("Sponsored", "Ad", "Promoted", "Promoted by Nike", "Paid partnership", "إعلان", "مُموَّل", "ممول", "شراكة مدفوعة", "مُروَّج"))
            assertTrue(Sponsored.isLabel(t), t)
        for (t in listOf("إعلان نتائج الامتحانات اليوم", "Adidas", "Advanced", "This ad was great honestly", "الإعلانات"))
            assertFalse(Sponsored.isLabel(t), t)
        // سطر لحاله بدون منشور ما يحسب
        assertFalse(Sponsored.isSponsored(TextGroup(Box(0, 0, W, 50), listOf(TextBlock("إعلان", Box(0, 0, W, 50))))))
    }
}

class SearchResultsTest {
    private val W = 1080; private val H = 2400

    @Test fun explicitSearchBlursEveryResultClipOnly() {
        val g = TextGuard(TextTest.scorer)
        val clip1 = Box(0, 300, W, 800); val clip2 = Box(0, 1200, W, 1700)
        val r1 = TextGroup(Box(0, 200, W, 900), listOf(TextBlock("@acc1", Box(0, 200, W, 250)), TextBlock("🔥🔥", Box(0, 250, W, 300))), listOf(clip1))
        val r2 = TextGroup(Box(0, 1100, W, 1800), listOf(TextBlock("@acc2", Box(0, 1100, W, 1150)), TextBlock("new", Box(0, 1150, W, 1200))), listOf(clip2))
        val textOnly = TextGroup(Box(0, 1900, W, 2100), listOf(TextBlock("@acc3", Box(0, 1900, W, 1950)), TextBlock("hello", Box(0, 1950, W, 2000))))
        val r = g.analyze(listOf(r1, r2, textOnly), W, H, explicitSearch = true)
        assertEquals(setOf(clip1, clip2), r.covers.map { it.box }.toSet())
        assertFalse(r.fullScreen)
        // نفس الشاشة بدون بحث إباحي: ولا شي
        assertTrue(TextGuard(TextTest.scorer).analyze(listOf(r1, r2, textOnly), W, H).covers.isEmpty())
    }
}
