package com.manjulkadyan.unblend.core

import kotlin.math.min

/**
 * A white overlay blended onto every frame at a fixed place: `out = a*255 + (1-a)*orig`.
 * [alpha] is [width] x [height], row-major, already scaled to the strength to undo.
 * It comes either from the Gemini sparkle template or is learned from a video's frames.
 */
class OverlayMark(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
    val alpha: FloatArray,
    /** True when the shape was learned from the frames rather than a known template. */
    val learned: Boolean,
) {
    val region: Region get() = Region(x, y, width, height)

    /** Pixels the removal changes. */
    val coverage: Int get() = alpha.count { it > 0f }

    /**
     * True when [filled] replaced nearly all of the mark, by strength rather than by pixel count:
     * the faint rim around a mark that was brushed over is not a mark anyone still sees.
     */
    fun isCoveredBy(filled: MarkedArea): Boolean {
        var all = 0f
        var gone = 0f
        for (i in alpha.indices) {
            all += alpha[i]
            if (filled.contains(x + i % width, y + i / width)) gone += alpha[i]
        }
        return all > 0f && gone >= COVERED_SHARE * all
    }

    /** Reverses the blend in place. Returns the number of changed pixels. */
    fun apply(image: RgbImage): Int {
        var changed = 0
        for (ty in 0 until height) {
            val iy = y + ty
            if (iy !in 0 until image.height) continue
            for (tx in 0 until width) {
                val ix = x + tx
                if (ix !in 0 until image.width) continue
                val a = min(alpha[ty * width + tx], MAX_ALPHA)
                if (a <= 0f) continue
                changed++
                val inv = 1f / (1f - a)
                val idx = iy * image.width + ix
                val p = image.pixels[idx]
                val r = RgbImage.clamp255((((p shr 16) and 0xFF) - a * 255f) * inv)
                val g = RgbImage.clamp255((((p shr 8) and 0xFF) - a * 255f) * inv)
                val b = RgbImage.clamp255(((p and 0xFF) - a * 255f) * inv)
                image.pixels[idx] = RgbImage.argb((p ushr 24) and 0xFF, r, g, b)
            }
        }
        return changed
    }

    companion object {
        const val MAX_ALPHA = 0.99f
        private const val COVERED_SHARE = 0.9f

        fun from(d: Detection): OverlayMark =
            OverlayMark(d.x, d.y, d.size, d.size, AlphaUnblender.effectiveAlpha(d), learned = false)
    }
}
