package om.hisn

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.text.format.DateFormat
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.Date
import om.hisn.core.lock.DelayStatus
import om.hisn.core.lock.Lock
import om.hisn.core.lock.TamperKind
import om.hisn.core.lock.Verify

/**
 * شاشة رمز شخص الثقة. تنفتح:
 * - من شاشة حِصن قبل الإيقاف أو التخفيف أو الحذف (ترجع RESULT_OK لو الرمز صح).
 * - من «حراسة صفحات حِصن» لما تنفتح صفحة توقف حِصن في الإعدادات.
 * - من زر «إيقاف» في إشعار فحص الشاشة (EXTRA_DO = stop_guard).
 * فيها بعد «الفتح بمهلة» لو الرمز مو عندك.
 * FLAG_SECURE: ما تنصوّر الشاشة.
 */
class LockActivity : Activity() {
    override fun attachBaseContext(base: android.content.Context) = super.attachBaseContext(Lang.wrap(base))

    companion object {
        const val EXTRA_REASON = "reason"
        const val EXTRA_DO = "do"
        const val DO_STOP_GUARD = "stop_guard"

        fun intent(ctx: Context, reasonRes: Int) = Intent(ctx, LockActivity::class.java).putExtra(EXTRA_REASON, reasonRes)
    }

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var input: EditText
    private lateinit var msg: TextView
    private lateinit var delayTxt: TextView
    private lateinit var delayBtn: Button
    private lateinit var okBtn: Button
    private var busy = false

    private val tick = object : Runnable { override fun run() { refresh(); handler.postDelayed(this, 1000) } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        // ما فيه شي نحميه؟ (القفل مو مضبوط أو مفتوح) ننفذ ونطلع
        if (!LockStore.isLocked(this)) { done(); return }
        buildUi()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun buildUi() {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(32), dp(24), dp(24))
        }
        fun tv(text: CharSequence, size: Float, bold: Boolean = false, color: Int = getColor(R.color.hisn_text)) =
            TextView(this).apply { this.text = text; textSize = size; setTextColor(color); if (bold) setTypeface(typeface, Typeface.BOLD)
                setPadding(0, dp(6), 0, dp(6)) }.also { col.addView(it) }

        col.addView(android.widget.ImageView(this).apply {
            setImageResource(R.drawable.ic_logo)
            layoutParams = LinearLayout.LayoutParams(dp(96), dp(96)).apply { gravity = Gravity.CENTER_HORIZONTAL }
        })
        tv(getString(R.string.lock_title), 24f, bold = true, color = getColor(R.color.hisn_gold)).gravity = Gravity.CENTER
        val reason = intent.getIntExtra(EXTRA_REASON, 0).takeIf { it != 0 }
            ?: if (intent.getStringExtra(EXTRA_DO) == DO_STOP_GUARD) R.string.lock_reason_off else R.string.lock_reason_generic
        tv(getString(reason), 16f)
        val holder = LockStore.state(this).holderHint
        if (holder != null) tv(getString(R.string.lock_holder, holder), 14f, color = getColor(R.color.hisn_muted))

        input = EditText(this).apply {
            hint = getString(R.string.lock_input_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            imeOptions = EditorInfo.IME_ACTION_DONE
            setOnEditorActionListener { _, _, _ -> check(); true }
            gravity = Gravity.CENTER; textSize = 20f
        }
        col.addView(input)
        okBtn = Button(this, null, 0, R.style.Hisn_Button_Gold).apply { text = getString(R.string.lock_confirm); setOnClickListener { check() } }
        col.addView(okBtn)
        msg = tv("", 14f, color = getColor(R.color.hisn_off))

        tv(getString(R.string.lock_delay_title), 16f, bold = true).apply { setPadding(0, dp(20), 0, dp(4)) }
        delayTxt = tv("", 14f, color = getColor(R.color.hisn_muted))
        delayBtn = Button(this).apply { setOnClickListener { onDelayButton() } }
        col.addView(delayBtn)
        col.addView(Button(this).apply { text = getString(R.string.lock_back); setOnClickListener { setResult(RESULT_CANCELED); finish() } })
        setContentView(ScrollView(this).apply { setBackgroundResource(R.drawable.screen_bg); addView(col) })
    }

