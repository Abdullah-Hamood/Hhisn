package om.hisn.core.lock

import java.net.URLEncoder

/**
 * مسودة إيميل لشخص الثقة. حِصن ما يرسل شي بنفسه: يفتح تطبيق الإيميل بمسودة جاهزة،
 * والمستخدم هو اللي يراجعها ويضغط «إرسال».
 */
object TrustedMail {
    private val EMAIL = Regex("^[A-Za-z0-9._%+\\-]{1,64}@[A-Za-z0-9.\\-]{1,253}\\.[A-Za-z]{2,24}$")

    fun clean(email: String) = email.trim().trim('<', '>')

    fun isValid(email: String): Boolean {
        val e = clean(email)
        return EMAIL.matches(e) && !e.contains("..") && !e.substringAfter('@').startsWith('.') && !e.substringAfter('@').startsWith('-')
    }

    /** a•••@gmail.com (نحفظ هالشكل بس عشان نذكّرك الرمز عند مين). */
    fun mask(email: String): String {
        val e = clean(email)
        val at = e.indexOf('@'); if (at <= 0) return "•••"
        return e.first() + "•••" + e.substring(at)
    }

    fun subject(en: Boolean = false) =
        if (en) "Hisn lock PIN: please keep it safe" else "رمز قفل «حِصن» — احتفظ فيه عندك"

    fun body(pin: String, recovery: String, delayHours: Long, en: Boolean = false) =
        if (en) bodyEn(pin, recovery, delayHours) else bodyAr(pin, recovery, delayHours)

    private fun bodyEn(pin: String, recovery: String, delayHours: Long) = """
Hello,

I chose you as my trusted person for the Hisn app (a porn content blocker) on my phone.
This PIN locks turning off the protection and uninstalling the app, so I don't turn it off in a weak moment.

PIN: $pin
Recovery code (removes the lock completely if the PIN is lost): $recovery

Please:
- Only give me the PIN when I explain why I want to stop the protection, and you are convinced.
- To check attempts to stop it: open Hisn, then "Stop attempts log".

If you don't answer: I can request unlocking from the app and wait $delayHours hours, and the request is written in the log.
""".trimStart()

    private fun bodyAr(pin: String, recovery: String, delayHours: Long) = """
السلام عليكم،

اخترتك شخص ثقة لتطبيق «حِصن» (حاجب المحتوى الإباحي) على جوالي.
هالرمز يقفل إيقاف الحماية وحذف التطبيق، عشان ما أطفيه في لحظة ضعف.

الرمز: $pin
رمز الاسترجاع (يشيل القفل كامل لو الرمز ضاع): $recovery

أرجوك:
- لا تعطيني الرمز إلا لما أشرح لك ليش أبغى أوقف الحماية، وتكون مقتنع.
- لو بغيت تشيك على محاولات الإيقاف: افتح حِصن ← «سجل محاولات الإيقاف».

لو ما رديت: أقدر أطلب الفتح من التطبيق وأنتظر $delayHours ساعة، والطلب ينكتب في السجل.
""".trimStart()

    /** رابط mailto حسب RFC 6068 (المسافة %20 مو +). */
    fun mailto(email: String, subject: String, body: String): String {
        fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
        val to = enc(clean(email)).replace("%40", "@")
        return "mailto:$to?subject=${enc(subject)}&body=${enc(body.replace("\r\n", "\n").replace("\n", "\r\n"))}"
    }
}
