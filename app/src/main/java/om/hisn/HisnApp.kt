package om.hisn

import android.app.Application
import android.content.Context

/** لغة الواجهة: العربي هو الأساس من أول تشغيل، وتنطبق على سياق التطبيق كامل. */
class HisnApp : Application() {
    override fun attachBaseContext(base: Context) = super.attachBaseContext(Lang.wrap(base))

    override fun onCreate() {
        super.onCreate()
        Lang.ensureDefault(this)
        // لو التطبيق طاح، نسجّل السبب في سجل التشغيل عشان يطلع في «نسخ التفاصيل» المرة الجاية
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, ex ->
            try { StartTrace.error(this, "CRASH in ${t.name}", ex) } catch (_: Throwable) {}
            prev?.uncaughtException(t, ex)
        }
    }
}
