package om.hisn

import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.util.DisplayMetrics
import android.util.Log
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast
import om.hisn.core.text.ExplicitScorer
import om.hisn.core.text.SearchAction
import om.hisn.core.text.TextBlock
import om.hisn.core.text.TextGroup
import om.hisn.core.text.TextGuard
import om.hisn.core.vision.Box
import java.util.concurrent.atomic.AtomicLong

/**
 * المرحلة 3: يقرا النص اللي على الشاشة من خدمة إمكانية الوصول (بدون تصوير)، ويغطي
 * المنشور اللي فيه كلام إباحي، ويحذّر/يمسح خانة البحث. كل شي على الجهاز.
 * ما يحفظ النصوص ولا يرسلها لأي مكان؛ يحفظ بس «بصمة» رقمية للنص عشان ما يعيد فحصه.
 */
class TextScanner(private val svc: HisnAccessService, private val feed: FeedClean? = null) {

    companion object {
        private const val TAG = "HisnText"
        private const val MAX_NODES = 1500
        private const val MAX_DEPTH = 45
        private const val MAX_GROUP_CHARS = 4000
        val postsHidden = AtomicLong()
        val searchesStopped = AtomicLong()
        val adPostsHidden = AtomicLong()
        val scans = AtomicLong()
        @Volatile var modelLoaded = false; private set
        @Volatile var listVersion = ""; private set
        @Volatile var lastScanMs = 0L; private set

        /** أسماء خانات البحث وشريط العنوان في التطبيقات والمتصفحات المشهورة. */
        private val SEARCH_HINTS = listOf("search", "query", "url_bar", "omnibox", "location_bar", "edit_url",
            "toolbar_edit", "address", "find", "بحث", "ابحث")
    }

    private val prefs = Prefs(svc)
    private val main = Handler(Looper.getMainLooper())
    private val worker = HandlerThread("hisn-text").also { it.start() }
    private val wh = Handler(worker.looper)
    private var guard: TextGuard? = null
    private val overlay = CoverOverlay(svc).apply { onShieldHome = { leaveToHome() } }
    @Volatile private var scheduled = false
    @Volatile private var shieldUp = false
    private var lastScanAt = 0L
    private var lastSearchText = ""
    private var screenW = 0; private var screenH = 0
    /** كم مرة متتالية الشاشة ما تغيّرت (فيديو شغّال مثلًا): نبطّئ الفحص عشان البطارية. */
    @Volatile private var idleStreak = 0
    private var lastSig = 0L
    /** آخر بحث إباحي (التطبيق ووقته): نتائجه تتغبّش صورها ومقاطعها. */
    @Volatile private var explicitSearchPkg: String? = null
    @Volatile private var explicitSearchAt = 0L
    /** نصوص خانات البحث اللي على الشاشة الحين (تتعبى وقت القراءة). */
    private val searchOnScreen = ArrayList<String>()

    private var listsGen = -1

    /** يعيد تحميل القوائم لو انحدثت (تحديث الأسبوع أو زر التحديث). يشتغل على خيط النصوص. */
    private fun reloadListsIfNeeded() {
        val gen = TextListStore.generation
        if (gen == listsGen) return
        val old = guard ?: return
        listsGen = gen
        try {
            val g = TextGuard(ExplicitScorer(TextListStore.load(svc)))
            g.judge = old.judge
            guard = g
        } catch (e: Throwable) { Log.w(TAG, "reload lists", e) }
    }

    init {
        wh.post {
            try {
                listsGen = TextListStore.generation
                val lists = TextListStore.load(svc)
                listVersion = lists.version
                val g = TextGuard(ExplicitScorer(lists))
                guard = g
                // النموذج ثقيل شوي: نحمّله بعد القوائم، والقوائم تشتغل من أول لحظة
                val j = TextModel.judge(svc)
                if (j != null) { j.warmUp(); g.judge = j; modelLoaded = true }
            } catch (e: Throwable) { Log.w(TAG, "init", e) }
        }
    }

    private fun enabled() = prefs.textGuardEnabled

    fun onEvent(e: AccessibilityEvent) {
        if (!enabled()) return
        when (e.eventType) {
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> {
                val src = e.source ?: return
                onTyping(src)
            }
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> { idleStreak = 0; schedule() }
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> schedule()
        }
    }

    /** تطبيق ثاني صار قدام. */
    fun onAppChanged() {
        main.post { overlay.clear(); shieldUp = false }
        wh.post { guard?.reset() }
        schedule()
    }

    /** نجمع الأحداث: فحص واحد كل 0.3 ثانية كحد أقصى (0.7 مع موفّر البطارية). */
    private fun schedule(delay: Long = -1) {
        if (scheduled) return
        scheduled = true
        val gap = (if (prefs.batterySaver) 700L else 300L) * (1 + minOf(idleStreak, 3))
        val wait = if (delay >= 0) delay else maxOf(120L, lastScanAt + gap - SystemClock.uptimeMillis())
        wh.postDelayed({ scheduled = false; scan() }, wait)
    }

