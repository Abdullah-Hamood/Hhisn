package om.hisn

import android.content.Context
import om.hisn.core.BlockLog
import java.io.File

/** سجل المواقع الإباحية المحجوبة، محفوظ في ملف داخل التطبيق بس (ما يطلع من الجهاز إلا لو صدّرته). */
object BlockLogStore {
    private val log = BlockLog()
    @Volatile private var loaded = false
    @Volatile private var lastFlush = 0L
    private const val FILE = "blocked_domains.tsv"

    private fun file(ctx: Context) = File(ctx.applicationContext.filesDir, FILE)

    @Synchronized fun ensureLoaded(ctx: Context) {
        if (loaded) return
        try { val f = file(ctx); if (f.exists()) log.load(f.readText()) } catch (_: Exception) {}
        loaded = true
    }

    fun record(ctx: Context, domain: String) {
        ensureLoaded(ctx)
        val now = System.currentTimeMillis()
        log.record(domain, now)
        if (now - lastFlush > 30_000) flush(ctx)
    }

    @Synchronized fun flush(ctx: Context) {
        if (!loaded) return
        lastFlush = System.currentTimeMillis()
        try {
            val tmp = File(file(ctx).path + ".tmp")
            tmp.writeText(log.serialize())
            tmp.renameTo(file(ctx))
        } catch (_: Exception) {}
    }

    fun size(ctx: Context): Int { ensureLoaded(ctx); return log.size() }
    fun entries(ctx: Context): List<BlockLog.Entry> { ensureLoaded(ctx); return log.entries() }
    fun csv(ctx: Context): String { ensureLoaded(ctx); return log.toCsv() }
    fun clear(ctx: Context) { ensureLoaded(ctx); log.clear(); flush(ctx) }
}
