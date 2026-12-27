package om.hisn.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.test.*

class DomainSetTest {
    @Test fun normalize() {
        assertEquals("example.com", Domains.normalize(" Example.COM. "))
        assertEquals("example.com", Domains.normalize("*.example.com"))
        assertNull(Domains.normalize("bad domain.com"))
        assertNull(Domains.normalize("a..b"))
        assertNull(Domains.normalize(""))
        assertNull(Domains.normalize("مثال.com"))
    }

    @Test fun parentsChain() {
        assertEquals(listOf("a.b.example.com", "b.example.com", "example.com", "com"),
            Domains.selfAndParents("a.b.example.com").toList())
    }

    @Test fun matchesSelfAndSubdomainsOnly() {
        val s = DomainSet.of(listOf("badsite.com", "x.free.fr", "BadSite.com"))
        assertEquals(2, s.size) // المكرر انحذف
        assertTrue(s.matches("badsite.com"))
        assertTrue(s.matches("www.badsite.com"))
        assertTrue(s.matches("a.b.badsite.com"))
        assertTrue(s.matches("x.free.fr"))
        assertFalse(s.matches("free.fr"))           // الأب ما ينحجب بسبب ابنه
        assertFalse(s.matches("y.free.fr"))
        assertFalse(s.matches("notbadsite.com"))    // لاحقة نصية بدون نقطة ما تحسب
        assertFalse(s.matches("badsite.com.evil.org"))
    }

    @Test fun roundTrip() {
        val s = DomainSet.of((1..5000).map { "site$it.example" })
        val out = ByteArrayOutputStream(); s.writeTo(out)
        val r = DomainSet.readFrom(ByteArrayInputStream(out.toByteArray()))
        assertEquals(5000, r.size)
        assertTrue(r.matches("www.site4999.example"))
        assertFalse(r.matches("site5001.example"))
    }

    @Test fun corruptFileRejected() {
        assertFails { DomainSet.readFrom(ByteArrayInputStream(byteArrayOf(1, 2, 3, 4, 0, 0, 0, 0))) }
    }

    @Test fun parser() {
        assertEquals("a.com", BlocklistParser.parseLine("0.0.0.0 a.com"))
        assertEquals("a.com", BlocklistParser.parseLine("127.0.0.1\ta.com # تعليق"))
        assertEquals("b.com", BlocklistParser.parseLine("b.com"))
        assertEquals("c.com", BlocklistParser.parseLine("||c.com^"))
        assertEquals("d.com", BlocklistParser.parseLine("||d.com^\$important"))
        assertNull(BlocklistParser.parseLine("# comment"))
        assertNull(BlocklistParser.parseLine("! adblock comment"))
        assertNull(BlocklistParser.parseLine("0.0.0.0 0.0.0.0"))
        assertNull(BlocklistParser.parseLine("127.0.0.1 localhost"))
        assertNull(BlocklistParser.parseLine("::1 ip6-localhost"))
        assertNull(BlocklistParser.parseLine("com"))
        assertNull(BlocklistParser.parseLine("   "))
    }
}
