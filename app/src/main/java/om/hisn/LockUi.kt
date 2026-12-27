package om.hisn

import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.text.InputType
import android.text.format.DateFormat
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioGroup
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.util.Date
import om.hisn.core.lock.Act
import om.hisn.core.lock.DelayStatus
import om.hisn.core.lock.Lock
import om.hisn.core.lock.Pin
import om.hisn.core.lock.TamperKind
import om.hisn.core.lock.TrustedMail

/**
 * المرحلة 5: بطاقة «منع الحذف وقفل شخص الثقة» في الشاشة الرئيسية.
 * - تفعيل «مدير الجهاز» (شاشة أندرويد الرسمية، المستخدم يضغط بنفسه).
 * - ضبط القفل بطريقتين: (1) شخص الثقة يكتب الرمز بنفسه ما ينعرض، (2) رمز عشوائي يروح لإيميل شخص الثقة
 *   في مسودة: حِصن ما يرسل شي، المستخدم يراجع المسودة ويضغط «إرسال» بنفسه.
 * - المهلة، حراسة صفحات الإعدادات، السجل، شيل القفل، والحذف النهائي الصحيح (بالرمز).
 */
class LockUi(private val a: MainActivity) {
    private val txt = a.findViewById<TextView>(R.id.txtLockState)!!
    private val btnAdmin = a.findViewById<Button>(R.id.btnAdmin)!!
    private val btnSetup = a.findViewById<Button>(R.id.btnLockSetup)!!
    private val groupDelay = a.findViewById<RadioGroup>(R.id.groupDelay)!!
    private val swGuard = a.findViewById<Switch>(R.id.switchSettingsGuard)!!
    private val btnNow = a.findViewById<Button>(R.id.btnLockNow)!!
    private val btnNoPin = a.findViewById<Button>(R.id.btnNoPin)!!
    private val btnRemove = a.findViewById<Button>(R.id.btnRemoveLock)!!
    private val btnTrusted = a.findViewById<Button>(R.id.btnTrusted)!!
    private val txtPinTitle = a.findViewById<TextView>(R.id.txtPinTitle)!!
    private val dots = listOf(R.id.pinDot0, R.id.pinDot1, R.id.pinDot2, R.id.pinDot3).map { a.findViewById<android.widget.ImageView>(it)!! }
    private var ignore = false
    /** رمز ينتظر تأكيد إرسال الإيميل (بالذاكرة بس، ما ينحفظ). */
    private var pendingMail: Triple<String, String, String>? = null
    private var mailOpened = false

    init {
        btnAdmin.setOnClickListener {
            if (!HisnAdmin.isActive(a)) a.requestAdmin()
            else a.guarded(Act.DEACTIVATE_ADMIN, R.string.lock_reason_admin) {
                AlertDialog.Builder(a).setMessage(R.string.admin_off_q)
                    .setPositiveButton(R.string.admin_off_yes) { _, _ -> HisnAdmin.deactivate(a); refreshSoon() }
                    .setNegativeButton(android.R.string.cancel, null).show()
            }
        }
        // صفحة «القفل وشخص الثقة»: «تعيين رمز PIN» = شخص الثقة يكتبه بنفسه، «اختيار شخص الثقة» = رمز عشوائي بإيميل أنت ترسله
        btnSetup.setOnClickListener {
            if (!LockStore.state(a).isSet) typeByHolder()
            else a.guarded(Act.CHANGE_LOCK, R.string.lock_reason_change) { typeByHolder() }
        }
        btnTrusted.setOnClickListener {
            if (!LockStore.state(a).isSet) mailToHolder()
            else a.guarded(Act.CHANGE_LOCK, R.string.lock_reason_change) { mailToHolder() }
        }
        groupDelay.setOnCheckedChangeListener { g, id ->
            if (ignore || id == -1) return@setOnCheckedChangeListener
            val d = when (id) { R.id.delay48 -> 48 * Lock.HOUR; R.id.delay72 -> 72 * Lock.HOUR; else -> 24 * Lock.HOUR }
            if (LockStore.update(a) { Lock.setDelay(it, d, LockStore.now()) } == null) {
                showDelay()
                a.guarded(Act.CHANGE_LOCK, R.string.lock_reason_change) { LockStore.update(a) { Lock.setDelay(it, d, LockStore.now()) }; showDelay() }
            }
        }
        swGuard.setOnCheckedChangeListener { _, on ->
            if (ignore) return@setOnCheckedChangeListener
            if (LockStore.update(a) { Lock.setGuard(it, on, LockStore.now()) } == null) {
                setGuard(true)
                a.guarded(Act.CHANGE_LOCK, R.string.lock_reason_change) { LockStore.update(a) { Lock.setGuard(it, false, LockStore.now()) }; setGuard(false) }
            }
        }
        btnNow.setOnClickListener { LockStore.update(a) { Lock.close(it) }; refresh() }
        btnNoPin.setOnClickListener { a.startActivity(LockActivity.intent(a, R.string.lock_reason_generic)) }
        a.findViewById<Button>(R.id.btnTamper)!!.setOnClickListener { showTamper() }
        btnRemove.setOnClickListener {
            a.guarded(Act.REMOVE_LOCK, R.string.lock_reason_change) {
                AlertDialog.Builder(a).setMessage(R.string.lock_remove_q)
                    .setPositiveButton(R.string.lock_remove_yes) { _, _ ->
                        LockStore.update(a) { Lock.remove(it, LockStore.now()) }
                        LockStore.record(a, TamperKind.LOCK_REMOVED, notify = false); refresh()
                    }.setNegativeButton(android.R.string.cancel, null).show()
            }
        }
        a.findViewById<Button>(R.id.btnUninstall)!!.setOnClickListener { a.guarded(Act.UNINSTALL, R.string.lock_reason_uninstall) { confirmUninstall() } }
        showDelay()
        setGuard(LockStore.state(a).settingsGuard)
    }

