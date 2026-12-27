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
 * قوائم النصوص (كلمات، أسماء ممثلات، مواقع، هاشتاقات). المضمّنة في assets/text/lists.txt،
 * أو نسخة أحدث محفوظة على الجهاز لو انحدثت.
 */
object TextListStore {
    /**
     * رابط تحديث القوائم. فاضي = نستخدم المضمّنة بس (تتحدث مع كل نسخة جديدة من التطبيق).
     * لما ترفع حِصن على GitHub حط هنا رابط raw للملف app/src/main/assets/text/lists.txt في مستودعك.
     */
    const val UPDATE_URL = ""

    private fun updated(ctx: Context) = File(ctx.filesDir, "text-lists.txt")

    fun load(ctx: Context): TextLists {
        val f = updated(ctx)
        if (f.exists()) try { return TextLists.parse(f.readText()) } catch (_: Exception) {}
        return TextLists.parse(ctx.assets.open("text/lists.txt").bufferedReader().readText())
    }

    /** يرجع عدد المدخلات، أو -1 لو ما فيه رابط. */
    fun update(ctx: Context): Int {
        if (UPDATE_URL.isEmpty()) return -1
        val c = URL(UPDATE_URL).openConnection() as HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 30000
        try {
            if (c.responseCode != 200) throw IllegalStateException("HTTP ${c.responseCode}")
            val text = c.inputStream.bufferedReader().readText()
            val lists = TextLists.parse(text)
            if (lists.size < 50) throw IllegalStateException("list too small")
            val tmp = File(ctx.filesDir, "text-lists.tmp")
            tmp.writeText(text); tmp.renameTo(updated(ctx))
            return lists.size
        } finally { c.disconnect() }
    }
}
