package om.hisn

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.VpnService

/** يرجّع الحماية بعد إعادة تشغيل الجهاز أو تحديث التطبيق، لو كانت شغّالة قبل. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val ok = intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED
        if (!ok) return
        val prefs = Prefs(context)
        // فحص الشاشة ما يرجع لحاله: أندرويد يطلب موافقة جديدة. نذكّر المستخدم بإشعار.
        if (prefs.guardEnabled) remindGuard(Lang.wrap(context))
        if (!prefs.enabled) return
        // لازم يكون إذن الـVPN موجود (ما نقدر نطلبه بدون شاشة)
        if (VpnService.prepare(context) != null) return
        try { HisnVpnService.start(context) } catch (_: Exception) { }
    }

    private fun remindGuard(ctx: Context) {
        val nm = ctx.getSystemService(android.app.NotificationManager::class.java) ?: return
        nm.createNotificationChannel(android.app.NotificationChannel("hisn_guard", ctx.getString(R.string.guard_channel),
            android.app.NotificationManager.IMPORTANCE_DEFAULT))
        val open = android.app.PendingIntent.getActivity(ctx, 3, Intent(ctx, MainActivity::class.java),
            android.app.PendingIntent.FLAG_IMMUTABLE)
        val n = android.app.Notification.Builder(ctx, "hisn_guard")
            .setSmallIcon(R.drawable.ic_shield)
            .setContentTitle(ctx.getString(R.string.app_name))
            .setContentText(ctx.getString(R.string.guard_reboot))
            .setContentIntent(open).setAutoCancel(true).build()
        try { nm.notify(3, n) } catch (_: SecurityException) {}
    }
}
