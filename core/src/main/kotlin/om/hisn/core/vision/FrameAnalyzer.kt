package om.hisn.core.vision

/**
 * يحلل كل صورة شاشة (بدقة مصغّرة) ويقرر وين نحط التغطيات.
 * الخطوات: هل تغيّرت الشاشة؟ ← هل هو سحب أو مشهد جديد؟ ← افحص المربعات اللي فيها لون بشرة بالنموذج ← حدّث التغطيات.
 * كله بدون أندرويد عشان ينختبر على الكمبيوتر.
 */
class FrameAnalyzer(private val classifier: TileClassifier, var config: Config = Config()) {

    data class Config(
        val sensitivity: Sensitivity = Sensitivity.BALANCED,
        /** أقل نسبة لون بشرة عشان نشغّل النموذج على المربع. */
        val skinMin: Double = 0.06,
        /** أقصى عدد مرات تشغيل النموذج لكل صورة (الباقي في الصورة الجاية). */
        val maxClassifyPerFrame: Int = 10,
        /** تحت هالفرق (0..255) نعتبر الشاشة ما تغيّرت. */
        val unchangedDiff: Double = 0.8,
        /** فوق هالفرق بعد أفضل إزاحة: مشهد جديد كامل. */
        val sceneChangeDiff: Double = 16.0,
        /** أقصى سحب نتتبعه بين صورتين (نسبة من الطول). */
        val maxScrollFraction: Double = 0.4,
        /** لو التغطية أكبر من هالنسبة من الشاشة = محتوى ملء الشاشة. */
        val fullScreenFraction: Double = 0.55,
        /** نتيجة مربع نعيد استخدامها لو بصمته ما تغيّرت. */
        val reuseDiff: Double = 3.0,
    )

    data class Result(
        val covers: List<Cover>,
        val changed: Boolean,
        val sceneChanged: Boolean,
        val dy: Int,
        val classified: Int,
        val skippedBySkin: Int,
        val newHits: Int,
        val fullScreen: Boolean,
        val pending: Boolean,
    )

    private val tracker = CoverTracker()
    private var prevProfile: IntArray? = null
    private var prevW = 0; private var prevH = 0
    private var pending = false
    private class Cached(val sig: IntArray, val unsafe: Boolean)
    private val cache = ArrayDeque<Cached>()
    /** التغطيات اللي رجعناها آخر مرة: ممكن تكون لسا مرسومة بمكانها القديم في هالصورة. */
    private var lastShown: List<Box> = emptyList()

    val covers get() = tracker.covers

    /** نمسح كل شي (تطبيق جديد قدام، أو الشاشة انطفت). */
    fun reset() { tracker.clear(); prevProfile = null; pending = false; cache.clear(); lastShown = emptyList() }

