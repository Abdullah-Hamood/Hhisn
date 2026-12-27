package om.hisn.core.text

import om.hisn.core.vision.Box
import om.hisn.core.vision.Sensitivity
import java.io.File
import kotlin.test.*

/** اختبارات فحص النصوص (المرحلة 3). العبارات قصيرة وكلمات مفردة، بس عشان نختبر القرار. */
class TextTest {
    companion object {
        val lists: TextLists by lazy {
            val f = listOf("../app/src/main/assets/text/lists.txt", "app/src/main/assets/text/lists.txt").map(::File).first { it.exists() }
            TextLists.parse(f.readText())
        }
        val scorer by lazy { ExplicitScorer(lists) }
    }

    private fun explicit(t: String, s: Sensitivity = Sensitivity.BALANCED) = scorer.score(t, s).explicit

    @Test fun normalizesArabic() {
        assertEquals("اباحيه", TextNorm.normalize("إباحيّة"))
        assertEquals(listOf("سكس"), TextNorm.tokens("سـكـسسسس"))
        assertEquals(listOf("سكس"), TextNorm.tokens("س-ك-س"))
        assertEquals(listOf("sex"), TextNorm.tokens("s.e.x"))
        assertEquals(listOf("porn"), TextNorm.tokens("p o r n"))
        assertEquals(listOf("porn"), TextNorm.tokens("p0rn"))
        assertEquals(listOf("hello", "2024"), TextNorm.tokens("Hello! 2024"))
        assertEquals("miakhalifa", TextNorm.compact("#Mia_Khalifa"))
        // «و» مفردة بين كلمات عربية ما تنضم
        assertEquals(listOf("ذهب", "و", "رجع"), TextNorm.tokens("ذهب و رجع"))
    }

    @Test fun listsLoad() {
        assertTrue(lists.size > 150, "lexicon size ${lists.size}")
        assertTrue(lists.version.isNotEmpty())
        assertTrue("miakhalifa" in lists.compactIndex)
    }

    @Test fun explicitArabicAndEnglish() {
        for (t in listOf("افلام سكس", "سكسسسس", "س.ك.س", "مقاطع إباحية جديدة", "قصص محارم",
                "free porn videos here", "p0rn v1deos", "hot milf blowjob", "قصه بزاز وممارسه الجنس"))
            assertTrue(explicit(t), "should block: $t")
    }

    @Test fun benignTextPasses() {
        for (t in listOf(
            "الجنسية العمانية مطلوبة للوظيفة",
            "حلمه تحقق وصار طبيب",
            "صلاة الجماعة في المسجد",
            "Breast cancer awareness month",
            "sex education for teenagers",
            "I quit porn, day 30 of my recovery",
            "nude lipstick shade review",
            "سيارة لكسز جديدة",
            "كاميرا نيكون للبيع",
            "قضيب حديد للبناء",
            "قصيدة غزل في حب الوطن",
            "عكس الاتجاه",
            "#foodporn delicious burger",
        )) assertFalse(explicit(t), "should pass: $t -> ${scorer.score(t)}")
    }

    @Test fun storyContextRaisesScore() {
        val plain = scorer.score("بزاز ممارسه الجنس")
        val story = scorer.score("قصتي: بزاز ممارسه الجنس")
        assertTrue(story.score > plain.score)
        assertTrue(story.explicit)
    }

    @Test fun medicalContextLowersScore() {
        val a = scorer.score("مهبل فرج")
        val b = scorer.score("مهبل فرج عيادة طبيب علاج")
        assertTrue(b.score < a.score)
        assertFalse(b.explicit)
    }

    @Test fun longArticleNeedsDensity() {
        val filler = (1..200).joinToString(" ") { "كلمة$it" }
        assertFalse(explicit("$filler porn $filler"))
        assertTrue(explicit("$filler افلام سكس $filler")) // عبارة حاسمة تبقى حاسمة
    }

