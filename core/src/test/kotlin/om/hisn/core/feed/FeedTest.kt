package om.hisn.core.feed

import om.hisn.core.vision.Box
import java.io.File
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FeedTest {
    private val profiles: FeedProfiles by lazy {
        val f = listOf(File("../app/src/main/assets/feed/apps.txt"), File("app/src/main/assets/feed/apps.txt")).first { it.exists() }
        FeedProfiles.parse(f.readText())
    }
    private val ig get() = profiles["com.instagram.android"]!!

    private fun cleaner(s: FeedSettings, l: FeedListener = object : FeedListener {}, t: Throttle = Throttle()) =
        FeedCleaner(profiles, FeedPolicy(t), s, l, Random(7))

    private fun feed(n: Int = 6) = (0 until n).map { "user$it" to "caption number $it" }

    // ---------- الكلمات ----------

    @Test fun labelsExactAndPrefix() {
        val b = LabelSet.of("Block", "حظر")
        assertTrue(b.matches("Block")); assertTrue(b.matches("  block ")); assertTrue(b.matches("حظر"))
        assertFalse(b.matches("Unblock")); assertFalse(b.matches("Block and report")); assertFalse(b.matches("Blocked"))
        val x = LabelSet.of("Block @*", "حظر @*")
        assertTrue(x.matches("Block @ali_99")); assertTrue(x.matches("حظر @ali")); assertFalse(x.matches("Block"))
        val h = LabelSet.of("غير مهتم")
        assertTrue(h.matches("غَيْرُ مُهْتَمّ")); assertTrue(h.matches("غير مهتم.")); assertFalse(h.matches("مهتم"))
        assertTrue(LabelSet.of("لست مهتمًا").matches("لست مهتما"))
        assertTrue(LabelSet(emptyList()).isEmpty)
    }

    @Test fun profilesParse() {
        assertTrue(profiles.size >= 10)
        assertTrue(profiles.version.isNotEmpty())
        assertTrue(ig.canHide && ig.canBlock && ig.canReport && ig.scroll)
        assertTrue(ig.menu.matches("More options")); assertTrue(ig.hide.matches("غير مهتم"))
        val yt = profiles["com.google.android.youtube"]!!
        assertTrue(yt.canBlock); assertTrue(yt.blockConfirm.isEmpty)
        val snap = profiles["com.snapchat.android"]!!
        assertTrue(snap.scroll); assertFalse(snap.canHide); assertFalse(snap.canBlock); assertFalse(snap.canReport)
        assertTrue(profiles["com.twitter.android"]!!.block.matches("Block @someone"))
        assertNull(profiles["com.whatsapp"])
        val p = FeedProfiles.parse("[a.b]\nname = A\nscroll = false\nmenu = x\n# c\n")
        assertFalse(p["a.b"]!!.scroll); assertFalse(p["a.b"]!!.canHide)
    }

    // ---------- إيجاد المنشور ----------

    @Test fun locatePostAuthorAndMenu() {
        val app = FakeApp(posts = feed())
        val root = app.screen()!!
        val hit = app.postBox(1).let { Box(it.left + 100, it.top + 150, it.right - 100, it.bottom - 50) }
        val post = PostLocator.locate(root, hit, ig)!!
        assertEquals(app.postBox(1), post.node.box)
        assertEquals("user1", post.author!!.handle); assertTrue(post.author!!.reliable)
        assertEquals("menu:1", PostLocator.menuButton(post.node, ig)!!.handle)
        assertNull(PostLocator.locate(root, Box(0, 0, 50, 50), ig)) // برا القائمة
        // @handle بدون viewId (اكس)
        val x = FakeApp(pkg = "com.twitter.android", posts = feed(), atHandles = true)
        val px = PostLocator.locate(x.screen()!!, x.postBox(0), profiles["com.twitter.android"])!!
        assertEquals("user0", px.author!!.handle)
        // نفس البصمة لما نلقاه مرة ثانية بعد السحب
        app.offset = 250
        val again = PostLocator.refind(app.screen()!!, post.key, "user1", ig)!!
        assertEquals(post.key, again.key); assertEquals(app.postBox(1).intersect(app.listBox), again.node.box)
    }

    // ---------- السحب ----------

    @Test fun scrollMovesPostOffScreen() {
        val list = Box(0, 200, 1080, 2000)
        for (seed in 0 until 20) {
            val post = Box(0, 700, 1080, 1300)
            val s = ScrollPlanner.past(post, list, Random(seed))!!
            assertTrue(post.bottom - s.distance <= list.top, "seed $seed")
            assertTrue(s.fromY in list.top..list.bottom && s.toY in list.top..list.bottom)
            assertTrue(s.durationMs in 400..1200)
        }
        assertNull(ScrollPlanner.past(Box(0, 0, 1080, 150), list)) // طالع أصلًا
        val reel = ScrollPlanner.past(Box(0, 200, 1080, 2000), list, Random(1))!!
        assertTrue(reel.distance > 800 && reel.durationMs < 400) // ريلز: للي بعده
        val tall = ScrollPlanner.past(Box(0, 1500, 1080, 3800), list, Random(2))!!
        assertTrue(tall.distance <= (list.height * 0.8).toInt() + 1)
        assertEquals(s0().fromY, s0().reversed().toY)
    }
    private fun s0() = Swipe(10, 900, 300, 500)

    // ---------- السرعة والتحذيرات ----------

    @Test fun throttleIsHumanPaced() {
        val t = Throttle(); var now = 10_000_000L; val pkg = "p"
        assertTrue(t.allowed(ActionKind.BLOCK, pkg, now)); t.record(ActionKind.BLOCK, now)
        assertFalse(t.allowed(ActionKind.BLOCK, pkg, now + 30_000)) // أقل من دقيقة
        var n = 1
        while (n < 10) { now += 61_000; if (t.allowed(ActionKind.BLOCK, pkg, now)) { t.record(ActionKind.BLOCK, now); n++ } else break }
        assertEquals(4, n) // 4 بالساعة كحد أقصى
        now += Throttle.HOUR
        assertTrue(t.allowed(ActionKind.BLOCK, pkg, now))
        // يوميًا: 12
        var day = 0; var tt = 50_000_000L; val t2 = Throttle()
        repeat(200) { tt += 16 * 60_000; if (t2.allowed(ActionKind.BLOCK, pkg, tt)) { t2.record(ActionKind.BLOCK, tt); day++ } }
        assertTrue(day in 12..40) // على مدى أكثر من يوم
        assertEquals(12, Throttle().let { th -> var c = 0; var x = 0L; repeat(100) { x += 16 * 60_000; if (th.allowed(ActionKind.BLOCK, pkg, x) && x < Throttle.DAY) { th.record(ActionKind.BLOCK, x); c++ } }; c })
    }

    @Test fun limitWarningPausesTapsNotScroll() {
        val t = Throttle(); val now = 5_000_000L
        t.limitWarning("ig", now)
        assertFalse(t.allowed(ActionKind.HIDE, "ig", now + 1000)); assertFalse(t.allowed(ActionKind.BLOCK, "ig", now + 1000))
        assertTrue(t.allowed(ActionKind.SCROLL, "ig", now + 1000)); assertTrue(t.allowed(ActionKind.HIDE, "x", now + 1000))
        assertTrue(t.allowed(ActionKind.HIDE, "ig", now + 25 * Throttle.HOUR))
        // 3 مرات فشل ورا بعض = نوقف الإجراء 6 ساعات
        repeat(3) { t.failure(ActionKind.HIDE, "x", now) }
        assertFalse(t.allowed(ActionKind.HIDE, "x", now + 1000)); assertTrue(t.allowed(ActionKind.BLOCK, "x", now + 1000))
        // الحفظ والاسترجاع
        t.record(ActionKind.BLOCK, now)
        val t2 = Throttle(); t2.load(t.serialize() + "junk\n", now + 2000)
        assertFalse(t2.allowed(ActionKind.HIDE, "ig", now + 2000)); assertFalse(t2.allowed(ActionKind.BLOCK, "x", now + 2000))
        assertEquals(1, t2.countToday(ActionKind.BLOCK, now + 2000))
        assertTrue(LimitWarning.matches("Try Again Later")); assertTrue(LimitWarning.matches("We restrict certain activity to protect our community"))
        assertTrue(LimitWarning.matches("حاول مرة أخرى لاحقًا")); assertFalse(LimitWarning.matches("Not interested"))
    }

    // ---------- القرار ----------

    @Test fun policyBlocksAfterTwoPostsFromSameAccount() {
        val pol = FeedPolicy(Throttle()); val s = FeedSettings(autoBlock = true, blockAfter = 2)
        val app = FakeApp(posts = listOf("bad" to "a", "bad" to "b", "ok" to "c"))
        val root = app.screen()!!
        val p0 = PostLocator.locate(root, app.postBox(0), ig)!!; val p1 = PostLocator.locate(root, app.postBox(1), ig)!!
        val first = pol.plan(s, ig, p0, 1_000_000)
        assertFalse(first.block); assertTrue(first.hide); assertTrue(first.scroll)
        assertFalse(pol.plan(s, ig, p0, 1_000_100).block) // نفس المنشور ما ينحسب مرتين
        val second = pol.plan(s, ig, p1, 1_000_200)
        assertTrue(second.block); assertFalse(second.hide)
        pol.strikes.markBlocked(ig.pkg, "bad")
        assertFalse(pol.plan(s, ig, p1, 1_100_000).block)
        // الحظر طافي (الافتراضي): ولا مرة
        val off = FeedPolicy(Throttle())
        repeat(3) { assertFalse(off.plan(FeedSettings(), ig, p1, 2_000_000L + it).block) }
        assertFalse(FeedSettings().autoBlock)
        // كل شي طافي = تغطية بس
        assertFalse(FeedPolicy(Throttle()).plan(FeedSettings(false, false, false), ig, p0, 1).any)
    }

    @Test fun scrollGuardStopsLoops() {
        val pol = FeedPolicy(Throttle()); var now = 9_000_000L
        assertTrue(pol.scrollAllowed(1, "p", now)); pol.scrolled(1, now)
        now += 2000; assertTrue(pol.scrollAllowed(1, "p", now)); pol.scrolled(1, now)
        now += 2000; assertFalse(pol.scrollAllowed(1, "p", now)) // نفس المنشور مرتين بـ10 ثواني
        for (k in 2L..20L) { now += 1300; if (pol.scrollAllowed(k, "p", now)) pol.scrolled(k, now) }
        assertFalse(pol.scrollAllowed(99, "p", now + 1300)) // صفحة كلها إباحية: نوقف السحب
        assertTrue(pol.scrollAllowed(99, "p", now + 40_000))
    }

    // ---------- من أول لآخر على تطبيق وهمي ----------

    @Test fun hideThenScrollPastPost() {
        val app = FakeApp(posts = feed())
        val events = ArrayList<String>()
        val c = cleaner(FeedSettings(), object : FeedListener {
            override fun onHidden(pkg: String) { events += "hidden" }
            override fun onScrolled(pkg: String) { events += "scrolled" }
            override fun onCandidate(pkg: String, reportable: Boolean) { events += "candidate:$reportable" }
        })
        val box = app.postBox(1)
        app.drive(c, c.onDetected(app.pkg, listOf(box), app))
        assertTrue(1 in app.hidden, app.log.toString())
        assertEquals(listOf("menu:1", "hide"), app.log)
        assertEquals(listOf("candidate:true", "hidden"), events.take(2))
        assertNull(app.sheet)
        assertEquals(0, app.reports) // ولا بلاغ من نفسه
        // المنشور انخفى ونصه تغيّر: البصمة ما تطابق، فما سحبنا منشور ثاني بالغلط
        assertTrue(app.swipes.isEmpty() || app.postBox(1).bottom <= app.listTop)
    }

    @Test fun scrollOnlyWhenHideOff() {
        val app = FakeApp(posts = feed())
        val c = cleaner(FeedSettings(autoHide = false))
        app.drive(c, c.onDetected(app.pkg, listOf(app.postBox(1)), app))
        assertTrue(app.log.isEmpty()) // ولا ضغطة
        assertEquals(1, app.swipes.size)
        assertTrue(app.postBox(1).bottom <= app.listTop, "post still visible: ${app.postBox(1)}")
        // نفس المنشور لو انكشف مرة ثانية خلال 30 ثانية: ما نعيد
        assertNull(c.onDetected(app.pkg, listOf(app.postBox(1)), app))
    }

    @Test fun waitsWhileUserIsScrolling() {
        val app = FakeApp(posts = feed()); app.busy = true
        val c = cleaner(FeedSettings(autoScroll = false))
        val t0 = app.time
        app.drive(c, c.onDetected(app.pkg, listOf(app.postBox(1)), app))
        assertTrue(app.time - t0 >= 3_000) // استنى لين يوقف (بحد أقصى 3 ثواني)
        assertTrue(1 in app.hidden)
    }

    @Test fun blockViaProfileWhenPostMenuHasNone() {
        val app = FakeApp(posts = listOf("u0" to "a", "bad" to "x1", "bad" to "x2", "u3" to "d"))
        val blockedEv = ArrayList<String>()
        val c = cleaner(FeedSettings(autoBlock = true, autoScroll = false), object : FeedListener {
            override fun onBlocked(pkg: String, handle: String) { blockedEv += handle }
        })
        app.drive(c, c.onDetected(app.pkg, listOf(app.postBox(1)), app)) // أول منشور: «غير مهتم»
        assertTrue(1 in app.hidden); assertTrue(app.blocked.isEmpty())
        app.time += 70_000; app.log.clear()
        app.drive(c, c.onDetected(app.pkg, listOf(app.postBox(2)), app)) // الثاني من نفس الحساب: حظر
        assertEquals(setOf("bad"), app.blocked, app.log.toString())
        assertEquals(listOf("bad"), blockedEv)
        // طريق القائمة ما فيه حظر ← رجعنا وسوينا من صفحة الحساب، ورجعنا للخلاصة
        assertEquals(listOf("menu:2", "back", "author:2", "profile_menu", "block", "confirm", "back"), app.log)
        assertNull(app.profileOf); assertNull(app.sheet)
        assertEquals(0, app.reports)
    }

    @Test fun blockFromPostMenuOnX() {
        val app = FakeApp(pkg = "com.twitter.android", posts = listOf("bad" to "a", "bad" to "b"), atHandles = true,
            blockInPostMenu = true, hideLabel = "Not interested in this post")
        val c = cleaner(FeedSettings(autoBlock = true, blockAfter = 1, autoScroll = false))
        app.drive(c, c.onDetected(app.pkg, listOf(app.postBox(0)), app))
        assertEquals(listOf("menu:0", "block", "confirm"), app.log) // «Block» بالضبط مو «Block and report»
        assertEquals(setOf("bad"), app.blocked); assertEquals(0, app.reports)
    }

    @Test fun limitWarningStopsAndBacksOut() {
        val app = FakeApp(posts = feed()); app.warnOnMenu = true
        var limited = false
        val c = cleaner(FeedSettings(autoScroll = false), object : FeedListener {
            override fun onLimited(pkg: String, until: Long) { limited = true }
        })
        app.drive(c, c.onDetected(app.pkg, listOf(app.postBox(1)), app))
        assertTrue(limited); assertTrue(app.hidden.isEmpty()); assertNull(app.sheet)
        assertEquals(listOf("menu:1", "back"), app.log)
        app.warnOnMenu = false; app.time += 60_000; app.log.clear()
        assertNull(c.onDetected(app.pkg, listOf(app.postBox(2)), app)) // ولا ضغطة 24 ساعة
        assertTrue(app.log.isEmpty())
    }

    @Test fun wrongLabelsFailCleanlyAndPause() {
        val app = FakeApp(posts = feed(8), hideLabel = "Something else", postH = 300)
        val fails = ArrayList<ActionKind>()
        val c = cleaner(FeedSettings(autoScroll = false), object : FeedListener {
            override fun onFailed(pkg: String, kind: ActionKind, reason: String?) { fails += kind }
        })
        for (i in 0 until 4) { app.time += 20_000; app.drive(c, c.onDetected(app.pkg, listOf(app.postBox(i)), app)) }
        assertEquals(3, fails.size) // بعد 3 فشل ورا بعض: نوقف «غير مهتم» 6 ساعات
        assertNull(app.sheet) // دايم نسكّر القائمة اللي فتحناها
        assertEquals(3, app.backs)
    }

    @Test fun reportOnlyWhenUserTapsAndCompletes() {
        val app = FakeApp(posts = feed())
        val outcomes = ArrayList<Outcome>()
        val c = cleaner(FeedSettings(autoHide = false), object : FeedListener {
            override fun onReport(pkg: String, outcome: Outcome) { outcomes += outcome }
        })
        app.drive(c, c.onDetected(app.pkg, listOf(app.postBox(1)), app))
        assertEquals(1, app.swipes.size); assertEquals(0, app.reports)
        val offAfterSkip = app.offset
        app.time += 3_000
        app.drive(c, c.requestReport(app))
        assertEquals(2, app.swipes.size); assertEquals(0, app.offset) // رجّعنا المنشور
        assertTrue(offAfterSkip > 0)
        assertEquals(1, app.reports, app.log.toString())
        assertEquals(listOf("menu:1", "report", "reason", "submit", "done"), app.log)
        assertEquals(listOf(Outcome.DONE), outcomes)
        assertNull(app.sheet)
        // وهو يبلّغ ما نسحب المنشور مرة ثانية
        assertNull(c.onDetected(app.pkg, listOf(app.postBox(1)), app))
        assertEquals(2, app.swipes.size)
    }

    @Test fun reportHandsOffWhenReasonUnknown() {
        val app = FakeApp(posts = feed(), reportReasonLabel = "Something unknown")
        val outcomes = ArrayList<Outcome>()
        val c = cleaner(FeedSettings(autoHide = false, autoScroll = false), object : FeedListener {
            override fun onReport(pkg: String, outcome: Outcome) { outcomes += outcome }
        })
        c.onDetected(app.pkg, listOf(app.postBox(1)), app)
        app.drive(c, c.requestReport(app))
        assertEquals(listOf(Outcome.HANDOFF), outcomes)
        assertEquals("report_reason", app.sheet) // خلّينا صفحة البلاغ مفتوحة للمستخدم يكمل
        assertEquals(0, app.reports); assertEquals(0, app.backs)
    }

    @Test fun reportExpiresAndIgnoredForUnknownApps() {
        val app = FakeApp(posts = feed())
        val c = cleaner(FeedSettings(autoHide = false, autoScroll = false))
        assertNull(c.requestReport(app)) // ما في منشور
        c.onDetected(app.pkg, listOf(app.postBox(1)), app)
        app.time += 20_000
        assertNull(c.requestReport(app)) // فات الوقت
        val other = FakeApp(pkg = "com.whatsapp", posts = feed())
        assertNull(c.onDetected(other.pkg, listOf(other.postBox(1)), other))
        assertTrue(other.log.isEmpty() && other.swipes.isEmpty())
    }
}
