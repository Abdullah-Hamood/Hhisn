package om.hisn.core.lock

/**
 * «حراسة صفحات حِصن» في إعدادات أندرويد (تشتغل بس والقفل مضبوط ومقفول).
 *
 * تتعرّف على الصفحات اللي توقف حِصن نفسه بس: إلغاء «مدير الجهاز» لحِصن، معلومات تطبيق حِصن
 * (فرض الإيقاف / الحذف / مسح البيانات)، إطفاء «مساعد حِصن»، قطع VPN حِصن.
 * ما تلمس أي صفحة ثانية في الإعدادات، ولا أي تطبيق ثاني. لازم اسم «حِصن» يكون في الصفحة.
 *
 * الكلمات مأخوذة من واجهات أندرويد الإنجليزية والعربية المعروفة؛ تختلف بين الشركات (سامسونج، شاومي…)
 * فممكن تحتاج تعديل بعد التجربة على الجهاز (غير مؤكد).
 */
object SettingsGuard {
    enum class Kind { ADMIN, APP_INFO, ACCESSIBILITY, VPN }

    val LABELS = listOf("حصن", "hisn")

    private val SETTINGS_PKGS = setOf(
        "com.android.settings", "com.android.vpndialogs", "com.android.packageinstaller",
        "com.google.android.packageinstaller", "com.samsung.accessibility", "com.miui.securitycenter",
        "com.coloros.safecenter", "com.oplus.safecenter", "com.huawei.systemmanager",
    )

    fun isSettingsPkg(pkg: String) = pkg in SETTINGS_PKGS ||
        pkg.endsWith(".settings") || pkg.contains("packageinstaller") || pkg.contains("securitycenter") || pkg.contains("safecenter")

    // أفعال «الإلغاء» بس (صفحة التفعيل نفسها ما نلمسها)
    private val ADMIN = listOf("deactivate", "الغاء تنشيط", "الغاء التنشيط", "الغاء تفعيل", "الغاء التفعيل", "ايقاف تفعيل",
        "ايقاف تنشيط", "تعطيل المشرف", "تعطيل مشرف")
    private val APP_INFO = listOf("force stop", "uninstall", "clear storage", "clear data", "فرض الايقاف", "فرض ايقاف", "ايقاف اجباري",
        "ايقاف اجبار", "الغاء التثبيت", "ازاله التثبيت", "حذف التثبيت", "مسح البيانات", "مسح التخزين", "مسح مساحه التخزين")
    private val ACCESS_SAME_NODE = listOf("use", "stop", "turn off", "استخدام", "استعمال", "ايقاف", "تعطيل")
    private val VPN = listOf("disconnect", "forget", "قطع الاتصال", "نسيان", "حذف ملف vpn", "delete vpn")

    /** توحيد بسيط: بدون تشكيل، الهمزات ألف، ة=ه، ى=ي، حروف صغيرة. */
    fun norm(s: String): String = buildString {
        for (c in s.lowercase()) when (c) {
            in '\u064B'..'\u0652', '\u0670', '\u0640' -> {}
            'أ', 'إ', 'آ', 'ٱ' -> append('ا')
            'ة' -> append('ه')
            'ى' -> append('ي')
            '؟', '?', '!', '«', '»', '"', '“', '”' -> append(' ')
            else -> append(c)
        }
    }.replace(Regex("\\s+"), " ").trim()

    private fun hasLabel(t: String, labels: List<String>) = labels.any { l ->
        Regex("(^|[^\\p{L}])(و|ب|ل|ال)?${Regex.escape(l)}($|[^\\p{L}])").containsMatchIn(t)
    }

    /**
     * @param pkg تطبيق الشاشة اللي قدام
     * @param nodes نصوص الشاشة (النص + الوصف لكل عنصر)
     * @param ownPkg اسم حزمة حِصن (ما نحرس شاشاتنا)
     */
    fun check(pkg: String, nodes: List<String>, ownPkg: String = "om.hisn", labels: List<String> = LABELS): Kind? {
        if (pkg == ownPkg || !isSettingsPkg(pkg)) return null
        val ns = nodes.map(::norm).filter { it.isNotEmpty() }
        val ls = labels.map(::norm)
        if (ns.none { hasLabel(it, ls) } && ns.none { it.contains(norm(ownPkg)) }) return null
        val all = ns.joinToString(" | ")
        fun any(cues: List<String>) = cues.any { all.contains(it) }
        // إطفاء «مساعد حِصن»: لازم الاسم والفعل في نفس العنصر («استخدام حِصن»، «إيقاف حِصن؟»)
        if (ns.any { n -> hasLabel(n, ls) && ACCESS_SAME_NODE.any { n.contains(it) } && n.length <= 60 }) return Kind.ACCESSIBILITY
        if (any(ADMIN)) return Kind.ADMIN
        if (any(APP_INFO)) return Kind.APP_INFO
        if (pkg == "com.android.vpndialogs" || any(VPN) && all.contains("vpn")) {
            if (any(VPN)) return Kind.VPN
        }
        return null
    }
}
