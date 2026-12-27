package om.hisn.core

/**
 * يقرأ قوائم الحجب بأشكالها الشائعة:
 *  - hosts:      0.0.0.0 example.com
 *  - نطاق فقط:  example.com
 *  - AdBlock:    ||example.com^
 * ويتجاهل التعليقات (# و !) والأسطر الفاضية.
 */
object BlocklistParser {
    private val IGNORED = setOf("localhost", "localhost.localdomain", "local", "broadcasthost",
        "ip6-localhost", "ip6-loopback", "0.0.0.0", "127.0.0.1")

    fun parseLine(line: String): String? {
        var s = line.substringBefore('#').trim()
        if (s.isEmpty() || s.startsWith("!") || s.startsWith("[")) return null
        if (s.startsWith("||")) {
            s = s.removePrefix("||").substringBefore('^').substringBefore('$')
        } else {
            val parts = s.split(' ', '\t').filter { it.isNotEmpty() }
            s = when {
                parts.size >= 2 && looksLikeIp(parts[0]) -> parts[1]
                parts.size == 1 -> parts[0]
                else -> return null
            }
        }
        val d = Domains.normalize(s) ?: return null
        if (d in IGNORED || !d.contains('.') || looksLikeIp(d)) return null
        return d
    }

    fun parse(lines: Sequence<String>): Sequence<String> = lines.mapNotNull { parseLine(it) }

    private fun looksLikeIp(s: String): Boolean =
        s.contains(':') || s.all { it.isDigit() || it == '.' }
}
