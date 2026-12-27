package om.hisn.core

import java.io.File
import java.util.zip.GZIPInputStream
import kotlin.test.*

/** يشتغل بس لو ملف القائمة المضمّنة موجود (app/src/main/assets/blocklist.txt.gz). */
class RealListTest {
    @Test fun bundledList() {
        val f = listOf(File("../app/src/main/assets/blocklist.txt.gz"), File("app/src/main/assets/blocklist.txt.gz"))
            .firstOrNull { it.exists() } ?: return
        val t0 = System.nanoTime()
        val set = GZIPInputStream(f.inputStream()).bufferedReader().useLines {
            DomainSet.fromSequence(BlocklistParser.parse(it))
        }
        val ms = (System.nanoTime() - t0) / 1_000_000
        println("القائمة: ${set.size} نطاق، وقت التحميل ${ms}ms")
        assertTrue(set.size > 500_000)
        val p = DnsPolicy(set)
        // مواقع عامة لازم ما تنحجب
        for (d in listOf("google.com", "youtube.com", "instagram.com", "x.com", "twitter.com", "snapchat.com",
                         "whatsapp.com", "tumblr.com", "reddit.com", "wikipedia.org", "github.com",
                         "gov.om", "omantel.om", "i.ytimg.com", "googlevideo.com", "cdninstagram.com"))
            assertFalse(p.decide(d) is Decision.Block, d)
        // عينة لازم تنحجب
        assertEquals(Decision.Block(Decision.Reason.BLOCKLIST), p.decide("www.0-sex.dk"))
        val t1 = System.nanoTime()
        repeat(100_000) { p.decide("cdn$it.example.com") }
        println("100k قرار: ${(System.nanoTime() - t1) / 1_000_000}ms")
    }
}
