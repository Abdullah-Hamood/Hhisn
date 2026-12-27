package om.hisn.core

/** قرار لكل اسم يُسأل عنه. */
sealed class Decision {
    object Forward : Decision()
    data class Block(val reason: Reason) : Decision()
    data class Rewrite(val target: String) : Decision()

    enum class Reason {
        BLOCKLIST, DOH, CUSTOM,
        /** المرحلة 6: إعلانات ومتتبعات (قسم منفصل، له مفتاحه ولا يدخل سجل المواقع الإباحية) */
        ADS,
    }
}

/**
 * سياسة الحجب. الترتيب:
 *  1) إعادة توجيه البحث الآمن (تطابق تام للاسم)
 *  2) حجب DoH، ثم الحجب المخصص
 *  3) القائمة الكبيرة (الاسم أو أي أب)، إلا لو الاسم أو أبوه في قائمة السماح
 *     (الاستثناءات المدمجة + اللي سمح لها المستخدم). السماح ما يفتح DoH ولا الحجب المخصص.
 *  4) الإعلانات (لو مشغّلة): يُحجب الاسم لو هو أو أبوه في قوائم الإعلانات،
 *     إلا لو هو أو أبوه في استثناءات الإعلانات أو سماح المستخدم للإعلانات.
 *     الاستثناءات هذي تخص الإعلانات بس: ما تفتح أي موقع من القائمة الإباحية.
 *  5) غير ذلك: يمر للخادم
 */
class DnsPolicy(
    private val blocklist: DomainSet,
    private val rewrites: Map<String, String> = SafeSearch.rewrites(),
    private val allow: Set<String> = emptySet(),
    private val custom: Set<String> = emptySet(),
    private val dohHosts: Set<String> = DohBlock.HOSTNAMES.toSet(),
    private val ads: DomainSet = DomainSet.EMPTY,
    private val adsAllow: DomainSet = DomainSet.EMPTY,
    private val adsUserAllow: Set<String> = emptySet(),
) {
    val adsActive: Boolean get() = ads.size > 0

    fun decide(rawName: String): Decision {
        val name = Domains.normalize(rawName) ?: return Decision.Forward
        rewrites[name]?.let { return Decision.Rewrite(it) }
        val chain = Domains.selfAndParents(name).toList()
        if (chain.any { it in dohHosts }) return Decision.Block(Decision.Reason.DOH)
        if (chain.any { it in custom }) return Decision.Block(Decision.Reason.CUSTOM)
        val allowed = chain.any { it in allow }
        if (!allowed && chain.any { blocklist.containsExact(it) }) return Decision.Block(Decision.Reason.BLOCKLIST)
        if (allowed) return Decision.Forward
        if (ads.size > 0 && chain.any { ads.containsExact(it) } &&
            chain.none { it in adsUserAllow || adsAllow.containsExact(it) }) return Decision.Block(Decision.Reason.ADS)
        return Decision.Forward
    }
}
