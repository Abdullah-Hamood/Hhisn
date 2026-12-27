package om.hisn

import android.content.Context
import om.hisn.core.vision.Box
import om.hisn.core.vision.Pixels
import om.hisn.core.vision.Preprocess
import om.hisn.core.vision.TileClassifier
import org.tensorflow.lite.InterpreterApi
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/**
 * نموذج كشف الصور (NSFWJS MobileNetV2 Mid، رخصة MIT) يشتغل على الجهاز بـ LiteRT.
 * المدخل 224×224 RGB بقيم 0..1، والمخرج 5 احتمالات (رسم، هنتاي، عادي، إباحي، مثير).
 */
class TfliteClassifier(ctx: Context, threads: Int = 2) : TileClassifier, AutoCloseable {
    companion object {
        const val MODEL = "models/nsfw_mobilenet_v2_mid.tflite"
        const val SIZE = 224
    }

    private val interpreter: InterpreterApi
    private val floats = FloatArray(SIZE * SIZE * 3)
    private val input: ByteBuffer = ByteBuffer.allocateDirect(SIZE * SIZE * 3 * 4).order(ByteOrder.nativeOrder())
    private val output = arrayOf(FloatArray(5))

    init {
        val fd = ctx.assets.openFd(MODEL) // الملف مخزّن بدون ضغط (noCompress) عشان نقدر نقراه مباشرة
        val model = FileInputStream(fd.fileDescriptor).use {
            it.channel.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
        }
        interpreter = InterpreterApi.create(model, InterpreterApi.Options().setNumThreads(threads))
    }

    @Synchronized
    override fun classify(px: Pixels, region: Box): FloatArray {
        Preprocess.toInput(px, region, SIZE, floats)
        input.rewind()
        input.asFloatBuffer().put(floats)
        interpreter.run(input, output)
        return output[0].copyOf()
    }

    override fun close() = interpreter.close()
}
