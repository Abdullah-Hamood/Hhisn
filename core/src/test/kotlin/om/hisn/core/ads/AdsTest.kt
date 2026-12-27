package om.hisn.core.ads

import om.hisn.core.Decision
import om.hisn.core.DnsPolicy
import om.hisn.core.DomainSet
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.GZIPInputStream
import kotlin.test.*

class AdsTest {
    private fun rule(s: String) = AdRules.parseLine(s)
    private fun block(d: String) = AdRules.Rule(d, AdRules.Kind.BLOCK)
    private fun allow(d: String) = AdRules.Rule(d, AdRules.Kind.ALLOW)

    @Test fun parsesAdblockHostsAndCompact() {
        assertEquals(block("ads.example.com"), rule("||ads.example.com^"))
        assertEquals(block("ads.example.com"), rule("||Ads.Example.com^|"))
        assertEquals(block("ads.example.com"), rule("||ads.example.com^\$important"))
        assertEquals(block("bbelements.com"), rule(".bbelements.com^"))
        assertEquals(block("direct-specific.com"), rule("||direct-specific.com"))
        assertEquals(allow("ok.example.com"), rule("@@||ok.example.com^"))
        assertEquals(allow("ok.example.com"), rule("@@ok.example.com"))
        assertEquals(block("ads.example.com"), rule("0.0.0.0 ads.example.com"))
        assertEquals(block("ads.example.com"), rule("127.0.0.1  ads.example.com # تعليق"))
        assertEquals(block("ads.example.com"), rule("ads.example.com"))
        assertEquals(AdRules.Rule("x.com", AdRules.Kind.BADFILTER), rule("||x.com^\$badfilter"))
    }

    @Test fun skipsWhatDnsCannotDoSafely() {
        for (s in listOf("! comment", "# comment", "[Adblock Plus 2.0]", "",
                "/^139\\.45\\.197\\.2(4[0-9]|5[0-4]):/", "@@/\\.(gif|png)#/",
                "||ads.livetv*.me^", "||fxhpaoxqyajvmdg.", "|https://ads.example.com/banner",
                "||example.com/ads/^", "example.com##.banner", "example.com#@#.ad",
                "||tracker.com^\$third-party", "||tracker.com^\$denyallow=a.com", "||tracker.com^\$client=1.2.3.4",
                "0.0.0.0 localhost", "127.0.0.1 0.0.0.0", "||com^", "||1.2.3.4^"))
            assertNull(rule(s), s)
    }

    @Test fun buildAppliesBadfilterAndKeepsExceptions() {
        val rs = AdRules.build(sequenceOf("||a.com^", "||b.com^", "||b.com^\$badfilter", "@@||ok.a.com^", "||a.com^"))
        assertTrue(rs.block.containsExact("a.com"))
        assertFalse(rs.block.containsExact("b.com"))
        assertEquals(1, rs.block.size)
        assertTrue(rs.allow.containsExact("ok.a.com"))
        assertEquals(listOf("a.com", "@@ok.a.com"),
            AdRules.compact(sequenceOf("||a.com^", "||b.com^", "||b.com^\$badfilter", "@@||ok.a.com^", "||a.com^")))
    }

    @Test fun compactRoundTripsToSameSet() {
        val raw = listOf("||z.com^", "0.0.0.0 y.net", "@@||ok.z.com^", "||w.org^\$important")
        val direct = AdRules.build(raw.asSequence())
        val viaCompact = AdRules.build(AdRules.compact(raw.asSequence()).asSequence())
        for (d in listOf("z.com", "y.net", "w.org")) assertEquals(direct.block.containsExact(d), viaCompact.block.containsExact(d))
        assertTrue(viaCompact.allow.containsExact("ok.z.com"))
        assertEquals(direct.block.size, viaCompact.block.size)
    }

    @Test fun ruleSetSerializes() {
        val rs = AdRules.build(sequenceOf("||a.com^", "||b.com^", "@@||x.a.com^"))
        val out = ByteArrayOutputStream(); rs.writeTo(out)
        val back = AdRuleSet.readFrom(ByteArrayInputStream(out.toByteArray()))
        assertEquals(2, back.block.size); assertEquals(1, back.allow.size)
        assertTrue(back.block.containsExact("b.com")); assertTrue(back.allow.containsExact("x.a.com"))
        assertFailsWith<IllegalArgumentException> { AdRuleSet.readFrom(ByteArrayInputStream(ByteArray(16))) }
    }

    @Test fun unionAndMinus() {
        val a = DomainSet.of(listOf("a.com", "b.com", "c.com"))
        val b = DomainSet.of(listOf("c.com", "d.com"))
        val u = a.union(b)
        assertEquals(4, u.size)
        for (d in listOf("a.com", "b.com", "c.com", "d.com")) assertTrue(u.containsExact(d))
        val m = u.minus(DomainSet.of(listOf("a.com", "zzz.com")))
        assertEquals(3, m.size); assertFalse(m.containsExact("a.com"))
        assertSame(a, a.union(DomainSet.EMPTY))
        assertEquals(4, DomainSet.unionAll(listOf(a, b, DomainSet.EMPTY)).size)
    }

    private val porn = DomainSet.of(listOf("badsite.com"))
    private val adsRules = AdRules.build(sequenceOf("||doubleclick.net^", "||ads.shop.com^", "||badsite.com^",
        "@@||safe.doubleclick.net^"))

    private fun policy(adsOn: Boolean, user: Set<String> = emptySet()) = DnsPolicy(
        blocklist = porn,
        ads = if (adsOn) adsRules.block else DomainSet.EMPTY,
        adsAllow = if (adsOn) adsRules.allow else DomainSet.EMPTY,
        adsUserAllow = user,
    )

