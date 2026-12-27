package om.hisn.core

import kotlin.test.*

class DnsPolicyTest {
    private val policy = DnsPolicy(
        blocklist = DomainSet.of(listOf("badsite.com", "x.tumblr.com")),
        allow = setOf("good.badsite.com"),
        custom = setOf("myblock.net"),
    )

    @Test fun blocksListAndSubdomains() {
        assertEquals(Decision.Block(Decision.Reason.BLOCKLIST), policy.decide("www.badsite.com"))
        assertEquals(Decision.Block(Decision.Reason.BLOCKLIST), policy.decide("BADSITE.COM."))
        assertEquals(Decision.Block(Decision.Reason.BLOCKLIST), policy.decide("x.tumblr.com"))
        assertEquals(Decision.Forward, policy.decide("tumblr.com"))
        assertEquals(Decision.Forward, policy.decide("example.org"))
    }

    @Test fun allowlistWins() {
        assertEquals(Decision.Forward, policy.decide("good.badsite.com"))
        assertEquals(Decision.Forward, policy.decide("a.good.badsite.com"))
    }

    @Test fun customAndDoh() {
        assertEquals(Decision.Block(Decision.Reason.CUSTOM), policy.decide("cdn.myblock.net"))
        assertEquals(Decision.Block(Decision.Reason.DOH), policy.decide("dns.google"))
        assertEquals(Decision.Block(Decision.Reason.DOH), policy.decide("mozilla.cloudflare-dns.com"))
        assertEquals(Decision.Block(Decision.Reason.DOH), policy.decide("use-application-dns.net"))
    }

    @Test fun googleSafeSearch() {
        assertEquals(Decision.Rewrite("forcesafesearch.google.com"), policy.decide("www.google.com"))
        assertEquals(Decision.Rewrite("forcesafesearch.google.com"), policy.decide("google.com"))
        assertEquals(Decision.Rewrite("forcesafesearch.google.com"), policy.decide("www.google.com.om"))
        assertEquals(Decision.Rewrite("forcesafesearch.google.com"), policy.decide("www.google.co.uk"))
        // خدمات جوجل الثانية ما تتأثر
        assertEquals(Decision.Forward, policy.decide("mail.google.com"))
        assertEquals(Decision.Forward, policy.decide("accounts.google.com"))
        // الهدف نفسه يمر
        assertEquals(Decision.Forward, policy.decide("forcesafesearch.google.com"))
    }

    @Test fun youtubeAndBing() {
        for (h in listOf("www.youtube.com", "m.youtube.com", "youtubei.googleapis.com",
                         "youtube.googleapis.com", "www.youtube-nocookie.com"))
            assertEquals(Decision.Rewrite("restrict.youtube.com"), policy.decide(h), h)
        // جوجل توصي ما نلمس هذي
        for (h in listOf("youtube.com", "youtu.be", "s.ytimg.com", "googleapis.com", "i.ytimg.com"))
            assertEquals(Decision.Forward, policy.decide(h), h)
        assertEquals(Decision.Rewrite("strict.bing.com"), policy.decide("www.bing.com"))
    }

    @Test fun youtubeModerate() {
        val p = DnsPolicy(DomainSet.EMPTY, SafeSearch.rewrites(youtubeStrict = false))
        assertEquals(Decision.Rewrite("restrictmoderate.youtube.com"), p.decide("m.youtube.com"))
        val off = DnsPolicy(DomainSet.EMPTY, SafeSearch.rewrites(youtubeStrict = null))
        assertEquals(Decision.Forward, off.decide("m.youtube.com"))
    }

    @Test fun googleDomainCount() {
        assertTrue(SafeSearch.GOOGLE_DOMAINS.size > 180)
        assertTrue("google.com.om" in SafeSearch.GOOGLE_DOMAINS)
        assertTrue(SafeSearch.GOOGLE_DOMAINS.all { Domains.normalize(it) == it })
    }
}
