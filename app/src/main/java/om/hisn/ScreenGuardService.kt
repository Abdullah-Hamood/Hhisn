package om.hisn

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import om.hisn.core.vision.Box
import om.hisn.core.vision.FrameAnalyzer
import om.hisn.core.vision.Pixels
import om.hisn.core.vision.ScanPolicy
import java.util.concurrent.atomic.AtomicLong

/**
 * فحص الشاشة: يلتقط الشاشة بدقة صغيرة (عرض 360 بكسل)، يشغّل النموذج على الجهاز،
 * ويغطي أي صورة أو فيديو إباحي فورًا. ما يحفظ ولا يرسل أي صورة لأي مكان.
 */
class ScreenGuardService : Service() {
    override fun attachBaseContext(base: android.content.Context) = super.attachBaseContext(Lang.wrap(base))


    companion object {
        private const val TAG = "HisnGuard"
        const val ACTION_START = "om.hisn.GUARD_START"
        const val ACTION_STOP = "om.hisn.GUARD_STOP"
        const val EXTRA_CODE = "code"
        const val EXTRA_DATA = "data"
        private const val NOTIF_ID = 2
        private const val CHANNEL = "hisn_guard"
        const val CAPTURE_WIDTH = 360

        @Volatile var running = false
            private set
        val framesScanned = AtomicLong()
        val modelRuns = AtomicLong()
        val coversShown = AtomicLong()
        @Volatile var lastFrameMs = 0L
            private set

        fun start(ctx: Context, resultCode: Int, data: Intent) {
            ctx.startForegroundService(Intent(ctx, ScreenGuardService::class.java).setAction(ACTION_START)
                .putExtra(EXTRA_CODE, resultCode).putExtra(EXTRA_DATA, data))
        }

        fun stop(ctx: Context) {
            ctx.startService(Intent(ctx, ScreenGuardService::class.java).setAction(ACTION_STOP))
        }
    }

    private lateinit var prefs: Prefs
    private val main = Handler(Looper.getMainLooper())
    private var worker: HandlerThread? = null
    private var wh: Handler? = null
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var analyzer: FrameAnalyzer? = null
    private var classifier: TfliteClassifier? = null
    private var overlay: CoverOverlay? = null

    private var screenW = 0; private var screenH = 0; private var dpi = 0
    private var capW = 0; private var capH = 0
    private var argb = IntArray(0)
    private var rowBuf = ByteArray(0)

