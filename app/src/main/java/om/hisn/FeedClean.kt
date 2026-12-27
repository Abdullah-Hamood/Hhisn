package om.hisn

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.TextView
import android.widget.Toast
import om.hisn.core.feed.ActionKind
import om.hisn.core.feed.FeedCleaner
import om.hisn.core.feed.FeedHost
import om.hisn.core.feed.FeedListener
import om.hisn.core.feed.FeedPolicy
import om.hisn.core.feed.FeedProfiles
import om.hisn.core.feed.FeedSettings
import om.hisn.core.feed.Outcome
import om.hisn.core.feed.Snap
import om.hisn.core.feed.Strikes
import om.hisn.core.feed.Swipe
import om.hisn.core.feed.Throttle
import om.hisn.core.vision.Box
import java.util.concurrent.atomic.AtomicLong

/**
 * المرحلة 4: «تنظيف الصفحة» (يشتغل داخل «مساعد حِصن»).
 * لما فحص الصور أو النصوص يكشف منشور إباحي: «غير مهتم» أو حظر الحساب (لو مفعّل)، وبعدها سحب المنشور بعيد.
 * زر «بلّغ» يطلع تحت كم ثانية؛ البلاغ ما يصير أبدًا إلا لما المستخدم يضغطه.
 * المنطق كله في core/feed (ينختبر على الكمبيوتر)؛ هنا بس قراءة الشاشة والضغط والسحب.
 */
class FeedClean(private val svc: HisnAccessService) : FeedHost, FeedListener {

    companion object {
        private const val TAG = "HisnFeed"
        private const val MAX_NODES = 1500
        private const val MAX_DEPTH = 45
        val scrolled = AtomicLong()
        val hidden = AtomicLong()
        val blocked = AtomicLong()
        val reported = AtomicLong()
        @Volatile var appsVersion = ""; private set

        fun loadProfiles(ctx: Context): FeedProfiles = try {
            FeedProfiles.parse(ctx.assets.open("feed/apps.txt").bufferedReader().use { it.readText() })
        } catch (e: Exception) { Log.w(TAG, "apps", e); FeedProfiles.parse("") }
    }

    private val prefs = Prefs(svc)
    private val main = Handler(Looper.getMainLooper())
    private val worker = HandlerThread("hisn-feed").also { it.start() }
    private val wh = Handler(worker.looper)
    private val chip = ReportChip(svc) {
        wh.post {
            if (!::core.isInitialized) return@post
            val d = core.requestReport(this)
            if (!running) run(d) // لو فيه إجراء شغّال، البلاغ يبدأ بعده بنفس الدورة
        }
    }
    private lateinit var core: FeedCleaner
    private val held = ArrayList<AccessibilityNodeInfo>()
    @Volatile private var lastUserScroll = 0L
    @Volatile private var ownGestureUntil = 0L
    private var running = false

    init {
        wh.post {
            val profiles = loadProfiles(svc)
            appsVersion = profiles.version
            val t = Throttle().apply { load(prefs.feedThrottle, now()) }
            val strikes = Strikes().apply { loadBlocked(prefs.blockedAccounts().map { "${it.first}|${it.second}" }) }
            core = FeedCleaner(profiles, FeedPolicy(t, strikes), settings(), this)
        }
    }

    private fun settings() = FeedSettings(autoScroll = prefs.feedScroll, autoHide = prefs.feedHide,
        autoBlock = prefs.feedBlock, blockAfter = 2)

    /** فحص الصور أو النصوص لقى منشور إباحي جديد. boxes بإحداثيات الشاشة. */
    fun onDetected(pkg: String?, boxes: List<Box>) {
        if (pkg == null || boxes.isEmpty()) return
        wh.post {
            if (!::core.isInitialized || running) return@post
            if (prefs.guardMode == GuardMode.EXIT) return@post // بيطلع من التطبيق أصلًا
            core.settings = settings()
            try { run(core.onDetected(pkg, boxes, this)) } catch (e: Exception) { Log.w(TAG, "detect", e) }
        }
    }

    private fun run(delay: Long?) {
        val d = delay ?: if (core.busy) 300L else null
        if (d == null) { running = false; saveThrottle(); return }
        running = true
        wh.postDelayed({
            val next = try { core.tick(this) } catch (e: Exception) { Log.w(TAG, "tick", e); core.cancel(); null }
            run(next)
        }, d)
    }

    private fun saveThrottle() { try { prefs.feedThrottle = core.policy.throttle.serialize() } catch (_: Exception) {} }

    /** حدث سحب من خدمة إمكانية الوصول (نعرف منه إن المستخدم يسحب بإصبعه). */
    fun onUserScroll() {
        val t = SystemClock.uptimeMillis()
        if (t > ownGestureUntil) lastUserScroll = t
    }

    fun onAppChanged() {
        main.post { chip.hide() }
        wh.post { if (::core.isInitialized) { core.cancel(); running = false; saveThrottle() } }
    }

    fun close() {
        main.post { chip.hide() }
        wh.post { if (::core.isInitialized) saveThrottle(); releaseHeld(); worker.quitSafely() }
    }

    // ---------------- FeedHost ----------------

    override fun now(): Long = System.currentTimeMillis()

