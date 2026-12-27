package om.hisn.core.lock

/**
 * قفل حِصن: رمز يمسكه شخص الثقة، يحمي «الإيقاف» و«التخفيف» و«الحذف».
 *
 * مبادئ:
 * - تقوية الحماية ما تحتاج رمز أبد. الإيقاف والتخفيف يحتاجون.
 * - بعد الرمز الصحيح تنفتح «نافذة» قصيرة (5 دقايق) تقدر تغيّر فيها وتروح للإعدادات وتلغي المدير.
 * - محاولات غلط كثيرة = انتظار يتضاعف (30 ث، دقيقة، دقيقتين… لين ساعة).
 * - رمز الاسترجاع (عند شخص الثقة) يشيل القفل كامل عشان تضبطه من جديد.
 * - «فتح بمهلة»: لو الرمز ضاع أو شخص الثقة مو موجود، تطلب الفتح وتنتظر (24-72 ساعة)،
 *   والحماية شغّالة طول المهلة، وينكتب في سجل المحاولات. هذا الباب الشرعي للخروج، عشان التطبيق
 *   يكون ثابت بس مو «محبس».
 */
data class LockState(
    val pinHash: String? = null,
    val recoveryHash: String? = null,
    val failures: Int = 0,
    val lockedUntil: Long = 0,
    val openUntil: Long = 0,
    val delayMs: Long = Lock.DEFAULT_DELAY,
    val unlockRequestedAt: Long = 0,
    /** يحرس صفحات حِصن في إعدادات أندرويد (إلغاء المدير، معلومات التطبيق، إمكانية الوصول، VPN). */
    val settingsGuard: Boolean = true,
    /** إيميل شخص الثقة مخفي جزئيًا (للعرض بس)، مثل a•••@gmail.com */
    val holderHint: String? = null,
    val setAt: Long = 0,
) {
    val isSet: Boolean get() = pinHash != null

    fun serialize(): String = listOf(
        "v=1", "pin=${pinHash ?: ""}", "rec=${recoveryHash ?: ""}", "fail=$failures", "lockedUntil=$lockedUntil",
        "openUntil=$openUntil", "delay=$delayMs", "req=$unlockRequestedAt", "guard=${if (settingsGuard) 1 else 0}",
        "hint=${(holderHint ?: "").replace('\n', ' ')}", "setAt=$setAt",
    ).joinToString("\n")

    companion object {
        fun parse(text: String?): LockState {
            if (text.isNullOrBlank()) return LockState()
            val m = text.lineSequence().mapNotNull { l -> l.indexOf('=').takeIf { it > 0 }?.let { l.substring(0, it) to l.substring(it + 1) } }.toMap()
            fun l(k: String, d: Long) = m[k]?.toLongOrNull() ?: d
            return LockState(
                pinHash = m["pin"]?.ifEmpty { null },
                recoveryHash = m["rec"]?.ifEmpty { null },
                failures = m["fail"]?.toIntOrNull() ?: 0,
                lockedUntil = l("lockedUntil", 0),
                openUntil = l("openUntil", 0),
                delayMs = Lock.clampDelay(l("delay", Lock.DEFAULT_DELAY)),
                unlockRequestedAt = l("req", 0),
                settingsGuard = m["guard"] != "0",
                holderHint = m["hint"]?.ifEmpty { null },
                setAt = l("setAt", 0),
            )
        }
    }
}

/** الأشياء اللي القفل يحميها. */
enum class Act {
    TURN_OFF,          // إيقاف حجب المواقع أو فحص الشاشة أو النصوص أو التنظيف
    WEAKEN,            // تخفيف إعداد (حساسية أخف، يوتيوب متوسط، DNS الشبكة، موفّر البطارية…)
    CLEAR_LOG,         // مسح سجل المواقع المحجوبة أو سجل محاولات الإيقاف
    CHANGE_LOCK,       // تغيير الرمز، تقصير المهلة، إطفاء حراسة الإعدادات
    REMOVE_LOCK,       // شيل القفل
    DEACTIVATE_ADMIN,  // إلغاء «مدير الجهاز»
    UNINSTALL,         // حذف حِصن
}

sealed class Verify {
    object Ok : Verify()
    /** رمز الاسترجاع: القفل انشال كامل. */
    object Recovered : Verify()
    data class Wrong(val triesBeforeWait: Int) : Verify()
    data class Wait(val untilMs: Long) : Verify()
    object NotSet : Verify()
}

sealed class DelayStatus {
    object None : DelayStatus()
    data class Waiting(val readyAt: Long) : DelayStatus()
    data class Ready(val readyAt: Long) : DelayStatus()
}

object Lock {
    const val HOUR = 3_600_000L
    const val DEFAULT_DELAY = 24 * HOUR
    val DELAYS = listOf(24 * HOUR, 48 * HOUR, 72 * HOUR)
    const val OPEN_WINDOW = 5 * 60_000L
    /** بعد ما تخلص المهلة: نافذة أطول شوي عشان تلحق تشيل المدير وتحذف. */
    const val DELAY_OPEN_WINDOW = 30 * 60_000L
    const val FREE_TRIES = 5
    const val FIRST_WAIT = 30_000L
    const val MAX_WAIT = HOUR