    private fun refreshSoon() { txt.postDelayed({ refresh() }, 700) }

    private fun showDelay() {
        ignore = true
        groupDelay.check(when (LockStore.state(a).delayMs / Lock.HOUR) { 48L -> R.id.delay48; 72L -> R.id.delay72; else -> R.id.delay24 })
        ignore = false
    }

    private fun setGuard(on: Boolean) { ignore = true; swGuard.isChecked = on; ignore = false }

    private fun fmt(t: Long) = DateFormat.getMediumDateFormat(a).format(Date(t)) + " " + DateFormat.getTimeFormat(a).format(Date(t))

    fun refresh() {
        val s = LockStore.state(a); val now = LockStore.now()
        val admin = HisnAdmin.isActive(a)
        val lines = ArrayList<String>()
        lines += a.getString(if (admin) R.string.lock_admin_on else R.string.lock_admin_off)
        lines += when {
            !s.isSet -> a.getString(R.string.lock_none)
            Lock.isOpen(s, now) -> a.getString(R.string.lock_open_until, DateFormat.getTimeFormat(a).format(Date(s.openUntil)))
            else -> a.getString(R.string.lock_locked)
        }
        if (s.isSet && s.holderHint != null) lines += a.getString(R.string.lock_holder, s.holderHint)
        when (val d = Lock.delayStatus(s, now)) {
            is DelayStatus.Waiting -> lines += a.getString(R.string.lock_delay_waiting, fmt(d.readyAt))
            is DelayStatus.Ready -> lines += a.getString(R.string.lock_delay_ready)
            else -> {}
        }
        if (s.isSet && s.settingsGuard && HisnAccessService.instance == null) lines += a.getString(R.string.lock_guard_needs_access)
        val serious = LockStore.log(a).seriousSince(s.setAt.takeIf { s.isSet } ?: 0)
        if (serious > 0) lines += a.getString(R.string.tamper_count, serious.toString())
        txt.text = lines.joinToString("\n")
        txt.setTextColor(a.getColor(if (admin && s.isSet) R.color.hisn_green else R.color.hisn_off))
        btnAdmin.setText(if (admin) R.string.admin_off_btn else R.string.admin_on_btn)
        btnSetup.setText(if (s.isSet) R.string.lock_change else R.string.lock_setup)
        txtPinTitle.setText(if (s.isSet) R.string.lockpage_pin_change else R.string.lockpage_pin)
        for (d in dots) d.setImageResource(if (s.isSet) R.drawable.pin_dot_on else R.drawable.pin_dot)
        btnNow.isEnabled = s.isSet && Lock.isOpen(s, now)
        btnNoPin.isEnabled = s.isSet && !Lock.isOpen(s, now)
        btnRemove.isEnabled = s.isSet
        groupDelay.isEnabled = true
        if (swGuard.isChecked != s.settingsGuard) setGuard(s.settingsGuard)
    }

