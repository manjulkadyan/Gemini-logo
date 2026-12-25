package com.manjulkadyan.unblend.core

import kotlin.math.abs
import kotlin.math.min

/**
 * Smear guard. Compares a template removal with the image it came from and says
 * whether keeping the result would look worse than keeping the original.
 *
 * Three signs of a bad removal, any one is enough:
 * - the logo outline is sharper after than before ([outlineRatio] above 1),
 * - the inverse blend had to clip many pixels, which happens when the fitted
 *   strength is far too high for the content ([clipShare]),
 * - a dark copy of the logo appeared, which happens when there was no logo
 *   there to begin with ([ghost], the correlation of the result with the logo).
 */
object RemovalCheck {

    data class Report(
        val outlineRatio: Float,
        val clipShare: Float,
        val ghost: Float,
    ) {
        val worse: Boolean
            get() = outlineRatio > MAX_OUTLINE_RATIO || clipShare > MAX_CLIP_SHARE || ghost < MIN_GHOST
    }

    /** Above this the removal left a stronger outline than the mark itself. */
    const val MAX_OUTLINE_RATIO = 1.0f
    /** Share of changed pixels whose restored value fell far outside 0..255. */
    const val MAX_CLIP_SHARE = 0.2f
    /** A result this anti-correlated with the logo shows a dark logo-shaped hole. */
    const val MIN_GHOST = -0.5f
    /** How far outside 0..255 a restored value may land before it counts as clipped. */
    private const val CLIP_MARGIN = 24f

    /** [keep] is the area the removal left alone, see [WatermarkEraser.remove]. */
    fun assess(before: RgbImage, after: RgbImage, d: Detection, keep: MarkedArea? = null): Report {
        require(before.width == after.width && before.height == after.height) { "Size mismatch" }
        val w = before.width
        val size = d.size
        val t = AlphaTemplate.of(size, d.variant)
        val edges = AlphaUnblender.edgeWeights(t)
        val alpha = AlphaUnblender.effectiveAlpha(d)

        val b = patchLuma(before, d.x, d.y, size)
        val a = patchLuma(after, d.x, d.y, size)
        val eBefore = outlineEnergy(b, size, edges)
        val eAfter = outlineEnergy(a, size, edges)
        val outlineRatio = if (eBefore <= 1e-6) 0f else (eAfter / eBefore).toFloat()

        var changed = 0
        var clipped = 0
        for (ty in 0 until size) for (tx in 0 until size) {
            val al = alpha[ty * size + tx]
            if (al <= 0f || keep?.contains(d.x + tx, d.y + ty) == true) continue
            changed++
            val p = before.pixels[(d.y + ty) * w + d.x + tx]
            val inv = 1f / (1f - min(al, OverlayMark.MAX_ALPHA))
            var clip = false
            for (s in intArrayOf(16, 8, 0)) {
                val raw = (((p shr s) and 0xFF) - al * 255f) * inv
                if (raw < -CLIP_MARGIN || raw > 255f + CLIP_MARGIN) clip = true
            }
            if (clip) clipped++
        }
        val clipShare = if (changed == 0) 0f else clipped.toFloat() / changed

        // The patch is its own image here, so the logo sits at 0,0.
        val ghost = WatermarkDetector.ncc(a, size, 0, 0, t, 1)
        return Report(outlineRatio, clipShare, ghost)
    }

    private fun patchLuma(img: RgbImage, x: Int, y: Int, size: Int): FloatArray {
        val out = FloatArray(size * size)
        for (ty in 0 until size) for (tx in 0 until size) {
            out[ty * size + tx] = RgbImage.luma(img.pixels[(y + ty) * img.width + x + tx])
        }
        return out
    }

    private fun outlineEnergy(r: FloatArray, s: Int, wts: FloatArray): Double {
        var e = 0.0
        for (y in 0 until s) for (x in 0 until s) {
            val i = y * s + x
            val wgt = wts[i]
            if (wgt == 0f) continue
            val gx = if (x + 1 < s) abs(r[i + 1] - r[i]) else 0f
            val gy = if (y + 1 < s) abs(r[i + s] - r[i]) else 0f
            e += wgt * (gx + gy)
        }
        return e
    }
}
