package om.hisn.core

import kotlin.test.*

/** النقطة 3 و4: الاستثناءات المدمجة وسماح المستخدم تمر على القائمة، وتبقى بعد تحديث القائمة. */
class AllowTest {
    private fun policy(list: DomainSet, user: Set<String> = emptySet()) =
        DnsPolicy(blocklist = list, allow = BuiltinAllow.DOMAINS + user)

    private val oldList = DomainSet.of(listOf("unizwa.edu.om", "metrostate.edu", "badsite.com", "porn.example"))
    // «تحديث أسبوعي»: قائمة جديدة كلها (فيها نفس النطاقات + زيادات تحتها)
    private val newList = DomainSet.of(listOf("unizwa.edu.om", "www.unizwa.edu.om", "metrostate.edu", "badsite.com", "new-porn.example"))

    @Test fun builtinHasBoth() {
        assertTrue("unizwa.edu.om" in BuiltinAllow.DOMAINS)
        assertTrue("metrostate.edu" in BuiltinAllow.DOMAINS)
        assertEquals(34, BuiltinAllow.DOMAINS.size)
    }

    @Test fun reviewedUniversitiesAndGovAllowedPornLookingStayBlocked() {
        val keepBlocked = listOf("659.freepass.zzz.sci.edu", "pornpass2110.cid.edu", "jutiporn.ac.th",
            "namporn.ac.th", "sextelefon.edu.pl", "xnxx.ac", "erome.ac")
        val list = DomainSet.of(BuiltinAllow.DOMAINS + keepBlocked)
        val p = policy(list)
        for (d in BuiltinAllow.DOMAINS) assertEquals(Decision.Forward, p.decide(d), d)
        assertEquals(Decision.Forward, p.decide("www.handong.edu"))
        for (d in keepBlocked) assertEquals(Decision.Block(Decision.Reason.BLOCKLIST), p.decide(d), d)
        // كل الاستثناءات نطاقات صالحة ومو مكررة
        for (d in BuiltinAllow.DOMAINS) assertEquals(d, Domains.normalize(d))
    }

    @Test fun builtinPassesBeforeAndAfterUpdate() {
        for (list in listOf(oldList, newList)) {
            val p = policy(list)
            assertEquals(Decision.Forward, p.decide("unizwa.edu.om"))
            assertEquals(Decision.Forward, p.decide("www.unizwa.edu.om"))
            assertEquals(Decision.Forward, p.decide("portal.unizwa.edu.om."))
            assertEquals(Decision.Forward, p.decide("METROSTATE.EDU"))
            assertEquals(Decision.Forward, p.decide("library.metrostate.edu"))
            // الباقي محجوب عادي
            assertEquals(Decision.Block(Decision.Reason.BLOCKLIST), p.decide("badsite.com"))
            assertEquals(Decision.Block(Decision.Reason.BLOCKLIST), p.decide("www.badsite.com"))
        }
        assertEquals(Decision.Block(Decision.Reason.BLOCKLIST), policy(newList).decide("new-porn.example"))
    }

    @Test fun allowIsNotSuffixMatch() {
        // «evilunizwa.edu.om» مو تحت unizwa.edu.om
        val p = policy(DomainSet.of(listOf("evilunizwa.edu.om", "unizwa.edu.om.evil.com")))
        assertEquals(Decision.Block(Decision.Reason.BLOCKLIST), p.decide("evilunizwa.edu.om"))
        assertEquals(Decision.Block(Decision.Reason.BLOCKLIST), p.decide("unizwa.edu.om.evil.com"))
    }

    @Test fun userAllowPassesBlocklistOnly() {
        val p = DnsPolicy(blocklist = oldList, allow = setOf("badsite.com", "dns.google"), custom = setOf("myblock.net"))
        assertEquals(Decision.Forward, p.decide("badsite.com"))
        assertEquals(Decision.Forward, p.decide("m.badsite.com"))
        // السماح ما يفتح DNS المشفّر (عشان ما ينكسر الفلتر)
        assertEquals(Decision.Block(Decision.Reason.DOH), p.decide("dns.google"))
        assertEquals(Decision.Block(Decision.Reason.BLOCKLIST), p.decide("porn.example"))
    }

    @Test fun safeSearchStillAppliesWhenAllowed() {
        val p = DnsPolicy(blocklist = oldList, allow = setOf("google.com"))
        assertEquals(Decision.Rewrite("forcesafesearch.google.com"), p.decide("www.google.com"))
    }
}
