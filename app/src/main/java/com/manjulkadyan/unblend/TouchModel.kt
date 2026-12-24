package com.manjulkadyan.unblend

import android.content.Context
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import com.google.ai.edge.litert.TensorBuffer
import com.manjulkadyan.unblend.core.TapModel
import java.io.Closeable

/**
 * Google's MagicTouch model, bundled in the app and run on the phone with LiteRT. It loads on
 * the first tap and stays loaded until [close]. It is small enough to run on the processor.
 */
class TouchModel(private val context: Context) : TapModel, Closeable {
    private var net: Net? = null

    @Synchronized
    override fun run(input: FloatArray): FloatArray = (net ?: Net(context).also { net = it }).run(input)

    @Synchronized
    override fun close() {
        runCatching { net?.close() }
        net = null
    }

    private class Net(context: Context) : Closeable {
        private val compiled = CompiledModel.create(
            context.assets, ASSET,
            CompiledModel.Options(Accelerator.CPU).apply {
                cpuOptions = CompiledModel.CpuOptions(Runtime.getRuntime().availableProcessors().coerceIn(1, 4), null, null)
            },
        )
        private val inputs: List<TensorBuffer> = compiled.createInputBuffers()
        private val outputs: List<TensorBuffer> = compiled.createOutputBuffers()

        fun run(input: FloatArray): FloatArray {
            inputs[0].writeFloat(input)
            compiled.run(inputs, outputs)
            return outputs[0].readFloat()
        }

        override fun close() {
            (inputs + outputs).forEach { it.close() }
            compiled.close()
        }
    }

    private companion object {
        const val ASSET = "magic_touch.tflite"
    }
}
