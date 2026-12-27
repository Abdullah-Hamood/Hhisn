package om.hisn.core.feed

import kotlin.random.Random

/** اللي يسويه التطبيق فعليًا على الشاشة (في أندرويد: خدمة إمكانية الوصول). */
interface UiDriver {
    /** الشاشة الحين (null = ما قدرنا نقراها). */
    fun screen(): Snap?
    fun click(n: Snap): Boolean
    fun back(): Boolean
}

/** وش يسوي الضغط على الشاشة: يفتح قائمة؟ يسكّرها؟ يدخل صفحة الحساب؟ */
enum class Effect { NONE, OPEN, CLOSE_ALL, ENTER, LEAVE }

enum class StepKind {
    /** زر «المزيد» في المنشور نفسه. */
    MENU,
    /** زر بالاسم في أي مكان على الشاشة. */
    TAP,
    /** اسم الناشر في المنشور (يفتح صفحة الحساب). */
    AUTHOR,
    BACK,
    /** خطوات البلاغ المتغيّرة: سبب ← إرسال ← تم. */
    REPORT_LOOP,
}

class Step(
    val kind: StepKind,
    val labels: LabelSet? = null,
    val effect: Effect = Effect.NONE,
    /** لو ما لقيناه: نكمل عادي. */
    val optional: Boolean = false,
    /** لو ما لقيناه: نسكّر اللي فتحناه ونجرب الطريق الثاني (fallback). */
    val tryFallback: Boolean = false,
)

enum class Outcome { RUNNING, DONE, FAILED, LIMITED, HANDOFF }

/**
 * ينفّذ سلسلة ضغطات خطوة خطوة، بفواصل مثل الإنسان (مو كلها مرة وحدة).
 * التطبيق ينادي [tick] ويستنى المدة اللي ترجع، لين ترجع null.
 * - قبل كل خطوة: لو التطبيق طلّع تحذير تقييد → نسكّر ونوقف (LIMITED).
 * - لو خطوة ما لقت زرها خلال [timeoutMs]: نرجع (Back) بعدد اللي فتحناه، ونعتبرها فشل.
 * - البلاغ: لو ما قدرنا نكمله، نخلي الشاشة مفتوحة للمستخدم يكمله بنفسه (HANDOFF) وما نرجع.
 */
