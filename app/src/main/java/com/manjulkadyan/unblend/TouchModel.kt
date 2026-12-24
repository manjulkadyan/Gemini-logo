package com.manjulkadyan.unblend

import android.content.Context
import com.manjulkadyan.unblend.core.ObjectSelector
import com.manjulkadyan.unblend.core.TapModel
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import org.tensorflow.lite.Interpreter

/**
 * Google's MagicTouch model, shipped in the app and run on the phone. It loads on the first
 * tap and stays loaded until [close]. Calls must not overlap.
 */
class TouchModel(private val context: Context) : TapModel, AutoCloseable {
    private var interpreter: Interpreter? = null
    private val pixels = ObjectSelector.SIDE * ObjectSelector.SIDE

    override fun run(input: FloatArray): FloatArray {
        val net = interpreter ?: load().also { interpreter = it }
        val from = floats(input.size)
        from.asFloatBuffer().put(input)
        val to = floats(pixels)
        net.run(from, to)
        to.rewind()
        return FloatArray(pixels).also { to.asFloatBuffer().get(it) }
    }

    override fun close() {
        interpreter?.close()
        interpreter = null
    }

    private fun load(): Interpreter {
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)
        return Interpreter(mapAsset(), Interpreter.Options().setNumThreads(threads))
    }

    private fun mapAsset(): MappedByteBuffer = context.assets.openFd(MODEL).use { fd ->
        FileInputStream(fd.fileDescriptor).use { it.channel.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength) }
    }

    private fun floats(n: Int): ByteBuffer = ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder())

    private companion object {
        const val MODEL = "models/magic_touch.tflite"
    }
}
