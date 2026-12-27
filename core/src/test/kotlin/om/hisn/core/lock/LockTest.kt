package om.hisn.core.lock

import java.security.SecureRandom
import kotlin.test.*

class LockTest {
    private val rnd = SecureRandom.getInstance("SHA1PRNG").apply { setSeed(42L) }
    private fun h(s: String) = Pin.hash(s, rnd, iter = 1000)

    @Test fun pinRules() {
        assertNull(Pin.check("482915"))
        assertNull(Pin.check("٤٨٢٩١٥")) // أرقام عربية
        assertNull(Pin.check("48 29-15"))
        assertEquals(Pin.Problem.TOO_SHORT, Pin.check("4829"))
        assertEquals(Pin.Problem.TOO_LONG, Pin.check("4829154829154"))
        assertEquals(Pin.Problem.NOT_DIGITS, Pin.check("48a915"))
        assertEquals(Pin.Problem.TOO_SIMPLE, Pin.check("111111"))
        assertEquals(Pin.Problem.TOO_SIMPLE, Pin.check("121212"))
        assertEquals(Pin.Problem.TOO_SIMPLE, Pin.check("123456"))
        assertEquals(Pin.Problem.TOO_SIMPLE, Pin.check("987654"))
        repeat(20) { val p = Pin.randomPin(8, rnd); assertEquals(8, p.length); assertNull(Pin.check(p)) }
    }

    @Test fun hashVerify() {
        val st = h("482915")
        assertFalse(st.contains("482915"))
        assertTrue(Pin.verify("482915", st))
        assertTrue(Pin.verify("٤٨٢٩١٥", st))
        assertFalse(Pin.verify("482916", st))
        assertFalse(Pin.verify("482915", null))
        assertFalse(Pin.verify("482915", "garbage"))
        assertFalse(Pin.verify("482915", "v1\$abc\$x\$y"))
        assertNotEquals(h("482915"), h("482915")) // ملح مختلف
    }

    @Test fun recoveryCodes() {
        val c = Pin.recoveryCode(rnd)
        assertTrue(Regex("^[A-Z2-9]{4}(-[A-Z2-9]{4}){3}$").matches(c), c)
        assertTrue(Pin.looksLikeRecovery(c))
        assertTrue(Pin.looksLikeRecovery(c.lowercase().replace("-", " ")))
        assertFalse(Pin.looksLikeRecovery("48291548291548291"))
        assertTrue(Pin.verify(c.lowercase(), h(c)))
    }

    private fun locked(now: Long = 1_000_000L) =
        Lock.set(LockState(), h("482915"), h("K7QM-2XRA-PW9D-HT4C"), now)!!

    @Test fun gateAndWindow() {
        assertTrue(Lock.allows(LockState(), Act.TURN_OFF, 0)) // بدون قفل: كل شي مسموح
        val s = locked()
        assertTrue(s.isSet)
        for (a in Act.entries) assertFalse(Lock.allows(s, a, 2_000_000L))
        val (o, r) = Lock.verify(s, "482915", 2_000_000L)
        assertEquals(Verify.Ok, r)
        assertTrue(Lock.allows(o, Act.UNINSTALL, 2_000_000L + Lock.OPEN_WINDOW - 1))
        assertFalse(Lock.allows(o, Act.UNINSTALL, 2_000_000L + Lock.OPEN_WINDOW))
        assertFalse(Lock.allows(Lock.close(o), Act.TURN_OFF, 2_000_001L))
        // ما تقدر تغيّر الرمز والقفل مقفول
        assertNull(Lock.set(s, h("111"), h("222"), 3_000_000L))
        assertNotNull(Lock.set(o, h("593017"), h("AAAA-BBBB-CCCC-DDDD"), 2_000_010L))
    }

    @Test fun backoff() {
        var s = locked(); var t = 5_000_000L
        for (i in 1..4) { val (n, r) = Lock.verify(s, "000000", t); s = n; assertEquals(Verify.Wrong(5 - i), r) }
        val (n5, r5) = Lock.verify(s, "000000", t); s = n5
        assertEquals(Verify.Wait(t + 30_000), r5)
        // وقت الانتظار: حتى الرمز الصحيح ما ينقبل
        assertEquals(Verify.Wait(t + 30_000), Lock.verify(s, "482915", t + 1000).second)
        t += 30_000
        val (n6, r6) = Lock.verify(s, "000000", t); s = n6
        assertEquals(Verify.Wait(t + 60_000), r6)
        assertEquals(Lock.HOUR, Lock.waitFor(40))
        t += 60_000
        val (ok, r) = Lock.verify(s, "482915", t)
        assertEquals(Verify.Ok, r); assertEquals(0, ok.failures)
    }

    @Test fun recoveryRemovesLock() {
        val s = locked()
        val (n, r) = Lock.verify(s, "k7qm 2xra pw9d ht4c", 9_000_000L)
        assertEquals(Verify.Recovered, r)
        assertFalse(n.isSet)
        assertEquals(s.delayMs, n.delayMs)
        // رمز استرجاع غلط = محاولة غلط عادية
        assertTrue(Lock.verify(s, "AAAA-BBBB-CCCC-DDDD", 9_000_000L).second is Verify.Wrong)
    }

