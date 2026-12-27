package om.hisn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import om.hisn.core.lock.Act
import om.hisn.core.lock.Lock
import om.hisn.core.lock.LockState
import om.hisn.core.lock.TamperKind
import om.hisn.core.lock.TamperLog

/**
 * المرحلة 5: حفظ حالة القفل (بصمة الرمز بس، مو الرمز) وسجل محاولات الإيقاف، على الجهاز.
 * ملف منفصل عن باقي الإعدادات. allowBackup=false في المانيفست، فما ينسخ للسحابة.
 */
object LockStore {
    private const val FILE = "hisn_lock"
    private const val CHANNEL = "hisn_lock"

    private fun sp(ctx: Context) = ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    @Synchronized fun state(ctx: Context): LockState = LockState.parse(sp(ctx).getString("state", null))

    @Synchronized fun save(ctx: Context, s: LockState) { sp(ctx).edit().putString("state", s.serialize()).commit() }

    /** يحدّث الحالة بدالة؛ لو رجعت null ما يتغير شي. */
    @Synchronized fun update(ctx: Context, f: (LockState) -> LockState?): LockState? {
        val n = f(state(ctx)) ?: return null
        save(ctx, n); return n
    }

    fun now() = System.currentTimeMillis()

    fun allows(ctx: Context, act: Act) = Lock.allows(state(ctx), act, now())

    /** القفل مضبوط ومقفول الحين (مو في نافذة الرمز). */
    fun isLocked(ctx: Context): Boolean = !Lock.isOpen(state(ctx), now())

    @Synchronized fun log(ctx: Context): TamperLog = TamperLog().also { it.load(sp(ctx).getString("tamper", null)) }

    @Synchronized fun record(ctx: Context, kind: TamperKind, notify: Boolean = kind.serious) {
        val l = log(ctx); l.add(kind, now())
        sp(ctx).edit().putString("tamper", l.serialize()).apply()
        if (notify && state(ctx).isSet) notifyTamper(ctx, kind)
    }

    @Synchronized fun clearLog(ctx: Context) { sp(ctx).edit().remove("tamper").apply() }

    private fun notifyTamper(base: Context, kind: TamperKind) {
        val ctx = Lang.wrap(base)
        val label = kind.label(Lang.isEn(ctx))
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(NotificationChannel(CHANNEL, ctx.getString(R.string.lock_channel), NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(ctx, 50, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_shield)
            .setContentTitle(ctx.getString(R.string.app_name))
            .setContentText(label)
            .setStyle(Notification.BigTextStyle().bigText(label + "\n" + ctx.getString(R.string.lock_notif_hint)))
            .setContentIntent(open).setAutoCancel(true).build()
        try { nm.notify(50 + kind.ordinal, n) } catch (_: SecurityException) {}
    }
}
