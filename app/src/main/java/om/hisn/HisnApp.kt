package om.hisn

import android.app.Application
import android.content.Context

/** لغة الواجهة: العربي هو الأساس من أول تشغيل، وتنطبق على سياق التطبيق كامل. */
class HisnApp : Application() {
    override fun attachBaseContext(base: Context) = super.attachBaseContext(Lang.wrap(base))

    override fun onCreate() {
        super.onCreate()
        Lang.ensureDefault(this)
    }
}
