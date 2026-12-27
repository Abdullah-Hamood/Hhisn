package om.hisn

import android.content.Context
import android.os.Build
import android.util.Log

/**
 * سجل خطوات تشغيل «فلتر الحماية» (بدون أي بيانات شخصية): وين وصل التشغيل ووين وقف.
 * ينحفظ في الإعدادات عشان يبقى حتى لو انقفل التطبيق، ويطلع في رسالة الفشل مع زر «نسخ التفاصيل».
 */
object StartTrace {
    private const val FILE = "hisn_trace"
    private const val KEY = "lines"
    private const val MAX = 40

    @Synchronized
    fun clear(ctx: Context) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY, "").commit()
    }

    @Synchronized
    fun add(ctx: Context, msg: String) {
        Log.i("HisnTrace", msg)
        val sp = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val t = System.currentTimeMillis() % 100_000_000 / 10 % 1_000_000 // ثواني.أعشار تقريبية للترتيب
        val lines = (sp.getString(KEY, "") ?: "").split('\n').filter { it.isNotBlank() }.takeLast(MAX - 1) +
            "[$t] $msg"
        sp.edit().putString(KEY, lines.joinToString("\n")).commit()
    }

    fun error(ctx: Context, where: String, ex: Throwable) {
        val top = ex.stackTrace.take(4).joinToString(" < ") { "${it.fileName}:${it.lineNumber}" }
        val cause = ex.cause?.let { " | cause: ${it.javaClass.name}: ${it.message}" } ?: ""
        add(ctx, "ERROR $where: ${ex.javaClass.name}: ${ex.message}$cause @ $top")
    }

    fun lines(ctx: Context): String =
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY, "") ?: ""

    /** تفاصيل تنفع للتشخيص: نسخة التطبيق وأندرويد ونوع الجوال وآخر خطأ والخطوات. */
    fun report(ctx: Context, lastError: String?): String {
        val ver = try {
            ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName
        } catch (_: Exception) { "?" }
        return buildString {
            append("Hisn ").append(ver).append('\n')
            append("Android ").append(Build.VERSION.RELEASE).append(" (SDK ").append(Build.VERSION.SDK_INT).append(")\n")
            append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n')
            append("error: ").append(lastError ?: "none").append('\n')
            append("trace:\n").append(lines(ctx).ifBlank { "(empty — service never reported)" })
        }
    }
}
