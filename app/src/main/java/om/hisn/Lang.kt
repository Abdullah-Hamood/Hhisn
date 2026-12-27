package om.hisn

import android.app.Activity
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import java.util.Locale

/**
 * لغة الواجهة: العربية (الافتراضي دائمًا) أو الإنجليزية أو لغة الجوال. بدون androidx.
 * أول تشغيل يطلع بالعربي حتى لو الجوال إنجليزي، والإنجليزي ترجمة يختارها المستخدم.
 *  - أندرويد 13 فما فوق: لغة التطبيق من النظام (LocaleManager)، وتظهر بعد في إعدادات أندرويد ← اللغات ← لغة التطبيق.
 *  - أقدم من 13: نغيّر الإعدادات (Configuration) لكل شاشة وخدمة في attachBaseContext.
 * العربية هي الأساس (values/)، والإنجليزية في values-en/. أي لغة جوال ثانية تطلع بالعربي.
 */
object Lang {
    const val SYSTEM = "system"
    const val AR = "ar"
    const val EN = "en"
    private const val KEY = "ui_lang"
    private const val INIT = "ui_lang_init"

    private fun sp(ctx: Context) = ctx.getSharedPreferences("hisn", Context.MODE_PRIVATE)

    /** الاختيار المحفوظ. */
    fun choice(ctx: Context): String {
        if (Build.VERSION.SDK_INT >= 33) {
            // ممكن المستخدم غيّرها من إعدادات أندرويد مباشرة
            val lm = ctx.getSystemService(LocaleManager::class.java)
            val l = lm?.applicationLocales
            if (l != null) return if (l.isEmpty) SYSTEM else norm(l[0].language)
        }
        return norm(sp(ctx).getString(KEY, AR) ?: AR)
    }

    /** أول تشغيل: نثبّت العربي كلغة التطبيق (أندرويد 13+) قبل ما تنفتح أي شاشة. */
    fun ensureDefault(ctx: Context) {
        val p = sp(ctx)
        if (p.getBoolean(INIT, false)) return
        p.edit().putBoolean(INIT, true).putString(KEY, p.getString(KEY, AR) ?: AR).apply()
        if (Build.VERSION.SDK_INT >= 33) {
            val lm = ctx.getSystemService(LocaleManager::class.java) ?: return
            val c = norm(p.getString(KEY, AR) ?: AR)
            if (c != SYSTEM && lm.applicationLocales.isEmpty) lm.applicationLocales = LocaleList.forLanguageTags(c)
        }
    }

    private fun norm(v: String) = when (v) { AR, EN -> v; else -> SYSTEM }

    /** يحفظ الاختيار ويطبقه. على أندرويد 13+ النظام يعيد فتح الشاشات بنفسه، وعلى الأقدم نعيد فتح الشاشة. */
    fun set(a: Activity, v: String) {
        val c = norm(v)
        sp(a).edit().putString(KEY, c).apply()
        if (Build.VERSION.SDK_INT >= 33) {
            val lm = a.getSystemService(LocaleManager::class.java) ?: return
            lm.applicationLocales = if (c == SYSTEM) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(c)
        } else {
            Locale.setDefault(target(c))
            a.recreate()
        }
    }

    private fun target(c: String): Locale =
        if (c == SYSTEM) Resources.getSystem().configuration.locales[0] else Locale.forLanguageTag(c)

    /** للاستخدام في attachBaseContext (شاشات، خدمات، التطبيق، المستقبلات). */
    fun wrap(base: Context): Context {
        if (Build.VERSION.SDK_INT >= 33) return base
        val c = norm(sp(base).getString(KEY, AR) ?: AR)
        if (c == SYSTEM) return base
        val loc = Locale.forLanguageTag(c)
        Locale.setDefault(loc)
        val conf = Configuration(base.resources.configuration)
        conf.setLocale(loc)
        conf.setLocales(LocaleList(loc))
        conf.setLayoutDirection(loc)
        return base.createConfigurationContext(conf)
    }

    /** هل الواجهة الحين بالإنجليزي؟ (حسب الموارد اللي انختارت فعلاً) */
    fun isEn(ctx: Context) = ctx.resources.getBoolean(R.bool.ui_is_en)

    /** لغة الأرقام حسب نصوص الواجهة (عربي = أرقام عربية مثل قبل). */
    fun numberLocale(ctx: Context): Locale = if (isEn(ctx)) Locale.US else Locale.forLanguageTag("ar")
}
