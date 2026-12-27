package om.hisn.core

/**
 * استثناءات مدمجة: مواقع موجودة في قائمة الحجب الكبيرة بالغلط (جامعات وجهات رسمية).
 * تنطبق في سياسة الحجب نفسها، مو على ملف القائمة، فتبقى حتى بعد التحديث الأسبوعي للقائمة.
 * تشمل النطاق وكل اللي تحته (مثل www.unizwa.edu.om).
 * أي إضافة هنا لازم تنراجع يدويًا قبل.
 */
object BuiltinAllow {
    val DOMAINS: Set<String> = setOf(
        "unizwa.edu.om",   // جامعة نزوى
        "metrostate.edu",  // Metropolitan State University
        // Dec 27: راجعها عبدالله وقال «استثني الجامعات والجهات الحكومية»
        // جامعات (edu)
        "frazer.rice.edu", "ghg.ecn.purdue.edu", "handong.edu", "mysite.du.edu",
        "ohiochristian.edu", "specialconnections.ku.edu", "itcthagaya.edu.mm", "itsna.edu.mx",
        "monico.edu.gh", "sapiencecollege.edu.au", "unamiradapropia.edu.hn", "vio.edu.vn",
        // جهات حكومية (gov)
        "missing.dc.gov", "sex-offender.vsp.virginia.gov", "sexoffender.ncsbi.gov", "conitec.gov.br",
        "djj.nsw.gov.au", "jsco.gov.sl", "primature.gov.gn", "surveydepartment.gov.mm",
        // جامعات (ac.xx)
        "bcnsurin.ac.th", "btr.ac.th", "dth.ac.in", "hfcs.ac.in", "epigenetics.essex.ac.uk",
        "isslx161.essex.ac.uk", "leap.essex.ac.uk", "iimsurakarta.ac.id", "kgc.ac.bd",
        "kisiipoly.ac.ke", "mine.ac.cn", "moi.ac.tz",
        // ما ننضاف (شكلها إباحية): 659.freepass.zzz.sci.edu, pornpass2110.cid.edu, jutiporn.ac.th,
        // namporn.ac.th, sextelefon.edu.pl، ومواقع .ac اللي مو جامعات (مثل xnxx.ac)
    )
}
