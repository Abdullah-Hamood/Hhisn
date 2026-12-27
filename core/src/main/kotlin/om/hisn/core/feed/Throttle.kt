package om.hisn.core.feed

/** أنواع الضغطات الآلية. */
enum class ActionKind { SCROLL, HIDE, BLOCK, REPORT }

/** حدود نوع واحد: أقل فاصل، وأقصى عدد بالساعة واليوم. */
data class RateRule(val minGapMs: Long, val perHour: Int, val perDay: Int)

/**
 * يخلّي الضغطات الآلية بسرعة إنسان عادي، عشان انستقرام واكس وغيرهم ما يحسبونها «بوت»
 * ويقيّدون حساب المستخدم. كمان:
 * - لو التطبيق طلّع تحذير («حاول لاحقًا»…) نوقف كل الضغطات في هالتطبيق [limitPauseMs].
 * - لو نفس الإجراء فشل [maxFailStreak] مرات ورا بعض (غالبًا أسماء الأزرار تغيّرت) نوقفه [failPauseMs].
 * السحب (تخطّي المنشور) ما ينوقف بالتحذيرات لأنه حركة عادية مو ضغطة على زر.
 */
class Throttle(
    val rules: Map<ActionKind, RateRule> = DEFAULT_RULES,
    val limitPauseMs: Long = 24 * HOUR,
    val failPauseMs: Long = 6 * HOUR,
    val maxFailStreak: Int = 3,
) {
    private val events = HashMap<ActionKind, ArrayDeque<Long>>()
    private val pausedUntil = HashMap<String, Long>()          // pkg
    private val kindPausedUntil = HashMap<String, Long>()      // pkg|kind
    private val failStreak = HashMap<String, Int>()            // pkg|kind

    private fun k(pkg: String, kind: ActionKind) = "$pkg|${kind.name}"

    fun allowed(kind: ActionKind, pkg: String, now: Long): Boolean {
        if (kind != ActionKind.SCROLL && kind != ActionKind.REPORT && (pausedUntil[pkg] ?: 0) > now) return false
        if ((kindPausedUntil[k(pkg, kind)] ?: 0) > now) return false
        val r = rules[kind] ?: return true
        val q = events[kind] ?: return true
        trim(q, now)
        val last = q.lastOrNull()
        if (last != null && now - last < r.minGapMs) return false
        if (q.count { now - it < HOUR } >= r.perHour) return false
        if (q.size >= r.perDay) return false
        return true
    }

    /** نسجّل الإجراء لحظة ما نبدأه (حتى لو فشل، الضغطات صارت). */
    fun record(kind: ActionKind, now: Long) {
        val q = events.getOrPut(kind) { ArrayDeque() }
        q.addLast(now); trim(q, now)
    }

    fun success(kind: ActionKind, pkg: String) { failStreak.remove(k(pkg, kind)) }

    fun failure(kind: ActionKind, pkg: String, now: Long) {
        val key = k(pkg, kind)
        val n = (failStreak[key] ?: 0) + 1
        if (n >= maxFailStreak) { kindPausedUntil[key] = now + failPauseMs; failStreak.remove(key) }
        else failStreak[key] = n
    }

    /** التطبيق حذّر من كثرة الإجراءات. */
    fun limitWarning(pkg: String, now: Long) { pausedUntil[pkg] = now + limitPauseMs }

    fun pausedUntil(pkg: String): Long = pausedUntil[pkg] ?: 0
    fun countToday(kind: ActionKind, now: Long): Int = events[kind]?.also { trim(it, now) }?.size ?: 0

    private fun trim(q: ArrayDeque<Long>, now: Long) { while (q.isNotEmpty() && now - q.first() >= DAY) q.removeFirst() }

    /** نحفظ الحالة (أوقات بس، بدون أسماء حسابات) عشان ما تنمسح الحدود لو الخدمة رجعت اشتغلت. */
    fun serialize(): String = buildString {
        for ((kind, q) in events) append("e ").append(kind.name).append(' ').append(q.joinToString(",")).append('\n')
        for ((p, t) in pausedUntil) append("p ").append(p).append(' ').append(t).append('\n')
        for ((p, t) in kindPausedUntil) append("k ").append(p).append(' ').append(t).append('\n')
    }

    fun load(s: String?, now: Long) {
        if (s.isNullOrBlank()) return
        for (line in s.lineSequence()) {
            val parts = line.trim().split(' ')
            if (parts.size != 3) continue
            try {
                when (parts[0]) {
                    "e" -> {
                        val kind = ActionKind.valueOf(parts[1])
                        val q = ArrayDeque(parts[2].split(',').filter { it.isNotEmpty() }.map { it.toLong() }.filter { it <= now }.sorted())
                        trim(q, now); events[kind] = q
                    }
                    "p" -> parts[2].toLong().takeIf { it > now }?.let { pausedUntil[parts[1]] = it }
                    "k" -> parts[2].toLong().takeIf { it > now }?.let { kindPausedUntil[parts[1]] = it }
                }
            } catch (_: Exception) {}
        }
    }

    companion object {
        const val HOUR = 3_600_000L
        const val DAY = 24 * HOUR
        /** محافظة عمدًا: الحظر 4 بالساعة و12 باليوم كحد أقصى. */
        val DEFAULT_RULES = mapOf(
            ActionKind.SCROLL to RateRule(minGapMs = 1_200, perHour = 600, perDay = 5_000),
            ActionKind.HIDE to RateRule(minGapMs = 15_000, perHour = 10, perDay = 40),
            ActionKind.BLOCK to RateRule(minGapMs = 60_000, perHour = 4, perDay = 12),
            ActionKind.REPORT to RateRule(minGapMs = 5_000, perHour = 20, perDay = 60),
        )
    }
}

/** تحذيرات التطبيقات لما تقيّد الإجراءات (عربي وإنجليزي). أي وحدة منها = نوقف. */
object LimitWarning {
    private val phrases = listOf(
        "try again later", "action blocked", "we restrict certain activity", "temporarily blocked",
        "you're temporarily", "rate limit", "too many requests", "slow down", "unusual activity",
        "we limit how often", "suspicious activity", "you can't do this right now",
        "حاول مره اخري لاحقا", "حاول مره اخرى لاحقا", "حاول لاحقا", "تم حظر الاجراء", "تم حظر هذا الاجراء",
        "نقيد بعض الانشطه", "تم تقييد", "نشاط غير معتاد", "نشاط مريب", "لا يمكنك القيام بذلك الان", "طلبات كثيره",
    ).map { LabelSet.norm(it) }

    fun matches(s: String?): Boolean {
        if (s.isNullOrBlank()) return false
        val n = LabelSet.norm(s).replace('’', '\'')
        return phrases.any { n.contains(it) }
    }

    fun onScreen(root: Snap): Boolean = root.walk().any { n -> n.labels.any { matches(it) } }
}
