package om.hisn.core.text

import om.hisn.core.vision.Box
import om.hisn.core.vision.Sensitivity
import kotlin.test.*

/**
 * Dec 27: على جوال هونر، حِصن غطّى أدوات الشاشة الرئيسية وشاشة محادثة عادية.
 * هذي نصوص تلك الشاشات (وأمثالها): لازم ما تنغطى، حتى لو النموذج «يحس» إنها قريبة.
 */
class FalsePositiveTest {
    private val scorer = TextTest.scorer

    private val homeScreen = listOf(
        "٩:٣٣ م", "الأحد، ٢٧ ديسمبر", "°٣٣", "SHEIN", "Ooredoo عمان", "طلبات", "المصلي", "InCollage - محرر الصور",
        "DeepSeek", "قارئ رمز QR", "Honor AI Space", "Word", "هوية المتصل", "الكاميرا", "متجر Play", "بحث", "Quillbot",
        "حِصن", "الطقس صحم ٣٣ درجة غائم جزئيًا", "Battery 80%",
    )
    private val chatScreen = listOf(
        "في «معلومات التطبيق» اضغط الشريط الأحمر فوق: هل تسمح بالإعدادات المقيدة",
        "ارجع لإعدادات الوصول وفعّل «حِصن»، بيشتغل عادي.",
        "لو ما طلع لك الشريط، اضغط النقاط الثلاث فوق في نفس الصفحة واختر «السماح بالإعدادات المقيدة».",
        "حجب-المحتوى-الظار", "3 need you", "رفع حِصن على جت هب وبناء الـAPK", "New replies",
        "حلو، الحماية اشتغلت 👌 بس غطّت أشياء عادية في الشاشة الرئيسية بالغلط. أصلّحه الحين وأرسل لك نسخة جديدة.",
        "Reading a file", "Message",
    )

    /** نموذج وهمي «يخطي»: كل نص يطلع مطابق للجملة الإباحية وبعيد عن الجملة العادية (pos=1، margin=1). */
    private class AlwaysHighEncoder : TextEncoder {
        override fun encode(text: String): FloatArray =
            if (text == "y") floatArrayOf(0f, 1f) else floatArrayOf(1f, 0f)
    }

    @Test fun fakeModelReallyFiresWithoutTheRule() {
        val judge = SemanticJudge(AlwaysHighEncoder(), positives = listOf("x"), negatives = listOf("y"))
        val sc = judge.score("أي كلام عادي")
        assertTrue(judge.isExplicit(sc, Sensitivity.BALANCED)) // النموذج لحاله كان بيغطي
        // في «شديدة» يظل يغطي بالمعنى (اختيار المستخدم)
        val strict = TextGuard(scorer, judge).apply { sensitivity = Sensitivity.STRICT; minModelChars = 1 }
        assertTrue(strict.verdict(chatScreen[0]).explicit)
    }

    @Test fun listsDoNotFlagOrdinaryScreens() {
        for (s in Sensitivity.values()) for (t in homeScreen + chatScreen) {
            assertFalse(scorer.score(t, s).explicit, "[$s] $t")
        }
    }

    @Test fun modelAloneCannotCoverOrdinaryTextInBalanced() {
        val judge = SemanticJudge(AlwaysHighEncoder(), positives = listOf("x"), negatives = listOf("y"))
        for (s in listOf(Sensitivity.LIGHT, Sensitivity.BALANCED)) {
            val g = TextGuard(scorer, judge).apply { sensitivity = s; minModelChars = 1 }
            val groups = (homeScreen + chatScreen).mapIndexed { i, t -> TextGroup(Box(0, i * 60, 1080, i * 60 + 60), listOf(TextBlock(t, Box(0, i * 60, 1080, i * 60 + 60)))) }
            val r = g.analyze(groups, 1080, 2400)
            assertTrue(r.covers.isEmpty(), "[$s] covers=${r.covers.size}")
            assertFalse(r.fullScreen)
        }
    }

    @Test fun realExplicitStillCovered() {
        val g = TextGuard(scorer)
        val r = g.analyze(listOf(TextGroup(Box(0, 0, 1080, 400), listOf(TextBlock("افلام سكس جديدة", Box(0, 0, 1080, 400))))), 1080, 2400)
        assertEquals(1, r.covers.size)
    }
}
