package om.hisn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import android.util.Log
import om.hisn.core.Decision
import om.hisn.core.DnsEngine
import om.hisn.core.ads.AdRuleSet
import om.hisn.core.DnsPolicy
import om.hisn.core.DohBlock
import om.hisn.core.DomainSet
import om.hisn.core.SafeSearch
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * خدمة VPN محلية: ما تمر فيها إلا أسئلة الـDNS (وعناوين خوادم DNS المشفّر المعروفة).
 * باقي الإنترنت يمشي عادي خارجها، وما فيه أي خادم خاص فينا.
 */
class HisnVpnService : VpnService() {
    override fun attachBaseContext(base: android.content.Context) = super.attachBaseContext(Lang.wrap(base))


    companion object {
        const val ACTION_START = "om.hisn.START"
        const val ACTION_STOP = "om.hisn.STOP"
        const val ACTION_RELOAD = "om.hisn.RELOAD"

        private const val TAG = "Hisn"
        private const val NOTIF_ID = 1
        private const val CHANNEL = "hisn_status"

        // عناوين داخل النفق فقط (غير موجودة على الإنترنت)
        const val ADDR4 = "10.111.222.1"
        const val DNS4 = "10.111.222.2"
        const val ADDR6 = "fd66:6973:6e00::1"
        const val DNS6 = "fd66:6973:6e00::2"

        enum class State { OFF, STARTING, ON }
        @Volatile var state = State.OFF
            private set
        val sessionBlocked = AtomicLong()
        /** هل النظام شغّلنا كـ "VPN دائم"؟ (أندرويد 10+) */
        @Volatile var alwaysOn = false
            private set
        @Volatile var totalBlocked = 0L
            private set
        // المرحلة 6: عداد الإعلانات منفصل عن عداد الحجب الإباحي
        val sessionAds = AtomicLong()
        @Volatile var totalAds = 0L
            private set

        /** سبب آخر فشل في التشغيل (عشان الواجهة تقوله للمستخدم بدل ما يصير ولا شي). */
        @Volatile var lastError: String? = null

        fun start(ctx: Context) {
            lastError = null
            val i = Intent(ctx, HisnVpnService::class.java).setAction(ACTION_START)
            ctx.startForegroundService(i)
        }

        fun stop(ctx: Context) {
            ctx.startService(Intent(ctx, HisnVpnService::class.java).setAction(ACTION_STOP))
        }

        fun reload(ctx: Context) {
            if (state != State.OFF) ctx.startService(Intent(ctx, HisnVpnService::class.java).setAction(ACTION_RELOAD))
        }
    }

    /** جلسة واحدة شغّالة: النفق وخيوطها. */
    private class Session(val thread: Thread) {
        @Volatile var fd: ParcelFileDescriptor? = null
        @Volatile var pool: ThreadPoolExecutor? = null
        @Volatile var closed = false
    }

    @Volatile private var session: Session? = null
    @Volatile private var engine: DnsEngine? = null
    private lateinit var prefs: Prefs
    private var lastSaved = 0L

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        totalBlocked = prefs.totalBlocked
        totalAds = prefs.adsTotalBlocked
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        StartTrace.add(this, "svc onStartCommand action=${intent?.action} state=$state session=${session != null}")
        when (intent?.action) {
            ACTION_STOP -> {
                // المرحلة 5: القفل مقفول = ما نوقف (الإيقاف الصحيح يمر من شاشة الرمز أول)
                if (!LockStore.allows(this, om.hisn.core.lock.Act.TURN_OFF)) return START_STICKY
                prefs.enabled = false
                shutdown()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_RELOAD -> { reloadPolicy(); return START_STICKY }
            // ACTION_START، أو تشغيل من النظام (VPN الدائم)، أو إعادة تشغيل بعد قتل الخدمة
            else -> startProtection()
        }
        return START_STICKY
    }

    private fun startForegroundCompat(): Boolean = try {
        startForegroundInner(); true
    } catch (ex: Exception) {
        // مثلاً: التطبيق ما عنده إذن VPN بعد، أو الجوال رفض نوع الخدمة
        Log.e(TAG, "startForeground", ex)
        StartTrace.error(this, "startForeground", ex)
        lastError = "startForeground: " + ex.javaClass.simpleName + ": " + (ex.message ?: "")
        false
    }

