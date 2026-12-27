package om.hisn

import android.app.Application
import android.content.Context

/** بس عشان لغة الواجهة تنطبق على سياق التطبيق كامل (أندرويد أقدم من 13). */
class HisnApp : Application() {
    override fun attachBaseContext(base: Context) = super.attachBaseContext(Lang.wrap(base))
}