    /** نرجع من تطبيق الإيميل: نسأل هل انرسل فعلًا، وما نحفظ القفل إلا بعد «أرسلته». */
    fun onResume() {
        val p = pendingMail ?: return
        if (!mailOpened) return
        mailOpened = false
        AlertDialog.Builder(a).setTitle(R.string.mail_sent_q_title).setMessage(a.getString(R.string.mail_sent_q, TrustedMail.mask(p.third)))
            .setCancelable(false)
            .setPositiveButton(R.string.mail_sent_yes) { _, _ -> pendingMail = null; saveLock(p.first, p.second, TrustedMail.mask(p.third)) }
            .setNegativeButton(R.string.mail_sent_no) { _, _ -> pendingMail = null
                Toast.makeText(a, R.string.mail_not_saved, Toast.LENGTH_LONG).show() }
            .show()
    }

    // ---------------- ضبط القفل ----------------

    private fun secure(d: AlertDialog) = d.window?.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)

    private fun pinField(hintRes: Int) = EditText(a).apply {
        hint = a.getString(hintRes); inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
    }

    /** الطريقة 1: الجوال عند شخص الثقة، يكتب الرمز مرتين، وما ينعرض أبد. */
    private fun typeByHolder() {
        val p1 = pinField(R.string.lock_pin_hint); val p2 = pinField(R.string.lock_pin_again)
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(48, 16, 48, 0); addView(p1); addView(p2) }
        val d = AlertDialog.Builder(a).setTitle(R.string.lock_type_title).setMessage(R.string.lock_type_msg).setView(box)
            .setPositiveButton(R.string.lock_next, null).setNegativeButton(android.R.string.cancel, null).create()
        secure(d)
        d.setOnShowListener {
            d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val a1 = p1.text.toString(); val a2 = p2.text.toString()
                val problem = Pin.check(a1)
                when {
                    problem != null -> p1.error = a.getString(problemText(problem))
                    Pin.normalize(a1) != Pin.normalize(a2) -> p2.error = a.getString(R.string.lock_pin_mismatch)
                    else -> { d.dismiss(); showRecovery(Pin.normalize(a1)) }
                }
            }
        }
        d.show()
    }

    private fun problemText(p: Pin.Problem) = when (p) {
        Pin.Problem.TOO_SHORT -> R.string.lock_pin_short
        Pin.Problem.TOO_LONG -> R.string.lock_pin_long
        Pin.Problem.NOT_DIGITS -> R.string.lock_pin_digits
        Pin.Problem.TOO_SIMPLE -> R.string.lock_pin_simple
    }

    /** رمز الاسترجاع ينعرض مرة وحدة لشخص الثقة (الشاشة ممنوع تصويرها من نفس الجوال). */
    private fun showRecovery(pin: String) {
        val rec = Pin.recoveryCode()
        val d = AlertDialog.Builder(a).setTitle(R.string.lock_rec_title).setMessage(a.getString(R.string.lock_rec_msg, rec))
            .setCancelable(false)
            .setPositiveButton(R.string.lock_rec_done) { _, _ -> saveLock(pin, rec, null) }
            .setNegativeButton(android.R.string.cancel, null).create()
        secure(d); d.show()
    }

    /** الطريقة 2: رمز عشوائي في مسودة إيميل لشخص الثقة. حِصن ما يرسل؛ أنت تضغط «إرسال». */
    private fun mailToHolder() {
        val email = EditText(a).apply { hint = a.getString(R.string.mail_hint); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS }
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(48, 16, 48, 0); addView(email) }
        val d = AlertDialog.Builder(a).setTitle(R.string.mail_title).setMessage(R.string.mail_msg).setView(box)
            .setPositiveButton(R.string.mail_open, null).setNegativeButton(android.R.string.cancel, null).create()
        d.setOnShowListener {
            d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val e = TrustedMail.clean(email.text.toString())
                if (!TrustedMail.isValid(e)) { email.error = a.getString(R.string.mail_invalid); return@setOnClickListener }
                val pin = Pin.randomPin(); val rec = Pin.recoveryCode()
                val hours = LockStore.state(a).delayMs / Lock.HOUR
                val en = Lang.isEn(a)
                val subject = TrustedMail.subject(en); val body = TrustedMail.body(pin, rec, hours, en)
                val i = Intent(Intent.ACTION_SENDTO, Uri.parse(TrustedMail.mailto(e, subject, body)))
                    .putExtra(Intent.EXTRA_EMAIL, arrayOf(e)).putExtra(Intent.EXTRA_SUBJECT, subject).putExtra(Intent.EXTRA_TEXT, body)
                try {
                    pendingMail = Triple(pin, rec, e); mailOpened = true
                    a.startActivity(Intent.createChooser(i, a.getString(R.string.mail_choose)))
                    d.dismiss()
                } catch (_: Exception) {
                    pendingMail = null; mailOpened = false
                    Toast.makeText(a, R.string.mail_no_app, Toast.LENGTH_LONG).show()
                }
            }
        }
        d.show()
    }

    private fun saveLock(pin: String, rec: String, hint: String?) {
        Thread {
            val ph = Pin.hash(pin); val rh = Pin.hash(rec)
            val was = LockStore.state(a).isSet
            val ok = LockStore.update(a) { Lock.set(it, ph, rh, LockStore.now(), holderHint = hint) } != null
            a.runOnUiThread {
                if (!ok) { Toast.makeText(a, R.string.lock_save_failed, Toast.LENGTH_LONG).show(); return@runOnUiThread }
                LockStore.record(a, if (was) TamperKind.PIN_CHANGED else TamperKind.LOCK_SET, notify = false)
                Toast.makeText(a, R.string.lock_saved, Toast.LENGTH_LONG).show()
                if (!HisnAdmin.isActive(a)) {
                    AlertDialog.Builder(a).setMessage(R.string.lock_saved_admin_q)
                        .setPositiveButton(R.string.admin_on_btn) { _, _ -> a.requestAdmin() }
                        .setNegativeButton(R.string.later, null).show()
                }
                refresh()
            }
        }.start()
    }

    // ---------------- السجل ----------------

    private fun showTamper() {
        val log = LockStore.log(a)
        val report = log.report(Lang.isEn(a)) { fmt(it) }
        AlertDialog.Builder(a).setTitle(R.string.tamper_title).setMessage(report)
            .setPositiveButton(android.R.string.ok, null)
            .setNeutralButton(R.string.tamper_share) { _, _ ->
                // المستخدم يختار التطبيق والشخص بنفسه
                val i = Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_SUBJECT, a.getString(R.string.tamper_title)).putExtra(Intent.EXTRA_TEXT, report)
                a.startActivity(Intent.createChooser(i, a.getString(R.string.tamper_share)))
            }
            .setNegativeButton(R.string.tamper_clear) { _, _ -> a.guarded(Act.CLEAR_LOG, R.string.lock_reason_log) { LockStore.clearLog(a); refresh() } }
            .show()
    }

    // ---------------- الحذف الصحيح ----------------

    private fun confirmUninstall() {
        AlertDialog.Builder(a).setTitle(R.string.uninstall_title).setMessage(R.string.uninstall_msg)
            .setPositiveButton(R.string.uninstall_yes) { _, _ -> uninstall() }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun uninstall() {
        LockStore.record(a, TamperKind.UNINSTALL_STARTED, notify = false)
        val prefs = Prefs(a)
        prefs.enabled = false; prefs.guardEnabled = false
        HisnVpnService.stop(a); ScreenGuardService.stop(a)
        HisnAdmin.deactivate(a)
        // إلغاء المدير ياخذ لحظة؛ ننتظره (لين 5 ثواني) وبعدين نفتح شاشة الحذف الرسمية حق أندرويد
        var tries = 0
        fun next() {
            if (HisnAdmin.isActive(a) && tries++ < 25) { txt.postDelayed({ next() }, 200); return }
            try {
                @Suppress("DEPRECATION")
                a.startActivity(Intent(Intent.ACTION_UNINSTALL_PACKAGE, Uri.parse("package:${a.packageName}")))
            } catch (_: Exception) {
                a.startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${a.packageName}")))
            }
        }
        next()
    }
}
