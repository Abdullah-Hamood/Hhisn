package om.hisn

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.format.DateFormat
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.RadioGroup
import android.widget.RadioButton
import android.widget.SeekBar
import android.view.View
import android.widget.ImageView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.text.NumberFormat
import java.util.Date
import java.util.Locale
import om.hisn.core.vision.Sensitivity
import om.hisn.core.lock.Act
import om.hisn.core.lock.Strength
import om.hisn.core.ads.AdList
import om.hisn.core.ads.AdLists
import om.hisn.core.stats.StatKind

class MainActivity : Activity() {
    override fun attachBaseContext(base: android.content.Context) = super.attachBaseContext(Lang.wrap(base))


    private companion object { const val REQ_VPN = 1; const val REQ_NOTIF = 2; const val REQ_CAPTURE = 3; const val REQ_EXPORT = 4; const val REQ_PIN = 5; const val REQ_ADMIN = 6 }

    private lateinit var prefs: Prefs
    private lateinit var sw: Switch
    private lateinit var txtStatus: TextView
    private lateinit var txtCount: TextView
    private lateinit var txtList: TextView
    private lateinit var txtAlwaysOn: TextView
    private lateinit var btnUpdate: Button
    private val handler = Handler(Looper.getMainLooper())
    private val nf by lazy { NumberFormat.getIntegerInstance(Lang.numberLocale(this)) }
    private var updating = false
    private var ignoreSwitch = false
    private lateinit var swGuard: Switch
    private lateinit var txtGuard: TextView
    private lateinit var txtPerms: TextView
    private lateinit var txtLog: TextView
    private var ignoreGuard = false
    private lateinit var swText: Switch
    private lateinit var txtText: TextView
    private lateinit var txtFeed: TextView
    // المرحلة 5
    private var pendingAllowed: (() -> Unit)? = null
    private var pendingDenied: (() -> Unit)? = null
    private lateinit var lock: LockUi
    // المرحلة 6
    private lateinit var swAds: Switch
    private lateinit var txtAds: TextView
    private val adsBoxes = HashMap<String, CheckBox>()
    private var adsBusy: String? = null
    // الهوية الجديدة: الصفحات والتنقل
    private enum class Page { HOME, SETTINGS, LOCK, LOG, ONBOARDING }
    private var page = Page.HOME
    private var restoredPage: Page? = null
    private lateinit var pages: Map<Page, View>
    private lateinit var navs: Map<Page, TextView>
    private lateinit var ring: StatusRing
    private lateinit var txtHomeStatus: TextView
    private lateinit var txtPrivDns: TextView
    private lateinit var txtHomeTotal: TextView
    private lateinit var btnHomeToggle: Button
    private lateinit var numSites: TextView
    private lateinit var numImages: TextView
    private lateinit var numAds: TextView
    private lateinit var logList: LinearLayout
    private lateinit var txtLogMore: TextView
    private var logSig = ""

    private val tick = object : Runnable {
        override fun run() { refresh(); checkStartWatch(); handler.postDelayed(this, 1000) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        restoredPage = savedInstanceState?.getString("page")?.let { n -> Page.entries.firstOrNull { it.name == n } }
        setContentView(R.layout.activity_main)
        prefs = Prefs(this)
        sw = findViewById<Switch>(R.id.switchProtect)!!
        txtStatus = findViewById<TextView>(R.id.txtStatus)!!
        txtCount = findViewById<TextView>(R.id.txtCount)!!
        txtList = findViewById<TextView>(R.id.txtList)!!
        txtAlwaysOn = findViewById<TextView>(R.id.txtAlwaysOn)!!
        btnUpdate = findViewById<Button>(R.id.btnUpdate)!!

        sw.setOnCheckedChangeListener { _, on ->
            if (ignoreSwitch) return@setOnCheckedChangeListener
            if (on) askVpnAndStart()
            else { setSwitch(true); guarded(Act.TURN_OFF, R.string.lock_reason_off) { HisnVpnService.stop(this) } }
        }

        findViewById<RadioButton>(if (prefs.youtubeStrict) R.id.ytStrict else R.id.ytModerate)!!.isChecked = true
        findViewById<RadioButton>(if (prefs.familyDns) R.id.dnsFamily else R.id.dnsNetwork)!!.isChecked = true
        gatedRadio(findViewById<RadioGroup>(R.id.groupYoutube)!!, { if (it == R.id.ytStrict) 1 else 0 }) { id ->
            prefs.youtubeStrict = id == R.id.ytStrict
            HisnVpnService.reload(this)
        }
        gatedRadio(findViewById<RadioGroup>(R.id.groupDns)!!, { if (it == R.id.dnsFamily) 1 else 0 }) { id ->
            prefs.familyDns = id == R.id.dnsFamily // يطبق على الأسئلة الجاية مباشرة
        }
        setupLanguage()

        btnUpdate.setOnClickListener { updateList() }
        findViewById<Button>(R.id.btnVpnSettings)!!.setOnClickListener {
            try { startActivity(Intent(Settings.ACTION_VPN_SETTINGS)) }
            catch (_: Exception) { startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS)) }
        }

