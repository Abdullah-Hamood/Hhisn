package om.hisn

import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import om.hisn.core.lock.Act
import om.hisn.core.lock.TamperKind

/**
 * المرحلة 5: «منع الحذف» بصلاحية «مدير الجهاز» العادية (Device Admin، مو Device Owner ولا MDM).
 *
 * وش تسوي: طول ما هي مفعّلة، أندرويد يقفّل زر «إلغاء التثبيت» و«فرض الإيقاف» لحِصن،
 * ولازم «إلغاء تنشيط» المدير أول. ما نطلب ولا سياسة (ما نقفل الشاشة ولا نمسح الجهاز ولا نشوف كلمات المرور).
 *
 * وش ما تقدر تسوي (أندرويد ما يسمح): تمنع المستخدم يلغي التنشيط من الإعدادات.
 * عشان كذا: لما «حراسة صفحات حِصن» شغّالة، «مساعد حِصن» يغطي صفحة الإلغاء ويطلب الرمز،
 * ولو انلغى بدون رمز ينكتب في سجل المحاولات ويطلع إشعار.
 */
class HisnAdmin : DeviceAdminReceiver() {

    override fun onEnabled(context: Context, intent: Intent) {
        LockStore.record(context, TamperKind.ADMIN_ON, notify = false)
    }

    /** النص يطلع في نافذة «إلغاء التنشيط» حق أندرويد. */
    override fun onDisableRequested(context: Context, intent: Intent): CharSequence {
        if (LockStore.state(context).isSet && !LockStore.allows(context, Act.DEACTIVATE_ADMIN)) {
            LockStore.record(context, TamperKind.ADMIN_OFF_ASKED, notify = false)
        }
        return context.getString(R.string.admin_disable_warning)
    }

    override fun onDisabled(context: Context, intent: Intent) {
        val authorized = LockStore.allows(context, Act.DEACTIVATE_ADMIN)
        LockStore.record(context, if (authorized) TamperKind.ADMIN_OFF else TamperKind.ADMIN_OFF_NO_PIN)
    }

    companion object {
        fun component(ctx: Context) = ComponentName(ctx, HisnAdmin::class.java)

        fun isActive(ctx: Context): Boolean =
            ctx.getSystemService(DevicePolicyManager::class.java)?.isAdminActive(component(ctx)) == true

        /** شاشة أندرويد الرسمية لتفعيل المدير (المستخدم يضغط «تفعيل» بنفسه). */
        fun activateIntent(ctx: Context): Intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
            .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, component(ctx))
            .putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, ctx.getString(R.string.admin_explain))

        /** إلغاء المدير من داخل حِصن (بعد الرمز). */
        fun deactivate(ctx: Context) {
            try { ctx.getSystemService(DevicePolicyManager::class.java)?.removeActiveAdmin(component(ctx)) } catch (_: SecurityException) {}
        }
    }
}
