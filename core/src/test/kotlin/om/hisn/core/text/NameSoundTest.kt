package om.hisn.core.text

import om.hisn.core.vision.Sensitivity
import kotlin.test.*

/** مطابقة الأسماء العربية بالنطق. نفس القيم في tools/names/test_namesound.py (لازم بايثون وكوتلن يطلعون نفس الشي). */
class NameSoundTest {
    private fun key(s: String) = NameSound.key(TextNorm.tokens(s))

    @Test fun sameAsPython() {
        val cases = mapOf("Lana Rhoades" to "LN RDS", "لانا رودس" to "LN RDS", "Johnny Sins" to "JN SNS", "جوني سينز" to "JN SNS",
            "Adriana Chechik" to "DRN XK", "ادريانا تشيشيك" to "DRN XK", "James Dean" to "JMS DN", "جيمس دين" to "JMS DN",
            "Melody Marks" to "MLD MRKS", "ميلودي ماركس" to "MLD MRKS", "Angela White" to "NJL WT", "Alexis Texas" to "LKS TKS")
        for ((n, k) in cases) assertEquals(k, key(n), n)
    }

    private val sc by lazy {
        val f = listOf("../app/src/main/assets/text/lists.txt", "app/src/main/assets/text/lists.txt").map { java.io.File(it) }.first { it.exists() }
        ExplicitScorer(TextLists.parse(f.readText() + "\n[names]\nsearch\tMelody Marks\nsearch\tJames Deen\n[famous]\nJames Dean\n"))
    }

    @Test fun arabicSpellingsOfLatinNames() {
        for (q in listOf("ميلودي ماركس", "لانا رودز", "لانا رهودز", "جوني سنس", "كيندرا لاست", "ادريانا شيشك"))
            assertEquals(SearchAction.CLEAR, sc.searchAction(q), q)
    }

    @Test fun misspellingInCuratedList() {
        assertEquals(SearchAction.CLEAR, sc.searchAction("انجلينا وايت"))
    }

    @Test fun famousSoundAlikeNotCleared() {
        assertEquals(SearchAction.NONE, sc.searchAction("جيمس دين"))
        assertEquals(SearchAction.CLEAR, sc.searchAction("James Deen"))
    }

    @Test fun ordinaryArabicNotCleared() {
        for (q in listOf("جوني", "ميا", "محمد علي", "مطاعم صحم", "افضل مطعم", "اسعار الذهب اليوم", "مباراة النصر", "طريقة عمل الكيك",
                "سعر الدولار", "وظائف مسقط", "مدرسة صحم", "عبدالله البادي", "جامعة التقنية", "Lana", "lana rodez"))
            assertEquals(SearchAction.NONE, sc.searchAction(q), q)
        // في المنشورات (مو البحث) النطق ما يحسب
        assertFalse(sc.score("ميلودي ماركز في المطعم", Sensitivity.BALANCED).explicit)
        assertEquals(SearchAction.CLEAR, sc.searchAction("ميلودي ماركز"))
    }
}