    @Test fun hashtags() {
        assertTrue(explicit("شوفوا #سكس_عربي"))
        assertTrue(explicit("new #hotpornvideos"))
        assertTrue(explicit("#NSFW"))
        assertFalse(explicit("#earthporn mountains"))
        assertFalse(explicit("#sexy dress")) // هاشتاق ضعيف بدون سياق
        assertTrue(explicit("#sexy #nudes"))
        // الهاشتاق ككلمة عادية بدون # ما يحسب كهاشتاق
        assertFalse(explicit("سالب"))
    }

    @Test fun performerNames() {
        assertTrue(explicit("Mia Khalifa"))
        assertTrue(explicit("ميا خليفة"))
        assertTrue(explicit("@miakhalifa"))
        assertTrue(explicit("Abella Danger new"))
        // أسماء ممكن تكون لأشخاص عاديين: تحتاج سياق
        assertFalse(explicit("Lisa Ann won the prize"))
        assertFalse(explicit("Angela White"))
        assertTrue(explicit("Lisa Ann porn"))
        assertTrue(explicit("Angela White milf"))
        // حساسية خفيفة: الاسم لحاله ما يكفي
        assertFalse(explicit("Mia Khalifa", Sensitivity.LIGHT))
    }

    @Test fun brands() {
        assertTrue(explicit("check pornhub"))
        assertTrue(explicit("visit xnxx.com now"))
        assertTrue(explicit("بورن هب"))
        assertFalse(explicit("Vixen hair salon"))
        assertFalse(explicit("onlyfans"))
        assertTrue(explicit("onlyfans nudes leaked nudes"))
    }

    @Test fun sensitivity() {
        val t = "porn"
        assertFalse(explicit(t, Sensitivity.BALANCED))
        assertTrue(explicit(t, Sensitivity.STRICT))
        assertTrue(explicit("افلام سكس", Sensitivity.LIGHT) || scorer.score("افلام سكس").score >= 10)
    }

    @Test fun searchBox() {
        assertEquals(SearchAction.CLEAR, scorer.searchAction("xnxx"))
        assertEquals(SearchAction.CLEAR, scorer.searchAction("مقاطع اباحيه"))
        assertEquals(SearchAction.CLEAR, scorer.searchAction("ميا خليفه"))
        assertEquals(SearchAction.CLEAR, scorer.searchAction("miakhalifa"))
        assertEquals(SearchAction.CLEAR, scorer.searchAction("#nsfw"))
        assertEquals(SearchAction.CLEAR, scorer.searchAction("porn"))
        assertEquals(SearchAction.WARN, scorer.searchAction("Sunny Leone"))
        assertEquals(SearchAction.WARN, scorer.searchAction("onlyfans"))
        assertEquals(SearchAction.NONE, scorer.searchAction("weather today"))
        assertEquals(SearchAction.NONE, scorer.searchAction("مطاعم في صحم"))
        assertEquals(SearchAction.NONE, scorer.searchAction("#foodporn"))
    }

    // ---- TextGuard ----

    private fun group(y: Int, h: Int, vararg texts: String): TextGroup {
        var top = y
        val blocks = texts.map { t -> TextBlock(t, Box(0, top, 1080, top + 100)).also { top += 100 } }
        return TextGroup(Box(0, y, 1080, y + h), blocks)
    }

    @Test fun guardCoversOnlyExplicitPost() {
        val g = TextGuard(scorer)
        val r = g.analyze(listOf(group(0, 500, "صباح الخير"), group(500, 500, "افلام سكس", "رابط"), group(1000, 400, "مباراة اليوم")), 1080, 2400)
        assertEquals(1, r.covers.size)
        // الشكل المرتب: السطر الإباحي بس، مو المنشور كامل
        assertEquals(Box(0, 500, 1080, 600), r.covers[0].box)
        assertFalse(r.fullScreen)
        assertEquals(1, r.newHits)
        // نفس المنشور بعد السحب: نفس الرقم، مكان جديد، مو «جديد»
        val r2 = g.analyze(listOf(group(200, 500, "افلام سكس", "رابط")), 1080, 2400)
        assertEquals(r.covers[0].id, r2.covers[0].id)
        assertEquals(200, r2.covers[0].box.top)
        assertEquals(0, r2.newHits)
    }

