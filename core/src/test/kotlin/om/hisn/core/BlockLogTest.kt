package om.hisn.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BlockLogTest {
    @Test fun recordAndExport() {
        val l = BlockLog(maxDomains = 3)
        l.record("Bad.Example.", 1000); l.record("bad.example", 2000); l.record("x,y", 3000)
        assertEquals(1, l.size())
        val e = l.entries()[0]
        assertEquals("bad.example", e.domain); assertEquals(2, e.count); assertEquals(1000, e.firstSeen); assertEquals(2000, e.lastSeen)
        l.record("a.test", 5000); l.record("b.test", 6000); l.record("c.test", 7000)
        assertEquals(3, l.size()); assertTrue(l.entries().none { it.domain == "bad.example" }) // الأقدم يطلع
        val copy = BlockLog(); copy.load(l.serialize() + "garbage line\n")
        assertEquals(l.entries(), copy.entries())
        val csv = copy.toCsv().lines()
        assertEquals("domain,count,first_seen_utc,last_seen_utc", csv[0])
        assertEquals("c.test,1,1970-01-01T00:00:07Z,1970-01-01T00:00:07Z", csv[1])
    }
}
