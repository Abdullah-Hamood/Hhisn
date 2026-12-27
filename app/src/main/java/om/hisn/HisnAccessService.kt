package om.hisn

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent

/**
 * «مساعد حِصن» (اختياري، من إعدادات إمكانية الوصول):
 * 1) يرسم التغطيات كطبقة «إمكانية وصول»، فاللمس يمر من تحتها للتطبيق (السحب يشتغل حتى فوق التغطية).
 * 2) يعرف متى تغيّر التطبيق اللي قدام، فنشيل التغطيات القديمة.
 * 3) (المرحلة 3) يقرا النص اللي على الشاشة ويغطي المنشور الإباحي، ويحذّر/يمسح خانة البحث (TextScanner).
 * 4) (المرحلة 4) «تنظيف الصفحة» (FeedClean): يسحب المنشور الإباحي بعيد، ويضغط «غير مهتم»،
 *    ويحظر الحساب (لو فعّلته)، وزر «بلّغ» يكمل البلاغ لما تضغطه أنت. كل إجراء ينطفي من الإعدادات.
 * 5) (المرحلة 5) «حراسة صفحات حِصن» (SettingsWatch): لما القفل مقفول، يغطي صفحات الإعدادات اللي توقف حِصن نفسه ويطلب الرمز.
 * كل شي على الجهاز: ما يحفظ النصوص ولا يرسلها.
 */
class HisnAccessService : AccessibilityService() {
    override fun attachBaseContext(base: android.content.Context) = super.attachBaseContext(Lang.wrap(base))

    companion object {
        @Volatile var instance: HisnAccessService? = null
            private set
        @Volatile var foregroundPackage: String? = null
            private set
        @Volatile var onAppChanged: ((String) -> Unit)? = null
    }

    private var text: TextScanner? = null
    private var watch: SettingsWatch? = null
    /** المرحلة 4: تنظيف الصفحة. فحص الصور (ScreenGuardService) يوصل له من هنا بعد. */
    @Volatile var feed: FeedClean? = null
        private set

    override fun onServiceConnected() {
        instance = this
        val f = FeedClean(this)
        feed = f
        text = TextScanner(this, f)
        watch = SettingsWatch(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val e = event ?: return
        watch?.onEvent(e)
        val pkg = e.packageName?.toString()
        if (e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && pkg != null) {
            // نتجاهل شريط النظام وتطبيقنا ولوحة المفاتيح
            if (pkg != packageName && pkg != "com.android.systemui" && !pkg.contains("inputmethod") && pkg != foregroundPackage) {
                foregroundPackage = pkg
                onAppChanged?.invoke(pkg)
                text?.onAppChanged()
                feed?.onAppChanged()
            }
        }
        if (e.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED) feed?.onUserScroll()
        text?.onEvent(e)
    }

    override fun onInterrupt() {}

    /** المساعد انطفى (من الإعدادات غالبًا). لو القفل مقفول نسجلها ونطلع إشعار. */
    override fun onUnbind(intent: android.content.Intent?): Boolean {
        if (LockStore.isLocked(this)) LockStore.record(this, om.hisn.core.lock.TamperKind.ACCESS_OFF)
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        watch = null
        text?.close(); text = null
        feed?.close(); feed = null
        instance = null
        super.onDestroy()
    }
}
