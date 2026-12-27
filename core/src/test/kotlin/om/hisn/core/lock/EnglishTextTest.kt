package om.hisn.core.lock

import om.hisn.core.ads.AdLists
import kotlin.test.*

/** نصوص النواة اللي تطلع للمستخدم لازم تكون بالعربي والإنجليزي. */
class EnglishTextTest {
    private val arabic = Regex("[\\u0600-\\u06FF]")

    @Test fun tamperKindsHaveBothLanguages() {
        for (k in TamperKind.entries) {
            assertTrue(k.ar.isNotBlank() && arabic.containsMatchIn(k.ar), "ar: ${k.name}")
            assertTrue(k.en.isNotBlank() && !arabic.containsMatchIn(k.en), "en: ${k.name}")
            assertEquals(k.ar, k.label(false)); assertEquals(k.en, k.label(true))
        }
    }

    @Test fun tamperReportFollowsLanguage() {
        val log = TamperLog()
        assertTrue(log.report(en = true) { "t" }.contains("Nothing yet"))
        assertTrue(log.report { "t" }.contains("ما فيه شي"))
        log.add(TamperKind.VPN_REVOKED, 1000L)
        val en = log.report(en = true) { "T$it" }
        assertTrue(en.contains("⚠ T1000 — Site blocking was turned off by the system"))
        assertFalse(arabic.containsMatchIn(en))
        assertTrue(log.report { "T$it" }.contains(TamperKind.VPN_REVOKED.ar))
    }

    @Test fun trustedMailInBothLanguages() {
        val en = TrustedMail.body("482915", "ABCD-1234", 48, en = true)
        assertTrue(en.contains("482915") && en.contains("ABCD-1234") && en.contains("48 hours"))
        assertFalse(arabic.containsMatchIn(en))
        assertFalse(arabic.containsMatchIn(TrustedMail.subject(en = true)))
        val ar = TrustedMail.body("482915", "ABCD-1234", 48)
        assertTrue(ar.contains("482915") && arabic.containsMatchIn(ar))
        assertTrue(arabic.containsMatchIn(TrustedMail.subject()))
    }

    @Test fun adListsHaveEnglish() {
        for (l in AdLists.ALL) {
            assertTrue(l.desc(true).isNotBlank() && !arabic.containsMatchIn(l.desc(true)), l.id)
            assertFalse(arabic.containsMatchIn(l.licenseText(true)), l.id)
            assertEquals(l.descAr, l.desc(false))
        }
    }
}