    override fun onResume() { super.onResume(); if (::input.isInitialized) handler.post(tick) }
    override fun onPause() { handler.removeCallbacks(tick); super.onPause() }

    private fun fmt(t: Long) = DateFormat.getMediumDateFormat(this).format(Date(t)) + " " + DateFormat.getTimeFormat(this).format(Date(t))

    private fun refresh() {
        val s = LockStore.state(this); val now = LockStore.now()
        if (!busy) okBtn.isEnabled = now >= s.lockedUntil
        if (now < s.lockedUntil) msg.text = getString(R.string.lock_wait, ((s.lockedUntil - now + 999) / 1000).toString())
        val hours = s.delayMs / Lock.HOUR
        when (val d = Lock.delayStatus(s, now)) {
            is DelayStatus.None -> { delayTxt.text = getString(R.string.lock_delay_info, hours.toString()); delayBtn.text = getString(R.string.lock_delay_request, hours.toString()) }
            is DelayStatus.Waiting -> { delayTxt.text = getString(R.string.lock_delay_waiting, fmt(d.readyAt)); delayBtn.text = getString(R.string.lock_delay_cancel) }
            is DelayStatus.Ready -> { delayTxt.text = getString(R.string.lock_delay_ready); delayBtn.text = getString(R.string.lock_delay_claim) }
        }
    }

    private fun onDelayButton() {
        val now = LockStore.now()
        when (Lock.delayStatus(LockStore.state(this), now)) {
            is DelayStatus.None -> android.app.AlertDialog.Builder(this)
                .setMessage(getString(R.string.lock_delay_confirm, (LockStore.state(this).delayMs / Lock.HOUR).toString()))
                .setPositiveButton(R.string.lock_delay_yes) { _, _ ->
                    LockStore.update(this) { Lock.requestDelayed(it, LockStore.now()) }
                    LockStore.record(this, TamperKind.UNLOCK_REQUESTED); refresh()
                }.setNegativeButton(android.R.string.cancel, null).show()
            is DelayStatus.Waiting -> { LockStore.update(this) { Lock.cancelDelayed(it) }; LockStore.record(this, TamperKind.UNLOCK_CANCELLED); refresh() }
            is DelayStatus.Ready -> {
                LockStore.update(this) { Lock.claimDelayed(it, LockStore.now()) }
                LockStore.record(this, TamperKind.UNLOCK_CLAIMED)
                Toast.makeText(this, R.string.lock_open_30, Toast.LENGTH_LONG).show()
                done()
            }
        }
    }

    private fun check() {
        if (busy) return
        val text = input.text.toString()
        if (text.isBlank()) return
        busy = true; okBtn.isEnabled = false
        // PBKDF2 ياخذ جزء من الثانية: برّا الواجهة
        Thread {
            var result: Verify = Verify.NotSet
            LockStore.update(this) { val (n, r) = Lock.verify(it, text, LockStore.now()); result = r; n }
            runOnUiThread {
                busy = false; input.setText("")
                when (val r = result) {
                    is Verify.Ok, is Verify.NotSet -> { Toast.makeText(this, R.string.lock_open_5, Toast.LENGTH_SHORT).show(); done() }
                    is Verify.Recovered -> {
                        LockStore.record(this, TamperKind.LOCK_RECOVERED)
                        Toast.makeText(this, R.string.lock_recovered, Toast.LENGTH_LONG).show(); done()
                    }
                    is Verify.Wrong -> { LockStore.record(this, TamperKind.WRONG_PIN, notify = false)
                        msg.text = getString(R.string.lock_wrong, r.triesBeforeWait.toString()); refresh() }
                    is Verify.Wait -> { LockStore.record(this, TamperKind.PIN_WAIT); refresh() }
                }
            }
        }.start()
    }

    /** الرمز صح (أو ما فيه قفل): ننفذ المطلوب ونرجع. */
    private fun done() {
        if (intent.getStringExtra(EXTRA_DO) == DO_STOP_GUARD) {
            Prefs(this).guardEnabled = false
            ScreenGuardService.stop(this)
        }
        setResult(RESULT_OK); finish()
    }
}
