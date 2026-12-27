package om.hisn.core.lock

import om.hisn.core.lock.SettingsGuard.Kind
import kotlin.test.*

class SettingsGuardTest {
    private val S = "com.android.settings"
    private fun c(pkg: String, vararg n: String) = SettingsGuard.check(pkg, n.toList())

    @Test fun guardsHisnPagesOnly() {
        // إلغاء مدير الجهاز
        assertEquals(Kind.ADMIN, c(S, "حِصن", "Hisn يمنع الحذف السريع", "إلغاء تنشيط تطبيق مشرف الجهاز هذا", "إلغاء"))
        assertEquals(Kind.ADMIN, c(S, "Hisn", "Deactivate this device admin app", "Cancel"))
        // صفحة التفعيل نفسها ما تنحرس
        assertNull(c(S, "حِصن", "تنشيط تطبيق مشرف الجهاز هذا", "إلغاء"))
        assertNull(c(S, "Hisn", "Activate this device admin app", "Cancel"))
        // معلومات التطبيق
        assertEquals(Kind.APP_INFO, c(S, "حِصن", "الإصدار 0.5.0", "فرض الإيقاف", "إلغاء التثبيت"))
        assertEquals(Kind.APP_INFO, c(S, "Hisn", "Force stop", "Uninstall"))
        assertEquals(Kind.APP_INFO, c(S, "Hisn", "Storage", "Clear storage"))
        assertEquals(Kind.APP_INFO, c("com.google.android.packageinstaller", "Hisn", "Do you want to uninstall this app?"))
        assertEquals(Kind.APP_INFO, c("com.miui.securitycenter", "حصن", "إيقاف إجباري"))
        // إمكانية الوصول
        assertEquals(Kind.ACCESSIBILITY, c(S, "حِصن", "استخدام حِصن", "اختصار"))
        assertEquals(Kind.ACCESSIBILITY, c(S, "Hisn", "Stop Hisn?", "Cancel", "Stop"))
        assertEquals(Kind.ACCESSIBILITY, c("com.samsung.accessibility", "Use Hisn"))
        // VPN
        assertEquals(Kind.VPN, c("com.android.vpndialogs", "حِصن", "متصل", "قطع الاتصال"))
        assertEquals(Kind.VPN, c(S, "Hisn", "VPN", "Forget"))
    }

    @Test fun leavesOtherAppsAndPagesAlone() {
        // نفس الكلمات لتطبيق ثاني
        assertNull(c(S, "WhatsApp", "Force stop", "Uninstall"))
        assertNull(c(S, "Instagram", "Use Instagram", "Stop"))
        assertNull(c("com.android.vpndialogs", "ProtonVPN", "Disconnect"))
        // كلمة فيها «حصن» داخلها مو اسم
        assertNull(c(S, "تحصين الجهاز", "فرض الإيقاف"))
        assertNull(c(S, "الحصنة", "Uninstall"))
        // صفحة حِصن عادية (الإشعارات، الظهور فوق التطبيقات)
        assertNull(c(S, "حِصن", "الإشعارات", "السماح بالظهور فوق التطبيقات"))
        // تطبيق ثاني فيه كلمة حِصن (مو الإعدادات)
        assertNull(c("com.instagram.android", "حِصن", "Uninstall"))
        // شاشاتنا
        assertNull(c("om.hisn", "حِصن", "إلغاء التثبيت"))
        // قائمة التطبيقات الطويلة اللي فيها اسم حِصن بين غيره
        assertNull(c(S, "التطبيقات", "حِصن", "يوتيوب", "واتساب", "18 ميجا"))
    }

    @Test fun normalization() {
        assertEquals("الغاء تنشيط", SettingsGuard.norm("إلغاءُ  تنشيط"))
        assertEquals("حصن", SettingsGuard.norm("حِصْن"))
        assertEquals(Kind.APP_INFO, c(S, "بحِصن", "Force stop"))
    }
}