        setupGuard()
        setupText()
        setupFeed()
        setupLog()
        setupAds()
        lock = LockUi(this)
        setupShell()

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIF)
        }
        // اختبار المحاكيات في جت هب (نسخ debug بس): يشغّل نفس مسار زر «تشغيل الحماية»
        val debuggable = (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (debuggable && intent?.getBooleanExtra("hisn_test_start", false) == true &&
            HisnVpnService.state == HisnVpnService.Companion.State.OFF) askVpnAndStart()
    }

    override fun onResume() {
        super.onResume(); handler.post(tick); lock.onResume()
        // رجع من إعداد «الظهور فوق التطبيقات»: لو وافق، نكمل تشغيل الفحص بدون ما يضغط مرة ثانية
        if (overlayPending) {
            overlayPending = false
            if (Settings.canDrawOverlays(this)) { setGuardSwitch(true); startGuardFlow() }
        }
    }
    private var overlayPending = false
    override fun onPause() { handler.removeCallbacks(tick); StatsStore.flush(this); super.onPause() }

    @Deprecated("Activity API")
    override fun onBackPressed() {
        when (page) {
            Page.LOCK -> show(Page.SETTINGS)
            Page.SETTINGS, Page.LOG -> show(Page.HOME)
            else -> @Suppress("DEPRECATION") super.onBackPressed()
        }
    }

    // ---------------- الهوية: الصفحات، الرئيسية، البداية، السجل ----------------

    private fun setupShell() {
        pages = mapOf(Page.HOME to findViewById(R.id.pageHome)!!, Page.SETTINGS to findViewById(R.id.pageSettings)!!,
            Page.LOCK to findViewById(R.id.pageLock)!!, Page.LOG to findViewById(R.id.pageLog)!!,
            Page.ONBOARDING to findViewById(R.id.pageOnboarding)!!)
        navs = mapOf(Page.HOME to findViewById<TextView>(R.id.navHome)!!, Page.SETTINGS to findViewById<TextView>(R.id.navSettings)!!,
            Page.LOG to findViewById<TextView>(R.id.navLog)!!)
        for ((p, v) in navs) v.setOnClickListener { show(p) }

        ring = findViewById<StatusRing>(R.id.ring)!!
        txtHomeStatus = findViewById<TextView>(R.id.txtHomeStatus)!!
        txtPrivDns = findViewById<TextView>(R.id.txtPrivDns)!!
        txtPrivDns.setOnClickListener { openPrivateDnsSettings() }
        txtHomeTotal = findViewById<TextView>(R.id.txtHomeTotal)!!
        btnHomeToggle = findViewById<Button>(R.id.btnHomeToggle)!!
        numSites = findViewById<TextView>(R.id.numSites)!!
        numImages = findViewById<TextView>(R.id.numImages)!!
        numAds = findViewById<TextView>(R.id.numAds)!!
        findViewById<View>(R.id.btnHomeSettings)!!.setOnClickListener { show(Page.SETTINGS) }
        findViewById<View>(R.id.btnHomeInfo)!!.setOnClickListener {
            android.app.AlertDialog.Builder(this).setTitle(R.string.about)
                .setMessage(getString(R.string.tagline) + "\n\n" + getString(R.string.limits_title) + "\n" + getString(R.string.limits))
                .setPositiveButton(android.R.string.ok, null).show()
        }
        btnHomeToggle.setOnClickListener {
            if (HisnVpnService.state == HisnVpnService.Companion.State.OFF) askVpnAndStart()
            else guarded(Act.TURN_OFF, R.string.lock_reason_off) { // «إيقاف الحماية» يوقف الفلتر وفحص الشاشة
                HisnVpnService.stop(this)
                if (prefs.guardEnabled || ScreenGuardService.running) { prefs.guardEnabled = false; ScreenGuardService.stop(this) }
            }
        }

        // الإعدادات ← القفل
        findViewById<View>(R.id.rowLock)!!.setOnClickListener { show(Page.LOCK) }
        findViewById<View>(R.id.btnLockBack)!!.setOnClickListener { show(Page.SETTINGS) }
        findViewById<View>(R.id.btnLockDone)!!.setOnClickListener { show(Page.SETTINGS) }
        findViewById<View>(R.id.btnOnbAgain)!!.setOnClickListener { show(Page.ONBOARDING) }
        findViewById<View>(R.id.btnPhoneHelp)!!.setOnClickListener { PhoneHelp.show(this) }
        findViewById<View>(R.id.btnOnbHelp)!!.setOnClickListener { PhoneHelp.show(this) }

        // البداية: خطوات الصلاحيات
        findViewById<Button>(R.id.btnOnbVpn)!!.setOnClickListener { if (HisnVpnService.state == HisnVpnService.Companion.State.OFF) askVpnAndStart() }
        findViewById<Button>(R.id.btnOnbCap)!!.setOnClickListener { if (!ScreenGuardService.running) startGuardFlow() }
        findViewById<Button>(R.id.btnOnbAcc)!!.setOnClickListener {
            PhoneHelp.openAccessibility(this)
        }
        findViewById<Button>(R.id.btnOnbAdm)!!.setOnClickListener { if (!HisnAdmin.isActive(this)) requestAdmin() }
        findViewById<Button>(R.id.btnOnbNext)!!.setOnClickListener { prefs.onboarded = true; show(Page.HOME) }

        logList = findViewById<LinearLayout>(R.id.logList)!!
        txtLogMore = findViewById<TextView>(R.id.txtLogMore)!!

        // بعد تغيير اللغة الشاشة تنفتح من جديد: نرجع لنفس الصفحة
        show(restoredPage ?: if (prefs.onboarded) Page.HOME else Page.ONBOARDING)
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putString("page", page.name)
    }

    /** اختيار لغة الواجهة: العربية (الافتراضي) / English / لغة الجوال. ما يحتاج رمز (ما يخفف الحماية). */
    private fun setupLanguage() {
        val group = findViewById<RadioGroup>(R.id.groupLang)!!
        val idFor = mapOf(Lang.SYSTEM to R.id.langSystem, Lang.AR to R.id.langAr, Lang.EN to R.id.langEn)
        group.check(idFor[Lang.choice(this)] ?: R.id.langAr)
        group.setOnCheckedChangeListener { _, id ->
            val v = idFor.entries.firstOrNull { it.value == id }?.key ?: return@setOnCheckedChangeListener
            if (v != Lang.choice(this)) Lang.set(this, v)
        }
    }

    private fun show(p: Page) {
        page = p
        for ((k, v) in pages) v.visibility = if (k == p) View.VISIBLE else View.GONE
        (pages[p] as? android.widget.ScrollView)?.scrollTo(0, 0)
        val navPage = if (p == Page.LOCK) Page.SETTINGS else p
        for ((k, v) in navs) v.isSelected = k == navPage
        findViewById<View>(R.id.bottomNav)!!.visibility = if (p == Page.ONBOARDING) View.GONE else View.VISIBLE
        if (p == Page.LOG) logSig = ""
        if (::numSites.isInitialized) refresh()
    }

    private fun refreshHome() {
        val st = HisnVpnService.state
        ring.state = when (st) {
            HisnVpnService.Companion.State.ON -> StatusRing.State.ON
            HisnVpnService.Companion.State.STARTING -> StatusRing.State.STARTING
            HisnVpnService.Companion.State.OFF -> StatusRing.State.OFF
        }
        txtHomeStatus.setText(when (st) {
            HisnVpnService.Companion.State.ON -> R.string.home_on
            HisnVpnService.Companion.State.STARTING -> R.string.home_starting
            HisnVpnService.Companion.State.OFF -> R.string.home_off
        })
        txtHomeStatus.setTextColor(getColor(if (st == HisnVpnService.Companion.State.OFF) R.color.hisn_off else R.color.hisn_text))
        val off = st == HisnVpnService.Companion.State.OFF
        btnHomeToggle.setText(if (off) R.string.home_start else R.string.home_stop)
        btnHomeToggle.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, if (off) R.drawable.ic_play else R.drawable.ic_pause, 0)
        numSites.text = nf.format(StatsStore.get(this, StatKind.SITES))
        numImages.text = nf.format(StatsStore.get(this, StatKind.IMAGES))
        numAds.text = nf.format(StatsStore.get(this, StatKind.ADS))
        txtHomeTotal.text = getString(R.string.home_total, nf.format(maxOf(HisnVpnService.totalBlocked, prefs.totalBlocked)))
        txtPrivDns.visibility = if (privateDnsStrict()) View.VISIBLE else View.GONE
    }

    /** «الـDNS الخاص» بوضع اسم مزوّد (Android 9+) ممكن يخلي الجوال يسأل مزوّد خارجي ويتخطى الفلتر المحلي. */
    private fun privateDnsStrict(): Boolean = try {
        Build.VERSION.SDK_INT >= 28 &&
            android.provider.Settings.Global.getString(contentResolver, "private_dns_mode") == "hostname"
    } catch (_: Exception) { false }

    private fun openPrivateDnsSettings() {
        for (a in listOf("android.settings.PRIVATE_DNS_SETTINGS", android.provider.Settings.ACTION_WIRELESS_SETTINGS,
                android.provider.Settings.ACTION_SETTINGS)) {
            try { startActivity(Intent(a)); return } catch (_: Exception) {}
        }
    }

    private fun refreshOnboarding() {
        val done = listOf(
            R.id.btnOnbVpn to (HisnVpnService.state != HisnVpnService.Companion.State.OFF),
            R.id.btnOnbCap to ScreenGuardService.running,
            R.id.btnOnbAcc to (HisnAccessService.instance != null),
            R.id.btnOnbAdm to HisnAdmin.isActive(this))
        for ((id, ok) in done) findViewById<Button>(id)!!.apply {
            setText(if (ok) R.string.onb_done else R.string.onb_activate)
            isEnabled = !ok
        }
        val n = done.count { it.second }
        findViewById<TextView>(R.id.txtOnbProgress)!!.text = getString(R.string.onb_progress, nf.format(n), nf.format(done.size))
        findViewById<android.widget.ProgressBar>(R.id.onbProgress)!!.progress = n
    }

    /** «السماح لموقع»: يخفف الحماية، فيحتاج رمز القفل (لو القفل مضبوط). */
    private fun askAllowSite(domain: String) {
        val d = om.hisn.core.Domains.normalize(domain) ?: return
        if (d in prefs.siteAllow || d in om.hisn.core.BuiltinAllow.DOMAINS) {
            Toast.makeText(this, R.string.allow_already, Toast.LENGTH_SHORT).show(); return
        }
        android.app.AlertDialog.Builder(this).setTitle(getString(R.string.allow_title, d))
            .setMessage(R.string.allow_msg)
            .setPositiveButton(R.string.allow_yes) { _, _ ->
                guarded(Act.WEAKEN, R.string.lock_reason_allow) {
                    prefs.siteAllow = prefs.siteAllow + d
                    HisnVpnService.reload(this)
                    Toast.makeText(this, getString(R.string.allow_done, d), Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    /** المواقع المسموحة: الشيل يقوّي الحماية فما يحتاج رمز. */
    private fun showAllowed() {
        val list = prefs.siteAllow.sorted()
        val b = android.app.AlertDialog.Builder(this).setTitle(R.string.allow_list_title)
        if (list.isEmpty()) b.setMessage(R.string.allow_list_empty)
        else b.setItems(list.toTypedArray()) { _, i ->
            val d = list[i]
            android.app.AlertDialog.Builder(this).setTitle(d).setMessage(R.string.allow_remove_msg)
                .setPositiveButton(R.string.allow_remove) { _, _ ->
                    prefs.siteAllow = prefs.siteAllow - d
                    HisnVpnService.reload(this)
                }
                .setNegativeButton(android.R.string.cancel, null).show()
        }
        b.setPositiveButton(android.R.string.ok, null).show()
    }

    /** قائمة السجل: آخر 100 نطاق محجوب (من السجل الحقيقي على الجهاز). */
    private fun refreshLogList() {
        val all = BlockLogStore.entries(this)
        val sig = all.size.toString() + ":" + (all.firstOrNull()?.let { it.domain + it.lastSeen + it.count } ?: "")
        if (sig == logSig) return
        logSig = sig
        logList.removeAllViews()
        val shown = all.take(100)
        val df = DateFormat.getDateFormat(this); val tf = DateFormat.getTimeFormat(this)
        val dp = resources.displayMetrics.density
        for (e in shown) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL
                setBackgroundResource(R.drawable.card_bg)
                setPadding((14 * dp).toInt(), (12 * dp).toInt(), (14 * dp).toInt(), (12 * dp).toInt())
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                    .apply { topMargin = (8 * dp).toInt() }
            }
            row.addView(ImageView(this).apply {
                setImageResource(R.drawable.ic_globe); imageTintList = android.content.res.ColorStateList.valueOf(getColor(R.color.hisn_gold))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                layoutParams = LinearLayout.LayoutParams((26 * dp).toInt(), (26 * dp).toInt())
            })
            val mid = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = (12 * dp).toInt() }
            }
            mid.addView(TextView(this).apply {
                text = e.domain; textSize = 15f; setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(getColor(R.color.hisn_text)); textDirection = View.TEXT_DIRECTION_LTR
                textAlignment = View.TEXT_ALIGNMENT_VIEW_START; isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
            })
            mid.addView(TextView(this).apply {
                text = getString(R.string.log_blocked) + " ✓" + if (e.count > 1) "  ·  " + getString(R.string.log_times, nf.format(e.count)) else ""
                textSize = 12f; setTextColor(getColor(R.color.hisn_gold_light))
            })
            row.addView(mid)
            row.addView(TextView(this).apply {
                text = df.format(Date(e.lastSeen)) + "\n" + tf.format(Date(e.lastSeen))
                textSize = 12f; setTextColor(getColor(R.color.hisn_muted)); gravity = android.view.Gravity.END
            })
            row.isClickable = true; row.isFocusable = true
            row.setOnClickListener { askAllowSite(e.domain) }
            logList.addView(row)
        }
        txtLogMore.visibility = if (all.isEmpty() || all.size > shown.size) View.VISIBLE else View.GONE
        txtLogMore.text = if (all.isEmpty()) getString(R.string.log_empty) else getString(R.string.log_more, nf.format(shown.size))
    }

    // حساسية الكشف: مؤشر بثلاث درجات. التخفيف يحتاج رمز القفل (مثل قبل).
    private fun setupSens() {
        val sb = findViewById<SeekBar>(R.id.seekSens)!!
        val lab = findViewById<TextView>(R.id.txtSens)!!
        val help = findViewById<TextView>(R.id.txtSensHelp)!!
        fun level(s: Sensitivity) = when (s) { Sensitivity.LIGHT -> 0; Sensitivity.BALANCED -> 1; Sensitivity.STRICT -> 2 }
        fun of(i: Int) = when (i) { 0 -> Sensitivity.LIGHT; 2 -> Sensitivity.STRICT; else -> Sensitivity.BALANCED }
        fun showLevel(i: Int) {
            lab.setText(when (i) { 0 -> R.string.sens_short_light; 2 -> R.string.sens_short_strict; else -> R.string.sens_short_balanced })
            help.setText(when (i) { 0 -> R.string.sens_light; 2 -> R.string.sens_strict; else -> R.string.sens_balanced })
        }
        var cur = level(prefs.sensitivity)
        var tracking = false
        sb.max = 2; sb.progress = cur; showLevel(cur)
        fun commit() {
            val to = sb.progress
            if (to == cur) return
            if (!Strength.weakens(cur, to) || LockStore.allows(this, Act.WEAKEN)) { cur = to; prefs.sensitivity = of(to); showLevel(to); return }
            sb.progress = cur; showLevel(cur)
            guarded(Act.WEAKEN, R.string.lock_reason_weaken) { cur = to; prefs.sensitivity = of(to); sb.progress = to; showLevel(to) }
        }
        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) { if (fromUser) { showLevel(p); if (!tracking) commit() } }
            override fun onStartTrackingTouch(s: SeekBar) { tracking = true }
            override fun onStopTrackingTouch(s: SeekBar) { tracking = false; commit() }
        })
    }

    private fun askVpnAndStart() {
        StartTrace.clear(this)
        val intent = try { VpnService.prepare(this) } catch (ex: Exception) { StartTrace.error(this, "ui prepare", ex); startFailed(ex.toString()); return }
        StartTrace.add(this, "ui: prepare -> " + if (intent == null) "already allowed" else "asking")
        if (intent == null) onActivityResult(REQ_VPN, RESULT_OK, null)
        else try { startActivityForResult(intent, REQ_VPN) } catch (_: Exception) {
            Toast.makeText(this, R.string.other_vpn, Toast.LENGTH_LONG).show(); setSwitch(false)
        }
    }

    /** نراقب التشغيل: لو الحماية ما اشتغلت خلال ثواني، نقول للمستخدم السبب بدل ما يصير ولا شي. */
    private var startWatchAt = 0L
    private fun watchStart() {
        startWatchAt = System.currentTimeMillis()
        StartTrace.add(this, "ui: start requested")
        Toast.makeText(this, R.string.status_starting, Toast.LENGTH_SHORT).show()
    }
    private fun checkStartWatch() {
        if (startWatchAt == 0L) return
        val st = HisnVpnService.state
        if (st == HisnVpnService.Companion.State.ON) { startWatchAt = 0L; return }
        val err = HisnVpnService.lastError
        val waited = System.currentTimeMillis() - startWatchAt
        if (st == HisnVpnService.Companion.State.OFF && (err != null || waited > 10_000)) {
            startWatchAt = 0L
            startFailed(err ?: "timeout: still off after ${waited / 1000}s")
        } else if (st == HisnVpnService.Companion.State.STARTING && waited > 60_000) {
            startWatchAt = 0L
            startFailed("timeout: still starting after ${waited / 1000}s")
        }
    }
    private fun startFailed(detail: String?) {
        setSwitch(false)
        if (isFinishing) return
        if (detail == "vpn_not_prepared") {
            android.app.AlertDialog.Builder(this).setTitle(R.string.start_failed_title).setMessage(R.string.other_vpn)
                .setPositiveButton(android.R.string.ok, null).show()
            return
        }
        val report = StartTrace.report(this, detail)
        val tv = TextView(this).apply {
            text = getString(R.string.start_failed) + "\n\n" + report
            setTextIsSelectable(true)
            textSize = 13f
            setTextColor(getColor(R.color.hisn_text))
            val p = (20 * resources.displayMetrics.density).toInt()
            setPadding(p, p / 2, p, 0)
        }
        val box = android.widget.ScrollView(this).apply { addView(tv) }
        android.app.AlertDialog.Builder(this).setTitle(R.string.start_failed_title).setView(box)
            .setNeutralButton(R.string.copy_details) { _, _ ->
                val cm = getSystemService(android.content.ClipboardManager::class.java)
                cm?.setPrimaryClip(android.content.ClipData.newPlainText("Hisn", report))
                Toast.makeText(this, R.string.copied, Toast.LENGTH_SHORT).show()
            }
            .setPositiveButton(android.R.string.ok, null).show()
    }

    @Deprecated("Activity API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_CAPTURE) { onCaptureResult(resultCode, data); return }
        if (requestCode == REQ_EXPORT) { onExportResult(resultCode, data); return }
        if (requestCode == REQ_PIN) {
            val ok = pendingAllowed; val no = pendingDenied
            pendingAllowed = null; pendingDenied = null
            if (resultCode == RESULT_OK) ok?.invoke() else no?.invoke()
            refresh(); return
        }
        if (requestCode == REQ_ADMIN) { refresh(); return }
        if (requestCode != REQ_VPN) return
        if (resultCode == RESULT_OK) {
            prefs.enabled = true
            try { HisnVpnService.start(this); watchStart() } catch (ex: Exception) { startFailed(ex.toString()) }
        } else {
            Toast.makeText(this, R.string.vpn_denied, Toast.LENGTH_LONG).show()
            setSwitch(false)
        }
    }

    private fun setSwitch(on: Boolean) {
        if (sw.isChecked == on) return
        ignoreSwitch = true; sw.isChecked = on; ignoreSwitch = false
    }

    private fun refresh() {
        val st = HisnVpnService.state
        setSwitch(st != HisnVpnService.Companion.State.OFF)
        txtStatus.setText(when (st) {
            HisnVpnService.Companion.State.ON -> R.string.status_on
            HisnVpnService.Companion.State.STARTING -> R.string.status_starting
            HisnVpnService.Companion.State.OFF -> R.string.status_off
        })
        txtStatus.setTextColor(getColor(if (st == HisnVpnService.Companion.State.OFF) R.color.hisn_off else R.color.hisn_green))
        val total = maxOf(HisnVpnService.totalBlocked, prefs.totalBlocked)
        txtCount.text = getString(R.string.blocked_count, nf.format(total), nf.format(HisnVpnService.sessionBlocked.get()))

        val count = prefs.listCount
        val last = prefs.lastUpdate
        val when_ = if (last == 0L) getString(R.string.list_builtin)
                    else DateFormat.getMediumDateFormat(this).format(Date(last))
        if (!updating) txtList.text = getString(R.string.list_info, if (count > 0) nf.format(count) else "—", when_)

        txtAlwaysOn.text = getString(R.string.always_on_state, alwaysOnText())
        refreshAds()
        refreshGuard()
        lock.refresh()
        if (::ring.isInitialized) {
            when (page) {
                Page.HOME -> refreshHome()
                Page.ONBOARDING -> refreshOnboarding()
                Page.LOG -> refreshLogList()
                else -> {}
            }
        }
    }

    // ---------------- المرحلة 2: فحص الشاشة ----------------

    private fun setupGuard() {
        swGuard = findViewById<Switch>(R.id.switchGuard)!!
        txtGuard = findViewById<TextView>(R.id.txtGuard)!!
        txtPerms = findViewById<TextView>(R.id.txtPerms)!!
        swGuard.setOnCheckedChangeListener { _, on ->
            if (ignoreGuard) return@setOnCheckedChangeListener
            if (on) startGuardFlow()
            else { setGuardSwitch(true); guarded(Act.TURN_OFF, R.string.lock_reason_off) { prefs.guardEnabled = false; ScreenGuardService.stop(this) } }
        }
        findViewById<RadioButton>(when (prefs.guardMode) {
            GuardMode.BLUR -> R.id.modeBlur; GuardMode.BLACK -> R.id.modeBlack; GuardMode.EXIT -> R.id.modeExit
        })!!.isChecked = true
        findViewById<RadioGroup>(R.id.groupMode)!!.setOnCheckedChangeListener { _, id -> // الثلاث طرق نفس القوة: بدون رمز
            prefs.guardMode = when (id) { R.id.modeBlack -> GuardMode.BLACK; R.id.modeExit -> GuardMode.EXIT; else -> GuardMode.BLUR }
        }
        setupSens()
        val saver = findViewById<Switch>(R.id.switchSaver)!!
        saver.isChecked = prefs.batterySaver
        gatedSwitch(saver, weakWhenOn = true) { prefs.batterySaver = it }
        findViewById<Button>(R.id.btnOverlay)!!.setOnClickListener { openOverlaySettings() }
        findViewById<Button>(R.id.btnAccess)!!.setOnClickListener {
            PhoneHelp.openAccessibility(this)
        }
    }

    private fun openOverlaySettings() {
        try {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        } catch (_: Exception) { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)) }
    }

    private fun startGuardFlow() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, R.string.need_overlay, Toast.LENGTH_LONG).show()
            setGuardSwitch(false)
            overlayPending = true
            openOverlaySettings()
            return
        }
        val mpm = getSystemService(MediaProjectionManager::class.java)!!
        // أندرويد 14+: نطلب الشاشة كاملة (مو تطبيق واحد)
        val intent = if (Build.VERSION.SDK_INT >= 34)
            mpm.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        else mpm.createScreenCaptureIntent()
        try { startActivityForResult(intent, REQ_CAPTURE) } catch (ex: Exception) { setGuardSwitch(false); startFailed(ex.toString()) }
    }

    private fun onCaptureResult(resultCode: Int, data: Intent?) {
        if (resultCode == RESULT_OK && data != null) {
            prefs.guardEnabled = true
            ScreenGuardService.start(this, resultCode, data)
        } else {
            Toast.makeText(this, R.string.capture_denied, Toast.LENGTH_LONG).show()
            setGuardSwitch(false)
        }
    }

    private fun setGuardSwitch(on: Boolean) {
        if (swGuard.isChecked == on) return
        ignoreGuard = true; swGuard.isChecked = on; ignoreGuard = false
    }

    private fun refreshGuard() {
        setGuardSwitch(ScreenGuardService.running)
        txtGuard.text = if (ScreenGuardService.running) getString(R.string.guard_on_stats,
            nf.format(ScreenGuardService.framesScanned.get()), nf.format(ScreenGuardService.coversShown.get()),
            nf.format(ScreenGuardService.lastFrameMs))
        else getString(if (prefs.guardEnabled) R.string.guard_needs_restart else R.string.guard_off)
        txtGuard.setTextColor(getColor(if (ScreenGuardService.running) R.color.hisn_green else R.color.hisn_off))
        txtPerms.text = getString(R.string.perms_state,
            getString(if (Settings.canDrawOverlays(this)) R.string.yes else R.string.no),
            getString(if (HisnAccessService.instance != null) R.string.yes else R.string.no))
        txtLog.text = getString(R.string.log_info, nf.format(BlockLogStore.size(this)))
        refreshText()
        refreshFeed()
    }

    // ---------------- المرحلة 3: فحص النصوص ----------------

    private fun setupText() {
        swText = findViewById<Switch>(R.id.switchText)!!
        txtText = findViewById<TextView>(R.id.txtText)!!
        swText.isChecked = prefs.textGuardEnabled
        gatedSwitch(swText) { on ->
            prefs.textGuardEnabled = on
            if (on && HisnAccessService.instance == null) {
                Toast.makeText(this, R.string.text_needs_access, Toast.LENGTH_LONG).show()
                PhoneHelp.openAccessibility(this)
            }
        }
        findViewById<RadioButton>(when (prefs.searchMode) {
            SearchMode.CLEAR -> R.id.searchClear; SearchMode.WARN -> R.id.searchWarn; SearchMode.OFF -> R.id.searchOff
        })!!.isChecked = true
        gatedRadio(findViewById<RadioGroup>(R.id.groupSearch)!!, { when (it) { R.id.searchOff -> 0; R.id.searchWarn -> 1; else -> 2 } }) { id ->
            prefs.searchMode = when (id) { R.id.searchWarn -> SearchMode.WARN; R.id.searchOff -> SearchMode.OFF; else -> SearchMode.CLEAR }
        }
        findViewById<Button>(R.id.btnAccessText)!!.setOnClickListener {
            PhoneHelp.openAccessibility(this)
        }
    }

    /** يبيّن آخر بحث انفحص: يساعد نعرف لو التطبيق يوصل كتابته لحِصن أصلًا. */
    private fun lastSearchLine(): String {
        val a = TextScanner.lastCheckedAction ?: return getString(R.string.text_last_never)
        val app = try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(TextScanner.lastCheckedApp, 0)).toString()
        } catch (_: Exception) { TextScanner.lastCheckedApp }
        val res = when {
            a == om.hisn.core.text.SearchAction.CLEAR && TextScanner.lastClearFailed -> R.string.text_last_clear_failed
            a == om.hisn.core.text.SearchAction.CLEAR -> R.string.text_last_clear
            a == om.hisn.core.text.SearchAction.WARN -> R.string.text_last_warn
            else -> R.string.text_last_none
        }
        return getString(R.string.text_last_search, TextScanner.lastCheckedSearch, app, getString(res))
    }

    private fun refreshText() {
        val on = prefs.textGuardEnabled
        val access = HisnAccessService.instance != null
        txtText.text = when {
            !on -> getString(R.string.text_off)
            !access -> getString(R.string.text_needs_access)
            else -> getString(R.string.text_stats, nf.format(TextScanner.postsHidden.get()),
                nf.format(TextScanner.searchesStopped.get()),
                getString(if (TextScanner.modelLoaded) R.string.text_model_on else R.string.text_model_off)) +
                "\n" + getString(R.string.text_names_count, nf.format(TextListStore.namesCount)) + "\n" + lastSearchLine()
        }
        txtText.setTextColor(getColor(if (on && access) R.color.hisn_green else R.color.hisn_off))
    }

    // ---------------- المرحلة 4: تنظيف الصفحة ----------------

    private fun setupFeed() {
        txtFeed = findViewById<TextView>(R.id.txtFeed)!!
        fun sw(id: Int, get: Boolean, set: (Boolean) -> Unit) = findViewById<Switch>(id)!!.apply {
            isChecked = get
            gatedSwitch(this) { on -> set(on); refreshFeed() }
        }
        sw(R.id.switchFeedScroll, prefs.feedScroll) { prefs.feedScroll = it }
        sw(R.id.switchFeedHide, prefs.feedHide) { prefs.feedHide = it }
        sw(R.id.switchFeedReport, prefs.feedReportButton) { prefs.feedReportButton = it }
        val block = findViewById<Switch>(R.id.switchFeedBlock)!!
        block.isChecked = prefs.feedBlock
        block.setOnCheckedChangeListener { v, on ->
            if (!on) { prefs.feedBlock = false; refreshFeed(); return@setOnCheckedChangeListener }
            if (prefs.feedBlock) return@setOnCheckedChangeListener
            // الحظر يضغط في حساب المستخدم: نوضّح الخطر قبل ما يشتغل
            android.app.AlertDialog.Builder(this).setMessage(R.string.feed_block_on_q)
                .setPositiveButton(R.string.feed_block_on_yes) { _, _ -> prefs.feedBlock = true; refreshFeed() }
                .setNegativeButton(android.R.string.cancel) { _, _ -> v.isChecked = false }
                .setOnCancelListener { v.isChecked = false }
                .show()
        }
        findViewById<Button>(R.id.btnBlockedList)!!.setOnClickListener { showBlocked() }
    }

    private fun showBlocked() {
        val list = prefs.blockedAccounts().asReversed()
        val profiles = FeedClean.loadProfiles(this)
        val b = android.app.AlertDialog.Builder(this).setTitle(R.string.feed_blocked_title)
        if (list.isEmpty()) b.setMessage(R.string.feed_blocked_none)
        else b.setMessage(list.joinToString("\n") { (pkg, h, t) ->
            "@$h · ${profiles[pkg]?.name ?: pkg} · ${DateFormat.getDateFormat(this).format(java.util.Date(t))}"
        } + "\n\n" + getString(R.string.feed_blocked_hint))
            .setNeutralButton(R.string.feed_blocked_clear) { _, _ -> prefs.clearBlockedAccounts() }
        b.setPositiveButton(android.R.string.ok, null).show()
    }

    private fun refreshFeed() {
        val access = HisnAccessService.instance != null
        val any = prefs.feedScroll || prefs.feedHide || prefs.feedBlock
        txtFeed.text = if (!access) getString(R.string.feed_needs_access) else getString(R.string.feed_stats,
            nf.format(FeedClean.scrolled.get()), nf.format(FeedClean.hidden.get()),
            nf.format(FeedClean.blocked.get()), nf.format(FeedClean.reported.get()))
        txtFeed.setTextColor(getColor(if (access && any) R.color.hisn_green else R.color.hisn_off))
    }

    // ---------------- سجل المواقع المحجوبة ----------------

    private fun setupLog() {
        findViewById<View>(R.id.btnAllowed)!!.setOnClickListener { showAllowed() }
        txtLog = findViewById<TextView>(R.id.txtLog)!!
        findViewById<Button>(R.id.btnExport)!!.setOnClickListener {
            BlockLogStore.flush(this)
            val i = Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("text/csv").putExtra(Intent.EXTRA_TITLE, "hisn-blocked-domains.csv")
            try { startActivityForResult(i, REQ_EXPORT) } catch (_: Exception) { shareLog() }
        }
        findViewById<Button>(R.id.btnShare)!!.setOnClickListener { shareLog() }
        findViewById<Button>(R.id.btnClearLog)!!.setOnClickListener {
            android.app.AlertDialog.Builder(this).setMessage(R.string.log_clear_q)
                .setPositiveButton(R.string.log_clear) { _, _ ->
                    guarded(Act.CLEAR_LOG, R.string.lock_reason_log) { BlockLogStore.clear(this); refresh() } }
                .setNegativeButton(android.R.string.cancel, null).show()
        }
    }

    /** مشاركة السجل كنص (المستخدم يختار التطبيق والجهة بنفسه). */
    private fun shareLog() {
        val i = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, getString(R.string.log_subject))
            .putExtra(Intent.EXTRA_TEXT, BlockLogStore.csv(this))
        startActivity(Intent.createChooser(i, getString(R.string.log_share)))
    }

    private fun onExportResult(resultCode: Int, data: Intent?) {
        val uri = data?.data ?: return
        if (resultCode != RESULT_OK) return
        try {
            contentResolver.openOutputStream(uri)!!.use { it.write(BlockLogStore.csv(this).toByteArray()) }
            Toast.makeText(this, R.string.log_saved, Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, getString(R.string.update_fail, e.message ?: ""), Toast.LENGTH_LONG).show()
        }
    }

    /** هل "VPN الدائم" مفعّل لحِصن؟ (أندرويد 10+) */
    private fun alwaysOnText(): String {
        if (Build.VERSION.SDK_INT < 29) return getString(R.string.unknown)
        val cm = getSystemService(ConnectivityManager::class.java)!!
        @Suppress("DEPRECATION")
        val vpnUp = cm.allNetworks.any { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true }
        if (!vpnUp) return getString(R.string.unknown)
        return getString(if (HisnVpnService.alwaysOn) R.string.yes else R.string.no)
    }

    private fun updateList() {
        if (updating) return
        updating = true
        btnUpdate.isEnabled = false
        txtList.setText(R.string.updating)
        Thread {
            val msg = try {
                val n = BlocklistStore.update(applicationContext)
                try { TextListStore.update(applicationContext) } catch (_: Exception) {}
                try { AdBlockStore.updateEnabled(applicationContext) } catch (_: Exception) {}
                HisnVpnService.reload(applicationContext)
                getString(R.string.update_ok, nf.format(n))
            } catch (e: Exception) {
                getString(R.string.update_fail, e.message ?: e.javaClass.simpleName)
            }
            runOnUiThread {
                updating = false
                btnUpdate.isEnabled = true
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                refresh()
            }
        }.start()
    }

    // ---------------- المرحلة 6: حجب الإعلانات ----------------
    // مفتاح مستقل: إطفاؤه ما يحتاج رمز القفل لأنه ما يخفف الحجب الإباحي (اللي له قائمته وأولويته).

    private fun setupAds() {
        swAds = findViewById<Switch>(R.id.switchAds)!!
        txtAds = findViewById<TextView>(R.id.txtAds)!!
        swAds.isChecked = prefs.adsEnabled
        swAds.setOnCheckedChangeListener { _, on ->
            prefs.adsEnabled = on
            applyAds()
        }
        // تغبيش المنشورات الممولة: مستقل، وإطفاؤه ما يحتاج رمز (ما يخفف الحجب الإباحي)
        findViewById<Switch>(R.id.switchAdPosts)!!.apply {
            isChecked = prefs.feedAdsHide
            setOnCheckedChangeListener { _, on ->
                prefs.feedAdsHide = on
                if (on && HisnAccessService.instance == null) {
                    Toast.makeText(this@MainActivity, R.string.text_needs_access, Toast.LENGTH_LONG).show()
                    PhoneHelp.openAccessibility(this@MainActivity)
                }
            }
        }
        val box = findViewById<LinearLayout>(R.id.adsListBox)!!
        for (l in AdLists.ALL) {
            val en = Lang.isEn(this)
            val lic = getString(if (l.licenseConfirmed) R.string.ads_list_confirmed else R.string.ads_list_not_confirmed, l.licenseText(en))
            val cb = CheckBox(this).apply {
                text = getString(R.string.ads_list_item, l.nameAr, lic, l.desc(en))
                isChecked = l.id in prefs.adsLists && AdBlockStore.isAvailable(this@MainActivity, l)
                setPadding(0, 8, 0, 8)
            }
            cb.setOnCheckedChangeListener { v, on -> onAdListToggled(l, v as CheckBox, on) }
            adsBoxes[l.id] = cb
            box.addView(cb)
        }
        findViewById<Button>(R.id.btnAdsRecent)!!.setOnClickListener { showAdsRecent() }
        findViewById<Button>(R.id.btnAdsAllowed)!!.setOnClickListener { showAdsAllowed() }
    }

    private fun setAdList(id: String, on: Boolean) {
        prefs.adsLists = if (on) prefs.adsLists + id else prefs.adsLists - id
    }

    private fun onAdListToggled(l: AdList, cb: CheckBox, on: Boolean) {
        if (!on) {
            setAdList(l.id, false)
            AdBlockStore.forget(this, l) // المنزّلة بس؛ المضمّنة تبقى داخل التطبيق
            applyAds(); return
        }
        if (AdBlockStore.isAvailable(this, l)) { setAdList(l.id, true); applyAds(); return }
        // قائمة غير مضمّنة: ننزلها بعد موافقة المستخدم
        cb.isChecked = false
        android.app.AlertDialog.Builder(this).setMessage(getString(R.string.ads_download_q, l.nameAr))
            .setPositiveButton(R.string.ads_download_yes) { _, _ -> downloadAdList(l) }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun downloadAdList(l: AdList) {
        if (adsBusy != null) return
        adsBusy = getString(R.string.ads_downloading, l.nameAr)
        refreshAds()
        Thread {
            val msg = try {
                val n = AdBlockStore.updateOne(applicationContext, l)
                setAdList(l.id, true)
                getString(R.string.ads_download_ok, l.nameAr, nf.format(n))
            } catch (e: Exception) {
                getString(R.string.ads_download_fail, l.nameAr, e.message ?: e.javaClass.simpleName)
            }
            runOnUiThread {
                adsBusy = null
                adsBoxes[l.id]?.let { b ->
                    val want = l.id in prefs.adsLists
                    if (b.isChecked != want) { b.setOnCheckedChangeListener(null); b.isChecked = want
                        b.setOnCheckedChangeListener { v, on -> onAdListToggled(l, v as CheckBox, on) } }
                }
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                applyAds()
            }
        }.start()
    }

    /** يبني القوائم في الخلفية (أول مرة بس، بعدها من الملف المؤقت) ثم يحدّث الخدمة. */
    private fun applyAds() {
        for (b in adsBoxes.values) b.isEnabled = prefs.adsEnabled
        Thread {
            try { AdBlockStore.load(applicationContext) } catch (_: Exception) {}
            HisnVpnService.reload(applicationContext)
            runOnUiThread { refreshAds() }
        }.start()
    }

    private fun refreshAds() {
        if (!::txtAds.isInitialized) return
        for (b in adsBoxes.values) b.isEnabled = prefs.adsEnabled && adsBusy == null
        txtAds.text = when {
            adsBusy != null -> adsBusy
            !prefs.adsEnabled -> getString(R.string.ads_info_off)
            HisnVpnService.state == HisnVpnService.Companion.State.OFF -> getString(R.string.ads_info_needs_vpn)
            else -> getString(R.string.ads_info, nf.format(maxOf(HisnVpnService.totalAds, prefs.adsTotalBlocked)),
                nf.format(HisnVpnService.sessionAds.get()), nf.format(prefs.adsCount))
        }
    }

    private fun showAdsRecent() {
        val items = AdBlockStore.recent.snapshot().map { it.first }
        val b = android.app.AlertDialog.Builder(this).setTitle(R.string.ads_recent_title)
        if (items.isEmpty()) b.setMessage(R.string.ads_recent_none)
        else b.setItems(items.toTypedArray()) { _, i -> confirmAdAllow(items[i]) }
        b.setNegativeButton(android.R.string.ok, null).show()
        if (items.isNotEmpty()) Toast.makeText(this, R.string.ads_recent_hint, Toast.LENGTH_LONG).show()
    }

    private fun confirmAdAllow(domain: String) {
        android.app.AlertDialog.Builder(this).setMessage(getString(R.string.ads_allow_q, domain))
            .setPositiveButton(R.string.ads_allow_yes) { _, _ ->
                prefs.adsUserAllow = prefs.adsUserAllow + domain
                AdBlockStore.recent.remove(domain)
                HisnVpnService.reload(this)
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun showAdsAllowed() {
        val items = prefs.adsUserAllow.sorted()
        val b = android.app.AlertDialog.Builder(this).setTitle(R.string.ads_allowed_title)
        if (items.isEmpty()) b.setMessage(R.string.ads_allowed_none)
        else b.setItems(items.toTypedArray()) { _, i ->
            android.app.AlertDialog.Builder(this).setMessage(getString(R.string.ads_allowed_remove_q, items[i]))
                .setPositiveButton(R.string.ads_allowed_remove_yes) { _, _ ->
                    prefs.adsUserAllow = prefs.adsUserAllow - items[i]
                    HisnVpnService.reload(this)
                }.setNegativeButton(android.R.string.cancel, null).show()
        }
        b.setNegativeButton(android.R.string.ok, null).show()
    }

    // ---------------- المرحلة 5: البوابة (الرمز قبل الإيقاف والتخفيف) ----------------

    /** ينفذ allowed لو مسموح الحين، وإلا يفتح شاشة الرمز وينفذه بعد الرمز الصحيح. */
    fun guarded(act: Act, reasonRes: Int, denied: () -> Unit = {}, allowed: () -> Unit) {
        if (LockStore.allows(this, act)) { allowed(); return }
        pendingAllowed = allowed; pendingDenied = denied
        @Suppress("DEPRECATION")
        startActivityForResult(LockActivity.intent(this, reasonRes), REQ_PIN)
    }

    /** مفتاح: الإطفاء (أو التشغيل لو weakWhenOn) يخفف الحماية فيحتاج الرمز. التقوية بدون رمز. */
    private fun gatedSwitch(s: Switch, weakWhenOn: Boolean = false, apply: (Boolean) -> Unit) {
        var ignore = false
        s.setOnCheckedChangeListener { v, on ->
            if (ignore) return@setOnCheckedChangeListener
            val weak = if (weakWhenOn) on else !on
            if (!weak || LockStore.allows(this, Act.WEAKEN)) { apply(on); return@setOnCheckedChangeListener }
            ignore = true; v.isChecked = !on; ignore = false
            guarded(Act.WEAKEN, R.string.lock_reason_weaken) { ignore = true; v.isChecked = on; ignore = false; apply(on) }
        }
    }

    /** مجموعة خيارات: strength يعطي قوة كل خيار (الأكبر أقوى). النزول يحتاج الرمز. */
    private fun gatedRadio(g: RadioGroup, strength: (Int) -> Int, apply: (Int) -> Unit) {
        var cur = g.checkedRadioButtonId
        var ignore = false
        g.setOnCheckedChangeListener { _, id ->
            if (ignore || id == -1 || id == cur) return@setOnCheckedChangeListener
            val prev = cur
            if (prev == -1 || !Strength.weakens(strength(prev), strength(id)) || LockStore.allows(this, Act.WEAKEN)) {
                cur = id; apply(id); return@setOnCheckedChangeListener
            }
            ignore = true; g.check(prev); ignore = false
            guarded(Act.WEAKEN, R.string.lock_reason_weaken) { ignore = true; g.check(id); ignore = false; cur = id; apply(id) }
        }
    }

    @Suppress("DEPRECATION")
    fun requestAdmin() {
        try { startActivityForResult(HisnAdmin.activateIntent(this), REQ_ADMIN) }
        catch (_: Exception) { Toast.makeText(this, R.string.admin_unavailable, Toast.LENGTH_LONG).show() }
    }
}
