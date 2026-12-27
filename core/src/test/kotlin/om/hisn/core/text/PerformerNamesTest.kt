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
}
