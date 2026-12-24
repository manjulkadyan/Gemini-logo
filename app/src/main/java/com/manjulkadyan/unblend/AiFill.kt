package com.manjulkadyan.unblend

import android.content.Context
import com.manjulkadyan.unblend.core.FillModel
import com.manjulkadyan.unblend.core.Inpainter
import com.manjulkadyan.unblend.core.MaskFiller
import com.manjulkadyan.unblend.core.ModelFiller
import com.manjulkadyan.unblend.core.RgbImage
import com.manjulkadyan.unblend.monetize.Telemetry
import java.io.Closeable
import java.io.File
import java.util.concurrent.CancellationException

/**
 * The AI fill: the LaMa network, downloaded once ([AiModel.FILL]) and run on the phone. It tries the
 * GPU, then the processor, and falls back to the simple colour spread ([Inpainter]), so a fill
 * always gives a result, also when the model is not downloaded.
 */
class AiFill(private val context: Context, private val store: ModelStore) : Closeable {

    enum class Engine { GPU, CPU, SPREAD }

    private val prefs = context.getSharedPreferences("ai_fill", Context.MODE_PRIVATE)
    private var model: LamaModel? = null
    /** Engines that failed since the app started. They are not tried again. */
    private val failed = HashSet<Engine>()

    /** What the last fill ran on. */
    var lastEngine = Engine.SPREAD
        private set

    /** A filler that reports its progress, 0 to 1. [onProgress] may throw to stop the fill. */
    fun filler(onProgress: (Float) -> Unit = {}) = MaskFiller { image, mask -> fill(image, mask, onProgress) }

    @Synchronized
    private fun fill(image: RgbImage, mask: BooleanArray, onProgress: (Float) -> Unit) {
        val file = store.files(AiModel.FILL)?.first()
        for (engine in if (file == null) emptyList() else listOf(Engine.GPU, Engine.CPU)) {
            if (engine in failed || crashes(engine) >= MAX_CRASHES) continue
            try {
                // A failed try only leaves changes inside the mask, and the next one replaces them.
                guarded(engine) {
                    val windows = if (engine == Engine.GPU) GPU_WINDOWS else CPU_WINDOWS
                    ModelFiller(open(engine, file!!), windows, onProgress).fill(image, mask)
                }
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

    private fun open(engine: Engine, file: File): LamaModel {
        model?.let { if (it.engine == engine) return it }
        close()
        return LamaModel(context, engine, file).also { model = it }
    }

    /**
     * A faulty GPU driver or too little memory can end the whole app, which no catch can see. So a
     * mark is left before an engine runs and removed after. When it is still there twice, this
     * version of the app stops using that engine.
     */
    private inline fun guarded(engine: Engine, run: () -> Unit) {
        val before = crashes(engine)
        prefs.edit().putInt(crashKey(engine), before + 1).commit()
        try {
            run()
        } finally {
            prefs.edit().putInt(crashKey(engine), before).commit()
        }
    }

    private fun crashKey(engine: Engine) = "unfinished_${engine}_${BuildConfig.VERSION_CODE}"
    private fun crashes(engine: Engine) = prefs.getInt(crashKey(engine), 0)

    /** Frees the model's memory. The next fill loads it again. */
    @Synchronized
    override fun close() {
        runCatching { model?.close() }
        model = null
    }

    private class LamaModel(context: Context, val engine: Engine, file: File) : FillModel, Closeable {
        override val size = 512
        private val model = LiteRtModel(context, file, gpu = engine == Engine.GPU)

        /** The model takes the picture in 0..1 and the hole as 1, and returns levels of 0..255. */
        override fun run(image: FloatArray, hole: FloatArray): FloatArray =
            model.run(listOf(image, hole)).first().also { for (i in it.indices) it[i] /= 255f }

        override fun close() = model.close()
    }

    private companion object {
        const val MAX_CRASHES = 2
        // A crop takes well under a second on a GPU, and several seconds on a processor.
        const val GPU_WINDOWS = 12
        const val CPU_WINDOWS = 4
    }
}
