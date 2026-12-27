package om.hisn

import android.content.Context
import java.time.LocalDate
import om.hisn.core.stats.DailyStats
import om.hisn.core.stats.StatKind

/** عدّاد «تم حجب اليوم» (مواقع/صور/إعلانات)، محفوظ على الجهاز بس. */
object StatsStore {
    private const val FILE = "hisn_stats"
    private const val KEY = "daily"
    private var stats: DailyStats? = null
    private var lastSave = 0L

    private fun today() = LocalDate.now().toString()

    private fun load(ctx: Context): DailyStats = stats ?: DailyStats.parse(
        ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY, null)).also { stats = it }

    @Synchronized fun add(ctx: Context, kind: StatKind, n: Long = 1) {
        load(ctx).add(kind, n, today())
        val now = System.currentTimeMillis()
        if (now - lastSave > 10_000) { lastSave = now; save(ctx) }
    }

    @Synchronized fun get(ctx: Context, kind: StatKind): Long = load(ctx).get(kind, today())

    @Synchronized fun flush(ctx: Context) { if (stats != null) save(ctx) }

    private fun save(ctx: Context) {
        ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY, stats!!.serialize()).apply()
    }
}
