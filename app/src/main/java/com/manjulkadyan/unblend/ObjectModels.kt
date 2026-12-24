package com.manjulkadyan.unblend

import android.content.Context
import com.manjulkadyan.unblend.core.AreaModel
import com.manjulkadyan.unblend.core.AreaPicker
import com.manjulkadyan.unblend.core.ObjectSelection
import com.manjulkadyan.unblend.core.ObjectSelector
import com.manjulkadyan.unblend.core.RgbImage
import com.manjulkadyan.unblend.monetize.Telemetry
import java.io.Closeable
import java.io.File
import java.io.IOException

/**
 * Finds the object under a tap with the downloaded [AiModel.OBJECTS] files: SAM 2.1, and MagicTouch
 * to choose between its answers. Everything runs on the phone. The models load on the first tap and
 * stay loaded until [close].
 */
class ObjectModels(private val context: Context, private val store: ModelStore) : Closeable {
    private val prefs = context.getSharedPreferences("object_models", Context.MODE_PRIVATE)
    private var open: Loaded? = null
    private var gpuFailed = false

    /** The possible areas for a tap, likeliest first. Throws when the models cannot run here. */
    @Synchronized
    fun pick(key: Any, image: RgbImage, x: Float, y: Float): List<ObjectSelection> {
        val loaded = open ?: Loaded(store.files(AiModel.OBJECTS) ?: throw IOException("Not downloaded")).also { open = it }
        return loaded.picker.pick(key, image, x, y)
    }

    @Synchronized
    override fun close() {
        runCatching { open?.close() }
        open = null
    }

    private inner class Loaded(files: List<File>) : AreaModel, Closeable {
        private val readerFile = files[0]
        private val all = ArrayList<LiteRtModel>()
        private var reader: LiteRtModel? = null
        // These two are small and quick on the processor. Only the reader gains from the GPU.
        private val areas = load(files[1])
        private val touch = load(files[2])
        private var picture: List<FloatArray> = emptyList()

        val picker = AreaPicker(this, ObjectSelector { touch.run(listOf(it)).first() })

        private fun load(file: File): LiteRtModel = try {
            LiteRtModel(context, file, gpu = false).also { all += it }
        } catch (e: Throwable) {
            close()
            throw e
        }

        override fun read(picture: FloatArray) {
            if (!gpuFailed && prefs.getInt(crashKey, 0) < MAX_CRASHES) {
                try {
                    this.picture = guarded { readOn(gpu = true, picture) }
                    return
                } catch (e: Throwable) {
                    Telemetry.recordError(e)
                    gpuFailed = true
                    reader?.close()
                    reader = null
                }
            }
            this.picture = readOn(gpu = false, picture)
        }

        private fun readOn(gpu: Boolean, picture: FloatArray): List<FloatArray> {
            val net = reader ?: LiteRtModel(context, readerFile, gpu).also { reader = it }
            val out = net.run(listOf(picture))
            check(out.size == 3 && out.all { plane -> plane.all { it.isFinite() } }) { "Model returned a broken picture" }
            return out
        }

        /** The model's order: whole picture, tap, medium detail, fine detail. */
        override fun areas(prompt: FloatArray): AreaModel.Areas {
            val (whole, medium, fine) = picture
            val out = areas.run(listOf(whole, prompt, medium, fine))
            return AreaModel.Areas(out[0], out[1])
        }

        override fun close() {
            reader?.close()
            reader = null
            all.forEach { it.close() }
            all.clear()
        }
    }

    /**
     * A faulty GPU driver can end the whole app, which no catch can see. So a mark is left before the
     * GPU runs and removed after. When it is still there twice, this version uses the processor.
     */
    private inline fun <T> guarded(run: () -> T): T {
        val before = prefs.getInt(crashKey, 0)
        prefs.edit().putInt(crashKey, before + 1).commit()
        try {
            return run()
        } finally {
            prefs.edit().putInt(crashKey, before).commit()
        }
    }

    private val crashKey = "gpu_unfinished_${BuildConfig.VERSION_CODE}"

    private companion object {
        const val MAX_CRASHES = 2
    }
}