    @Test fun adsIsItsOwnCategoryAndToggle() {
        val on = policy(true)
        assertTrue(on.adsActive)
        assertEquals(Decision.Block(Decision.Reason.ADS), on.decide("doubleclick.net"))
        assertEquals(Decision.Block(Decision.Reason.ADS), on.decide("stats.g.doubleclick.net"))
        assertEquals(Decision.Block(Decision.Reason.ADS), on.decide("ads.shop.com"))
        assertEquals(Decision.Forward, on.decide("shop.com"))
        // إباحي في القائمتين: يبقى سببه الإباحي (يدخل سجل البلاغ)
        assertEquals(Decision.Block(Decision.Reason.BLOCKLIST), on.decide("www.badsite.com"))
        val off = policy(false)
        assertFalse(off.adsActive)
        assertEquals(Decision.Forward, off.decide("doubleclick.net"))
        assertEquals(Decision.Block(Decision.Reason.BLOCKLIST), off.decide("badsite.com"))
        // البحث الآمن ما يتأثر
        assertEquals(Decision.Rewrite("forcesafesearch.google.com"), on.decide("www.google.com"))
    }

    @Test fun exceptionsOpenAdsOnlyNeverPorn() {
        val p = policy(true, user = setOf("shop.com", "badsite.com"))
        assertEquals(Decision.Forward, p.decide("safe.doubleclick.net"))
        assertEquals(Decision.Forward, p.decide("a.safe.doubleclick.net"))
        assertEquals(Decision.Forward, p.decide("ads.shop.com")) // سماح المستخدم للأب
        // سماح الإعلانات ما يفتح موقع إباحي
        assertEquals(Decision.Block(Decision.Reason.BLOCKLIST), p.decide("badsite.com"))
    }

    @Test fun recentBlocked() {
        val r = RecentBlocked(3)
        r.add("a.com", 1); r.add("b.com", 2); r.add("a.com", 3); r.add("c.com", 4); r.add("d.com", 5)
        assertEquals(listOf("d.com", "c.com", "a.com"), r.snapshot().map { it.first })
        r.remove("c.com"); assertEquals(2, r.size)
    }

    @Test fun registry() {
        assertEquals(setOf("adguard_dns", "adaway"), AdLists.DEFAULT_IDS)
        // كل قائمة مضمّنة رخصتها مؤكدة، وغير المؤكدة ما تنضمّن
        for (l in AdLists.ALL) if (l.bundledAsset != null) assertTrue(l.licenseConfirmed, l.id)
        for (l in AdLists.ALL) assertTrue(l.updateUrl.startsWith("https://"), l.id)
        assertEquals(AdLists.ADAWAY, AdLists.byId("adaway")); assertNull(AdLists.byId("x"))
    }

    /** يشتغل بس لو القوائم المضمّنة موجودة (app/src/main/assets/ads/). */
    @Test fun bundledAdLists() {
        val dir = listOf(File("../app/src/main/assets/ads"), File("app/src/main/assets/ads")).firstOrNull { it.isDirectory } ?: return
        val porn = listOf(File("../app/src/main/assets/blocklist.txt.gz"), File("app/src/main/assets/blocklist.txt.gz"))
            .firstOrNull { it.exists() }
        val t0 = System.nanoTime()
        val sets = AdLists.ALL.mapNotNull { l -> l.bundledAsset?.let { File(dir, it) }?.takeIf { it.exists() }?.let { f ->
            GZIPInputStream(f.inputStream()).bufferedReader().useLines { AdRules.build(it) }.also {
                println("${l.id}: ${it.block.size} نطاق، ${it.allow.size} استثناء")
                assertTrue(it.block.size >= l.minValid, l.id)
            }
        } }
        val all = sets.reduce { a, b -> a.union(b) }
        println("الإعلانات مجموع (بدون تكرار): ${all.block.size}، وقت ${(System.nanoTime() - t0) / 1_000_000}ms")
        val pornSet = porn?.let { f -> GZIPInputStream(f.inputStream()).bufferedReader().useLines {
            DomainSet.fromSequence(om.hisn.core.BlocklistParser.parse(it)) } } ?: DomainSet.EMPTY
        val p = DnsPolicy(pornSet, ads = all.block, adsAllow = all.allow)
        // مواقع وخدمات لازم تشتغل والإعلانات مشغّلة
        for (d in listOf("google.com", "www.youtube.com", "youtube.com", "i.ytimg.com", "googlevideo.com",
                "instagram.com", "i.instagram.com", "cdninstagram.com", "x.com", "api.x.com", "twitter.com",
                "whatsapp.com", "web.whatsapp.com", "snapchat.com", "github.com", "wikipedia.org",
                "gov.om", "omantel.om", "play.google.com", "apple.com", "microsoft.com", "amazon.com",
                "fonts.googleapis.com", "accounts.google.com", "mail.google.com", "cloudflare.com"))
            assertFalse(p.decide(d) is Decision.Block, d)
        // إعلانات معروفة لازم تنحجب
        for (d in listOf("doubleclick.net", "googleadservices.com", "ad.doubleclick.net"))
            assertEquals(Decision.Block(Decision.Reason.ADS), p.decide(d), d)
        val t1 = System.nanoTime()
        repeat(100_000) { p.decide("cdn$it.example.com") }
        println("100k قرار مع الإعلانات: ${(System.nanoTime() - t1) / 1_000_000}ms")
    }
}