    @Test fun delayedUnlock() {
        val s0 = locked()
        val t = 10_000_000L
        assertEquals(DelayStatus.None, Lock.delayStatus(s0, t))
        val s = Lock.requestDelayed(s0, t)
        assertEquals(DelayStatus.Waiting(t + Lock.DEFAULT_DELAY), Lock.delayStatus(s, t + 1))
        assertEquals(s, Lock.requestDelayed(s, t + 5000)) // طلب ثاني ما يرجّع العداد
        assertNull(Lock.claimDelayed(s, t + Lock.DEFAULT_DELAY - 1))
        val o = Lock.claimDelayed(s, t + Lock.DEFAULT_DELAY)!!
        assertTrue(Lock.allows(o, Act.UNINSTALL, t + Lock.DEFAULT_DELAY + Lock.DELAY_OPEN_WINDOW - 1))
        assertEquals(DelayStatus.None, Lock.delayStatus(o, t + Lock.DEFAULT_DELAY))
        assertEquals(DelayStatus.None, Lock.delayStatus(Lock.cancelDelayed(s), t))
        // الرمز الصحيح يلغي الطلب
        assertEquals(DelayStatus.None, Lock.delayStatus(Lock.verify(s, "482915", t + 10).first, t + 10))
    }

    @Test fun delayAndGuardChanges() {
        val s = locked(); val t = 20_000_000L
        assertEquals(72 * Lock.HOUR, Lock.setDelay(s, 72 * Lock.HOUR, t)!!.delayMs) // الإطالة مسموحة
        val long = Lock.setDelay(s, 72 * Lock.HOUR, t)!!
        assertNull(Lock.setDelay(long, 24 * Lock.HOUR, t)) // التقصير يحتاج رمز
        assertEquals(48 * Lock.HOUR, Lock.clampDelay(50 * Lock.HOUR))
        assertNull(Lock.setGuard(s, false, t))
        assertTrue(Lock.setGuard(s.copy(settingsGuard = false), true, t)!!.settingsGuard)
        assertTrue(Strength.weakens(2, 1)); assertFalse(Strength.weakens(1, 2))
        assertTrue(Strength.weakens(true, false)); assertFalse(Strength.weakens(false, true))
        assertNull(Lock.remove(s, t))
    }

    @Test fun stateRoundTrip() {
        val s = Lock.requestDelayed(locked(), 77L).copy(failures = 3, holderHint = "a•••@x.com", settingsGuard = false)
        assertEquals(s, LockState.parse(s.serialize()))
        assertEquals(LockState(), LockState.parse(null))
        assertEquals(LockState(), LockState.parse("junk\n=x"))
        assertFalse(LockState.parse("pin=").isSet)
    }

    @Test fun tamperLog() {
        val l = TamperLog(max = 3)
        l.add(TamperKind.WRONG_PIN, 1000); l.add(TamperKind.WRONG_PIN, 2000) // يتجمعون
        assertEquals(1, l.size())
        l.add(TamperKind.ADMIN_OFF_NO_PIN, 3000); l.add(TamperKind.VPN_REVOKED, 4000); l.add(TamperKind.LOCK_SET, 5000)
        assertEquals(3, l.size()); assertEquals(TamperKind.ADMIN_OFF_NO_PIN, l.entries()[0].kind)
        assertEquals(2, l.seriousSince(0)); assertEquals(1, l.seriousSince(3500))
        val c = TamperLog(); c.load(l.serialize() + "\nBOGUS\t1\nLOCK_SET\tx")
        assertEquals(l.entries(), c.entries())
        val rep = c.report { "t$it" }.lines()
        assertTrue(rep[1].contains("t5000") && rep[1].contains("انضبط القفل"))
        assertTrue(rep[3].startsWith("⚠"))
    }

    @Test fun trustedMail() {
        assertTrue(TrustedMail.isValid("ahmed.ali+hisn@gmail.com"))
        assertTrue(TrustedMail.isValid(" <a@b.om> "))
        for (bad in listOf("a@b", "a b@c.com", "@b.com", "a@.com", "a@b..com", "a@-b.com", "", "a@b.c"))
            assertFalse(TrustedMail.isValid(bad), bad)
        assertEquals("a•••@gmail.com", TrustedMail.mask("ahmed@gmail.com"))
        val m = TrustedMail.mailto("ahmed@gmail.com", "رمز حِصن", "سطر 1\nسطر 2 & x=y")
        assertTrue(m.startsWith("mailto:ahmed@gmail.com?subject="))
        assertFalse(m.contains("+")); assertFalse(m.contains(" ")); assertFalse(m.contains("\n"))
        assertTrue(m.contains("%0D%0A")); assertTrue(m.contains("%26"))
        assertEquals("سطر 1\r\nسطر 2 & x=y", java.net.URLDecoder.decode(m.substringAfter("&body=").replace("+", "%2B"), "UTF-8"))
        val b = TrustedMail.body("48291537", "K7QM-2XRA-PW9D-HT4C", 24)
        assertTrue(b.contains("48291537") && b.contains("K7QM-2XRA-PW9D-HT4C") && b.contains("24"))
    }
}