    private fun startForegroundInner() {
        val nm = getSystemService(NotificationManager::class.java)!!
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.notif_channel), NotificationManager.IMPORTANCE_LOW)
                .apply { setShowBadge(false) }
        )
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_shield)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.notif_text))
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, n)
        }
    }

    private fun startProtection() {
        val prep = try { prepare(this) } catch (ex: Exception) {
            StartTrace.error(this, "prepare", ex); lastError = "prepare: " + ex; state = State.OFF; stopSelf(); return
        }
        if (prep != null) { // ما عندنا إذن VPN (أو في VPN ثاني صار هو المعتمد)
            StartTrace.add(this, "prepare != null (not consented / other VPN)")
            lastError = "vpn_not_prepared"
            state = State.OFF
            stopSelf()
            return
        }
        StartTrace.add(this, "prepare ok")
        if (!startForegroundCompat()) { stopSelf(); return }
        StartTrace.add(this, "foreground ok (sdk ${Build.VERSION.SDK_INT})")
        if (session != null) { StartTrace.add(this, "session already running"); return }
        prefs.enabled = true
        state = State.STARTING
        sessionBlocked.set(0)
        sessionAds.set(0)
        val t = Thread({ runVpn() }, "hisn-vpn")
        val s = Session(t)
        session = s
        t.start()
    }

    private fun buildPolicy(list: DomainSet, ads: AdRuleSet) = DnsPolicy(
        blocklist = list,
        rewrites = SafeSearch.rewrites(google = true, youtubeStrict = prefs.youtubeStrict, bing = true),
        // الاستثناءات المدمجة + اللي سمح لها المستخدم (تنطبق بعد أي تحديث للقائمة)
        allow = om.hisn.core.BuiltinAllow.DOMAINS + prefs.siteAllow,
        ads = ads.block,
        adsAllow = ads.allow,
        adsUserAllow = prefs.adsUserAllow,
    )

    /** الإعلانات اختيارية: لو فشل تحميلها، الحماية الإباحية تشتغل عادي بدونها. */
    private fun loadAds(): AdRuleSet = try { AdBlockStore.load(this) } catch (ex: Exception) {
        Log.w(TAG, "ads load", ex); AdRuleSet.EMPTY
    }

    private fun reloadPolicy() {
        val e = engine ?: return
        Thread({
            try { e.policy = buildPolicy(BlocklistStore.load(this), loadAds()) } catch (ex: Exception) { Log.w(TAG, "reload", ex) }
        }, "hisn-reload").start()
    }

    private fun runVpn() {
        val me = session ?: return
        try {
            StartTrace.add(this, "loading blocklist")
            val list = BlocklistStore.load(this)
            StartTrace.add(this, "blocklist ok: ${list.size}")
            val e = DnsEngine(buildPolicy(list, loadAds()), SocketUpstream(this) { prefs.familyDns })
            e.onBlocked = { name, reason ->
                if (reason == Decision.Reason.ADS) onAdBlocked(name)
                else {
                    onBlocked()
                    // نسجّل مواقع القائمة الإباحية بس (مو خوادم DNS المشفّر ولا الإعلانات)
                    if (reason == Decision.Reason.BLOCKLIST) BlockLogStore.record(this, name)
                }
            }
            engine = e
            StartTrace.add(this, "engine ok, building tunnel")

            val b = Builder()
                .setSession(getString(R.string.app_name))
                .addAddress(ADDR4, 24)
                .addDnsServer(DNS4)
                .addRoute(DNS4, 32)
                .setBlocking(false)
                .setMtu(1500)
            for (ip in DohBlock.IPV4) b.addRoute(ip, 32)
            try {
                b.addAddress(ADDR6, 120)
                b.addDnsServer(DNS6)
                b.addRoute(DNS6, 128)
                for (ip in DohBlock.IPV6) b.addRoute(ip, 128)
            } catch (ex: Exception) {
                Log.w(TAG, "IPv6 unavailable", ex)
            }
            // تطبيقنا يطلع برا النفق (حتى تحديث القائمة يشتغل)
            try { b.addDisallowedApplication(packageName) } catch (_: Exception) {}
            if (Build.VERSION.SDK_INT >= 29) b.setMetered(false)
            b.setConfigureIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE))

            val tunFd = b.establish() ?: throw IllegalStateException("establish() returned null (VPN not prepared or revoked)")
            StartTrace.add(this, "tunnel established")
            me.fd = tunFd
            if (me.closed) { tunFd.close(); return }
            state = State.ON
            StartTrace.add(this, "ON")
            if (Build.VERSION.SDK_INT >= 29) alwaysOn = isAlwaysOn
            maybeAutoUpdate()

            val p = ThreadPoolExecutor(2, 8, 30, TimeUnit.SECONDS, ArrayBlockingQueue(256),
                ThreadPoolExecutor.DiscardOldestPolicy())
            me.pool = p
            val input = FileInputStream(tunFd.fileDescriptor)
            val output = FileOutputStream(tunFd.fileDescriptor)
            val buf = ByteArray(32767)
            // ننتظر الحزم بـ poll (ثانية كحد أقصى) بدل الدوران، عشان البطارية
            val pfd = StructPollfd().apply { fd = tunFd.fileDescriptor; events = OsConstants.POLLIN.toShort() }
            while (!me.closed) {
                val ready = try { Os.poll(arrayOf(pfd), 1000) } catch (ex: ErrnoException) {
                    if (ex.errno == OsConstants.EINTR) continue else throw IOException(ex)
                }
                if (ready == 0) continue
                val n = input.read(buf)
                if (n < 0) break
                if (n == 0) continue
                val pkt = buf.copyOf(n)
                p.execute {
                    val resp = try { e.handle(pkt, n) } catch (ex: Exception) { null }
                    if (resp != null) try { synchronized(output) { output.write(resp) } } catch (_: IOException) {}
                }
            }
        } catch (ex: IOException) {
            // النفق انقفل (إيقاف طبيعي). لو صار قبل ما يشتغل النفق، فهو فشل تشغيل ولازم ينقال.
            if (me.fd == null && !me.closed) {
                StartTrace.error(this, "runVpn(before tunnel)", ex)
                lastError = ex.javaClass.simpleName + ": " + (ex.message ?: "")
            } else StartTrace.add(this, "tunnel closed: ${ex.javaClass.simpleName}")
        } catch (ex: Throwable) {
            Log.e(TAG, "vpn failed", ex)
            StartTrace.error(this, "runVpn", ex)
            lastError = ex.javaClass.simpleName + ": " + (ex.message ?: "")
        } finally {
            // ننظف بس لو هذي الجلسة هي الحالية (ما نطفي جلسة جديدة بدأت بعدنا)
            if (session === me) { shutdown(); stopSelf() }
        }
    }

    private fun onAdBlocked(name: String) {
        sessionAds.incrementAndGet()
        StatsStore.add(this, om.hisn.core.stats.StatKind.ADS)
        totalAds++
        AdBlockStore.recent.add(name, System.currentTimeMillis())
        val now = System.currentTimeMillis()
        if (now - lastSaved > 15_000) { lastSaved = now; prefs.totalBlocked = totalBlocked; prefs.adsTotalBlocked = totalAds }
    }

    private fun onBlocked() {
        sessionBlocked.incrementAndGet()
        StatsStore.add(this, om.hisn.core.stats.StatKind.SITES)
        totalBlocked++
        val now = System.currentTimeMillis()
        if (now - lastSaved > 15_000) { lastSaved = now; prefs.totalBlocked = totalBlocked; prefs.adsTotalBlocked = totalAds }
    }

    /** تحديث تلقائي للقائمة مرة بالأسبوع، على شبكة غير محسوبة (واي فاي). */
    private fun maybeAutoUpdate() {
        val week = 7L * 24 * 3600 * 1000
        if (System.currentTimeMillis() - prefs.lastUpdateAttempt < week) return
        if (!onUnmeteredNetwork()) return
        Thread({
            try { BlocklistStore.update(this); reloadPolicy() } catch (ex: Exception) { Log.w(TAG, "auto update", ex) }
            try { if (AdBlockStore.updateEnabled(this) > 0) reloadPolicy() } catch (ex: Exception) { Log.w(TAG, "ads update", ex) }
            try { TextListStore.update(this) } catch (ex: Exception) { Log.w(TAG, "text lists update", ex) }
        }, "hisn-update").start()
    }

    private fun onUnmeteredNetwork(): Boolean {
        val cm = getSystemService(ConnectivityManager::class.java)!!
        @Suppress("DEPRECATION")
        return cm.allNetworks.any { n ->
            val c = cm.getNetworkCapabilities(n) ?: return@any false
            !c.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                c.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        }
    }

    @Synchronized
    private fun shutdown() {
        prefs.totalBlocked = totalBlocked
        prefs.adsTotalBlocked = totalAds
        BlockLogStore.flush(this)
        val s = session ?: run { state = State.OFF; return }
        session = null
        s.closed = true
        try { s.fd?.close() } catch (_: Exception) {}
        s.pool?.shutdownNow()
        engine = null
        state = State.OFF
        try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (_: Exception) {}
    }

    /** المستخدم سحب الإذن أو شغّل VPN ثاني */
    override fun onRevoke() {
        // ما نقدر نمنع النظام يسحب الـVPN. لو القفل مقفول: نسجلها ونطلع إشعار، ونخلي «الحماية مطلوبة»
        if (LockStore.isLocked(this)) LockStore.record(this, om.hisn.core.lock.TamperKind.VPN_REVOKED)
        else prefs.enabled = false
        shutdown()
        stopSelf()
    }

    override fun onDestroy() {
        shutdown()
        super.onDestroy()
    }
}
