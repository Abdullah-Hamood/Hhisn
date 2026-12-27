package om.hisn

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.util.Log
import om.hisn.core.text.SemanticJudge
import om.hisn.core.text.TextEncoder
import om.hisn.core.text.TextLists
import om.hisn.core.text.TransformerTextEncoder
import om.hisn.core.text.UnigramTokenizer
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.LongBuffer

/**
 * نموذج «المعنى» (اختياري): assets/models/text/{model.onnx, vocab.tsv, meta.json}
 * يتجهّز بـ tools/textmodel/build_text_model.py. لو مو موجود، حِصن يشتغل بالقوائم بس.
 * يشتغل بـ ONNX Runtime على الجهاز (رخصة MIT)، بدون إنترنت.
 */
object TextModel {
    private const val TAG = "HisnTextModel"
    private const val DIR = "models/text"

    fun available(ctx: Context): Boolean = try {
        ctx.assets.list(DIR)?.toSet()?.containsAll(listOf("model.onnx", "vocab.tsv", "meta.json")) == true
    } catch (_: Exception) { false }

    /** يحمّل المشفّر (ياخذ ثانية أو ثنتين أول مرة). null لو النموذج مو موجود أو فشل. */
    fun load(ctx: Context): TextEncoder? {
        if (!available(ctx)) return null
        return try {
            val am = ctx.assets
            val meta = JSONObject(am.open("$DIR/meta.json").bufferedReader().readText())
            val tok = UnigramTokenizer.parse(am.open("$DIR/vocab.tsv").bufferedReader().readText())
            val inputs = meta.getJSONArray("inputs").let { a -> (0 until a.length()).map { a.getString(it) } }
            val dim = meta.optInt("dim", 384)
            val maxTokens = meta.optInt("max_tokens", 128)
            val env = OrtEnvironment.getEnvironment()
            val opts = OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(2)
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            }
            val bytes = am.open("$DIR/model.onnx").use { it.readBytes() }
            val session = env.createSession(bytes, opts)
            TransformerTextEncoder(tok, dim, maxTokens, runner = { ids, mask ->
                val n = ids.size.toLong()
                val shape = longArrayOf(1, n)
                val feeds = HashMap<String, OnnxTensor>()
                try {
                    feeds["input_ids"] = OnnxTensor.createTensor(env, LongBuffer.wrap(LongArray(ids.size) { ids[it].toLong() }), shape)
                    if ("attention_mask" in inputs)
                        feeds["attention_mask"] = OnnxTensor.createTensor(env, LongBuffer.wrap(LongArray(mask.size) { mask[it].toLong() }), shape)
                    if ("token_type_ids" in inputs)
                        feeds["token_type_ids"] = OnnxTensor.createTensor(env, LongBuffer.wrap(LongArray(ids.size)), shape)
                    session.run(feeds).use { res ->
                        @Suppress("UNCHECKED_CAST")
                        val out = res.get(0).value as Array<Array<FloatArray>> // [1][seq][dim]
                        val seq = out[0]
                        val flat = FloatArray(seq.size * dim)
                        for (t in seq.indices) System.arraycopy(seq[t], 0, flat, t * dim, dim)
                        flat
                    }
                } finally { feeds.values.forEach { it.close() } }
            }, onClose = { try { session.close() } catch (_: Exception) {} })
        } catch (e: Throwable) {
            Log.w(TAG, "text model load failed", e); null
        }
    }

    fun judge(ctx: Context): SemanticJudge? = load(ctx)?.let { SemanticJudge(it) }
}

/**
 * قوائم النصوص (كلمات، أسماء، مواقع، هاشتاقات). المضمّنة في assets/text/lists.txt،
 * وقائمة الأسماء الكبيرة في assets/text/names.txt (تنبنى من Wikidata كل أسبوع)،
 * أو نسخ أحدث محفوظة على الجهاز لو انحدثت.
 */
object TextListStore {
    /** روابط التحديث من مستودع حِصن نفسه (فرع main). */
    const val UPDATE_URL = "https://raw.githubusercontent.com/Abdullah-Hamood/Hhisn/main/app/src/main/assets/text/lists.txt"
    const val NAMES_URL = "https://raw.githubusercontent.com/Abdullah-Hamood/Hhisn/main/app/src/main/assets/text/names.txt"
    private const val MAX_BYTES = 8L * 1024 * 1024

    /** يزيد كل ما انحدثت القوائم، عشان فاحص النصوص يعيد تحميلها. */
    @Volatile var generation = 0; private set
    @Volatile var namesCount = 0; private set

    private fun updated(ctx: Context) = File(ctx.filesDir, "text-lists.txt")
    private fun updatedNames(ctx: Context) = File(ctx.filesDir, "text-names.txt")

    private fun listsText(ctx: Context): String {
        val f = updated(ctx)
        if (f.exists()) try { val t = f.readText(); TextLists.parse(t); return t } catch (_: Exception) {}
        return ctx.assets.open("text/lists.txt").bufferedReader().readText()
    }

    private fun namesText(ctx: Context): String {
        val f = updatedNames(ctx)
        if (f.exists()) try { return f.readText() } catch (_: Exception) {}
        return try { ctx.assets.open("text/names.txt").bufferedReader().readText() } catch (_: Exception) { "" }
    }

    fun load(ctx: Context): TextLists {
        val names = namesText(ctx)
        namesCount = names.lineSequence().count { it.startsWith("search\t") || it.startsWith("weak\t") || it.startsWith("strong\t") }
        return TextLists.parse(listsText(ctx) + "\n[names]\n" + names)
    }

    private fun download(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 30000
        c.setRequestProperty("User-Agent", "Hisn-Android")
        try {
            if (c.responseCode != 200) throw IllegalStateException("HTTP ${c.responseCode}")
            if (c.contentLengthLong > MAX_BYTES) throw IllegalStateException("too big")
            return c.inputStream.bufferedReader().readText()
        } finally { c.disconnect() }
    }

    private fun save(ctx: Context, name: String, text: String, dst: File) {
        val tmp = File(ctx.filesDir, "$name.tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(dst)) { dst.delete(); tmp.renameTo(dst) }
    }

    /** يرجع عدد المدخلات. القائمتين مستقلتين: لو فشلت وحدة تظل الثانية. */
    fun update(ctx: Context): Int {
        var n = -1
        var err: Exception? = null
        try {
            val text = download(UPDATE_URL)
            val lists = TextLists.parse(text)
            if (lists.size < 50) throw IllegalStateException("list too small")
            save(ctx, "text-lists", text, updated(ctx)); n = lists.size
        } catch (e: Exception) { err = e }
        try {
            val text = download(NAMES_URL)
            if (!text.startsWith("#!names")) throw IllegalStateException("bad names file")
            val count = text.lineSequence().count { it.startsWith("search\t") || it.startsWith("weak\t") }
            // ما نستبدل قائمة كبيرة بقائمة أصغر بكثير (لو صار خطأ في البناء)
            if (count < 500 || count < namesCount / 2) throw IllegalStateException("names too few: $count")
            TextLists.parse("[names]\n$text")
            save(ctx, "text-names", text, updatedNames(ctx)); namesCount = count
        } catch (e: Exception) { if (err == null) err = e }
        generation++
        if (n < 0 && err != null) throw err
        return n
    }
}
