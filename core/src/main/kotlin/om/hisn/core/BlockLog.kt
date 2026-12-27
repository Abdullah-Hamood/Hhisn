package om.hisn.core

/**
 * سجل محلي للنطاقات الإباحية اللي انحجبت (على الجهاز بس).
 * الهدف: المستخدم يصدّره بنفسه لو حب يرفع بلاغ. ما يرسل شي لأي جهة.
 */
class BlockLog(private val maxDomains: Int = 5000) {
    data class Entry(val domain: String, var count: Long, val firstSeen: Long, var lastSeen: Long)

    private val map = LinkedHashMap<String, Entry>()

    @Synchronized fun record(domain: String, now: Long) {
        val d = Domains.normalize(domain) ?: return
        val e = map[d]
        if (e != null) { e.count++; e.lastSeen = now } else {
            if (map.size >= maxDomains) {
                val oldest = map.values.minByOrNull { it.lastSeen }!!
                map.remove(oldest.domain)
            }
            map[d] = Entry(d, 1, now, now)
        }
    }

    @Synchronized fun size() = map.size
    @Synchronized fun clear() = map.clear()
    @Synchronized fun entries(): List<Entry> = map.values.map { it.copy() }.sortedByDescending { it.lastSeen }

    /** حفظ داخلي: سطر لكل نطاق، مفصول بتاب. */
    @Synchronized fun serialize(): String = buildString {
        for (e in map.values) append(e.domain).append('\t').append(e.count).append('\t')
            .append(e.firstSeen).append('\t').append(e.lastSeen).append('\n')
    }

    @Synchronized fun load(text: String) {
        map.clear()
        for (line in text.lineSequence()) {
            val p = line.split('\t')
            if (p.size != 4) continue
            val d = Domains.normalize(p[0]) ?: continue
            val c = p[1].toLongOrNull() ?: continue
            val f = p[2].toLongOrNull() ?: continue
            val l = p[3].toLongOrNull() ?: continue
            map[d] = Entry(d, c, f, l)
        }
    }

    /** ملف CSV للتصدير (وقت UTC بصيغة ISO). */
    fun toCsv(): String = buildString {
        append("domain,count,first_seen_utc,last_seen_utc\n")
        for (e in entries()) append(e.domain).append(',').append(e.count).append(',')
            .append(java.time.Instant.ofEpochMilli(e.firstSeen)).append(',')
            .append(java.time.Instant.ofEpochMilli(e.lastSeen)).append('\n')
    }
}
