package om.hisn

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import om.hisn.core.vision.Box

/** طريقة الحجب اللي يختارها المستخدم. */
enum class GuardMode { BLUR, BLACK, EXIT }

/**
 * يرسم التغطيات فوق الشاشة. كل تغطية نافذة صغيرة بحجم المنطقة بالضبط
 * (نافذة وحدة كبيرة كانت بتمنع اللمس في كل الشاشة في أندرويد 12+).
 * يشتغل على الـ main thread بس.
 */
class CoverOverlay(private val ctx: Context) {

    /**
     * تغطية بإحداثيات الشاشة الحقيقية. mosaic = ألوان مربعات صغيرة للتمويه (أو null للأسود).
     * label = سطر تحت اسم حِصن (للنصوص المخفية). soft = لون رمادي هادي بدل الأسود (تمويه النص).
     */
    class Spec(val id: Int, val box: Box, val mosaic: IntArray?, val cols: Int, val rows: Int,
               val label: String? = null, val soft: Boolean = false)

    private class Win(val view: CoverView, val wm: WindowManager, var box: Box)

    private val wins = HashMap<Int, Win>()
    private var shield: View? = null
    private var shieldWm: WindowManager? = null
    var onShieldHome: (() -> Unit)? = null

    val shieldShown get() = shield != null

    private fun host(): Pair<WindowManager, Int> {
        val acc = HisnAccessService.instance
        return if (acc != null) {
            acc.getSystemService(WindowManager::class.java)!! to WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        } else {
            ctx.getSystemService(WindowManager::class.java)!! to WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        }
    }

    private fun params(type: Int, b: Box, touchable: Boolean) = WindowManager.LayoutParams(
        b.width, b.height, type,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            (if (touchable) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.LEFT // LEFT مطلق (START ينعكس في العربي)
        x = b.left; y = b.top
        if (Build.VERSION.SDK_INT >= 30) layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        else if (Build.VERSION.SDK_INT >= 28) layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        title = "hisn-cover"
    }

    fun update(specs: List<Spec>) {
        val keep = specs.map { it.id }.toSet()
        for (id in wins.keys.toList()) if (id !in keep) remove(id)
        for (s in specs) {
            if (s.box.isEmpty) continue
            val w = wins[s.id]
            if (w == null) {
                val (wm, type) = host()
                val v = CoverView(ctx).apply { set(s) }
                try { wm.addView(v, params(type, s.box, false)); wins[s.id] = Win(v, wm, s.box) } catch (_: Exception) {}
            } else {
                w.view.set(s)
                if (w.box != s.box) {
                    val lp = w.view.layoutParams as WindowManager.LayoutParams
                    lp.x = s.box.left; lp.y = s.box.top; lp.width = s.box.width; lp.height = s.box.height
                    try { w.wm.updateViewLayout(w.view, lp); w.box = s.box } catch (_: Exception) {}
                }
            }
        }
    }

    private fun remove(id: Int) {
        val w = wins.remove(id) ?: return
        try { w.wm.removeViewImmediate(w.view) } catch (_: Exception) {}
    }

    /** غطاء ملء الشاشة مع زر الرجوع للشاشة الرئيسية (لمحتوى يملأ الشاشة مثل الريلز). */
    @SuppressLint("SetTextI18n")
    fun showShield(screenW: Int, screenH: Int) {
        if (shield != null) return
        val (wm, type) = host()
        val box = Box(0, 0, screenW, screenH)
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(0xF20B2E4F.toInt()) // كحلي حِصن
            setPadding(48, 48, 48, 48)
        }
        root.addView(android.widget.ImageView(ctx).apply {
            setImageResource(R.drawable.ic_logo)
            val s = (120 * ctx.resources.displayMetrics.density).toInt()
            layoutParams = LinearLayout.LayoutParams(s, s)
        })
        root.addView(TextView(ctx).apply {
            text = ctx.getString(R.string.app_name); textSize = 34f; setTextColor(0xFFC9A24A.toInt())
            typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
        })
        root.addView(TextView(ctx).apply {
            text = ctx.getString(R.string.shield_text); textSize = 17f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            setPadding(0, 24, 0, 36)
        })
        root.addView(Button(ctx).apply {
            text = ctx.getString(R.string.shield_home)
            setBackgroundResource(R.drawable.btn_gold); setTextColor(0xFF0B2E4F.toInt()); textSize = 16f
            typeface = Typeface.DEFAULT_BOLD; isAllCaps = false; setPadding(64, 24, 64, 24)
            setOnClickListener { onShieldHome?.invoke() }
        })
        try { wm.addView(root, params(type, box, true)); shield = root; shieldWm = wm } catch (_: Exception) {}
    }

    fun hideShield() {
        val s = shield ?: return
        try { shieldWm?.removeViewImmediate(s) } catch (_: Exception) {}
        shield = null; shieldWm = null
    }

    fun clear() {
        for (id in wins.keys.toList()) remove(id)
        hideShield()
    }

    companion object {
        fun goHome(ctx: Context) {
            try {
                ctx.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: Exception) {}
        }
    }
}

/** رسم التغطية: مربعات كبيرة مموّهة (من نفس ألوان المنطقة) أو أسود، مع اسم حِصن. */
class CoverView(ctx: Context) : View(ctx) {
    private var mosaic: IntArray? = null
    private var cols = 0; private var rows = 0
    private var label: String? = null
    private var soft = false
    private val paint = Paint()
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xCCC9A24A.toInt(); textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD
    }

    fun set(s: CoverOverlay.Spec) {
        mosaic = s.mosaic; cols = s.cols; rows = s.rows; label = s.label; soft = s.soft
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val m = mosaic
        if (m != null && cols > 0 && rows > 0) {
            val cw = w / cols; val ch = h / rows
            for (r in 0 until rows) for (k in 0 until cols) {
                paint.color = m[r * cols + k] or 0xFF000000.toInt()
                c.drawRect(k * cw, r * ch, (k + 1) * cw + 1, (r + 1) * ch + 1, paint)
            }
            paint.color = 0x73000000 // تعتيم إضافي
            c.drawRect(0f, 0f, w, h, paint)
        } else {
            paint.color = if (soft) 0xFF2B302D.toInt() else 0xFF111111.toInt()
            c.drawRect(0f, 0f, w, h, paint)
        }
        if (h > 60 && w > 120) {
            text.textSize = minOf(minOf(w, h) / 9f, 64f)
            val l = label
            if (l != null && h > 120) {
                c.drawText(context.getString(R.string.app_name), w / 2, h / 2 - text.textSize * 0.2f, text)
                val ts = text.textSize
                text.textSize = ts * 0.55f
                c.drawText(l, w / 2, h / 2 + ts * 0.75f, text)
                text.textSize = ts
            } else c.drawText(context.getString(R.string.app_name), w / 2, h / 2 + text.textSize / 3, text)
        }
    }
}
