package om.hisn.core.lock

/**
 * سجل «محاولات الإيقاف» على الجهاز بس: شخص الثقة يقدر يشوفه (أو المستخدم يشاركه بنفسه).
 * ما ينرسل لأي جهة. ما فيه محتوى ولا مواقع، بس نوع الحدث ووقته.
 */
enum class TamperKind(val ar: String, val en: String, val serious: Boolean) {
    LOCK_SET("انضبط القفل", "Lock set", false),
    LOCK_REMOVED("انشال القفل بالرمز", "Lock removed with the PIN", false),
    LOCK_RECOVERED("انشال القفل برمز الاسترجاع", "Lock removed with the recovery code", true),
    PIN_CHANGED("تغيّر الرمز", "PIN changed", false),
    WRONG_PIN("رمز غلط", "Wrong PIN", false),
    PIN_WAIT("محاولات غلط كثيرة: انتظار", "Too many wrong tries: waiting", true),
    UNLOCK_REQUESTED("طلب فتح بمهلة", "Delayed unlock requested", true),
    UNLOCK_CANCELLED("انلغى طلب الفتح بمهلة", "Delayed unlock cancelled", false),
    UNLOCK_CLAIMED("انفتح القفل بعد المهلة", "Unlocked after the waiting period", true),
    ADMIN_ON("انتفعّل منع الحذف (مدير الجهاز)", "Uninstall protection turned on (device admin)", false),
    ADMIN_OFF("انلغى منع الحذف بالرمز", "Uninstall protection turned off with the PIN", false),
    ADMIN_OFF_NO_PIN("انلغى منع الحذف من إعدادات أندرويد بدون رمز", "Uninstall protection turned off from Android settings without the PIN", true),
    ADMIN_OFF_ASKED("أحد فتح صفحة إلغاء منع الحذف", "Someone opened the page that turns off uninstall protection", true),
    VPN_REVOKED("حجب المواقع انطفى من النظام", "Site blocking was turned off by the system", true),
    CAPTURE_STOPPED("فحص الشاشة انطفى من شريط الإشعارات", "Screen scanning was stopped from the notification bar", true),
    ACCESS_OFF("«مساعد حِصن» انطفى", "“Hisn assistant” was turned off", true),
    SETTINGS_BLOCKED("حِصن غطّى صفحة إيقاف في الإعدادات", "Hisn covered a page in Settings that stops it", false),
    UNINSTALL_STARTED("بدأ حذف حِصن بالرمز", "Uninstalling Hisn started with the PIN", false);

    /** النص بلغة الواجهة. */
    fun label(en: Boolean) = if (en) this.en else ar
}

class TamperLog(private val max: Int = 300) {
    data class Entry(val kind: TamperKind, val at: Long)

    private val list = ArrayList<Entry>()

    @Synchronized fun add(kind: TamperKind, at: Long) {
        // «رمز غلط» المتكرر ورا بعض نجمعه (ما نملا السجل)
        val last = list.lastOrNull()
        if (kind == TamperKind.WRONG_PIN && last?.kind == TamperKind.WRONG_PIN && at - last.at < 60_000) {
            list[list.size - 1] = Entry(kind, at); return
        }
        list.add(Entry(kind, at))
        while (list.size > max) list.removeAt(0)
    }

    @Synchronized fun entries(): List<Entry> = list.toList()
    @Synchronized fun size() = list.size
    @Synchronized fun clear() = list.clear()
    @Synchronized fun seriousSince(t: Long) = list.count { it.kind.serious && it.at >= t }

    @Synchronized fun serialize(): String = list.joinToString("\n") { "${it.kind.name}\t${it.at}" }

    @Synchronized fun load(text: String?) {
        list.clear()
        for (l in (text ?: "").lineSequence()) {
            val p = l.split('\t'); if (p.size != 2) continue
            val k = TamperKind.entries.firstOrNull { it.name == p[0] } ?: continue
            val t = p[1].toLongOrNull() ?: continue
            list.add(Entry(k, t))
        }
        while (list.size > max) list.removeAt(0)
    }

    /** نص للمشاركة (الأحدث أول). fmt يحوّل الوقت لنص بلغة الجهاز. */
    fun report(en: Boolean = false, fmt: (Long) -> String): String = buildString {
        append(if (en) "Hisn log: attempts to stop it and changes\n" else "سجل حِصن: محاولات الإيقاف والتغييرات\n")
        for (e in entries().asReversed()) append(if (e.kind.serious) "⚠ " else "• ").append(fmt(e.at)).append(" — ").append(e.kind.label(en)).append('\n')
        if (size() == 0) append(if (en) "Nothing yet.\n" else "ما فيه شي.\n")
    }
}