    fun clampDelay(d: Long): Long = DELAYS.minByOrNull { kotlin.math.abs(it - d) }!!

    fun isOpen(s: LockState, now: Long) = !s.isSet || now < s.openUntil

    /** هل الإجراء مسموح الحين بدون رمز؟ */
    fun allows(s: LockState, act: Act, now: Long): Boolean = isOpen(s, now)

    fun waitFor(failures: Int): Long =
        if (failures < FREE_TRIES) 0 else minOf(MAX_WAIT, FIRST_WAIT shl minOf(failures - FREE_TRIES, 20))

    /** يجرب الرمز (أو رمز الاسترجاع). يرجع الحالة الجديدة والنتيجة. */
    fun verify(s: LockState, input: String, now: Long): Pair<LockState, Verify> {
        if (!s.isSet) return s to Verify.NotSet
        if (now < s.lockedUntil) return s to Verify.Wait(s.lockedUntil)
        if (Pin.verify(input, s.pinHash)) {
            return s.copy(failures = 0, lockedUntil = 0, openUntil = now + OPEN_WINDOW, unlockRequestedAt = 0) to Verify.Ok
        }
        if (s.recoveryHash != null && Pin.looksLikeRecovery(input) && Pin.verify(input, s.recoveryHash)) {
            return removed(s) to Verify.Recovered
        }
        val f = s.failures + 1
        val w = waitFor(f)
        val ns = s.copy(failures = f, lockedUntil = if (w > 0) now + w else 0)
        return ns to (if (w > 0) Verify.Wait(now + w) else Verify.Wrong(FREE_TRIES - f))
    }

    /** يضبط القفل أول مرة (أو يغيّر الرمز وهو مفتوح). */
    fun set(s: LockState, pinHash: String, recoveryHash: String, now: Long, delayMs: Long = s.delayMs, holderHint: String? = null): LockState? {
        if (s.isSet && !isOpen(s, now)) return null
        return s.copy(pinHash = pinHash, recoveryHash = recoveryHash, failures = 0, lockedUntil = 0,
            openUntil = 0, delayMs = clampDelay(delayMs), unlockRequestedAt = 0, holderHint = holderHint, setAt = now)
    }

    /** يشيل القفل (يحتاج النافذة مفتوحة، أو رمز الاسترجاع). يخلي إعداد المهلة والحراسة. */
    fun removed(s: LockState) = LockState(delayMs = s.delayMs, settingsGuard = s.settingsGuard)

    fun remove(s: LockState, now: Long): LockState? = if (isOpen(s, now)) removed(s) else null

    /** نقفل النافذة على طول (مثلًا لما تطلع من التطبيق). */
    fun close(s: LockState) = s.copy(openUntil = 0)

    /** تغيير المهلة: إطالتها مسموحة دائمًا، تقصيرها يحتاج الرمز. */
    fun setDelay(s: LockState, delayMs: Long, now: Long): LockState? {
        val d = clampDelay(delayMs)
        return if (d >= s.delayMs || isOpen(s, now)) s.copy(delayMs = d) else null
    }

    /** تشغيل حراسة الإعدادات مسموح دائمًا، إطفاؤها يحتاج الرمز. */
    fun setGuard(s: LockState, on: Boolean, now: Long): LockState? =
        if (on || isOpen(s, now)) s.copy(settingsGuard = on) else null

    // ---- الفتح بمهلة ----

    fun requestDelayed(s: LockState, now: Long): LockState =
        if (!s.isSet || s.unlockRequestedAt > 0) s else s.copy(unlockRequestedAt = now)

    fun cancelDelayed(s: LockState) = s.copy(unlockRequestedAt = 0)

    fun delayStatus(s: LockState, now: Long): DelayStatus {
        if (!s.isSet || s.unlockRequestedAt <= 0) return DelayStatus.None
        val at = s.unlockRequestedAt + s.delayMs
        return if (now >= at) DelayStatus.Ready(at) else DelayStatus.Waiting(at)
    }

    /** بعد ما تخلص المهلة: نفتح نافذة 30 دقيقة. الطلب ينمسح (لو ما استخدمتها، تطلب من جديد). */
    fun claimDelayed(s: LockState, now: Long): LockState? =
        if (delayStatus(s, now) is DelayStatus.Ready) s.copy(unlockRequestedAt = 0, openUntil = now + DELAY_OPEN_WINDOW, failures = 0, lockedUntil = 0) else null
}

/** هل تغيير إعداد «يخفف» الحماية؟ (قوة كل خيار رقم: الأكبر أقوى). */
object Strength {
    fun weakens(old: Int, new: Int) = new < old
    fun weakens(oldOn: Boolean, newOn: Boolean) = oldOn && !newOn
}
