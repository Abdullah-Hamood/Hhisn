package om.hisn

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import om.hisn.core.lock.SettingsGuard
import om.hisn.core.lock.TamperKind

/**
 * المرحلة 5: «حراسة صفحات حِصن» (جزء من «مساعد حِصن»).
 * يشتغل بس لما القفل مضبوط ومقفول والحراسة شغّالة. لما تنفتح في إعدادات أندرويد صفحة توقف حِصن نفسه
 * (إلغاء المدير، فرض الإيقاف/الحذف، إطفاء المساعد، قطع الـVPN) يرجع خطوة ويفتح شاشة الرمز.
 * باقي الإعدادات وباقي التطبيقات ما يلمسها. بعد الرمز الصحيح تنطفي الحراسة 5 دقايق.
 */
class SettingsWatch(private val svc: AccessibilityService) {
    private var lastCheck = 0L
    private var lastHit = 0L

    fun onEvent(e: AccessibilityEvent) {
        val pkg = e.packageName?.toString() ?: return
        if (!SettingsGuard.isSettingsPkg(pkg)) return
        if (e.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && e.eventType != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) return
        val t = SystemClock.uptimeMillis()
        if (t - lastCheck < 250 || t - lastHit < 1500) return
        lastCheck = t
        val st = LockStore.state(svc)
        if (!st.isSet || !st.settingsGuard || !LockStore.isLocked(svc)) return
        val root = svc.rootInActiveWindow ?: return
        val texts = ArrayList<String>(64)
        collect(root, texts, 0)
        val kind = SettingsGuard.check(root.packageName?.toString() ?: pkg, texts, svc.packageName) ?: return
        lastHit = t
        svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
        LockStore.record(svc, if (kind == SettingsGuard.Kind.ADMIN) TamperKind.ADMIN_OFF_ASKED else TamperKind.SETTINGS_BLOCKED, notify = false)
        val reason = when (kind) {
            SettingsGuard.Kind.ADMIN -> R.string.lock_reason_admin
            SettingsGuard.Kind.APP_INFO -> R.string.lock_reason_appinfo
            SettingsGuard.Kind.ACCESSIBILITY -> R.string.lock_reason_access
            SettingsGuard.Kind.VPN -> R.string.lock_reason_vpn
        }
        try {
            svc.startActivity(LockActivity.intent(svc, reason)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS))
        } catch (_: Exception) {}
    }

    private fun collect(n: AccessibilityNodeInfo, out: MutableList<String>, depth: Int) {
        if (out.size >= 300 || depth > 30) return
        n.text?.let { if (it.isNotEmpty()) out.add(it.toString().take(200)) }
        n.contentDescription?.let { if (it.isNotEmpty()) out.add(it.toString().take(200)) }
        for (i in 0 until n.childCount) {
            val c = n.getChild(i) ?: continue
            collect(c, out, depth + 1)
        }
    }
}