class FlowEngine(
    private val driver: UiDriver,
    private val profile: AppProfile,
    private val steps: List<Step>,
    private val fallback: List<Step>? = null,
    /** يلقى المنشور على الشاشة الحالية. */
    private val findPost: (Snap) -> Post?,
    private val rnd: Random = Random.Default,
    val timeoutMs: Long = 2_500,
) {
    var outcome = Outcome.RUNNING; private set
    var failReason: String? = null; private set

    private var list = steps
    private var usedFallback = false
    private var i = 0
    private var stepStart = -1L
    private var sheets = 0
    private var pages = 0
    private var backsLeft = 0
    private var endAfterBacks = Outcome.FAILED
    private val reportTapped = HashSet<String>()
    private var reportSubmitted = false
    private var reportRounds = 0

    /** الفاصل بين ضغطتين: 0.65–1.4 ثانية. */
    fun pace(): Long = 650L + rnd.nextLong(0, 750)

    fun tick(now: Long): Long? {
        if (outcome != Outcome.RUNNING) return null
        if (backsLeft > 0) {
            driver.back(); backsLeft--
            if (backsLeft > 0) return 350L + rnd.nextLong(0, 200)
            return finishBacks()
        }
        if (i >= list.size) { outcome = Outcome.DONE; return null }
        if (stepStart < 0) stepStart = now
        val root = driver.screen() ?: return retry(now, "screen")
        if (LimitWarning.onScreen(root)) {
            failReason = "limit"
            return bail(Outcome.LIMITED)
        }
        val step = list[i]
        when (step.kind) {
            StepKind.BACK -> { driver.back(); apply(step.effect); return advance() }
            StepKind.MENU, StepKind.AUTHOR -> {
                val post = findPost(root) ?: return retry(now, "post")
                val target = if (step.kind == StepKind.MENU) PostLocator.menuButton(post.node, profile)
                    else post.author?.node?.clickTarget()
                target ?: return retry(now, step.kind.name.lowercase())
                if (!driver.click(target)) return retry(now, "click")
                apply(step.effect); return advance()
            }
            StepKind.TAP -> {
                val labels = step.labels ?: return advance()
                val target = PostLocator.find(root, labels) ?: return retry(now, "tap")
                if (!driver.click(target)) return retry(now, "click")
                apply(step.effect); return advance()
            }
            StepKind.REPORT_LOOP -> return reportRound(root, now)
        }
    }

    private fun reportRound(root: Snap, now: Long): Long? {
        fun pick(ls: LabelSet): Snap? = root.walk().filter { n -> ls.matches(n) && n.labels.none { LabelSet.norm(it) in reportTapped } }
            .mapNotNull { it.clickTarget() }.minByOrNull { it.box.top }
        val done = PostLocator.find(root, profile.reportDone)
        if (reportSubmitted && done != null) { driver.click(done); sheets = 0; outcome = Outcome.DONE; return null }
        val reason = pick(profile.reportReason)
        val submit = if (reason == null) pick(profile.reportSubmit) else null
        val t = reason ?: submit
        if (t == null || reportRounds >= 6) {
            if (now - stepStart < timeoutMs && reportRounds < 6) return 300L
            // ما في شي نعرفه: لو أرسلنا خلاص = تم، وإلا نخليه للمستخدم
            outcome = if (reportSubmitted) Outcome.DONE else Outcome.HANDOFF
            return null
        }
        if (!driver.click(t)) return retry(now, "click")
        for (l in t.labels) reportTapped += LabelSet.norm(l)
        root.walk().filter { it.clickTarget() === t }.forEach { n -> n.labels.forEach { reportTapped += LabelSet.norm(it) } }
        if (submit != null) reportSubmitted = true
        reportRounds++
        stepStart = now
        return pace()
    }

    private fun apply(e: Effect) {
        when (e) {
            Effect.NONE -> {}
            Effect.OPEN -> sheets++
            Effect.CLOSE_ALL -> sheets = 0
            Effect.ENTER -> { sheets = 0; pages++ }
            Effect.LEAVE -> { sheets = 0; if (pages > 0) pages-- }
        }
    }

    private fun advance(): Long? {
        i++; stepStart = -1
        if (i >= list.size) {
            if (pages > 0) { backsLeft = pages; pages = 0; endAfterBacks = Outcome.DONE; return pace() }
            outcome = Outcome.DONE; return null
        }
        return pace()
    }

    private fun retry(now: Long, why: String): Long? {
        if (now - stepStart < timeoutMs) return 250L
        val step = list[i]
        if (step.optional) return advance()
        failReason = why
        if (isReport()) {
            // البلاغ: لو فتحنا القائمة، نخليها مفتوحة للمستخدم يكمل بنفسه
            outcome = if (i == 0) Outcome.FAILED else Outcome.HANDOFF
            return null
        }
        if (step.tryFallback && fallback != null && !usedFallback) {
            usedFallback = true
            val b = sheets + pages
            list = fallback; i = 0; stepStart = -1; sheets = 0; pages = 0
            if (b > 0) { backsLeft = b; endAfterBacks = Outcome.RUNNING; return 350L }
            return pace()
        }
        return bail(Outcome.FAILED)
    }

    private fun isReport() = steps.any { it.kind == StepKind.REPORT_LOOP }

    private fun bail(o: Outcome): Long? {
        val b = sheets + pages
        sheets = 0; pages = 0
        if (b > 0) { backsLeft = b; endAfterBacks = o; return 300L }
        outcome = o; return null
    }

    private fun finishBacks(): Long? {
        if (endAfterBacks == Outcome.RUNNING) return pace() // نبدأ الطريق الثاني
        outcome = endAfterBacks; return null
    }

    companion object {
        /** «غير مهتم»: المزيد ← غير مهتم. */
        fun hide(p: AppProfile) = listOf(
            Step(StepKind.MENU, effect = Effect.OPEN),
            Step(StepKind.TAP, p.hide, Effect.CLOSE_ALL),
        )

        /** الحظر من قائمة المنشور (لو فيها)، وإلا من صفحة الحساب. */
        fun block(p: AppProfile): Pair<List<Step>, List<Step>?> {
            val confirm = Step(StepKind.TAP, p.blockConfirm, Effect.CLOSE_ALL, optional = p.blockConfirm.isEmpty)
            val viaMenu = if (p.menu.isEmpty) null else listOf(
                Step(StepKind.MENU, effect = Effect.OPEN),
                Step(StepKind.TAP, p.block, Effect.OPEN, tryFallback = true),
                confirm,
            )
            val viaProfile = if (p.profileMenu.isEmpty) null else listOf(
                Step(StepKind.AUTHOR, effect = Effect.ENTER),
                Step(StepKind.TAP, p.profileMenu, Effect.OPEN),
                Step(StepKind.TAP, p.block, Effect.OPEN),
                confirm,
                Step(StepKind.BACK, effect = Effect.LEAVE),
            )
            return if (viaMenu != null) viaMenu to viaProfile else (viaProfile ?: emptyList()) to null
        }

        /** البلاغ (بس لما المستخدم يضغط «بلّغ»): المزيد ← إبلاغ ← السبب ← إرسال. */
        fun report(p: AppProfile) = listOf(
            Step(StepKind.MENU, effect = Effect.OPEN),
            Step(StepKind.TAP, p.report, Effect.OPEN),
            Step(StepKind.REPORT_LOOP),
        )
    }
}
