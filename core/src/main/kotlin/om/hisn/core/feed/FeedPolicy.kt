package om.hisn.core.feed

/** إعدادات «تنظيف الصفحة». الحظر التلقائي طافي افتراضيًا (شوف README). */
data class FeedSettings(
    val autoScroll: Boolean = true,
    val autoHide: Boolean = true,
    val autoBlock: Boolean = false,
    /** كم منشور إباحي مختلف من نفس الحساب قبل ما نحظره. */
    val blockAfter: Int = 2,
)

/** وش نسوي بالمنشور. */
data class FeedPlan(val hide: Boolean, val block: Boolean, val scroll: Boolean) {
    val any get() = hide || block || scroll
    companion object { val NONE = FeedPlan(false, false, false) }
}

/** كم منشور إباحي شفنا من كل حساب، ومين انحظر. */
class Strikes(private val maxAccounts: Int = 500) {
    private val seen = object : LinkedHashMap<String, MutableSet<Long>>(64, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, MutableSet<Long>>?) = size > maxAccounts
    }
    private val blocked = HashSet<String>()

    private fun id(pkg: String, handle: String) = "$pkg|$handle"

    /** يرجّع عدد المنشورات المختلفة من هالحساب. */
    fun add(pkg: String, handle: String, postKey: Long): Int {
        val s = seen.getOrPut(id(pkg, handle)) { HashSet() }
        if (s.size < 50) s += postKey
        return s.size
    }

    fun count(pkg: String, handle: String) = seen[id(pkg, handle)]?.size ?: 0
    fun isBlocked(pkg: String, handle: String) = id(pkg, handle) in blocked
    fun markBlocked(pkg: String, handle: String) { blocked += id(pkg, handle) }
    fun loadBlocked(ids: Collection<String>) { blocked += ids }
}

/**
 * يقرر لكل منشور إباحي: نضغط «غير مهتم»؟ نحظر الحساب؟ نسحب المنشور بعيد؟
 * - الحظر بدل «غير مهتم» (ما نسوي الاثنين: ضغطات أقل).
 * - السحب ما يتكرر على نفس المنشور أكثر من مرتين بـ10 ثواني، ولو الصفحة كلها إباحية
 *   (أكثر من [burstMax] سحبة بـ20 ثانية) نوقف السحب 30 ثانية ونخلي التغطية تكفي.
 */
class FeedPolicy(val throttle: Throttle, val strikes: Strikes = Strikes()) {
    var burstMax = 8
    private val scrollsByKey = HashMap<Long, ArrayDeque<Long>>()
    private val recentScrolls = ArrayDeque<Long>()
    private var scrollPausedUntil = 0L

    fun plan(s: FeedSettings, p: AppProfile, post: Post, now: Long): FeedPlan {
        val a = post.author
        var block = false
        if (s.autoBlock && p.canBlock && a != null && !strikes.isBlocked(p.pkg, a.handle)) {
            val n = strikes.add(p.pkg, a.handle, post.key)
            block = n >= maxOf(1, s.blockAfter) && throttle.allowed(ActionKind.BLOCK, p.pkg, now)
        } else if (a != null) strikes.add(p.pkg, a.handle, post.key)
        val hide = !block && s.autoHide && p.canHide && throttle.allowed(ActionKind.HIDE, p.pkg, now)
        val scroll = s.autoScroll && p.scroll && scrollAllowed(post.key, p.pkg, now)
        return FeedPlan(hide, block, scroll)
    }

    fun scrollAllowed(key: Long, pkg: String, now: Long): Boolean {
        if (now < scrollPausedUntil) return false
        val q = scrollsByKey[key]
        if (q != null) { while (q.isNotEmpty() && now - q.first() > 10_000) q.removeFirst(); if (q.size >= 2) return false }
        while (recentScrolls.isNotEmpty() && now - recentScrolls.first() > 20_000) recentScrolls.removeFirst()
        if (recentScrolls.size >= burstMax) { scrollPausedUntil = now + 30_000; recentScrolls.clear(); return false }
        return throttle.allowed(ActionKind.SCROLL, pkg, now)
    }

    fun scrolled(key: Long, now: Long) {
        scrollsByKey.getOrPut(key) { ArrayDeque() }.addLast(now)
        if (scrollsByKey.size > 200) scrollsByKey.keys.take(100).toList().forEach { scrollsByKey.remove(it) }
        recentScrolls.addLast(now)
        throttle.record(ActionKind.SCROLL, now)
    }
}
