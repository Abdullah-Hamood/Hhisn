package om.hisn.core.feed

/**
 * وش نعرف عن كل تطبيق: أسماء الأزرار (عربي وإنجليزي) اللي نضغطها.
 * تنقرأ من ملف نصي (assets/feed/apps.txt) عشان تنعدّل بدون تغيير الكود
 * (التطبيقات تغيّر أسماء أزرارها كل فترة).
 */
class AppProfile(
    val pkg: String,
    val name: String,
    /** زر «المزيد» (⋯) في المنشور. */
    val menu: LabelSet,
    val hide: LabelSet,
    val block: LabelSet,
    val blockConfirm: LabelSet,
    /** زر القائمة في صفحة الحساب (لو الحظر مو موجود في قائمة المنشور). */
    val profileMenu: LabelSet,
    val report: LabelSet,
    val reportReason: LabelSet,
    val reportSubmit: LabelSet,
    val reportDone: LabelSet,
    /** آخر جزء من viewId لاسم الناشر (مثل row_feed_photo_profile_name). */
    val authorIds: List<String>,
    val scroll: Boolean,
) {
    val canHide get() = !menu.isEmpty && !hide.isEmpty
    val canBlock get() = !block.isEmpty && (!menu.isEmpty || !profileMenu.isEmpty)
    val canReport get() = !menu.isEmpty && !report.isEmpty
}

class FeedProfiles(val version: String, private val map: Map<String, AppProfile>) {
    operator fun get(pkg: String?): AppProfile? = pkg?.let { map[it] }
    val packages: Set<String> get() = map.keys
    val size get() = map.size

    companion object {
        /**
         * الصيغة:
         * ```
         * #!version 2026-12-26
         * [com.instagram.android]
         * name = Instagram
         * menu = More options | المزيد
         * ```
         * القيم مفصولة بـ | . السطر اللي يبدأ بـ # تعليق.
         */
        fun parse(src: String): FeedProfiles {
            var version = ""
            val out = LinkedHashMap<String, AppProfile>()
            var pkg: String? = null
            var kv = HashMap<String, String>()
            fun flush() {
                val p = pkg ?: return
                fun l(k: String) = LabelSet(kv[k]?.split('|') ?: emptyList())
                out[p] = AppProfile(
                    pkg = p, name = kv["name"]?.trim() ?: p,
                    menu = l("menu"), hide = l("hide"), block = l("block"), blockConfirm = l("block_confirm"),
                    profileMenu = l("profile_menu"), report = l("report"), reportReason = l("report_reason"),
                    reportSubmit = l("report_submit"), reportDone = l("report_done"),
                    authorIds = kv["author_id"]?.split('|')?.map { it.trim() }?.filter { it.isNotEmpty() } ?: emptyList(),
                    scroll = kv["scroll"]?.trim() != "false",
                )
            }
            for (raw in src.lineSequence()) {
                val line = raw.trim()
                if (line.startsWith("#!version")) { version = line.removePrefix("#!version").trim(); continue }
                if (line.isEmpty() || line.startsWith("#")) continue
                if (line.startsWith("[") && line.endsWith("]")) {
                    flush(); pkg = line.substring(1, line.length - 1).trim(); kv = HashMap(); continue
                }
                val i = line.indexOf('=')
                if (i <= 0 || pkg == null) continue
                kv[line.substring(0, i).trim().lowercase()] = line.substring(i + 1)
            }
            flush()
            return FeedProfiles(version, out)
        }
    }
}