    private fun measure() {
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION")
        svc.getSystemService(WindowManager::class.java)!!.defaultDisplay.getRealMetrics(dm)
        screenW = dm.widthPixels; screenH = dm.heightPixels
    }

    private fun ignored(pkg: String?) = pkg == null || pkg == svc.packageName || pkg == "com.android.systemui" ||
        pkg.contains("inputmethod") || pkg.contains("keyboard") || Launchers.isLauncherOrSystem(svc, pkg)

    /** يشتغل على خيط النصوص. */
    private fun scan() {
        reloadListsIfNeeded()
        val g = guard ?: return
        if (!enabled() || shieldUp) return
        val t0 = SystemClock.uptimeMillis()
        lastScanAt = t0
        val root = try { svc.rootInActiveWindow } catch (_: Exception) { null } ?: return
        try {
            if (ignored(root.packageName?.toString())) { main.post { overlay.update(emptyList()) }; return }
            measure()
            searchOnScreen.clear()
            val groups = collect(root)
            val pkg = root.packageName?.toString()
            val now = SystemClock.uptimeMillis()
            val explicitSearch = searchOnScreen.any { g.searchAction(it) != SearchAction.NONE } ||
                (pkg != null && pkg == explicitSearchPkg && now - explicitSearchAt < 180_000)
            var sig = 17L
            for (gr in groups) sig = sig * 31 + TextGuard.hash(gr.text) + gr.box.top
            g.sensitivity = prefs.sensitivity
            val res = g.analyze(groups, screenW, screenH, hideAds = prefs.feedAdsHide, explicitSearch = explicitSearch)
            idleStreak = if (sig == lastSig && res.covers.isEmpty()) idleStreak + 1 else 0
            lastSig = sig
            scans.incrementAndGet()
            lastScanMs = SystemClock.uptimeMillis() - t0
            if (res.newHits > 0) {
                postsHidden.addAndGet(res.newHits.toLong())
                // المرحلة 4: نخبر «تنظيف الصفحة» (يسحب/يخفي/يحظر حسب الإعدادات)
                if (!res.fullScreen) feed?.onDetected(root.packageName?.toString(), res.covers.filter { !it.ad }.map { it.box })
            }
            if (res.newAds > 0) {
                adPostsHidden.addAndGet(res.newAds.toLong())
                StatsStore.add(svc, om.hisn.core.stats.StatKind.ADS, res.newAds.toLong())
            }
            val mode = prefs.guardMode
            val label = svc.getString(R.string.text_cover_label)
            val adLabel = svc.getString(R.string.ad_cover_label)
            val specs = res.covers.map { CoverOverlay.Spec(it.id, it.box, null, 0, 0, label = if (it.ad) adLabel else label, soft = it.ad || mode == GuardMode.BLUR) }
            val leave = mode == GuardMode.EXIT && res.newHits > 0
            val full = res.fullScreen
            main.post {
                overlay.update(specs)
                if (leave) leaveToHome()
                else if (full && !overlay.shieldShown) { shieldUp = true; overlay.showShield(screenW, screenH) }
            }
            if (res.pending) schedule(150)
        } catch (e: Exception) {
            Log.w(TAG, "scan", e)
        } finally {
            recycle(root)
        }
    }

    // ---------------- قراءة الشاشة ----------------

    private class GroupBuilder(val box: Box) {
        val blocks = ArrayList<TextBlock>()
        val media = ArrayList<Box>()
        var chars = 0
    }

    /** صورة أو مقطع (حسب نوع العنصر)، وحجمه معقول (مو أيقونة). */
    private fun isMedia(n: AccessibilityNodeInfo, b: Box): Boolean {
        val cls = n.className?.toString().orEmpty()
        val media = cls.contains("Image", true) || cls.contains("Video", true) || cls.contains("Surface", true) ||
            cls.contains("Texture", true) || cls.contains("Player", true)
        return media && b.width >= screenW / 4 && b.height >= screenH / 12
    }

