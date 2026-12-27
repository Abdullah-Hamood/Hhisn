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
    )
}
