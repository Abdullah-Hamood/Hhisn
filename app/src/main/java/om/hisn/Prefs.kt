package om.hisn

import android.content.Context
import android.content.SharedPreferences
import om.hisn.core.vision.Sensitivity

/** ماذا نسوي لما ينكتب بحث إباحي. */
enum class SearchMode { OFF, WARN, CLEAR }

/** إعدادات حِصن المحفوظة على الجهاز. */
class Prefs(ctx: Context) {
    private val sp: SharedPreferences = ctx.applicationContext.getSharedPreferences("hisn", Context.MODE_PRIVATE)

    /** المستخدم يبغى الحماية شغّالة (نستخدمه عند إعادة التشغيل). */
    var enabled: Boolean
        get() = sp.getBoolean("enabled", false)
        set(v) = sp.edit().putBoolean("enabled", v).apply()

    /** شاف شاشة «لنبدأ معاً» (خطوات الصلاحيات) أول مرة. */
    var onboarded: Boolean
        get() = sp.getBoolean("onboarded", false)
        set(v) = sp.edit().putBoolean("onboarded", v).apply()

    var youtubeStrict: Boolean
        get() = sp.getBoolean("yt_strict", true)
        set(v) = sp.edit().putBoolean("yt_strict", v).apply()

    /** true = Cloudflare للعائلات، false = DNS الشبكة */
    var familyDns: Boolean
        get() = sp.getBoolean("family_dns", true)
        set(v) = sp.edit().putBoolean("family_dns", v).apply()

    var totalBlocked: Long
        get() = sp.getLong("total_blocked", 0)
        set(v) = sp.edit().putLong("total_blocked", v).apply()

    var listCount: Int
        get() = sp.getInt("list_count", 0)
        set(v) = sp.edit().putInt("list_count", v).apply()

    /** وقت آخر تحديث ناجح للقائمة (0 = المضمّنة) */
    var lastUpdate: Long
        get() = sp.getLong("last_update", 0)
        set(v) = sp.edit().putLong("last_update", v).apply()

    var lastUpdateAttempt: Long
        get() = sp.getLong("last_update_attempt", 0)
        set(v) = sp.edit().putLong("last_update_attempt", v).apply()

    var cacheKey: String?
        get() = sp.getString("cache_key", null)
        set(v) = sp.edit().putString("cache_key", v).apply()

    // ---- المرحلة 2: فحص الشاشة ----

    /** المستخدم شغّل فحص الشاشة (بعد إعادة التشغيل نذكّره، لأن أندرويد يطلب موافقة جديدة). */
    var guardEnabled: Boolean
        get() = sp.getBoolean("guard_enabled", false)
        set(v) = sp.edit().putBoolean("guard_enabled", v).apply()

    var guardMode: GuardMode
        get() = GuardMode.values().getOrElse(sp.getInt("guard_mode", 0)) { GuardMode.BLUR }
        set(v) = sp.edit().putInt("guard_mode", v.ordinal).apply()

    var sensitivity: Sensitivity
        get() = Sensitivity.values().getOrElse(sp.getInt("sensitivity", 1)) { Sensitivity.BALANCED }
        set(v) = sp.edit().putInt("sensitivity", v.ordinal).apply()

    var batterySaver: Boolean
        get() = sp.getBoolean("battery_saver", false)
        set(v) = sp.edit().putBoolean("battery_saver", v).apply()

    // ---- المرحلة 3: فحص النصوص (يشتغل مع «مساعد حِصن») ----

    var textGuardEnabled: Boolean
        get() = sp.getBoolean("text_guard", true)
        set(v) = sp.edit().putBoolean("text_guard", v).apply()

    var searchMode: SearchMode
        get() = SearchMode.values().getOrElse(sp.getInt("search_mode", 2)) { SearchMode.CLEAR }
        set(v) = sp.edit().putInt("search_mode", v.ordinal).apply()

    // ---- المرحلة 4: تنظيف الصفحة ----

    /** نسحب المنشور الإباحي بعيد عن الشاشة. */
    var feedScroll: Boolean
        get() = sp.getBoolean("feed_scroll", true)
        set(v) = sp.edit().putBoolean("feed_scroll", v).apply()

    /** نضغط «غير مهتم»/إخفاء على المنشور. */
    var feedHide: Boolean
        get() = sp.getBoolean("feed_hide", true)
        set(v) = sp.edit().putBoolean("feed_hide", v).apply()

