package om.hisn

import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings

/**
 * مساعدة للجوالات اللي تمنع الصلاحيات (هونر/هواوي، أوبو/ريلمي/ون بلس، شاومي، فيفو، سامسونج...).
 * - أندرويد 13+: التطبيقات اللي تنزّلت من برا المتجر صلاحية «الوصول» تطلع لها رمادية لين تسمح بـ «الإعدادات المقيّدة».
 * - شركات كثيرة توقف التطبيقات في الخلفية: لازم «تشغيل تلقائي» و«بدون تقييد البطارية».
 * كل الأزرار تفتح صفحات النظام بس، وحِصن ما يغيّر شي بنفسه.
 */
object PhoneHelp {
    private val brand get() = (Build.MANUFACTURER + " " + Build.BRAND).lowercase()

    fun isHuaweiHonor() = "huawei" in brand || "honor" in brand
    fun isOppoFamily() = "oppo" in brand || "realme" in brand || "oneplus" in brand
    fun isXiaomi() = "xiaomi" in brand || "redmi" in brand || "poco" in brand
    fun isVivo() = "vivo" in brand || "iqoo" in brand
    fun isSamsung() = "samsung" in brand

    /** خطوات مكتوبة حسب نوع الجوال. */
    fun steps(a: Activity): String = buildString {
        if (Build.VERSION.SDK_INT >= 33) append(a.getString(R.string.help_restricted)).append("\n\n")
        append(a.getString(when {
            isHuaweiHonor() -> R.string.help_honor
            isOppoFamily() -> R.string.help_oppo
            isXiaomi() -> R.string.help_xiaomi
            isVivo() -> R.string.help_vivo
            isSamsung() -> R.string.help_samsung
            else -> R.string.help_generic
        }))
        append("\n\n").append(a.getString(R.string.help_battery))
    }

    fun show(a: Activity) {
        AlertDialog.Builder(a).setTitle(R.string.help_title).setMessage(steps(a))
            .setPositiveButton(R.string.help_app_info) { _, _ -> openAppInfo(a) }
            .setNeutralButton(R.string.help_autostart) { _, _ -> openAutostart(a) }
            .setNegativeButton(R.string.help_battery_btn) { _, _ -> openBattery(a) }
            .show()
    }

    /** قبل فتح «الوصول» على أندرويد 13+: تنبيه إن الخيار ممكن يكون رمادي وكيف تفكه. */
    fun openAccessibility(a: Activity) {
        if (Build.VERSION.SDK_INT >= 33) {
            AlertDialog.Builder(a).setTitle(R.string.help_title).setMessage(R.string.help_restricted)
                .setPositiveButton(R.string.help_open_access) { _, _ -> startAccessibility(a) }
                .setNeutralButton(R.string.help_app_info) { _, _ -> openAppInfo(a) }
                .show()
        } else startAccessibility(a)
    }

    private fun startAccessibility(a: Activity) {
        tryStart(a, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) || openAppInfo(a)
    }

    fun openAppInfo(a: Activity): Boolean =
        tryStart(a, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + a.packageName))) ||
            tryStart(a, Intent(Settings.ACTION_SETTINGS))

    /** صفحة «التشغيل التلقائي» حسب الشركة، ولو ما لقيناها نفتح معلومات التطبيق. */
    fun openAutostart(a: Activity) {
        val candidates = when {
            isHuaweiHonor() -> listOf(
                "com.hihonor.systemmanager" to "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
                "com.huawei.systemmanager" to "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
                "com.huawei.systemmanager" to "com.huawei.systemmanager.optimize.process.ProtectActivity")
            isOppoFamily() -> listOf(
                "com.coloros.safecenter" to "com.coloros.safecenter.startupapp.StartupAppListActivity",
                "com.coloros.safecenter" to "com.coloros.safecenter.permission.startup.StartupAppListActivity",
                "com.oplus.safecenter" to "com.oplus.safecenter.startupapp.StartupAppListActivity",
                "com.oppo.safe" to "com.oppo.safe.permission.startup.StartupAppListActivity")
            isXiaomi() -> listOf(
                "com.miui.securitycenter" to "com.miui.permcenter.autostart.AutoStartManagementActivity")
            isVivo() -> listOf(
                "com.vivo.permissionmanager" to "com.vivo.permissionmanager.activity.BgStartUpManagerActivity",
                "com.iqoo.secure" to "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager")
            else -> emptyList()
        }
        for ((p, c) in candidates) {
            if (tryStart(a, Intent().setComponent(ComponentName(p, c)))) return
        }
        openAppInfo(a)
    }

    /** طلب «بدون تقييد البطارية» (أندرويد يسأل المستخدم)، ولو ما نفع نفتح قائمة البطارية. */
    @android.annotation.SuppressLint("BatteryLife")
    fun openBattery(a: Activity) {
        val pm = a.getSystemService(PowerManager::class.java)
        if (pm != null && !pm.isIgnoringBatteryOptimizations(a.packageName) &&
            tryStart(a, Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + a.packageName)))) return
        tryStart(a, Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) || openAppInfo(a)
    }

    private fun tryStart(a: Activity, i: Intent): Boolean = try {
        a.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
    } catch (_: Exception) { false }
}
