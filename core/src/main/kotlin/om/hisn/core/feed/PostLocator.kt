package om.hisn.core.feed

import om.hisn.core.text.TextGuard
import om.hisn.core.vision.Box

/** منشور لقيناه على الشاشة. key = بصمة ثابتة له (من اسم الناشر وأول نصه). */
class Post(val node: Snap, val list: Snap, val key: Long, val author: Author?)

/** الناشر. reliable = عرفناه من مكان مضمون (viewId أو @handle) مو تخمين. */
class Author(val handle: String, val node: Snap, val reliable: Boolean)

/** يلقى المنشور اللي فيه الكشف، وناشره، وزر «المزيد» فيه. */
object PostLocator {
    private val atHandle = Regex("^@[A-Za-z0-9_.]{1,30}$")
    private val timeLike = Regex("^(\\d+\\s*[a-zA-Z]{1,3}|منذ.*|\\d+.*(دقيقه|دقيقة|ساعه|ساعة|يوم|ايام|أيام|اسبوع|أسبوع).*)$")

    /** كل عناصر القوائم الظاهرة (منشورات محتملة) مع القائمة اللي هي فيها. */
    fun items(root: Snap): List<Pair<Snap, Snap>> {
        val out = ArrayList<Pair<Snap, Snap>>()
        for (n in root.walk()) if (n.isList) for (c in n.children) if (!c.box.isEmpty) out += c to n
        return out
    }

    /** المنشور اللي يغطي أكبر جزء من [hit] (أصغر واحد لو تساووا: عشان ما ناخذ قائمة متداخلة كاملة). */
    fun locate(root: Snap, hit: Box, profile: AppProfile?): Post? {
        var best: Pair<Snap, Snap>? = null
        var bestArea = 0L
        for ((item, list) in items(root)) {
            val a = item.box.intersect(hit).area
            if (a <= 0) continue
            val cur = best
            if (a > bestArea || (a == bestArea && cur != null && item.box.area < cur.first.box.area)) { best = item to list; bestArea = a }
        }
        val (item, list) = best ?: return null
        // لازم الكشف يكون جزء معقول من المنشور أو العكس (مو تلامس على الحافة)
        if (bestArea < 0.3 * minOf(hit.area, item.box.area)) return null
        return build(item, list, profile)
    }

    fun build(item: Snap, list: Snap, profile: AppProfile?): Post {
        val a = author(item, profile)
        return Post(item, list, keyOf(item, a), a)
    }

    fun keyOf(item: Snap, a: Author?): Long =
        TextGuard.hash((a?.handle ?: "") + "|" + item.allText(300))

    /** نلقى المنشور مرة ثانية بعد ما تغيّرت الشاشة (بالبصمة، أو بنفس الناشر). */
    fun refind(root: Snap, key: Long, handle: String?, profile: AppProfile?, near: Box? = null): Post? {
        var byAuthor: Post? = null
        for ((item, list) in items(root)) {
            val p = build(item, list, profile)
            if (p.key == key) return p
            if (handle != null && p.author?.handle == handle) {
                val cur = byAuthor
                if (cur == null || (near != null && dist(item.box, near) < dist(cur.node.box, near))) byAuthor = p
            }
        }
        return byAuthor
    }

    private fun dist(a: Box, b: Box) = kotlin.math.abs(a.centerY - b.centerY)

    fun author(item: Snap, profile: AppProfile?): Author? {
        val ids = profile?.authorIds ?: emptyList()
        if (ids.isNotEmpty()) for (n in item.walk()) {
            val id = n.viewId ?: continue
            if (ids.any { id == it || id.endsWith("/$it") }) {
                val t = (n.text ?: n.desc)?.trim().orEmpty()
                if (t.isNotEmpty()) return Author(clean(t), n, true)
            }
        }
        for (n in item.walk()) {
            val t = n.text?.trim() ?: continue
            if (atHandle.matches(t)) return Author(clean(t), n, true)
        }
        // تخمين: أول نص قصير ينضغط في أعلى المنشور
        val topLimit = item.box.top + maxOf(1, item.box.height / 4)
        val menu = profile?.menu
        for (n in item.walk()) {
            val t = n.text?.trim() ?: continue
            if (t.length !in 2..30 || t.contains('\n') || n.box.top > topLimit) continue
            if (n.clickTarget() == null || timeLike.matches(t)) continue
            if (menu != null && menu.matches(t)) continue
            return Author(clean(t), n, false)
        }
        return null
    }

    fun clean(h: String) = h.trim().removePrefix("@").lowercase()

    /** زر «المزيد» في المنشور (الأعلى أول). */
    fun menuButton(post: Snap, profile: AppProfile): Snap? =
        post.walk().filter { profile.menu.matches(it) }.mapNotNull { it.clickTarget() }
            .minByOrNull { it.box.top }

    /** أول زر على الشاشة يطابق الكلمات (من فوق لتحت). */
    fun find(root: Snap, labels: LabelSet, skip: Set<Snap> = emptySet()): Snap? =
        root.walk().filter { labels.matches(it) }.mapNotNull { it.clickTarget() }
            .filter { it !in skip }.minByOrNull { it.box.top }
}