    fun analyze(px: Pixels, now: Long): Result {
        val w = px.width; val h = px.height
        if (w != prevW || h != prevH) { reset(); prevW = w; prevH = h } // دوران الشاشة
        val profile = Scroll.rowProfile(px, tracker.covers.map { it.box } + lastShown)
        var dy = 0
        var scene = false
        val prev = prevProfile
        if (prev != null) {
            val est = Scroll.estimate(prev, profile, (h * config.maxScrollFraction).toInt())
            if (est.errorAtZero <= config.unchangedDiff && !pending) {
                return Result(tracker.covers, false, false, 0, 0, 0, 0, isFull(w, h), false)
            }
            if (est.error > config.sceneChangeDiff) {
                scene = true; tracker.clear()
            } else if (est.dy != 0 && est.error + 0.5 < est.errorAtZero) {
                dy = est.dy; tracker.shift(dy, w, h)
            }
        }

        // المربعات المرشحة: خارج التغطيات، وفيها لون بشرة
        val candidates = ArrayList<Pair<Box, Double>>()
        var skipped = 0
        val coverBoxes = tracker.covers.map { it.box }
        val size = maxOf(16, minOf(w, h) / 2); val stride = maxOf(8, size / 2)
        val tiles = Tiler.tiles(w, h, size, stride)
        val tileCount = tiles.size
        val skippedTiles = ArrayList<Box>()
        for (t in tiles) {
            val coveredPart = coverBoxes.sumOf { t.intersect(it).area }.toDouble() / t.area
            if (coveredPart > 0.6) continue
            val skin = Skin.ratio(px, t)
            if (skin < config.skinMin) { skipped++; skippedTiles.add(t); continue }
            candidates.add(t to skin)
        }
        candidates.sortByDescending { it.second }

        val hits = ArrayList<Box>()
        val clean = ArrayList<Box>()
        var classified = 0
        var left = false
        for ((t, _) in candidates) {
            val sig = Signature.of(px, t)
            val c = cache.firstOrNull { Signature.diff(it.sig, sig) <= config.reuseDiff }
            val unsafe = if (c != null) c.unsafe else {
                if (classified >= config.maxClassifyPerFrame) { left = true; continue }
                classified++
                val u = NsfwScore.isUnsafe(classifier.classify(px, t), config.sensitivity)
                cache.addFirst(Cached(sig, u)); while (cache.size > 96) cache.removeLast()
                u
            }
            if (unsafe) hits.add(t) else clean.add(t)
        }
        // صورة تملأ الشاشة (مثل الريلز): المربعات الصغيرة تقطع السياق، فنفحص الشاشة كاملة مرة
        if (hits.isEmpty() && tracker.covers.isEmpty() && candidates.size * 2 >= tileCount && classified < config.maxClassifyPerFrame) {
            classified++
            if (NsfwScore.isUnsafe(classifier.classify(px, px.full), config.sensitivity)) { hits.add(px.full); hitAll = px.full }
        }
        tracker.add(refine(px, hits, clean + skippedTiles, stride), w, h, now)
        pending = left
        val shown = tracker.covers.map { it.box }
        prevProfile = Scroll.rowProfile(px, shown + lastShown)
        lastShown = shown
        return Result(tracker.covers, true, scene, dy, classified, skipped, hits.size, isFull(w, h), left)
    }

    /**
     * يضيّق التغطية: المربعات كبيرة (نص الشاشة) ومتداخلة، فنغطي بس الخلايا اللي أغلب
     * المربعات اللي تمر فيها قالت «خطر»، وفوقها كل منطقة لون البشرة داخل أي مربع خطر
     * (عشان ما يبين أي جزء عاري حتى لو الصورة صغيرة).
     */
    private fun refine(px: Pixels, hits: List<Box>, clean: List<Box>, cell: Int): List<Box> {
        if (hits.isEmpty() || hits.any { it == hitAll }) return hits
        val area = hits.reduce { a, b -> a.union(b) }
        val out = ArrayList<Box>()
        var y = area.top
        while (y < area.bottom) {
            var x = area.left
            while (x < area.right) {
                val c = Box(x, y, minOf(x + cell, area.right), minOf(y + cell, area.bottom))
                val cx = (c.left + c.right) / 2; val cy = (c.top + c.bottom) / 2
                val hv = hits.count { it.contains(cx, cy) }
                val cv = clean.count { it.contains(cx, cy) }
                if (hv > 0 && hv * 2 > hv + cv) out.add(c)
                x += cell
            }
            y += cell
        }
        for (t in hits) out.add(Skin.bounds(px, t)?.expand(4) ?: t)
        return mergeBoxes(out)
    }

    private var hitAll: Box? = null

    private fun isFull(w: Int, h: Int) = tracker.coveredFraction(w, h) >= config.fullScreenFraction
}

/** كم ننتظر بين كل فحص (توفير البطارية). */
object ScanPolicy {
    fun intervalMs(batterySaver: Boolean, lastHadCovers: Boolean): Long = when {
        batterySaver -> if (lastHadCovers) 600 else 1000
        else -> if (lastHadCovers) 250 else 400
    }
}
