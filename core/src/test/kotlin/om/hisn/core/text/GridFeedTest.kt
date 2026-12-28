package om.hisn.core.text

import om.hisn.core.vision.Box
import kotlin.test.*

/** شبكة «استكشاف» في انستا: مربعات صور ومقاطع عادية مع أوصاف قصيرة. ما لازم يتغطى منها شي. */
class GridFeedTest {
    private val W = 1080
    private val H = 2412
    private val scorer by lazy {
        val lists = listOf("../app/src/main/assets/text/lists.txt", "app/src/main/assets/text/lists.txt").map { java.io.File(it) }.first { it.exists() }
        val names = listOf("../app/src/main/assets/text/names.txt", "app/src/main/assets/text/names.txt").map { java.io.File(it) }.first { it.exists() }
        ExplicitScorer(TextLists.parse(lists.readText() + "\n[names]\n" + names.readText()))
    }

    private val captions = listOf(
        "Reel by coffee.oman, 77.8K views", "فرق بين الي بياكل والي ما بياكل", "Photo by Ahmed Ali on December 27, 2026",
        "لا تحذفيه! أسرار التسويق", "مقطع من لقمة · 732 ألف مشاهدة", "Video by cameras.gear. May be an image of camera",
        "طريقة القهوة المقطرة V60", "Reel by Mia Fitness · gym tips", "Sarah Johnson shared a post", "Emily Willis Photography",
        "سيارة جديدة للبيع", "Sponsored", "مطعم برجر في صحار", "Angela White wedding photos", "James Dean classic movie",
    )

    private fun grid(): List<TextGroup> = captions.mapIndexed { i, c ->
        val col = i % 3; val row = i / 3
        val box = Box(col * 360, 200 + row * 420, col * 360 + 356, 200 + row * 420 + 416)
        TextGroup(box, listOf(TextBlock(c, box)), listOf(box))
    }

    @Test fun normalGridIsNotCovered() {
        val r = TextGuard(scorer).analyze(grid(), W, H, hideAds = false)
        assertTrue(r.covers.isEmpty(), r.covers.toString())
        assertEquals(0, r.newHits)
    }

    @Test fun onlyAdTileWhenAdsHidden() {
        val r = TextGuard(scorer).analyze(grid(), W, H, hideAds = true)
        assertTrue(r.covers.all { it.ad }, r.covers.toString())
        assertEquals(0, r.newHits)
    }

    @Test fun searchResultBlurIsNotCountedAsHits() {
        val r = TextGuard(scorer).analyze(grid(), W, H, explicitSearch = true)
        assertTrue(r.covers.isNotEmpty())
        assertTrue(r.covers.all { it.search || it.ad })
        assertEquals(0, r.newHits)  // ما يشغّل «تنظيف الصفحة» ولا الخروج من التطبيق
    }

    @Test fun realPornTileStillCovered() {
        val tiles = grid() + TextGroup(Box(0, 2000, 356, 2400), listOf(TextBlock("Mia Khalifa new video", Box(0, 2000, 356, 2400))), listOf(Box(0, 2000, 356, 2400)))
        val r = TextGuard(scorer).analyze(tiles, W, H)
        val real = r.covers.filter { !it.ad && !it.search }
        assertTrue(real.isNotEmpty())
        assertTrue(real.all { it.box.top >= 2000 }, real.toString())  // بس المربع الإباحي
        assertEquals(1, r.newHits)
    }

    private class AlwaysHighEncoder : TextEncoder {
        override fun encode(text: String): FloatArray = if (text == "y") floatArrayOf(0f, 1f) else floatArrayOf(1f, 0f)
    }

    /** صف القصص في انستا: اسم حساب يشبه اسم في القائمة الكبيرة + نموذج يخطي = لازم ما يتغطى. */
    @Test fun storyRowWithNameLikeAccountNotCovered() {
        val judge = SemanticJudge(AlwaysHighEncoder(), positives = listOf("x"), negatives = listOf("y"))
        val stories = listOf("قصتك", "tadarab story, not seen", "قصة Rachel Solari، لم تتم مشاهدتها بعد. اضغط للعرض",
            "Rachel Solari's story, unseen. Double tap to view", "ful.salad.om")
        val groups = stories.mapIndexed { i, t ->
            val b = Box(i * 216, 280, i * 216 + 210, 640)
            TextGroup(b, listOf(TextBlock(t, b)), listOf(b))
        }
        val g = TextGuard(scorer, judge).apply { minModelChars = 1 }
        val r = g.analyze(groups, W, H)
        assertTrue(r.covers.isEmpty(), r.covers.toString())
    }

    /** منشورات عادية فيها كلمة وصف ضعيفة (قهوة ساخنة، عرض مثير، 🍑 خوخ) + نموذج يخطي: ما تتغطى في «متوسطة». */
    @Test fun weakDescWordsDoNotLetModelCover() {
        val judge = SemanticJudge(AlwaysHighEncoder(), positives = listOf("x"), negatives = listOf("y"))
        val posts = listOf("قهوة ساخنه مع كيكة التمر، تعالوا جربوها في فرعنا الجديد بصحار",
            "عرض مثيره على الجوالات اليوم بس، خصم ٣٠٪ على كل الأجهزة", "خوخ طازج 🍑 وصل للمحل، الكيلو بريال",
            "This sexy new car design is amazing, check the full review on our channel today")
        val groups = posts.mapIndexed { i, t ->
            val b = Box(0, 200 + i * 500, W, 200 + i * 500 + 480)
            TextGroup(b, listOf(TextBlock(t, b)), listOf(b))
        }
        val g = TextGuard(scorer, judge).apply { minModelChars = 1 }
        assertTrue(g.analyze(groups, W, H).covers.isEmpty())
    }
}
