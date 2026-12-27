package om.hisn

import android.content.Context
import om.hisn.core.BlocklistParser
import om.hisn.core.DomainSet
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * القائمة: نسخة مضمّنة (assets/blocklist.txt.gz) + نسخة محدّثة اختيارية من المصدر العام.
 * نحوّلها لبصمات مرتبة ونحفظها في ملف مؤقت، حتى يكون التشغيل سريع (أقل من ثانية).
 *
 * المصدر: The Block List Project — قائمة Porn (حوالي 950 ألف نطاق).
 * الترخيص: ملف LICENSE في المستودع = Unlicense (ملكية عامة)، ورأس القائمة يقول MIT. الاثنين يسمحون بإعادة التوزيع.
 */
object BlocklistStore {
    const val UPDATE_URL = "https://raw.githubusercontent.com/blocklistproject/Lists/master/alt-version/porn-nl.txt"
    private const val ASSET = "blocklist.txt.gz"
    private const val CACHE_FORMAT = 1
    private const val MIN_VALID = 100_000 // أي قائمة أصغر من كذا نعتبرها خربانة ونرفضها

    private fun downloaded(ctx: Context) = File(ctx.filesDir, "blocklist-update.txt.gz")
    private fun cache(ctx: Context) = File(ctx.filesDir, "blocklist.bin")

    private fun sourceKey(ctx: Context): String {
        val d = downloaded(ctx)
        val info = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        @Suppress("DEPRECATION")
        val ver = if (android.os.Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
        return if (d.exists()) "dl:${d.lastModified()}:$CACHE_FORMAT" else "asset:$ver:$CACHE_FORMAT"
    }

    private fun openSource(ctx: Context): InputStream {
        val d = downloaded(ctx)
        return if (d.exists()) GZIPInputStream(d.inputStream().buffered())
        else Assets.openText(ctx, ASSET)
    }

    @Synchronized
    fun load(ctx: Context): DomainSet {
        val prefs = Prefs(ctx)
        val key = sourceKey(ctx)
        val c = cache(ctx)
        if (c.exists() && prefs.cacheKey == key) {
            try {
                return c.inputStream().use { DomainSet.readFrom(it) }.also { prefs.listCount = it.size }
            } catch (_: Exception) { /* نعيد البناء */ }
        }
        val set = try {
            build { openSource(ctx) }
        } catch (e: Exception) {
            // لو الملف المحدّث خربان نرجع للمضمّن
            downloaded(ctx).delete()
            build { Assets.openText(ctx, ASSET) }
        }
        val tmp = File(ctx.filesDir, "blocklist.bin.tmp")
        tmp.outputStream().use { set.writeTo(it) }
        tmp.renameTo(c)
        prefs.cacheKey = sourceKey(ctx)
        prefs.listCount = set.size
        return set
    }

    /** قراءتين: الأولى تعدّ النطاقات، والثانية تعبي مصفوفة بالحجم المضبوط (أقل ذاكرة ممكنة). */
    private fun build(open: () -> InputStream): DomainSet {
        val count = open().bufferedReader().useLines { l -> BlocklistParser.parse(l).count() }
        return open().bufferedReader().useLines { DomainSet.fromSequence(BlocklistParser.parse(it), count) }
    }

    /** ينزّل أحدث قائمة. يرجع عدد النطاقات. يرمي استثناء برسالة بلغة الواجهة عند الفشل. */
    @Synchronized
    fun update(ctx: Context): Int {
        val prefs = Prefs(ctx)
        prefs.lastUpdateAttempt = System.currentTimeMillis()
        val tmp = File(ctx.filesDir, "blocklist-update.tmp")
        val conn = (URL(UPDATE_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000; readTimeout = 30_000
            setRequestProperty("User-Agent", "Hisn-Android")
        }
        var count = 0
        try {
            if (conn.responseCode != 200) throw IllegalStateException(ctx.getString(R.string.err_http, conn.responseCode.toString()))
            conn.inputStream.bufferedReader().useLines { lines ->
                GZIPOutputStream(tmp.outputStream().buffered()).bufferedWriter().use { w ->
                    for (d in BlocklistParser.parse(lines)) { w.write(d); w.write('\n'.code); count++ }
                }
            }
        } catch (e: java.io.IOException) {
            tmp.delete(); throw IllegalStateException(ctx.getString(R.string.err_net, e.javaClass.simpleName))
        } finally {
            conn.disconnect()
        }
        if (count < MIN_VALID) { tmp.delete(); throw IllegalStateException(ctx.getString(R.string.err_list_short, count.toString())) }
        val dst = downloaded(ctx)
        dst.delete()
        if (!tmp.renameTo(dst)) throw IllegalStateException(ctx.getString(R.string.err_save))
        prefs.lastUpdate = System.currentTimeMillis()
        load(ctx) // يبني الملف المؤقت الجديد
        return count
    }
}
