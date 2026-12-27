package om.hisn.core.feed

import om.hisn.core.vision.Box

/**
 * تطبيق خلاصة وهمي للاختبار (يشبه انستقرام/اكس): منشورات تحت بعض، كل منشور فيه اسم الناشر
 * وزر «المزيد» والنص. الضغط يفتح قوائم، والرجوع يسكّرها، والسحب يحرّك الخلاصة.
 */
class FakeApp(
    val pkg: String = "com.instagram.android",
    val posts: List<Pair<String, String>>, // (ناشر، نص)
    val postH: Int = 600,
    val screenW: Int = 1080,
    val screenH: Int = 2000,
    val listTop: Int = 200,
    /** قائمة المنشور فيها «حظر»؟ (انستقرام غالبًا لا: من صفحة الحساب). */
    val blockInPostMenu: Boolean = false,
    val atHandles: Boolean = false,
    val hideLabel: String = "Not interested",
    val reportReasonLabel: String = "Nudity or sexual activity",
) : FeedHost {
    var time = 1_000_000L
    var offset = 0
    var sheet: String? = null       // post_menu / block_confirm / profile_menu / report_reason / report_submit / report_done / warning
    var sheetPost = -1
    var profileOf: String? = null
    var warnOnMenu = false
    val log = ArrayList<String>()
    val hidden = HashSet<Int>()
    val blocked = HashSet<String>()
    var reports = 0
    var backs = 0
    var swipes = ArrayList<Swipe>()
    var busy = false

    val listBox get() = Box(0, listTop, screenW, screenH)

    fun postBox(i: Int): Box { val top = listTop + i * postH - offset; return Box(0, top, screenW, top + postH) }

    private fun btn(label: String, action: String, top: Int, desc: Boolean = false, id: String? = null) =
        Snap(text = if (desc) null else label, desc = if (desc) label else null, viewId = id,
            box = Box(40, top, 1040, top + 100), clickable = true, handle = action)

    override fun screen(): Snap? {
        val root = Snap(box = Box(0, 0, screenW, screenH))
        when (sheet) {
            null -> if (profileOf != null) {
                root.add(Snap(text = profileOf, box = Box(0, 200, 1080, 300)))
                root.add(btn("Options", "profile_menu", 210, desc = true))
            } else {
                val list = Snap(box = listBox, isList = true)
                root.add(list)
                for ((i, p) in posts.withIndex()) {
                    val b = postBox(i)
                    if (b.bottom <= listTop || b.top >= screenH) continue
                    val item = Snap(box = b.intersect(listBox))
                    val name = if (atHandles) "@${p.first}" else p.first
                    val nameNode = Snap(text = name, viewId = if (atHandles) null else "$pkg:id/row_feed_photo_profile_name",
                        box = Box(120, b.top + 20, 500, b.top + 80), clickable = true, handle = "author:$i")
                    item.add(nameNode, btn("More options", "menu:$i", b.top + 20, desc = true))
                    item.add(Snap(text = if (i in hidden) "Post hidden" else p.second, box = Box(0, b.top + 100, screenW, b.bottom)))
                    list.add(item)
                }
            }
            "post_menu" -> {
                root.add(btn("Save", "save", 1200))
                root.add(btn(hideLabel, "hide", 1300))
                if (blockInPostMenu) root.add(btn("Block @${posts[sheetPost].first}", "block", 1400))
                root.add(btn("Report", "report", 1500))
                if (warnOnMenu) root.add(Snap(text = "Try Again Later", box = Box(0, 900, 1080, 1000)))
            }
            "block_confirm" -> { root.add(btn("Block", "confirm", 1500)); root.add(btn("Block and report", "block_report", 1600)) }
            "profile_menu" -> { root.add(btn("Block", "block", 1500)); root.add(btn("Report", "report_profile", 1600)) }
            "report_reason" -> { root.add(btn("Spam", "spam", 1200)); root.add(btn(reportReasonLabel, "reason", 1300)) }
            "report_submit" -> { root.add(Snap(text = reportReasonLabel, box = Box(0, 1000, 1080, 1100))); root.add(btn("Submit report", "submit", 1500)) }
            "report_done" -> { root.add(Snap(text = "Thanks for letting us know", box = Box(0, 1000, 1080, 1100))); root.add(btn("Done", "done", 1500)) }
        }
        return root
    }

    override fun click(n: Snap): Boolean {
        val a = n.handle as? String ?: return false
        log += a
        when {
            a.startsWith("menu:") -> { sheet = "post_menu"; sheetPost = a.substringAfter(':').toInt() }
            a.startsWith("author:") -> { profileOf = posts[a.substringAfter(':').toInt()].first; sheet = null }
            a == "hide" -> { hidden += sheetPost; sheet = null }
            a == "block" -> { sheet = "block_confirm"; if (profileOf == null) Unit }
            a == "confirm" -> { blocked += (profileOf ?: posts[sheetPost].first); sheet = null }
            a == "profile_menu" -> sheet = "profile_menu"
            a == "report" -> sheet = "report_reason"
            a == "reason" -> sheet = "report_submit"
            a == "submit" -> { reports++; sheet = "report_done" }
            a == "done" -> sheet = null
            a == "block_report" -> { reports++; sheet = null }
            else -> {}
        }
        return true
    }

    override fun back(): Boolean {
        backs++; log += "back"
        if (sheet != null) sheet = null else if (profileOf != null) profileOf = null
        return true
    }

    override fun swipe(s: Swipe): Boolean { swipes += s; offset = maxOf(0, offset + s.distance); return true }
    override fun now() = time
    override fun userBusy() = busy

    /** يشغّل المنظّف لين يخلص (الوقت يتقدّم حسب الفواصل). */
    fun drive(c: FeedCleaner, first: Long?): Int {
        var d = first; var n = 0
        while (d != null && n < 500) { time += d; d = c.tick(this); n++ }
        return n
    }
}