    /** نحظر الحساب اللي ينشر إباحي. طافي افتراضيًا: خطر تقييد حساب المستخدم + الحظر بالغلط مزعج. */
    var feedBlock: Boolean
        get() = sp.getBoolean("feed_block", false)
        set(v) = sp.edit().putBoolean("feed_block", v).apply()

    /** زر «بلّغ» تحت الشاشة بعد الكشف (البلاغ نفسه ما يصير إلا بضغطة المستخدم). */
    var feedReportButton: Boolean
        get() = sp.getBoolean("feed_report_btn", true)
        set(v) = sp.edit().putBoolean("feed_report_btn", v).apply()

    /** حالة حدود السرعة (أوقات بس). */
    var feedThrottle: String?
        get() = sp.getString("feed_throttle", null)
        set(v) = sp.edit().putString("feed_throttle", v).apply()

    /** الحسابات اللي حظرها حِصن: (تطبيق، اسم، وقت). تنحفظ على الجهاز بس، آخر 300. */
    fun blockedAccounts(): List<Triple<String, String, Long>> =
        (sp.getString("blocked_accounts", "") ?: "").lineSequence().mapNotNull { l ->
            val p = l.split('\t'); if (p.size == 3) Triple(p[0], p[1], p[2].toLongOrNull() ?: 0) else null
        }.toList()

    fun addBlockedAccount(pkg: String, handle: String, at: Long) {
        val clean = handle.replace('\t', ' ').replace('\n', ' ')
        val all = blockedAccounts().filterNot { it.first == pkg && it.second == clean } + Triple(pkg, clean, at)
        sp.edit().putString("blocked_accounts", all.takeLast(300).joinToString("\n") { "${it.first}\t${it.second}\t${it.third}" }).apply()
    }

    fun clearBlockedAccounts() = sp.edit().remove("blocked_accounts").apply()

    // ---- المرحلة 6: حجب الإعلانات (مفتاح مستقل عن الحجب الإباحي) ----

    /** تغبيش المنشورات الممولة (إعلانات داخل الخلاصة) في تويتر وإنستقرام وغيرها. يحتاج «مساعد حِصن». */
    var feedAdsHide: Boolean
        get() = sp.getBoolean("feed_ads_hide", true)
        set(v) = sp.edit().putBoolean("feed_ads_hide", v).apply()

    var adsEnabled: Boolean
        get() = sp.getBoolean("ads_enabled", true)
        set(v) = sp.edit().putBoolean("ads_enabled", v).apply()

    /** معرّفات القوائم المشغّلة (AdLists). */
    var adsLists: Set<String>
        get() = sp.getStringSet("ads_lists", null)?.toSet() ?: om.hisn.core.ads.AdLists.DEFAULT_IDS
        set(v) = sp.edit().putStringSet("ads_lists", v.toSet()).apply()

    /** نطاقات سمح لها المستخدم من الإعلانات (ما تأثر على الحجب الإباحي). */
    /** مواقع سمح لها المستخدم من سجل المحجوب (بعد رمز القفل). تمر على القائمة الإباحية بس. */
    var siteAllow: Set<String>
        get() = sp.getStringSet("site_allow", null)?.toSet() ?: emptySet()
        set(v) = sp.edit().putStringSet("site_allow", v.toSet()).apply()

    var adsUserAllow: Set<String>
        get() = sp.getStringSet("ads_user_allow", null)?.toSet() ?: emptySet()
        set(v) = sp.edit().putStringSet("ads_user_allow", v.toSet()).apply()

    var adsTotalBlocked: Long
        get() = sp.getLong("ads_total_blocked", 0)
        set(v) = sp.edit().putLong("ads_total_blocked", v).apply()

    var adsCount: Int
        get() = sp.getInt("ads_count", 0)
        set(v) = sp.edit().putInt("ads_count", v).apply()

    var adsLastUpdate: Long
        get() = sp.getLong("ads_last_update", 0)
        set(v) = sp.edit().putLong("ads_last_update", v).apply()

    fun adsCacheKey(id: String): String? = sp.getString("ads_cache_$id", null)
    fun setAdsCacheKey(id: String, key: String?) = sp.edit().putString("ads_cache_$id", key).apply()
}
