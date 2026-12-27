package om.hisn.core.feed

import om.hisn.core.vision.Box
import kotlin.random.Random

/** اللي يحتاجه المنظّف من التطبيق: قراءة الشاشة والضغط، والسحب، والوقت. */
interface FeedHost : UiDriver {
    fun swipe(s: Swipe): Boolean
    fun now(): Long
    /** المستخدم يسحب الصفحة الحين؟ (ما نضغط فوق إصبعه). */
    fun userBusy(): Boolean = false
}

/** أحداث للواجهة والإحصائيات. */
interface FeedListener {
    /** منشور إباحي جديد: نعرض زر «بلّغ» لو التطبيق يدعمه. */
    fun onCandidate(pkg: String, reportable: Boolean) {}
    fun onScrolled(pkg: String) {}
    fun onHidden(pkg: String) {}
    fun onBlocked(pkg: String, handle: String) {}
    /** التطبيق حذّر من كثرة الإجراءات: وقّفنا الضغطات فيه. */
    fun onLimited(pkg: String, until: Long) {}
    fun onReport(pkg: String, outcome: Outcome) {}
    /** إجراء آلي فشل (أسماء الأزرار ما طابقت غالبًا). */
    fun onFailed(pkg: String, kind: ActionKind, reason: String?) {}
}

/** آخر منشور تعاملنا معه (عشان زر «بلّغ» يرجعه ويبلّغ عنه). */
class Candidate(val pkg: String, val key: Long, val handle: String?, val box: Box, val at: Long) {
    var swipe: Swipe? = null
}

/**
 * «تنظيف الصفحة» (المرحلة 4) بدون أندرويد: لما ينكشف منشور إباحي (صورة أو نص):
 * 1) حظر الحساب (لو مفعّل وصار عندنا [FeedSettings.blockAfter] منشورات منه) أو «غير مهتم».
 * 2) سحب المنشور بعيد عن الشاشة.
 * 3) زر «بلّغ»: ما نبلّغ أبدًا من نفسنا. لما المستخدم يضغطه نرجع المنشور ونكمل البلاغ.
 * التطبيق ينادي [onDetected]/[requestReport]، وبعدها [tick] بعد المدة اللي ترجع (null = خلصنا).
 */
