package com.manjulkadyan.unblend.core

import kotlin.math.floor

/**
 * Opacity map of the visible Gemini sparkle logo, captured on a black background
 * (alpha = max(R, G, B) / 255). Captures come from the MIT-licensed
 * GargantuaX/gemini-watermark-remover project; see NOTICE.
 */
class AlphaTemplate private constructor(val size: Int, val variant: Variant, val alpha: FloatArray) {

    /** Gemini has shipped two slightly different logo renders. */
    enum class Variant { CLASSIC, MAY_2026 }

    /** Mean-centred copy of [alpha] and its L2 norm, cached for correlation. */
    val centred: FloatArray
    val centredNorm: Float

    init {
        val mean = alpha.average().toFloat()
        centred = FloatArray(alpha.size) { alpha[it] - mean }
        var s = 0.0
        for (v in centred) s += v * v
        centredNorm = kotlin.math.sqrt(s).toFloat()
    }

    companion object {
        private val base48: FloatArray by lazy { load("alpha_48.bin", 48) }
        private val base96: FloatArray by lazy { load("alpha_96.bin", 96) }
        private val base96v2: FloatArray by lazy { load("alpha_96_v2.bin", 96) }
        private val cache = HashMap<Pair<Int, Variant>, AlphaTemplate>()

        /** Template resampled to [size] x [size] pixels. */
        @Synchronized
        fun of(size: Int, variant: Variant = Variant.CLASSIC): AlphaTemplate {
            require(size in 8..1024) { "Unsupported logo size $size" }
            return cache.getOrPut(size to variant) {
                val alpha = when (variant) {
                    Variant.CLASSIC -> when (size) {
                        48 -> base48
                        96 -> base96
                        else -> if (size < 48) resample(base48, 48, size) else resample(base96, 96, size)
                    }
                    Variant.MAY_2026 -> if (size == 96) base96v2 else resample(base96v2, 96, size)
                }
                AlphaTemplate(size, variant, alpha)
            }
        }

        private fun load(name: String, size: Int): FloatArray {
            val bytes = AlphaTemplate::class.java.getResourceAsStream("/alpha/$name")
                ?.use { it.readBytes() }
                ?: error("Missing alpha resource $name")
            require(bytes.size == size * size) { "Corrupt alpha resource $name" }
            return FloatArray(bytes.size) { (bytes[it].toInt() and 0xFF) / 255f }
        }

        /**
         * Area-correct resampling: box filter when shrinking, bilinear when enlarging.
         */
        internal fun resample(src: FloatArray, srcSize: Int, dstSize: Int): FloatArray {
            val out = FloatArray(dstSize * dstSize)
            val scale = srcSize.toFloat() / dstSize
            if (scale > 1f) {
                for (y in 0 until dstSize) for (x in 0 until dstSize) {
                    val x0 = x * scale; val x1 = (x + 1) * scale
                    val y0 = y * scale; val y1 = (y + 1) * scale
                    var sum = 0f; var area = 0f
                    var sy = floor(y0).toInt()
                    while (sy < y1 && sy < srcSize) {
                        val wy = minOf(y1, sy + 1f) - maxOf(y0, sy.toFloat())
                        var sx = floor(x0).toInt()
                        while (sx < x1 && sx < srcSize) {
                            val wx = minOf(x1, sx + 1f) - maxOf(x0, sx.toFloat())
                            sum += src[sy * srcSize + sx] * wx * wy
                            area += wx * wy
                            sx++
                        }
                        sy++
                    }
                    out[y * dstSize + x] = if (area > 0f) sum / area else 0f
                }
            } else {
                for (y in 0 until dstSize) for (x in 0 until dstSize) {
                    val fx = ((x + 0.5f) * scale - 0.5f).coerceIn(0f, srcSize - 1f)
                    val fy = ((y + 0.5f) * scale - 0.5f).coerceIn(0f, srcSize - 1f)
                    val ix = fx.toInt(); val iy = fy.toInt()
                    val ix1 = minOf(ix + 1, srcSize - 1); val iy1 = minOf(iy + 1, srcSize - 1)
                    val dx = fx - ix; val dy = fy - iy
                    val top = src[iy * srcSize + ix] * (1 - dx) + src[iy * srcSize + ix1] * dx
                    val bot = src[iy1 * srcSize + ix] * (1 - dx) + src[iy1 * srcSize + ix1] * dx
                    out[y * dstSize + x] = top * (1 - dy) + bot * dy
                }
            }
            return out
        }
    }
}
