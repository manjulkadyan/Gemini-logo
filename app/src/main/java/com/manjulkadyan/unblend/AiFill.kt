package com.manjulkadyan.unblend

import android.content.Context
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import com.google.ai.edge.litert.TensorBuffer
import com.manjulkadyan.unblend.core.FillModel
import com.manjulkadyan.unblend.core.Inpainter
import com.manjulkadyan.unblend.core.MaskFiller
import com.manjulkadyan.unblend.core.ModelFiller
import com.manjulkadyan.unblend.core.RgbImage
import com.manjulkadyan.unblend.monetize.Telemetry
import java.io.Closeable
import java.util.concurrent.CancellationException

/**
 * The AI fill: the MI-GAN network, bundled in the app and run on the phone with LiteRT. It tries
 * the GPU, then the processor, and falls back to the simple colour spread ([Inpainter]), so a
 * fill always gives a result.
 */
class AiFill(private val context: Context) : Closeable {

    enum class Engine { GPU, CPU, SPREAD }

    private val prefs = context.getSharedPreferences("ai_fill", Context.MODE_PRIVATE)
    private var model: LiteRtModel? = null
    /** Engines that failed since the app started. They are not tried again. */
    private val failed = HashSet<Engine>()

    /** What the last fill ran on. */
    var lastEngine = Engine.SPREAD
        private set

    /** A filler that reports its progress, 0 to 1. [onProgress] may throw to stop the fill. */
    fun filler(onProgress: (Float) -> Unit = {}) = MaskFiller { image, mask -> fill(image, mask, onProgress) }

    @Synchronized
    private fun fill(image: RgbImage, mask: BooleanArray, onProgress: (Float) -> Unit) {
        for (engine in listOf(Engine.GPU, Engine.CPU)) {
            if (engine in failed || engine == Engine.GPU && gpuCrashes() >= MAX_GPU_CRASHES) continue
            try {
                // A failed try only leaves changes inside the mask, and the next one replaces them.
                guarded(engine) { ModelFiller(open(engine), onProgress).fill(image, mask) }
                lastEngine = engine
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // Errors too: a missing native library or too little memory must not end the edit.
                Telemetry.recordError(e)
                failed += engine
                close()
            }
        }
        Inpainter.fill(image, mask)
        lastEngine = Engine.SPREAD
    }

    private fun open(engine: Engine): LiteRtModel {
        model?.let { if (it.engine == engine) return it }
        close()
        return LiteRtModel(context, engine).also { model = it }
    }

    /**
     * A faulty GPU driver can end the whole app, which no catch can see. So a mark is left before
     * the GPU runs and removed after. When it is still there twice, this version stays on the processor.
     */
    private inline fun guarded(engine: Engine, run: () -> Unit) {
        if (engine != Engine.GPU) return run()
        val before = gpuCrashes()
        prefs.edit().putInt(crashKey, before + 1).commit()
        try {
            run()
        } finally {
            prefs.edit().putInt(crashKey, before).commit()
        }
    }

    private val crashKey = "gpu_unfinished_${BuildConfig.VERSION_CODE}"
    private fun gpuCrashes() = prefs.getInt(crashKey, 0)

    /** Frees the model's memory. The next fill loads it again. */
    @Synchronized
    override fun close() {
        runCatching { model?.close() }
        model = null
    }

    private class LiteRtModel(context: Context, val engine: Engine) : FillModel, Closeable {
        override val size = 512

        private val compiled = CompiledModel.create(
            context.assets, ASSET,
            if (engine == Engine.GPU) {
                CompiledModel.Options(Accelerator.GPU)
            } else {
                CompiledModel.Options(Accelerator.CPU).apply {
                    cpuOptions = CompiledModel.CpuOptions(Runtime.getRuntime().availableProcessors().coerceIn(1, 4), null, null)
                }
            },
        )
        private val inputs: List<TensorBuffer> = compiled.createInputBuffers()
        private val outputs: List<TensorBuffer> = compiled.createOutputBuffers()

        override fun run(input: FloatArray): FloatArray {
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
        const val ASSET = "migan_512_fp16.tflite"
        const val MAX_GPU_CRASHES = 2
    }
}
