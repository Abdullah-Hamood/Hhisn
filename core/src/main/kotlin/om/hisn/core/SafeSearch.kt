package om.hisn.core

/**
 * قواعد إجبار البحث الآمن عبر إعادة توجيه DNS (نفس طريقة CNAME اللي توصي فيها الشركات).
 * المصادر الرسمية (تم التحقق 26 ديسمبر 2026):
 *  - جوجل: www.google.com ونطاقات الدول ← forcesafesearch.google.com  (support.google.com/websearch/answer/186669)
 *  - يوتيوب: www.youtube.com, m.youtube.com, youtubei.googleapis.com, youtube.googleapis.com,
 *            www.youtube-nocookie.com ← restrict.youtube.com (صارم) أو restrictmoderate.youtube.com (متوسط)
 *            (support.google.com/a/answer/6214622) — ولا نلمس youtube.com أو youtu.be أو ytimg.
 *  - بنج: www.bing.com ← strict.bing.com (support.microsoft.com)
 */
object SafeSearch {
    const val GOOGLE_TARGET = "forcesafesearch.google.com"
    const val YT_STRICT = "restrict.youtube.com"
    const val YT_MODERATE = "restrictmoderate.youtube.com"
    const val BING_TARGET = "strict.bing.com"

    /** من google.com/supported_domains */
    val GOOGLE_DOMAINS: List<String> = """
        google.com google.ad google.ae google.com.af google.com.ag google.al google.am google.co.ao
        google.com.ar google.as google.at google.com.au google.az google.ba google.com.bd google.be
        google.bf google.bg google.com.bh google.bi google.bj google.com.bn google.com.bo google.com.br
        google.bs google.bt google.co.bw google.by google.com.bz google.ca google.cd google.cf google.cg
        google.ch google.ci google.co.ck google.cl google.cm google.cn google.com.co google.co.cr
        google.com.cu google.cv google.com.cy google.cz google.de google.dj google.dk google.dm
        google.com.do google.dz google.com.ec google.ee google.com.eg google.es google.com.et google.fi
        google.com.fj google.fm google.fr google.ga google.ge google.gg google.com.gh google.com.gi
        google.gl google.gm google.gr google.com.gt google.gy google.com.hk google.hn google.hr google.ht
        google.hu google.co.id google.ie google.co.il google.im google.co.in google.iq google.is
        google.it google.je google.com.jm google.jo google.co.jp google.co.ke google.com.kh google.ki
        google.kg google.co.kr google.com.kw google.kz google.la google.com.lb google.li google.lk
        google.co.ls google.lt google.lu google.lv google.com.ly google.co.ma google.md google.me
        google.mg google.mk google.ml google.com.mm google.mn google.com.mt google.mu google.mv
        google.mw google.com.mx google.com.my google.co.mz google.com.na google.com.ng google.com.ni
        google.ne google.nl google.no google.com.np google.nr google.nu google.co.nz google.com.om
        google.com.pa google.com.pe google.com.pg google.com.ph google.com.pk google.pl google.pn
        google.com.pr google.ps google.pt google.com.py google.com.qa google.ro google.ru google.rw
        google.com.sa google.com.sb google.sc google.se google.com.sg google.sh google.si google.sk
        google.com.sl google.sn google.so google.sm google.sr google.st google.com.sv google.td
        google.tg google.co.th google.com.tj google.tl google.tm google.tn google.to google.com.tr
        google.tt google.com.tw google.co.tz google.com.ua google.co.ug google.co.uk google.com.uy
        google.co.uz google.com.vc google.co.ve google.co.vi google.com.vn google.vu google.ws
        google.rs google.co.za google.co.zm google.co.zw google.cat
    """.trimIndent().split(Regex("\\s+")).filter { it.isNotEmpty() }

    val YOUTUBE_HOSTS = listOf(
        "www.youtube.com", "m.youtube.com", "youtubei.googleapis.com",
        "youtube.googleapis.com", "www.youtube-nocookie.com",
    )

    /** يبني جدول إعادة التوجيه: اسم ← الهدف. */
    fun rewrites(google: Boolean = true, youtubeStrict: Boolean? = true, bing: Boolean = true): Map<String, String> {
        val m = HashMap<String, String>()
        if (google) for (d in GOOGLE_DOMAINS) { m[d] = GOOGLE_TARGET; m["www.$d"] = GOOGLE_TARGET }
        if (youtubeStrict != null) {
            val t = if (youtubeStrict) YT_STRICT else YT_MODERATE
            for (h in YOUTUBE_HOSTS) m[h] = t
        }
        if (bing) m["www.bing.com"] = BING_TARGET
        return m
    }
}
