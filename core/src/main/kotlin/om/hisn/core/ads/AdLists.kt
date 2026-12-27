package om.hisn.core.ads

/**
 * قوائم الإعلانات اللي يعرفها حِصن (المرحلة 6).
 *
 * شرط الضم في التطبيق: رخصة تسمح بإعادة التوزيع مجانًا مع تطبيق GPL-3.0.
 *  - المضمّنة (bundled) تجي داخل التطبيق، وتتحدث من مصدرها العام.
 *  - غير المضمّنة تنزل من مصدرها بس لو المستخدم شغّلها بنفسه (ما نوزعها نحن).
 */
data class AdList(
    val id: String,
    val nameAr: String,
    val descAr: String,
    val descEn: String,
    /** الرخصة كما هي مكتوبة في المصدر. */
    val license: String,
    /** نفس الرخصة بالإنجليزي (لو النص العربي فيه شرح). */
    val licenseEn: String = license,
    /** «مؤكد» لو قرأنا الرخصة من المصدر نفسه، وإلا «غير مؤكد». */
    val licenseConfirmed: Boolean,
    val homepage: String,
    val updateUrl: String,
    /** اسم الملف داخل assets/ads/ أو null لو تنزل عند الطلب. */
    val bundledAsset: String?,
    val defaultOn: Boolean,
    /** أي تحديث يطلع أصغر من كذا نعتبره خربان ونرفضه. */
    val minValid: Int,
) {
    fun desc(en: Boolean) = if (en) descEn else descAr
    fun licenseText(en: Boolean) = if (en) licenseEn else license
}

object AdLists {
    val ADGUARD = AdList(
        id = "adguard_dns",
        nameAr = "AdGuard DNS filter",
        descAr = "الأساسية: إعلانات ومتتبعات، مبنية من EasyList وEasyPrivacy وقوائم AdGuard ومصممة للحجب بالـDNS",
        descEn = "Main list: ads and trackers, built from EasyList, EasyPrivacy and AdGuard lists, made for DNS blocking",
        license = "GPL-3.0",
        licenseConfirmed = true, // ملف LICENSE في مستودع AdguardTeam/AdGuardSDNSFilter + رأس القائمة
        homepage = "https://github.com/AdguardTeam/AdGuardSDNSFilter",
        updateUrl = "https://adguardteam.github.io/AdGuardSDNSFilter/Filters/filter.txt",
        bundledAsset = "adguard_dns.txt.gz",
        defaultOn = true,
        minValid = 20_000,
    )

    val ADAWAY = AdList(
        id = "adaway",
        nameAr = "AdAway",
        descAr = "إعلانات تطبيقات الجوال وبعض أدوات التحليل",
        descEn = "Mobile app ads and some analytics tools",
        license = "CC BY 3.0",
        licenseConfirmed = true, // مكتوبة في رأس الملف نفسه
        homepage = "https://github.com/AdAway/adaway.github.io",
        updateUrl = "https://raw.githubusercontent.com/AdAway/adaway.github.io/master/hosts.txt",
        bundledAsset = "adaway.txt.gz",
        defaultOn = true,
        minValid = 1_000,
    )

    /**
     * StevenBlack الموحّدة (إعلانات + برمجيات ضارة). الغلاف MIT، لكنها تجمع مصادر رخصها مختلفة،
     * منها غير تجارية (MVPS: CC BY-NC-SA 4.0، وDan Pollock: غير تجاري مع نسبة) وyoyo بدون رخصة مكتوبة.
     * عشان كذا ما نضمّنها في التطبيق: تنزل من مصدرها بس لو المستخدم شغّلها.
     */
    val STEVENBLACK = AdList(
        id = "stevenblack",
        nameAr = "StevenBlack hosts",
        descAr = "إضافية أقوى: إعلانات وبرمجيات ضارة (تنزل من الإنترنت لما تشغّلها)",
        descEn = "Stronger extra list: ads and malware (downloaded from the internet when you turn it on)",
        license = "MIT للغلاف، ومصادرها الداخلية رخص مختلفة منها غير تجارية",
        licenseEn = "MIT for the wrapper; its sources have different licenses, some non-commercial",
        licenseConfirmed = false,
        homepage = "https://github.com/StevenBlack/hosts",
        updateUrl = "https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts",
        bundledAsset = null,
        defaultOn = false,
        minValid = 20_000,
    )

    val ALL: List<AdList> = listOf(ADGUARD, ADAWAY, STEVENBLACK)

    fun byId(id: String): AdList? = ALL.firstOrNull { it.id == id }

    val DEFAULT_IDS: Set<String> = ALL.filter { it.defaultOn }.map { it.id }.toSet()
}
