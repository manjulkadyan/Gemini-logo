package com.manjulkadyan.unmark.core

import kotlin.math.abs
import kotlin.math.min

/**
 * Undoes the logo overlay exactly: Gemini composites `out = a*255 + (1-a)*orig`,
 * so `orig = (out - a*255) / (1 - a)`. Re-encoded copies change the effective
 * strength, so a per-image gain on the alpha map is fitted first.
 */
object AlphaUnblender {

    private const val ALPHA_NOISE_FLOOR = 3f / 255f
    private const val MAX_ALPHA = 0.99f
    private const val LOGO_VALUE = 255f
    private const val MAX_GAIN = 1.6f

    /** Result of fitting the logo strength at one position. */
    data class GainFit(val gain: Float, val energyRatio: Float)

    /**
     * Picks the alpha gain that leaves the least edge energy along the logo outline.
     * [GainFit.energyRatio] compares that energy with the untouched pixels: a real
     * logo drops well below 1, while plain image content stays close to 1.
     */
    fun fitGain(gray: FloatArray, width: Int, x: Int, y: Int, size: Int, coarseStep: Float = 0.04f): GainFit {
        val t = AlphaTemplate.of(size)
        val patch = FloatArray(size * size)
        for (ty in 0 until size) System.arraycopy(gray, (y + ty) * width + x, patch, ty * size, size)
        val edgeW = edgeWeights(t)
        val buf = FloatArray(size * size)

        fun energy(gain: Float): Double = edgeEnergy(restoreGray(patch, t.alpha, gain, buf), size, edgeW)

        val base = energy(0f)
        if (base <= 1e-6) return GainFit(0f, 1f)
        var bestGain = 0f
        var bestE = base
        var g = coarseStep
        while (g <= MAX_GAIN + 1e-4f) {
            val e = energy(g)
            if (e < bestE) { bestE = e; bestGain = g }
            g += coarseStep
        }
        if (bestGain > 0f) {
            var fine = bestGain - coarseStep
            while (fine <= bestGain + coarseStep + 1e-4f) {
                if (fine > 0f) {
                    val e = energy(fine)
                    if (e < bestE) { bestE = e; bestGain = fine }
                }
                fine += 0.01f
            }
        }
        return GainFit(bestGain, (bestE / base).toFloat())
    }

    /** Applies the inverse blend in place on all three colour channels. */
    fun apply(image: RgbImage, d: Detection, gain: Float) {
        if (gain <= 0f) return
        val t = AlphaTemplate.of(d.size)
        for (ty in 0 until d.size) for (tx in 0 until d.size) {
            val raw = t.alpha[ty * d.size + tx]
            if ((raw - ALPHA_NOISE_FLOOR) * gain < 0.002f) continue
            val a = min(raw * gain, MAX_ALPHA)
            val inv = 1f / (1f - a)
            val idx = (d.y + ty) * image.width + d.x + tx
            val p = image.pixels[idx]
            val r = RgbImage.clamp255((((p shr 16) and 0xFF) - a * LOGO_VALUE) * inv)
            val g = RgbImage.clamp255((((p shr 8) and 0xFF) - a * LOGO_VALUE) * inv)
            val b = RgbImage.clamp255(((p and 0xFF) - a * LOGO_VALUE) * inv)
            image.pixels[idx] = RgbImage.argb((p ushr 24) and 0xFF, r, g, b)
        }
    }

    private fun restoreGray(gray: FloatArray, alpha: FloatArray, gain: Float, out: FloatArray): FloatArray {
        for (i in gray.indices) {
            val raw = alpha[i]
            out[i] = if ((raw - ALPHA_NOISE_FLOOR) * gain < 0.002f) {
                gray[i]
            } else {
                val a = min(raw * gain, MAX_ALPHA)
                ((gray[i] - a * LOGO_VALUE) / (1f - a)).coerceIn(-64f, 320f)
            }
        }
        return out
    }

    /** Weight per pixel = how strongly the alpha map changes there (the logo outline). */
    private fun edgeWeights(t: AlphaTemplate): FloatArray {
        val s = t.size
        val a = t.alpha
        return FloatArray(s * s) { i ->
            val x = i % s
            val y = i / s
            val gx = if (x + 1 < s) abs(a[i + 1] - a[i]) else 0f
            val gy = if (y + 1 < s) abs(a[i + s] - a[i]) else 0f
            gx + gy
        }
    }

    private fun edgeEnergy(r: FloatArray, s: Int, wts: FloatArray): Double {
        var e = 0.0
        for (y in 0 until s) for (x in 0 until s) {
            val i = y * s + x
            val wgt = wts[i]
            if (wgt == 0f) continue
            val gx = if (x + 1 < s) abs(r[i + 1] - r[i]) else 0f
            val gy = if (y + 1 < s) abs(r[i + s] - r[i]) else 0f
            // Out-of-range values mean over-removal; penalise them.
            val clip = (if (r[i] < 0f) -r[i] else 0f) + (if (r[i] > 255f) r[i] - 255f else 0f)
            e += wgt * (gx + gy) + 0.05 * clip
        }
        return e
    }
}
