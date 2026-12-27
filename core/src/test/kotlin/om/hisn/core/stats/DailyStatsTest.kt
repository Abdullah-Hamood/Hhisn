package om.hisn.core.stats

import kotlin.test.Test
import kotlin.test.assertEquals

class DailyStatsTest {
    @Test fun countsPerKindAndResetsOnNewDay() {
        val s = DailyStats()
        s.add(StatKind.SITES, 3, "2026-12-26")
        s.add(StatKind.ADS, 10, "2026-12-26")
        s.add(StatKind.IMAGES, 1, "2026-12-26")
        assertEquals(3, s.get(StatKind.SITES, "2026-12-26"))
        assertEquals(10, s.get(StatKind.ADS, "2026-12-26"))
        // يوم جديد بدون أي حجب: يظهر صفر
        assertEquals(0, s.get(StatKind.SITES, "2026-12-27"))
        s.add(StatKind.SITES, 2, "2026-12-27")
        assertEquals(2, s.get(StatKind.SITES, "2026-12-27"))
        assertEquals(0, s.get(StatKind.ADS, "2026-12-27"))
    }

    @Test fun ignoresNonPositive() {
        val s = DailyStats()
        s.add(StatKind.SITES, 0, "d"); s.add(StatKind.SITES, -4, "d")
        assertEquals(0, s.get(StatKind.SITES, "d"))
    }

    @Test fun roundTripAndBadInput() {
        val s = DailyStats()
        s.add(StatKind.SITES, 42, "2026-12-26"); s.add(StatKind.IMAGES, 18, "2026-12-26"); s.add(StatKind.ADS, 67, "2026-12-26")
        val back = DailyStats.parse(s.serialize())
        assertEquals(42, back.get(StatKind.SITES, "2026-12-26"))
        assertEquals(18, back.get(StatKind.IMAGES, "2026-12-26"))
        assertEquals(67, back.get(StatKind.ADS, "2026-12-26"))
        for (bad in listOf(null, "", "x", "2026-12-26|1|2", "2026-12-26|1|z|3", "|1|2|3", "d|1|-2|3"))
            assertEquals(0, DailyStats.parse(bad).get(StatKind.SITES, "2026-12-26"))
    }
}
