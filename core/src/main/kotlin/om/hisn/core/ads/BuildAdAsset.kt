package om.hisn.core.ads

import java.io.File
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * أداة للمطوّر (تشتغل على الكمبيوتر): تحوّل قائمة إعلانات خام للشكل المختصر المضمّن في التطبيق.
 *   الاستخدام: BuildAdAsset <ملف_خام(.txt أو .gz)> <app/src/main/assets/ads/الاسم.txt.gz> "<سطر المصدر والرخصة>"
 */
object BuildAdAsset {
    @JvmStatic
    fun main(args: Array<String>) {
        require(args.size >= 2) { "الاستخدام: BuildAdAsset <in> <out.txt.gz> [header]" }
        val input = File(args[0])
        val raw = if (input.name.endsWith(".gz")) GZIPInputStream(input.inputStream()) else input.inputStream()
        val lines = raw.bufferedReader().useLines { AdRules.compact(it) }
        val out = File(args[1]); out.parentFile?.mkdirs()
        GZIPOutputStream(out.outputStream().buffered()).bufferedWriter().use { w ->
            if (args.size >= 3) for (h in args[2].split('\n')) { w.write("! "); w.write(h); w.write("\n") }
            for (l in lines) { w.write(l); w.write("\n") }
        }
        val blocks = lines.count { !it.startsWith("@@") }
        println("${out.name}: $blocks نطاق، ${lines.size - blocks} استثناء")
    }
}
