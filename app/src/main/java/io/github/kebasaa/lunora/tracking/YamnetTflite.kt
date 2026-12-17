package io.github.kebasaa.lunora.tracking

import android.content.Context
import android.util.Log
import io.github.kebasaa.lunora.core.audio.ChunkClassifier
import io.github.kebasaa.lunora.core.audio.YamnetClassifier
import io.github.kebasaa.lunora.core.audio.YamnetMap
import io.github.kebasaa.lunora.core.audio.YamnetScorer
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/**
 * Runs the bundled YAMNet model (assets/yamnet, Apache-2.0) with the LiteRT interpreter.
 * One instance is shared by the app; [score] is called from the audio pipeline's thread.
 */
class YamnetTflite private constructor(private val interpreter: Interpreter, private val classes: Int) : YamnetScorer, AutoCloseable {
    private val input = ByteBuffer.allocateDirect(YamnetClassifier.WINDOW_SAMPLES * 4).order(ByteOrder.nativeOrder())
    private val output = ByteBuffer.allocateDirect(interpreter.getOutputTensor(0).numBytes()).order(ByteOrder.nativeOrder())

    @Synchronized
    override fun score(window: FloatArray): FloatArray {
        input.rewind()
        input.asFloatBuffer().put(window, 0, YamnetClassifier.WINDOW_SAMPLES)
        output.rewind()
        interpreter.run(input, output)
        output.rewind()
        // Output is [1, 521] (or [521]): the scores are the first `classes` floats either way.
        return FloatArray(classes).also { output.asFloatBuffer().get(it) }
    }

    @Synchronized
    override fun close() = interpreter.close()

    companion object {
        private const val TAG = "YamnetTflite"
        private const val DIR = "yamnet"

        /** Loads model and class map; returns null (DSP only) if anything about them is wrong. */
        fun load(context: Context): ChunkClassifier? = runCatching {
            val names = context.assets.open("$DIR/yamnet_class_map.csv").bufferedReader().use { YamnetMap.parseClassMap(it.readText()) }
            val map = YamnetMap(names)
            val model = context.assets.openFd("$DIR/yamnet.tflite").use { fd ->
                FileInputStream(fd.fileDescriptor).channel.use { ch ->
                    ch.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
                }
            }
            val interpreter = Interpreter(model, Interpreter.Options().setNumThreads(2))
            val inShape = interpreter.getInputTensor(0).shape()
            check(inShape.fold(1) { a, b -> a * b } == YamnetClassifier.WINDOW_SAMPLES) { "unexpected input shape ${inShape.contentToString()}" }
            val outShape = interpreter.getOutputTensor(0).shape()
            check(outShape.last() == names.size) { "model has ${outShape.last()} classes, class map ${names.size}" }
            YamnetClassifier(YamnetTflite(interpreter, names.size), map)
        }.onFailure { Log.w(TAG, "YAMNet unavailable, using the DSP detector only", it) }.getOrNull()
    }
}