class FeedCleaner(
    val profiles: FeedProfiles,
    val policy: FeedPolicy,
    var settings: FeedSettings = FeedSettings(),
    private val listener: FeedListener = object : FeedListener {},
    private val rnd: Random = Random.Default,
) {
    private enum class JobKind { HIDE, BLOCK, REPORT }
    private class Job(val kind: JobKind, val engine: FlowEngine, val profile: AppProfile, val handle: String?)

    private var job: Job? = null
    private var pendingScroll: Candidate? = null
    private var pendingReport = false
    private var waitingSince = -1L
    var candidate: Candidate? = null; private set
    private val recentKeys = HashMap<Long, Long>()
    private val protectUntil = HashMap<String, Long>()

    val busy get() = job != null || pendingScroll != null || pendingReport

    /** المستخدم يقدر يضغط «بلّغ» خلال هالمدة بعد الكشف. */
    var reportWindowMs = 15_000L

    fun onDetected(pkg: String?, hits: List<Box>, host: FeedHost): Long? {
        val p = profiles[pkg] ?: return null
        val now = host.now()
        if (busy || (protectUntil[p.pkg] ?: 0) > now || hits.isEmpty()) return null
        val s = settings
        val root = host.screen() ?: return null
        recentKeys.entries.removeAll { now - it.value > 30_000 }
        val post = hits.sortedByDescending { it.area }.asSequence()
            .mapNotNull { PostLocator.locate(root, it, p) }
            .firstOrNull { it.key !in recentKeys } ?: return null
        recentKeys[post.key] = now
        val c = Candidate(p.pkg, post.key, post.author?.handle, post.node.box, now)
        candidate = c
        listener.onCandidate(p.pkg, p.canReport)
        val plan = policy.plan(s, p, post, now)
        if (!plan.any) return null
        val find = finder(p, c)
        if (plan.block) {
            val (main, fb) = FlowEngine.block(p)
            job = Job(JobKind.BLOCK, FlowEngine(host, p, main, fb, find, rnd), p, post.author?.handle)
            policy.throttle.record(ActionKind.BLOCK, now)
        } else if (plan.hide) {
            job = Job(JobKind.HIDE, FlowEngine(host, p, FlowEngine.hide(p), null, find, rnd), p, null)
            policy.throttle.record(ActionKind.HIDE, now)
        }
        if (plan.scroll) pendingScroll = c
        waitingSince = now
        return 300L + rnd.nextLong(0, 400) // نخلي الشاشة تهدأ شوي
    }

    /** المستخدم ضغط «بلّغ». */
    fun requestReport(host: FeedHost): Long? {
        val c = candidate ?: return null
        val now = host.now()
        if (now - c.at > reportWindowMs) return null
        val p = profiles[c.pkg] ?: return null
        if (!p.canReport) return null
        protectUntil[p.pkg] = now + 25_000 // لا سحب ولا إخفاء والمستخدم يبلّغ
        pendingScroll = null
        pendingReport = true
        if (job == null) return 0L
        return null // يبدأ بعد ما يخلص الإجراء الحالي
    }

    fun tick(host: FeedHost): Long? {
        val now = host.now()
        val j = job
        if (j != null) {
            if (waitingSince >= 0) {
                if (host.userBusy() && now - waitingSince < 3_000) return 300L
                waitingSince = -1
            }
            val d = j.engine.tick(now)
            if (d != null) return d
            finish(j, now)
            job = null
            return 400L + rnd.nextLong(0, 300)
        }
        if (pendingReport) {
            pendingReport = false
            val c = candidate ?: return null
            val p = profiles[c.pkg] ?: return null
            policy.throttle.record(ActionKind.REPORT, now)
            job = Job(JobKind.REPORT, FlowEngine(host, p, FlowEngine.report(p), null, finder(p, c), rnd), p, c.handle)
            val sw = c.swipe
            if (sw != null) { host.swipe(sw.reversed()); c.swipe = null; return 900L } // نرجّع المنشور أول
            return 200L
        }
        val c = pendingScroll ?: return null
        pendingScroll = null
        val p = profiles[c.pkg] ?: return null
        if (!policy.scrollAllowed(c.key, p.pkg, now) || (protectUntil[p.pkg] ?: 0) > now) return null
        val root = host.screen() ?: return null
        val post = PostLocator.refind(root, c.key, c.handle, p, c.box) ?: return null // انخفى/انشال خلاص
        val sw = ScrollPlanner.past(post.node.box, post.list.box, rnd) ?: return null
        if (host.swipe(sw)) {
            c.swipe = sw
            policy.scrolled(c.key, now)
            listener.onScrolled(p.pkg)
        }
        return null
    }

    private fun finish(j: Job, now: Long) {
        val pkg = j.profile.pkg
        val kind = when (j.kind) { JobKind.HIDE -> ActionKind.HIDE; JobKind.BLOCK -> ActionKind.BLOCK; JobKind.REPORT -> ActionKind.REPORT }
        when (j.engine.outcome) {
            Outcome.DONE -> {
                policy.throttle.success(kind, pkg)
                when (j.kind) {
                    JobKind.HIDE -> listener.onHidden(pkg)
                    JobKind.BLOCK -> j.handle?.let { policy.strikes.markBlocked(pkg, it); listener.onBlocked(pkg, it) }
                    JobKind.REPORT -> listener.onReport(pkg, Outcome.DONE)
                }
            }
            Outcome.LIMITED -> {
                policy.throttle.limitWarning(pkg, now)
                listener.onLimited(pkg, policy.throttle.pausedUntil(pkg))
                if (j.kind == JobKind.REPORT) listener.onReport(pkg, Outcome.LIMITED)
            }
            else -> {
                if (j.kind == JobKind.REPORT) listener.onReport(pkg, j.engine.outcome)
                else { policy.throttle.failure(kind, pkg, now); listener.onFailed(pkg, kind, j.engine.failReason) }
            }
        }
    }

    private fun finder(p: AppProfile, c: Candidate): (Snap) -> Post? = { root ->
        PostLocator.refind(root, c.key, c.handle, p, c.box)
    }

    /** التطبيق تغيّر: نلغي اللي ما بدأ. */
    fun cancel() { job = null; pendingScroll = null; pendingReport = false; waitingSince = -1 }
}
