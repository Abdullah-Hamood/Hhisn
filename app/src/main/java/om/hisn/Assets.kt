package om.hisn

import android.content.Context
import java.io.BufferedInputStream
import java.io.FileNotFoundException
import java.io.InputStream
import java.util.zip.GZIPInputStream

/**
 * فتح ملفات .gz المضمّنة. أداة بناء أندرويد (AGP) تفك ضغط أي ملف .gz في assets وتشيل الامتداد،
 * فـ «blocklist.txt.gz» يوصل في الـAPK باسم «blocklist.txt». نجرب الاسمين، ونفك الضغط بس لو الملف فعلاً مضغوط.
 */
object Assets {
    fun openText(ctx: Context, name: String): InputStream {
        val raw = try { ctx.assets.open(name) } catch (e: FileNotFoundException) {
            if (!name.endsWith(".gz")) throw e
            ctx.assets.open(name.removeSuffix(".gz"))
        }
        return maybeGunzip(BufferedInputStream(raw, 64 * 1024))
    }

    /** يفك gzip لو أول بايتين 1f 8b، وإلا يرجّع الملف مثل ما هو. */
    fun maybeGunzip(input: BufferedInputStream): InputStream {
        input.mark(2)
        val b1 = input.read(); val b2 = input.read()
        input.reset()
        return if (b1 == 0x1f && b2 == 0x8b) GZIPInputStream(input, 64 * 1024) else input
    }
}