    override fun userBusy(): Boolean = SystemClock.uptimeMillis() - lastUserScroll < 500

    override fun screen(): Snap? {
        releaseHeld()
        val root = try { svc.rootInActiveWindow } catch (_: Exception) { null } ?: return null
        val count = intArrayOf(0)
        val r = Rect()
        fun snap(n: AccessibilityNodeInfo, depth: Int): Snap {
            held += n
            n.getBoundsInScreen(r)
            val isList = n.isScrollable || n.collectionInfo != null
            val s = Snap(text = n.text?.toString(), desc = n.contentDescription?.toString(), viewId = n.viewIdResourceName,
                box = Box(r.left, r.top, r.right, r.bottom), clickable = n.isClickable && n.isEnabled, isList = isList, handle = n)
            if (depth < MAX_DEPTH) for (i in 0 until n.childCount) {
                if (count[0]++ > MAX_NODES) break
                val c = try { n.getChild(i) } catch (_: Exception) { null } ?: continue
                if (!c.isVisibleToUser) { recycle(c); continue }
                s.add(snap(c, depth + 1))
            }
            return s
        }
        return try { snap(root, 0) } catch (e: Exception) { Log.w(TAG, "snap", e); null }
    }

    override fun click(n: Snap): Boolean {
        val node = n.handle as? AccessibilityNodeInfo ?: return false
        return try { node.performAction(AccessibilityNodeInfo.ACTION_CLICK) } catch (_: Exception) { false }
    }

    override fun back(): Boolean = svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)

    override fun swipe(s: Swipe): Boolean {
        val path = Path().apply { moveTo(s.x.toFloat(), s.fromY.toFloat()); lineTo(s.x.toFloat(), s.toY.toFloat()) }
        val g = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, s.durationMs)).build()
        ownGestureUntil = SystemClock.uptimeMillis() + s.durationMs + 900
        return try { svc.dispatchGesture(g, null, null) } catch (e: Exception) { Log.w(TAG, "swipe", e); false }
    }

    private fun releaseHeld() { for (n in held) recycle(n); held.clear() }

    @Suppress("DEPRECATION")
    private fun recycle(n: AccessibilityNodeInfo) { if (Build.VERSION.SDK_INT < 33) try { n.recycle() } catch (_: Exception) {} }

    // ---------------- FeedListener ----------------

    override fun onCandidate(pkg: String, reportable: Boolean) {
        if (reportable && prefs.feedReportButton) main.post { chip.show(core.reportWindowMs) }
    }

    override fun onScrolled(pkg: String) { scrolled.incrementAndGet() }
    override fun onHidden(pkg: String) { hidden.incrementAndGet() }

    override fun onBlocked(pkg: String, handle: String) {
        blocked.incrementAndGet()
        prefs.addBlockedAccount(pkg, handle, now())
        toast(svc.getString(R.string.feed_blocked_toast, "@$handle"), long = false)
    }

    override fun onLimited(pkg: String, until: Long) {
        saveThrottle()
        toast(svc.getString(R.string.feed_limited_toast, core.profiles[pkg]?.name ?: pkg), long = true)
    }

    override fun onReport(pkg: String, outcome: Outcome) {
        if (outcome == Outcome.DONE) reported.incrementAndGet()
        toast(svc.getString(when (outcome) {
            Outcome.DONE -> R.string.report_done
            Outcome.HANDOFF -> R.string.report_handoff
            Outcome.LIMITED -> R.string.report_limited
            else -> R.string.report_failed
        }), long = outcome != Outcome.DONE)
    }

    override fun onFailed(pkg: String, kind: ActionKind, reason: String?) { Log.i(TAG, "failed $pkg $kind $reason") }

    private fun toast(s: String, long: Boolean) = main.post {
        Toast.makeText(svc, s, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
    }
}

/** زر «بلّغ» الصغير اللي يطلع تحت الشاشة كم ثانية بعد ما نخفي منشور. */
class ReportChip(private val svc: HisnAccessService, private val onTap: () -> Unit) {
    private var view: TextView? = null
    private val main = Handler(Looper.getMainLooper())
    private val hideRun = Runnable { hide() }

    @SuppressLint("SetTextI18n")
    fun show(ms: Long) {
        main.removeCallbacks(hideRun)
        if (view == null) {
            val v = TextView(svc).apply {
                text = svc.getString(R.string.report_chip)
                textSize = 15f; typeface = Typeface.DEFAULT_BOLD
                setTextColor(0xFF0B2E4F.toInt())
                setBackgroundResource(R.drawable.chip_bg)
                setPadding(44, 22, 44, 22)
                setOnClickListener { hide(); onTap() }
            }
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                y = (svc.resources.displayMetrics.heightPixels * 0.12).toInt()
                title = "hisn-report"
            }
            try { svc.getSystemService(WindowManager::class.java)!!.addView(v, lp); view = v } catch (_: Exception) {}
        }
        main.postDelayed(hideRun, ms)
    }

    fun hide() {
        main.removeCallbacks(hideRun)
        val v = view ?: return
        try { svc.getSystemService(WindowManager::class.java)!!.removeViewImmediate(v) } catch (_: Exception) {}
        view = null
    }
}
