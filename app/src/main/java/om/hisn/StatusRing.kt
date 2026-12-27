package om.hisn

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.SweepGradient
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator

/**
 * حلقة حالة الحماية في الشاشة الرئيسية: حلقة ذهبية متوهجة + الشعار + علامة صح لما تكون الحماية شغّالة.
 * متوقفة = حلقة باهتة بدون توهج. جاري التشغيل = قوس يدور.
 */
class StatusRing @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {
    enum class State { OFF, STARTING, ON }

    var state: State = State.OFF
        set(v) { if (field == v) return; field = v; updateSpin(); invalidate() }

    private val d = resources.displayMetrics.density
    private val gold = ctx.getColor(R.color.hisn_gold)
    private val goldLight = ctx.getColor(R.color.hisn_gold_light)
    private val goldDark = ctx.getColor(R.color.hisn_gold_dark)
    private val track = ctx.getColor(R.color.hisn_track)
    private val navy = ctx.getColor(R.color.hisn_navy)
    private val logo = ctx.getDrawable(R.drawable.ic_logo)!!.mutate()

    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val disc = Paint(Paint.ANTI_ALIAS_FLAG)
    private val badge = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tick = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; color = navy
    }
    private val tickPath = Path()
    private var goldShader: Shader? = null
    private var spin = 0f
    private var anim: ValueAnimator? = null

    init { setLayerType(LAYER_TYPE_SOFTWARE, null) } // التوهج (BlurMaskFilter) يحتاج رسم برمجي

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        val cx = w / 2f; val cy = h / 2f; val r = minOf(w, h) / 2f
        goldShader = SweepGradient(cx, cy, intArrayOf(goldLight, gold, goldDark, gold, goldLight), null)
        disc.shader = RadialGradient(cx, cy * 0.9f, r, intArrayOf(0xFF14406A.toInt(), navy, 0xFF061B30.toInt()), floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP)
    }

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val s = minOf(MeasureSpec.getSize(wSpec), MeasureSpec.getSize(hSpec)).takeIf { it > 0 } ?: (200 * d).toInt()
        setMeasuredDimension(s, s)
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val cx = w / 2f; val cy = height / 2f
        val stroke = 9 * d
        val r = w / 2f - stroke - 14 * d
        val on = state == State.ON

        c.drawCircle(cx, cy, r, disc)
        if (on) {
            glow.color = gold; glow.alpha = 150; glow.strokeWidth = stroke * 2.2f
            glow.maskFilter = BlurMaskFilter(14 * d, BlurMaskFilter.Blur.NORMAL)
            c.drawCircle(cx, cy, r, glow)
        }
        ring.strokeWidth = stroke
        // المسار الباهت تحت (للمتوقف وجاري التشغيل)
        if (!on) { ring.shader = null; ring.color = track; c.drawCircle(cx, cy, r, ring) }
        ring.shader = goldShader
        when (state) {
            State.ON -> c.drawCircle(cx, cy, r, ring)
            State.STARTING -> c.drawArc(cx - r, cy - r, cx + r, cy + r, spin - 90, 100f, false, ring)
            State.OFF -> {}
        }

        // الشعار في النص
        val ls = (r * 1.15f).toInt()
        logo.alpha = if (on) 255 else 140
        logo.setBounds((cx - ls / 2f).toInt(), (cy - ls / 2f).toInt(), (cx + ls / 2f).toInt(), (cy + ls / 2f).toInt())
        logo.draw(c)

        if (on) { // علامة صح أسفل يمين الحلقة
            val br = 19 * d
            val a = Math.toRadians(45.0)
            val bx = cx + (r * Math.cos(a)).toFloat(); val by = cy + (r * Math.sin(a)).toFloat()
            badge.color = navy; c.drawCircle(bx, by, br + 3 * d, badge)
            badge.color = gold; c.drawCircle(bx, by, br, badge)
            tick.strokeWidth = 3.6f * d
            tickPath.reset()
            tickPath.moveTo(bx - br * 0.42f, by + br * 0.02f)
            tickPath.lineTo(bx - br * 0.10f, by + br * 0.34f)
            tickPath.lineTo(bx + br * 0.45f, by - br * 0.30f)
            c.drawPath(tickPath, tick)
        }
    }

    private fun updateSpin() {
        if (state == State.STARTING) {
            if (anim == null) anim = ValueAnimator.ofFloat(0f, 360f).apply {
                duration = 1100; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
                addUpdateListener { spin = it.animatedValue as Float; invalidate() }
                start()
            }
        } else { anim?.cancel(); anim = null }
    }

    override fun onDetachedFromWindow() { anim?.cancel(); anim = null; super.onDetachedFromWindow() }
}