    private fun collect(root: AccessibilityNodeInfo): List<TextGroup> {
        val groups = ArrayList<GroupBuilder>()
        val count = intArrayOf(0)
        val r = Rect()
        fun boxOf(n: AccessibilityNodeInfo): Box { n.getBoundsInScreen(r); return Box(r.left, r.top, r.right, r.bottom) }

        fun visit(n: AccessibilityNodeInfo, depth: Int, group: GroupBuilder?, parentIsList: Boolean) {
            if (count[0]++ > MAX_NODES || depth > MAX_DEPTH) return
            if (!n.isVisibleToUser) return
            var g = group
            // عنصر في قائمة (منشور في الخلاصة) = مجموعة جديدة
            if (parentIsList) { g = GroupBuilder(boxOf(n)); groups += g }
            if (g != null) { val mb = boxOf(n); if (isMedia(n, mb)) g.media += mb }
            if (n.isEditable && !n.isPassword && looksLikeSearch(n)) {
                val q = n.text?.toString()?.trim().orEmpty()
                val hint = if (Build.VERSION.SDK_INT >= 26) n.hintText?.toString() else null
                if (q.isNotEmpty() && q != hint) searchOnScreen += q
            }
            if (!n.isPassword && !n.isEditable) {
                val t = n.text?.toString()?.trim().orEmpty()
                val d = n.contentDescription?.toString()?.trim().orEmpty()
                val text = when {
                    t.isEmpty() -> d
                    d.isEmpty() || d == t || t.contains(d) -> t
                    else -> "$t\n$d"
                }
                if (text.length >= 2) {
                    val b = boxOf(n)
                    val target = g ?: GroupBuilder(b).also { groups += it }
                    if (target.chars < MAX_GROUP_CHARS) {
                        target.blocks += TextBlock(text.take(2000), b)
                        target.chars += text.length
                    }
                }
            }
            val isList = n.isScrollable || n.collectionInfo != null
            for (i in 0 until n.childCount) {
                val c = try { n.getChild(i) } catch (_: Exception) { null } ?: continue
                try { visit(c, depth + 1, if (isList) null else g, isList) } finally { recycle(c) }
            }
        }
        visit(root, 0, null, false)
        return groups.filter { it.blocks.isNotEmpty() && !it.box.isEmpty }.map { TextGroup(it.box, it.blocks, it.media) }
    }

    @Suppress("DEPRECATION")
    private fun recycle(n: AccessibilityNodeInfo) { if (Build.VERSION.SDK_INT < 33) try { n.recycle() } catch (_: Exception) {} }

    // ---------------- خانة البحث ----------------

    private fun looksLikeSearch(n: AccessibilityNodeInfo): Boolean {
        val id = n.viewIdResourceName?.lowercase().orEmpty()
        val cls = n.className?.toString().orEmpty()
        val hint = (if (Build.VERSION.SDK_INT >= 26) n.hintText?.toString() else null)?.lowercase().orEmpty()
        if (cls.contains("Search", true) || cls.contains("AutoComplete", true)) return true
        return SEARCH_HINTS.any { id.contains(it) || hint.contains(it) }
    }

    private fun onTyping(src: AccessibilityNodeInfo) {
        try {
            if (!src.isEditable || src.isPassword || ignored(src.packageName?.toString())) return
            if (!looksLikeSearch(src)) return
            val text = src.text?.toString().orEmpty()
            val hint = if (Build.VERSION.SDK_INT >= 26) src.hintText?.toString() else null
            if (text.isBlank() || text == hint || text == lastSearchText) return
            lastSearchText = text
            val node = AccessibilityNodeInfo.obtain(src)
            // ننتظر شوي لين يخلّص الكتابة
            wh.removeCallbacksAndMessages("search")
            wh.postAtTime({ checkSearch(node, text) }, "search", SystemClock.uptimeMillis() + 450)
        } finally { recycle(src) }
    }

    private fun checkSearch(node: AccessibilityNodeInfo, text: String) {
        try {
            val g = guard ?: return
            g.sensitivity = prefs.sensitivity
            val action = g.searchAction(text)
            if (action == SearchAction.NONE) return
            // بحث إباحي: نتائجه (في نفس التطبيق، 3 دقايق) تتغبّش صورها ومقاطعها
            explicitSearchPkg = node.packageName?.toString(); explicitSearchAt = SystemClock.uptimeMillis()
            val mode = prefs.searchMode
            if (mode == SearchMode.OFF) return
            val clear = action == SearchAction.CLEAR && mode == SearchMode.CLEAR
            if (clear) {
                node.refresh()
                val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "") }
                node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                lastSearchText = ""
                searchesStopped.incrementAndGet()
            }
            main.post {
                Toast.makeText(svc, if (clear) R.string.search_cleared else R.string.search_warned, Toast.LENGTH_SHORT).show()
            }
        } catch (e: Exception) { Log.w(TAG, "search", e) }
        finally { recycle(node) }
    }

    private fun leaveToHome() {
        CoverOverlay.goHome(svc)
        main.postDelayed({ overlay.clear(); shieldUp = false; schedule() }, 400)
    }

    fun close() {
        main.post { overlay.clear() }
        wh.post {
            try { guard?.judge?.close() } catch (_: Exception) {}
            worker.quitSafely()
        }
    }
}