    @Test fun guardLargePageCoversParagraphsOrFullScreen() {
        val g = TextGuard(scorer)
        val page = TextGroup(Box(0, 0, 1080, 2400), listOf(
            TextBlock("مقدمة عادية", Box(0, 0, 1080, 300)),
            TextBlock("افلام سكس", Box(0, 300, 1080, 600)),
            TextBlock("خاتمة عادية", Box(0, 600, 1080, 900)),
        ))
        val r = g.analyze(listOf(page), 1080, 2400)
        assertFalse(r.fullScreen)
        assertEquals(1, r.covers.size)
        assertEquals(Box(0, 300, 1080, 600), r.covers[0].box)

        val story = TextGroup(Box(0, 0, 1080, 2400), (0 until 4).map { TextBlock("قصص سكس الجزء $it", Box(0, it * 500, 1080, it * 500 + 500)) })
        assertTrue(g.analyze(listOf(story), 1080, 2400).fullScreen)
    }

    /** مشفّر وهمي: كل كلمة بُعد. */
    private class BagEncoder : TextEncoder {
        var calls = 0
        override fun encode(text: String): FloatArray {
            calls++
            val v = FloatArray(64)
            for (w in TextNorm.tokens(text)) v[Math.floorMod(w.hashCode(), 64)] += 1f
            return Pooling.l2(v)
        }
    }

    @Test fun semanticLayerByMeaning() {
        val enc = BagEncoder()
        val judge = SemanticJudge(enc, positives = listOf("wild night together alone bedroom touching bodies"),
            negatives = listOf("football match result today goals"))
        val g = TextGuard(scorer, judge).apply { sensitivity = Sensitivity.STRICT }
        val dirty = "they spent a wild night together alone in the bedroom touching bodies slowly"
        assertFalse(scorer.score(dirty).explicit) // القائمة ما تعرفه
        assertTrue(g.verdict(dirty).explicit)    // النموذج يعرفه بالمعنى (حساسية شديدة)
        // في «متوازن» النموذج لحاله ما يغطي نص ما فيه ولا إشارة من القوائم (ما يخطي على كلام عادي)
        val balanced = TextGuard(scorer, judge)
        assertFalse(balanced.verdict(dirty).explicit)
        assertFalse(g.verdict("the football match result today was three goals for the home team").explicit)
        // نص قصير ما يروح للنموذج
        val before = enc.calls
        assertFalse(g.verdict("wild night").explicit)
        assertEquals(before, enc.calls)
        // النتيجة محفوظة: ما يعيد التشغيل
        g.verdict(dirty); assertEquals(before, enc.calls)
    }

    @Test fun modelBudgetMarksPending() {
        val enc = BagEncoder()
        val g = TextGuard(scorer, SemanticJudge(enc, listOf("a b c"), listOf("d e f"))).apply { modelBudget = 2 }
        val groups = (0 until 5).map { group(it * 300, 300, "normal long text number $it about many different daily things here") }
        val r = g.analyze(groups, 1080, 2400)
        assertEquals(2, r.modelRuns)
        assertTrue(r.pending)
        val r2 = g.analyze(groups, 1080, 2400)
        assertEquals(2, r2.modelRuns)
        val r3 = g.analyze(groups, 1080, 2400)
        assertEquals(1, r3.modelRuns)
        assertFalse(r3.pending)
    }

    @Test fun speed() {
        val g = TextGuard(scorer)
        val texts = (0 until 2000).map { "منشور رقم $it عن السفر والأكل والرياضة مع الأصدقاء في عطلة نهاية الأسبوع #travel $it" }
        val t0 = System.nanoTime()
        for (t in texts) g.verdict(t)
        val ms = (System.nanoTime() - t0) / 1e6
        println("2000 posts in ${"%.1f".format(ms)} ms")
        assertTrue(ms < 2000)
    }
}
