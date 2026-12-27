package om.hisn

import android.content.Context
import om.hisn.core.ads.AdList
import om.hisn.core.ads.AdLists
import om.hisn.core.ads.AdRuleSet
import om.hisn.core.ads.AdRules
import om.hisn.core.ads.RecentBlocked
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * المرحلة 6: قوائم الإعلانات.
 * كل قائمة لها ملف مؤقت (بصمات مرتبة) خاص فيها، فتشغيل/إطفاء قائمة ما يعيد بناء الباقي.
 * المصدر: نسخة محدّثة نزلت من مصدرها العام لو موجودة، وإلا المضمّنة في التطبيق (assets/ads/).
 * القوائم غير المضمّنة (StevenBlack) ما تشتغل إلا بعد ما تنزل.
 */
object AdBlockStore {
    private const val CACHE_FORMAT = 1

    /** آخر نطاقات إعلانات انحجبت (للزر «وش انحجب؟» والسماح بضغطة). في الذاكرة بس. */
    val recent = RecentBlocked(100)

    private fun downloaded(ctx: Context, l: AdList) = File(ctx.filesDir, "ads-${l.id}-update.txt.gz")
    private fun cache(ctx: Context, l: AdList) = File(ctx.filesDir, "ads-${l.id}.bin")

    fun isAvailable(ctx: Context, l: AdList) = l.bundledAsset != null || downloaded(ctx, l).exists()

    private fun appVersion(ctx: Context): Long {
        val info = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        @Suppress("DEPRECATION")
        return if (android.os.Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
    }

    private fun sourceKey(ctx: Context, l: AdList): String? {
        val d = downloaded(ctx, l)
        return when {
            d.exists() -> "dl:${d.lastModified()}:$CACHE_FORMAT"
            l.bundledAsset != null -> "asset:${appVersion(ctx)}:$CACHE_FORMAT"
            else -> null
        }
    }

    private fun openSource(ctx: Context, l: AdList, preferDownloaded: Boolean = true): InputStream {
        val d = downloaded(ctx, l)
        return if (preferDownloaded && d.exists()) GZIPInputStream(d.inputStream().buffered())
        else GZIPInputStream(ctx.assets.open("ads/${l.bundledAsset ?: throw IllegalStateException(ctx.getString(R.string.err_not_downloaded))}").buffered())
    }

    private fun build(input: InputStream): AdRuleSet = input.bufferedReader().useLines { AdRules.build(it) }

    /** قائمة وحدة من ملفها المؤقت (أو يبنيه). null = غير متوفرة. */
    @Synchronized
    fun loadList(ctx: Context, l: AdList): AdRuleSet? {
        val prefs = Prefs(ctx)
        val key = sourceKey(ctx, l) ?: return null
        val c = cache(ctx, l)
        if (c.exists() && prefs.adsCacheKey(l.id) == key) {
            try { return c.inputStream().use { AdRuleSet.readFrom(it) } } catch (_: Exception) { /* نعيد البناء */ }
        }
        val set = try {
            build(openSource(ctx, l))
        } catch (e: Exception) {
            // الملف المحدّث خربان: نرجع للمضمّن (لو فيه)
            downloaded(ctx, l).delete()
            if (l.bundledAsset == null) return null
            build(openSource(ctx, l, preferDownloaded = false))
        }
        val tmp = File(ctx.filesDir, "ads-${l.id}.bin.tmp")
        tmp.outputStream().buffered().use { set.writeTo(it) }
        tmp.renameTo(c)
        prefs.setAdsCacheKey(l.id, sourceKey(ctx, l))
        return set
    }

    /** كل القوائم المشغّلة مدموجة (بدون تكرار). EMPTY لو حجب الإعلانات طافي. */
    @Synchronized
    fun load(ctx: Context): AdRuleSet {
        val prefs = Prefs(ctx)
        if (!prefs.adsEnabled) return AdRuleSet.EMPTY
        var all = AdRuleSet.EMPTY
        for (l in AdLists.ALL) {
            if (l.id !in prefs.adsLists) continue
            val s = try { loadList(ctx, l) } catch (_: Exception) { null } ?: continue
            all = all.union(s)
        }
        prefs.adsCount = all.block.size
        return all
    }

    /** ينزّل قائمة وحدة من مصدرها. يرجع عدد النطاقات، ويرمي استثناء برسالة بلغة الواجهة عند الفشل. */
    @Synchronized
    fun updateOne(ctx: Context, l: AdList): Int {
        val tmp = File(ctx.filesDir, "ads-${l.id}-update.tmp")
        val conn = (URL(l.updateUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000; readTimeout = 30_000
            setRequestProperty("User-Agent", "Hisn-Android")
        }
        var blocks = 0
        try {
            if (conn.responseCode != 200) throw IllegalStateException(ctx.getString(R.string.err_http, conn.responseCode.toString()))
            // نحفظ الشكل المختصر بس (أصغر، وكل سطر فيه قاعدة نفهمها)
            conn.inputStream.bufferedReader().useLines { lines ->
                GZIPOutputStream(tmp.outputStream().buffered()).bufferedWriter().use { w ->
                    for (raw in lines) {
                        val r = AdRules.parseLine(raw) ?: continue
                        when (r.kind) {
                            AdRules.Kind.BLOCK -> { w.write(r.domain); blocks++ }
                            AdRules.Kind.ALLOW -> { w.write("@@"); w.write(r.domain) }
                            AdRules.Kind.BADFILTER -> { w.write("||"); w.write(r.domain); w.write("^\$badfilter") }
                        }
                        w.write('\n'.code)
                    }
                }
            }
        } catch (e: java.io.IOException) {
            tmp.delete(); throw IllegalStateException(ctx.getString(R.string.err_net, e.javaClass.simpleName))
        } finally {
            conn.disconnect()
        }
        if (blocks < l.minValid) { tmp.delete(); throw IllegalStateException(ctx.getString(R.string.err_ads_short, l.nameAr, blocks.toString())) }
        val dst = downloaded(ctx, l)
        dst.delete()
        if (!tmp.renameTo(dst)) throw IllegalStateException(ctx.getString(R.string.err_save))
        loadList(ctx, l) // يبني الملف المؤقت الجديد
        return blocks
    }

    /** يحدّث القوائم المشغّلة. يرجع المجموع؛ يرمي لو كلها فشلت. */
    fun updateEnabled(ctx: Context): Int {
        val prefs = Prefs(ctx)
        if (!prefs.adsEnabled) return 0
        var total = 0; var ok = 0; var last: Exception? = null
        for (l in AdLists.ALL) {
            if (l.id !in prefs.adsLists) continue
            try { total += updateOne(ctx, l); ok++ } catch (e: Exception) { last = e }
        }
        if (ok == 0 && last != null) throw last
        prefs.adsLastUpdate = System.currentTimeMillis()
        load(ctx)
        return total
    }

    /** يمسح نسخة قائمة منزّلة وملفها المؤقت (لما المستخدم يطفي قائمة غير مضمّنة). */
    @Synchronized
    fun forget(ctx: Context, l: AdList) {
        if (l.bundledAsset != null) return
        downloaded(ctx, l).delete(); cache(ctx, l).delete()
        Prefs(ctx).setAdsCacheKey(l.id, null)
    }
}
