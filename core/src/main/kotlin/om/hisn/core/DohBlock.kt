package om.hisn.core

/**
 * خوادم "DNS المشفّر" (DoH/DoT) المعروفة. بعض المتصفحات والتطبيقات تستخدمها وتتجاوز حجب الـDNS،
 * فنحجب أسماءها، ونوجّه عناوينها الثابتة للنفق ونرفض الاتصال بها.
 * use-application-dns.net: لو رجع "غير موجود" فايرفوكس يطفي DoH التلقائي.
 */
object DohBlock {
    val HOSTNAMES = listOf(
        "use-application-dns.net",
        "dns.google", "dns.google.com", "dns64.dns.google",
        "cloudflare-dns.com", "mozilla.cloudflare-dns.com", "chrome.cloudflare-dns.com",
        "one.one.one.one", "1dot1dot1dot1.cloudflare-dns.com", "security.cloudflare-dns.com",
        "family.cloudflare-dns.com",
        "dns.quad9.net", "dns9.quad9.net", "dns10.quad9.net", "dns11.quad9.net",
        "doh.opendns.com", "doh.familyshield.opendns.com", "dns.opendns.com",
        "dns.adguard.com", "dns.adguard-dns.com", "unfiltered.adguard-dns.com", "dns-unfiltered.adguard.com",
        "family.adguard-dns.com", "dns.nextdns.io", "doh.cleanbrowsing.org",
        "doh.dns.sb", "dns.alidns.com", "doh.pub", "dns.pub", "doh.360.cn",
        "dns.twnic.tw", "freedns.controld.com", "dns.controld.com",
        "doh.mullvad.net", "dns.mullvad.net", "adblock.dns.mullvad.net",
        "doh.applied-privacy.net", "dns.digitale-gesellschaft.ch", "doh.ffmuc.net",
        "dns.njal.la", "doh.libredns.gr", "dns0.eu", "zero.dns0.eu", "kids.dns0.eu",
        "dns.brahma.world", "basic.rethinkdns.com", "sky.rethinkdns.com", "max.rethinkdns.com",
    )

    /** عناوين ثابتة لخوادم DoH/DoT مشهورة (تُوجَّه للنفق: الـDNS العادي عليها نفلتره، والباقي نرفضه). */
    val IPV4 = listOf(
        "8.8.8.8", "8.8.4.4", "1.1.1.1", "1.0.0.1", "1.1.1.2", "1.0.0.2",
        "9.9.9.9", "149.112.112.112", "9.9.9.10", "149.112.112.10", "9.9.9.11", "149.112.112.11",
        "208.67.222.222", "208.67.220.220", "94.140.14.14", "94.140.15.15",
        "94.140.14.140", "94.140.14.141", "76.76.2.0", "76.76.10.0", "45.90.28.0", "45.90.30.0",
        "185.222.222.222", "45.11.45.11", "223.5.5.5", "223.6.6.6", "1.12.12.12", "120.53.53.53",
        "194.242.2.2", "193.110.81.0", "185.253.5.0",
    )
    val IPV6 = listOf(
        "2001:4860:4860::8888", "2001:4860:4860::8844",
        "2606:4700:4700::1111", "2606:4700:4700::1001", "2606:4700:4700::1112", "2606:4700:4700::1002",
        "2620:fe::fe", "2620:fe::9", "2620:fe::10", "2620:fe::fe:10", "2620:fe::11", "2620:fe::fe:11",
        "2620:119:35::35", "2620:119:53::53", "2a10:50c0::ad1:ff", "2a10:50c0::ad2:ff",
        "2a07:a8c0::", "2a07:a8c1::", "2400:3200::1", "2400:3200:baba::1", "2a07:e340::2",
    )
}
