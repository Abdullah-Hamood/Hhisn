package om.hisn.core.text

import om.hisn.core.vision.Sensitivity
import kotlin.test.*

/** أسماء الممثلات والممثلين: البحث بالاسم ينمسح، والمنشور اللي فيه اسم مميز ينغطى، والأسماء العادية ما تتأثر. */
class PerformerNamesTest {
    private val scorer get() = TextTest.scorer
    private fun search(t: String) = scorer.searchAction(t)
    private fun explicit(t: String) = scorer.score(t, Sensitivity.BALANCED).explicit

    @Test fun nameSearchesAreCleared() {
        for (q in listOf("Johnny Sins", "جوني سينز", "جوني سنز", "johnny sins videos", "Riley Reid", "ريلي ريد",
                "Lana Rhoades", "لانا رودس", "Mia Khalifa", "ميا خليفة", "Manuel Ferrara", "Rocco Siffredi",
                "Angela White", "انجيلا وايت", "Lisa Ann", "James Deen", "Eva Elfie", "ايفا الفي", "Yui Hatano"))
            assertEquals(SearchAction.CLEAR, search(q), q)
    }

    @Test fun handlesAndCompactForms() {
        assertEquals(SearchAction.CLEAR, search("johnnysins"))
        assertTrue(explicit("@johnnysins"))
        assertTrue(explicit("@miakhalifa"))
    }

    @Test fun postsMentioningDistinctNamesAreCovered() {
        assertTrue(explicit("New scene with Johnny Sins"))
        assertTrue(explicit("فيديو جديد لجوني سينز"))
        assertTrue(explicit("Riley Reid"))
    }

    @Test fun ordinaryNamesNeedContext() {
        // اسم ممكن يكون لشخص عادي: في المنشور يحتاج سياق إباحي
        assertFalse(explicit("Ryan Madison scored twice yesterday"))
        assertFalse(explicit("Angela White joined our team"))
        assertTrue(explicit("Angela White porn video"))
    }

    @Test fun commonFirstNamesAreNotTouched() {
        for (q in listOf("Johnny", "جوني", "Mia", "ميا", "Riley", "Lana", "Angela", "Eva", "Lisa", "James", "Peter",
                "Johnny Depp", "Mia Farrow", "Lana Del Rey", "Ryan Gosling", "James Dean", "Sunny day"))
            assertEquals(SearchAction.NONE, search(q), q)
        for (t in listOf("Johnny Depp new movie", "Lana Del Rey concert", "Autumn falls in the park", "Stormy Daniels testified"))
            assertFalse(explicit(t), t)
    }

    @Test fun sharedNamesOnlyWarn() {
        assertEquals(SearchAction.WARN, search("Sunny Leone"))
        assertEquals(SearchAction.WARN, search("Stormy Daniels"))
    }

    // ---------------- القائمة الكبيرة من Wikidata (names.txt) ----------------

    private val namesFile = listOf("../app/src/main/assets/text/names.txt", "app/src/main/assets/text/names.txt")
        .map { java.io.File(it) }.first { it.exists() }
    private val listsFile = listOf("../app/src/main/assets/text/lists.txt", "app/src/main/assets/text/lists.txt")
        .map { java.io.File(it) }.first { it.exists() }
    private val combined by lazy {
        ExplicitScorer(TextLists.parse(listsFile.readText() + "\n[names]\n" + namesFile.readText()))
    }

    @Test fun generatedFormatIsMerged() {
        val extra = "#!names test\nsearch\tZorbina Quellstrom ; زوربينا كويلستروم ; zorbinaq_official\nweak\tPlainer Shared Name\n"
        val sc = ExplicitScorer(TextLists.parse(listsFile.readText() + "\n[names]\n" + extra))
        assertEquals(SearchAction.CLEAR, sc.searchAction("Zorbina Quellstrom"))
        assertEquals(SearchAction.CLEAR, sc.searchAction("زوربينا كويلستروم"))
        assertEquals(SearchAction.WARN, sc.searchAction("Plainer Shared Name"))
        assertEquals(SearchAction.NONE, sc.searchAction("Zorbina"))
        assertFalse(sc.score("Zorbina Quellstrom joined the club", Sensitivity.BALANCED).explicit)
        assertTrue(sc.score("Zorbina Quellstrom porn", Sensitivity.BALANCED).explicit)
        // القائمة المكتوبة يدويًا تظل شغالة مع الكبيرة
        assertEquals(SearchAction.CLEAR, sc.searchAction("Johnny Sins"))
    }

    @Test fun generatedListIsSafe() {
        val lines = namesFile.readLines().takeWhile { it != "[famous]" }.filter { it.isNotBlank() && !it.startsWith("#") }
        for (l in lines) {
            val f = l.split('\t')
            assertEquals(2, f.size, l)
            assertTrue(f[0] == "search" || f[0] == "weak", l)  // القائمة التلقائية ما فيها «strong»
            for (form in f[1].split(';').map { it.trim() }) {
                val words = TextNorm.tokens(form)
                val isHandle = words.size == 1 && Regex("[a-z0-9_.]{8,30}").matches(form)
                assertTrue(words.size >= 2 || isHandle, "single word: $form")
            }
        }
        // الأسماء الأولى العادية ما تتأثر حتى مع القائمة الكبيرة
        for (q in listOf("Johnny", "Mia", "Riley", "Lana", "Angela", "Jessica", "Sarah", "محمد", "احمد", "فاطمه",
                "Johnny Depp", "Lana Del Rey", "weather today", "مطاعم في صحم"))
            assertEquals(SearchAction.NONE, combined.searchAction(q), q)
        assertEquals(SearchAction.CLEAR, combined.searchAction("Johnny Sins"))
    }
}
