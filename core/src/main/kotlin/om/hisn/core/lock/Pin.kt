package om.hisn.core.lock

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * رمز القفل ورمز الاسترجاع.
 * ما ينحفظ الرمز نفسه أبد: بس «بصمة» PBKDF2-HMAC-SHA256 مع ملح عشوائي.
 */
object Pin {
    const val MIN_LEN = 6
    const val MAX_LEN = 12
    const val ITER = 60_000
    private const val ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789" // بدون O/0 و I/1/L عشان ما تلتبس

    /** يحوّل الأرقام العربية والفارسية للإنجليزية ويشيل المسافات والشرطات. */
    fun normalize(input: String): String = buildString {
        for (ch in input.trim()) {
            when (ch) {
                in '٠'..'٩' -> append('0' + (ch - '٠'))
                in '۰'..'۹' -> append('0' + (ch - '۰'))
                ' ', '-', '_', '\u00A0', '\u200F', '\u200E', '\u061C' -> {}
                else -> append(ch.uppercaseChar())
            }
        }
    }

    enum class Problem { TOO_SHORT, TOO_LONG, NOT_DIGITS, TOO_SIMPLE }

    /** يفحص رمز يكتبه شخص الثقة. null = مقبول. */
    fun check(raw: String): Problem? {
        val p = normalize(raw)
        if (p.any { it !in '0'..'9' }) return Problem.NOT_DIGITS
        if (p.length < MIN_LEN) return Problem.TOO_SHORT
        if (p.length > MAX_LEN) return Problem.TOO_LONG
        if (p.toSet().size <= 2) return Problem.TOO_SIMPLE // 111111 أو 121212
        val d = p.zipWithNext { a, b -> b - a }.toSet()
        if (d == setOf(1) || d == setOf(-1)) return Problem.TOO_SIMPLE // 123456 أو 987654
        return null
    }

    fun hash(secret: String, rnd: SecureRandom = SecureRandom(), iter: Int = ITER): String {
        val salt = ByteArray(16).also { rnd.nextBytes(it) }
        val h = derive(normalize(secret), salt, iter)
        val b = Base64.getEncoder().withoutPadding()
        return "v1$$iter$${b.encodeToString(salt)}$${b.encodeToString(h)}"
    }

    fun verify(secret: String, stored: String?): Boolean {
        if (stored == null) return false
        val p = stored.split('$')
        if (p.size != 4 || p[0] != "v1") return false
        val iter = p[1].toIntOrNull()?.takeIf { it in 1..5_000_000 } ?: return false
        return try {
            val d = Base64.getDecoder()
            val salt = d.decode(p[2]); val want = d.decode(p[3])
            MessageDigest.isEqual(derive(normalize(secret), salt, iter), want) // مقارنة بوقت ثابت
        } catch (_: IllegalArgumentException) { false }
    }

    private fun derive(s: String, salt: ByteArray, iter: Int): ByteArray {
        val spec = PBEKeySpec(s.toCharArray(), salt, iter, 256)
        try { return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded }
        finally { spec.clearPassword() }
    }

    /** رمز أرقام عشوائي (لما شخص الثقة ما يكون جنبك ونرسله له بالإيميل). */
    fun randomPin(len: Int = 8, rnd: SecureRandom = SecureRandom()): String {
        while (true) {
            val s = String(CharArray(len) { '0' + rnd.nextInt(10) })
            if (check(s) == null) return s
        }
    }

    /** رمز استرجاع: 16 حرف/رقم بأربع مجموعات، مثل K7QM-2XRA-PW9D-HT4C (حوالي 79 بت). */
    fun recoveryCode(rnd: SecureRandom = SecureRandom()): String =
        (0 until 4).joinToString("-") { String(CharArray(4) { ALPHABET[rnd.nextInt(ALPHABET.length)] }) }

    /** هل الكلام المكتوب شكله رمز استرجاع (فيه حروف)؟ */
    fun looksLikeRecovery(input: String): Boolean {
        val n = normalize(input)
        return n.length == 16 && n.any { it.isLetter() } && n.all { it in ALPHABET }
    }
}
