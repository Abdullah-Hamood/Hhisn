package om.hisn

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock

/**
 * الشاشة الرئيسية (اللانشر) وواجهة النظام: حِصن ما يفحصها، لأن أدواتها (الساعة، الطقس، الصور…)
 * كانت تنغطى بالغلط. نقرا كل تطبيقات «الشاشة الرئيسية» المثبتة (هونر، أوبو، شاومي، سامسونج…).
 */
object Launchers {
    private val SYSTEM = setOf("com.android.systemui", "android")
    @Volatile private var cache: Set<String> = emptySet()
    @Volatile private var at = 0L

    fun isLauncherOrSystem(ctx: Context, pkg: String?): Boolean {
        if (pkg == null) return false
        if (pkg in SYSTEM) return true
        val now = SystemClock.elapsedRealtime()
        if (cache.isEmpty() || now - at > 10 * 60_000L) {
            cache = try {
                val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                ctx.packageManager.queryIntentActivities(i, PackageManager.MATCH_ALL)
                    .mapNotNull { it.activityInfo?.packageName }.toSet()
            } catch (_: Exception) { emptySet() }
            at = now
        }
        return pkg in cache
    }
}
