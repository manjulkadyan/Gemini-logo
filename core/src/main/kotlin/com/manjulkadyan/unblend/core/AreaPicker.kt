package com.manjulkadyan.unblend.core

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * A two-step segmentation network, SAM 2.1. [read] takes in a picture once, which is slow. After
 * that [areas] answers each tap quickly.
 */
interface AreaModel {
    /** Red, green and blue planes of [AreaPicker.SIDE] squared, normalised. */
    fun read(picture: FloatArray)

    /** Three possible areas for a tap, given as the 2 x 256 values of [AreaPicker.prompt]. */
    fun areas(prompt: FloatArray): Areas

    /** Three planes of [AreaPicker.GRID] squared, above 0 inside the area, and a score for each. */
    class Areas(val planes: FloatArray, val scores: FloatArray)
}

/**
 * Finds what a tap could mean: a shirt, the person, or the person with their bag. The network
 * gives three areas but often scores a part above the whole. So a second, simpler look by
 * [guide] decides which one comes first, and the person can switch to the others.
 */
class AreaPicker(private val model: AreaModel, private val guide: ObjectSelector) {
    private var readKey: Any? = null

    /**
     * The areas under ([tapX], [tapY]) in image pixels: the likeliest first, then the others from
     * large to small. Empty when nothing clear is there. [key] stands for the picture, so that
     * further taps on the same one skip the slow step.
     */
    fun pick(key: Any, image: RgbImage, tapX: Float, tapY: Float): List<ObjectSelection> {
        if (tapX < 0 || tapY < 0 || tapX >= image.width || tapY >= image.height) return emptyList()
        read(key, image)
        val out = model.areas(prompt(tapX * SIDE / image.width, tapY * SIDE / image.height))
        val whole = Region(0, 0, image.width, image.height)
        val limit = ObjectSelector.MAX_SHARE * image.pixels.size
        val found = out.scores.indices.mapNotNull { n ->
            selectionFrom(out.planes, GRID, whole, 0f, n * GRID * GRID)?.takeIf { it.pixels in MIN_PIXELS..limit.toInt() }?.let { it to out.scores[n] }
        }
        if (found.isEmpty()) return emptyList()
        val hint = guide.select(image, tapX, tapY)
        val first = found.maxBy { (area, score) -> (hint?.overlap(area) ?: 0f) + SCORE_WEIGHT * score }.first
        val list = mutableListOf(first)
        for ((area, _) in found.sortedByDescending { it.first.pixels }) {
            if (list.none { it.overlap(area) > SAME }) list += area
        }
        return list
    }

    /** Forgets the picture. Call it when the model is closed. */
    fun forget() { readKey = null }

    private fun read(key: Any, image: RgbImage) {
        if (readKey === key) return
        readKey = null
        val n = SIDE * SIDE
        val planes = FloatArray(3 * n)
        image.scaled(Region(0, 0, image.width, image.height), SIDE) { i, r, g, b ->
            planes[i] = (r / 255f - 0.485f) / 0.229f
            planes[n + i] = (g / 255f - 0.456f) / 0.224f
            planes[2 * n + i] = (b / 255f - 0.406f) / 0.225f
        }
        model.read(planes)
        readKey = key
    }

    companion object {
        /** Side of the picture the model reads. */
        const val SIDE = 1024
        /** Side of the areas it gives back. */
        const val GRID = 256
        private const val SCORE_WEIGHT = 0.3f
        /** Two areas that overlap more than this look the same to a person. */
        private const val SAME = 0.9f
        private const val MIN_PIXELS = 16

        /** From the model: a 2 x 128 matrix, the "point to include" values and the "no point" values. */
        private val constants: FloatArray by lazy {
            val bytes = AreaPicker::class.java.getResourceAsStream("/sam/prompt_encode_const.bin")!!.use { it.readBytes() }
            FloatArray(bytes.size / 4).also { ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(it) }
        }

        /** Turns a tap, in the model's picture, into the numbers the model expects. */
        internal fun prompt(x: Float, y: Float): FloatArray {
            val px = 2 * (x + 0.5f) / SIDE - 1
            val py = 2 * (y + 0.5f) / SIDE - 1
            val out = FloatArray(512)
            for (i in 0 until 128) {
                val a = 2 * PI * (px * constants[i] + py * constants[128 + i])
                out[i] = sin(a).toFloat() + constants[256 + i]
                out[128 + i] = cos(a).toFloat() + constants[384 + i]
            }
            constants.copyInto(out, 256, 512, 768)
            return out
        }
    }
}