    @Volatile private var paused = false
    @Volatile private var shieldUp = false
    @Volatile private var scheduled = false
    private var nextAt = 0L
    private var lastHadCovers = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                // المرحلة 5: القفل مقفول = ما نوقف (كل طرق الإيقاف الصحيحة تمر من شاشة الرمز أول)
                if (!LockStore.allows(this, om.hisn.core.lock.Act.TURN_OFF)) return START_STICKY
                prefs.guardEnabled = false; stopGuard(); return START_NOT_STICKY
            }
            ACTION_START -> {
                val code = intent.getIntExtra(EXTRA_CODE, Activity.RESULT_CANCELED)
                @Suppress("DEPRECATION")
                val data: Intent? = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(EXTRA_DATA, Intent::class.java)
                                    else intent.getParcelableExtra(EXTRA_DATA)
                if (code != Activity.RESULT_OK || data == null) { stopSelf(); return START_NOT_STICKY }
                try { begin(code, data) } catch (e: Exception) { Log.e(TAG, "start failed", e); stopGuard() }
            }
            // إعادة تشغيل من النظام بدون إذن جديد: ما نقدر نلتقط الشاشة (أندرويد يطلب موافقة كل مرة)
            else -> { stopSelf(); return START_NOT_STICKY }
        }
        return START_NOT_STICKY
    }

    private fun notification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)!!
        nm.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.guard_channel), NotificationManager.IMPORTANCE_LOW)
            .apply { setShowBadge(false) })
        val open = PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        // زر «إيقاف» يفتح شاشة الرمز (لو القفل مضبوط)، وهي توقف الفحص بعد الرمز الصحيح
        val stop = PendingIntent.getActivity(this, 2, Intent(this, LockActivity::class.java)
            .putExtra(LockActivity.EXTRA_DO, LockActivity.DO_STOP_GUARD).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_shield)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.guard_notif))
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, getString(R.string.guard_stop), stop).build())
            .setOngoing(true)
            .build()
    }

    private fun begin(code: Int, data: Intent) {
        // لازم نصير خدمة أمامية من نوع "تصوير الشاشة" قبل ما ناخذ الإذن (أندرويد 14+)
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIF_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        else startForeground(NOTIF_ID, notification())
        if (running) return

        classifier = TfliteClassifier(this)
        analyzer = FrameAnalyzer(classifier!!)
        overlay = CoverOverlay(this).apply { onShieldHome = { leaveToHome() } }

        val t = HandlerThread("hisn-guard").also { it.start() }
        worker = t; wh = Handler(t.looper)

        val mpm = getSystemService(MediaProjectionManager::class.java)!!
        val p = mpm.getMediaProjection(code, data) ?: throw IllegalStateException("no projection")
        projection = p
        p.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() { main.post {
                // المستخدم أوقف المشاركة من شريط الإشعارات. ما نقدر نمنعها (أندرويد)، بس لو القفل مقفول:
                // نسجلها ونخلي «الفحص مطلوب» عشان حِصن يذكّرك تشغله
                if (running && LockStore.isLocked(this@ScreenGuardService)) LockStore.record(this@ScreenGuardService, om.hisn.core.lock.TamperKind.CAPTURE_STOPPED)
                else prefs.guardEnabled = false
                stopGuard()
            } }
        }, main)

        measure()
        val r = ImageReader.newInstance(capW, capH, PixelFormat.RGBA_8888, 2)
        reader = r
        r.setOnImageAvailableListener({ requestScan() }, wh)
        display = p.createVirtualDisplay("hisn-guard", capW, capH, dpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            r.surface, null, wh)

        registerReceiver(screenReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_USER_PRESENT)
        })
        // تطبيق ثاني صار قدام: نشيل كل التغطيات ونفحص من جديد
        HisnAccessService.onAppChanged = {
            main.post { shieldUp = false; overlay?.clear(); wh?.post { analyzer?.reset(); requestScan() } }
        }
        running = true
        prefs.guardEnabled = true
    }

    /** مقاس الشاشة الحقيقي ومقاس الالتقاط (نفس النسبة، عرض 360). */
    private fun measure() {
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION")
        getSystemService(DisplayManager::class.java)!!.getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(dm)
        screenW = dm.widthPixels; screenH = dm.heightPixels
        val shortSide = minOf(screenW, screenH)
        val scale = CAPTURE_WIDTH.toDouble() / shortSide
        capW = maxOf(16, (screenW * scale).toInt() and 1.inv())
        capH = maxOf(16, (screenH * scale).toInt() and 1.inv())
        dpi = maxOf(80, (dm.densityDpi * scale).toInt())
    }

    /** دوران الشاشة: نغيّر مقاس الالتقاط بدون إذن جديد. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val d = display ?: return
        val h = wh ?: return
        h.post {
            val oldW = capW; val oldH = capH
            measure()
            if (oldW == capW && oldH == capH) return@post
            val r = ImageReader.newInstance(capW, capH, PixelFormat.RGBA_8888, 2)
            r.setOnImageAvailableListener({ requestScan() }, h)
            d.resize(capW, capH, dpi)
            d.surface = r.surface
            reader?.close(); reader = r
            resetAll()
        }
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_SCREEN_OFF -> { paused = true; wh?.post { resetAll() } } // ولا فحص والشاشة طافية
                else -> { paused = false; requestScan() }
            }
        }
    }

    private fun requestScan() {
        val h = wh ?: return
        if (scheduled) return
        scheduled = true
        val delay = maxOf(0L, nextAt - SystemClock.uptimeMillis())
        h.postDelayed({ scheduled = false; scan() }, delay)
    }

    private fun scan() {
        val r = reader ?: return
        val img = try { r.acquireLatestImage() } catch (_: Exception) { null } ?: return
        if (paused || shieldUp) { img.close(); return }
        val t0 = SystemClock.uptimeMillis()
        val px: Pixels
        try {
            val plane = img.planes[0]
            val buf = plane.buffer
            val w = img.width; val hgt = img.height
            if (argb.size != w * hgt) argb = IntArray(w * hgt)
            if (rowBuf.size < plane.rowStride) rowBuf = ByteArray(plane.rowStride)
            val ps = plane.pixelStride
            for (y in 0 until hgt) {
                buf.position(y * plane.rowStride)
                buf.get(rowBuf, 0, minOf(plane.rowStride, buf.remaining()))
                var o = y * w; var i = 0
                for (x in 0 until w) {
                    argb[o++] = (0xFF shl 24) or ((rowBuf[i].toInt() and 0xFF) shl 16) or
                        ((rowBuf[i + 1].toInt() and 0xFF) shl 8) or (rowBuf[i + 2].toInt() and 0xFF)
                    i += ps
                }
            }
            px = Pixels(w, hgt, argb)
        } catch (e: Exception) {
            Log.w(TAG, "frame", e); return
        } finally { img.close() }

        // الشاشة الرئيسية وواجهة النظام ما نفحصها ولا نغطي فيها (أدوات الساعة والطقس والصور كانت تنغطى بالغلط)
        if (Launchers.isLauncherOrSystem(this, HisnAccessService.foregroundPackage)) {
            if (lastHadCovers) main.post { overlay?.update(emptyList()) }
            lastHadCovers = false
            nextAt = SystemClock.uptimeMillis() + ScanPolicy.intervalMs(prefs.batterySaver, false)
            return
        }
        val a = analyzer ?: return
        a.config = a.config.copy(sensitivity = prefs.sensitivity)
        val res = try { a.analyze(px, t0) } catch (e: Exception) { Log.w(TAG, "analyze", e); return }
        framesScanned.incrementAndGet()
        modelRuns.addAndGet(res.classified.toLong())
        lastFrameMs = SystemClock.uptimeMillis() - t0
        lastHadCovers = res.covers.isNotEmpty()
        nextAt = SystemClock.uptimeMillis() + ScanPolicy.intervalMs(prefs.batterySaver, lastHadCovers)
        if (res.pending) requestScan()
        if (!res.changed) return

        val mode = prefs.guardMode
        val sx = screenW.toDouble() / px.width; val sy = screenH.toDouble() / px.height
        val specs = res.covers.map { c ->
            val m = if (mode == GuardMode.BLUR) mosaic(px, c.box) else null
            CoverOverlay.Spec(c.id, c.box.scale(sx, sy).clamp(screenW, screenH), m?.first, m?.second ?: 0, m?.third ?: 0)
        }
        if (res.newHits > 0) {
            coversShown.addAndGet(res.newHits.toLong())
            StatsStore.add(this, om.hisn.core.stats.StatKind.IMAGES, res.newHits.toLong())
            // المرحلة 4: «تنظيف الصفحة» يحتاج «مساعد حِصن» (لو مو مفعّل، التغطية بس)
            if (!res.fullScreen) HisnAccessService.instance?.feed?.onDetected(HisnAccessService.foregroundPackage,
                specs.map { it.box })
        }
        val goFull = res.fullScreen
        val leave = mode == GuardMode.EXIT && res.newHits > 0
        main.post {
            val o = overlay ?: return@post
            o.update(specs)
            if (leave) { leaveToHome() }
            else if (goFull) { shieldUp = true; o.showShield(screenW, screenH) }
        }
    }

    /** ألوان مربعات كبيرة (5 أعمدة) من المنطقة: تمويه قوي ما يبين منه شي. */
    private fun mosaic(px: Pixels, b0: Box): Triple<IntArray, Int, Int> {
        val b = b0.clamp(px.width, px.height)
        val cols = 5
        val rows = maxOf(1, Math.round(cols * b.height.toDouble() / maxOf(1, b.width)).toInt()).coerceAtMost(12)
        val out = IntArray(cols * rows)
        for (r in 0 until rows) for (k in 0 until cols) {
            val x0 = b.left + k * b.width / cols; val x1 = maxOf(x0 + 1, b.left + (k + 1) * b.width / cols)
            val y0 = b.top + r * b.height / rows; val y1 = maxOf(y0 + 1, b.top + (r + 1) * b.height / rows)
            var rs = 0L; var gs = 0L; var bs = 0L; var n = 0
            var y = y0
            while (y < minOf(y1, px.height)) {
                var x = x0
                while (x < minOf(x1, px.width)) {
                    val c = px.at(x, y); rs += (c shr 16) and 0xFF; gs += (c shr 8) and 0xFF; bs += c and 0xFF; n++; x += 2
                }
                y += 2
            }
            if (n == 0) n = 1
            out[r * cols + k] = (0xFF shl 24) or ((rs / n).toInt() shl 16) or ((gs / n).toInt() shl 8) or (bs / n).toInt()
        }
        return Triple(out, cols, rows)
    }

    /** نرجع للشاشة الرئيسية ونبدأ من جديد. */
    private fun leaveToHome() {
        CoverOverlay.goHome(this)
        main.postDelayed({
            overlay?.clear()
            shieldUp = false
            wh?.post { resetAll(); requestScan() }
        }, 400)
    }

    /** يشتغل على خيط الفحص. */
    private fun resetAll() {
        analyzer?.reset()
        main.post { if (!shieldUp) overlay?.clear() }
    }

    private fun stopGuard() {
        running = false
        HisnAccessService.onAppChanged = null
        try { unregisterReceiver(screenReceiver) } catch (_: Exception) {}
        try { display?.release() } catch (_: Exception) {}
        display = null
        try { reader?.close() } catch (_: Exception) {}
        reader = null
        try { projection?.stop() } catch (_: Exception) {}
        projection = null
        overlay?.clear(); overlay = null; shieldUp = false
        val w = worker
        wh?.post { try { classifier?.close() } catch (_: Exception) {}; classifier = null; analyzer = null; w?.quitSafely() }
        worker = null; wh = null
        try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (_: Exception) {}
        stopSelf()
    }

    override fun onDestroy() {
        if (running) stopGuard()
        super.onDestroy()
    }
}
