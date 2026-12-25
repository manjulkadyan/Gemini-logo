package com.manjulkadyan.unblend.core

import kotlin.math.max
import kotlin.math.min

/** A rectangle in image pixels. */
data class Region(val x: Int, val y: Int, val width: Int, val height: Int) {
    val right: Int get() = x + width
    val bottom: Int get() = y + height
}

/**
 * Result of removing a mark. [filled] marks, inside [region], the pixels that were
 * estimated by inpainting; every other changed pixel was restored exactly.
 */
class Removal(
    val image: RgbImage,
    val changedPixels: Int,
    val filledPixels: Int,
    val region: Region,
    val filled: BooleanArray,
) {
    enum class Method { EXACT, PARTLY_ESTIMATED, ESTIMATED }

    val method: Method
        get() = when {
            filledPixels == 0 -> Method.EXACT
            filledPixels >= changedPixels -> Method.ESTIMATED
            else -> Method.PARTLY_ESTIMATED
        }
}

/**
 * Entry point used by the app. Detection and removal are separate so a person can
 * check what was found before anything changes. It works on pixels only:
 * invisible SynthID marks are not targeted, and file metadata is up to the caller.
 */
class WatermarkEraser(private val detector: WatermarkDetector = WatermarkDetector()) {

    fun detect(image: RgbImage): Detection? = detector.detect(image)

    /** Every distinct place the logo may be, likeliest first. The first is [detect]'s answer. */
    fun detectAll(image: RgbImage): List<Detection> = detector.detectAll(image)

    /**
     * Detects a static logo across video frames. Averaging the frames keeps the logo
     * sharp while moving content washes out, so weak marks become easy to find.
     */
    fun detectInFrames(frames: List<RgbImage>): Detection? {
        require(frames.isNotEmpty()) { "No frames" }
        val w = frames[0].width
        val h = frames[0].height
        val usable = frames.filter { it.width == w && it.height == h }
        val n = usable.size
        val r = IntArray(w * h); val g = IntArray(w * h); val b = IntArray(w * h)
        for (f in usable) for (i in f.pixels.indices) {
            val p = f.pixels[i]
            r[i] += (p shr 16) and 0xFF; g[i] += (p shr 8) and 0xFF; b[i] += p and 0xFF
        }
        val mean = IntArray(w * h) { RgbImage.argb(255, r[it] / n, g[it] / n, b[it] / n) }
        return detector.detect(RgbImage(w, h, mean))
    }

    /**
     * Removes a detected logo. Untouched downloads and plain crops are restored exactly.
     * For resized copies the resampled outline cannot be inverted, so that thin band is
     * filled by estimate and counted as such. Pixels in [keep] are left alone: they were
     * filled earlier, so there is no logo on them to undo.
     */
    fun remove(source: RgbImage, d: Detection, keep: MarkedArea? = null): Removal {
        val out = source.copy()
        var changed = AlphaUnblender.apply(out, d, d.gain)
        if (keep != null) {
            val t = AlphaTemplate.of(d.size, d.variant)
            for (ty in 0 until d.size) for (tx in 0 until d.size) {
                if (!keep.contains(d.x + tx, d.y + ty) || !AlphaUnblender.touches(t.alpha[ty * d.size + tx], d.gain)) continue
                val idx = (d.y + ty) * out.width + d.x + tx
                out.pixels[idx] = source.pixels[idx]
                changed--
            }
        }
        val region = Region(d.x, d.y, d.size, d.size)
        val filled = BooleanArray(d.size * d.size)
        var filledCount = 0
        if (d.match == Detection.Match.RESIZED) {
            val t = AlphaTemplate.of(d.size, d.variant)
            val edges = AlphaUnblender.edgeWeights(t)
            val peak = edges.maxOrNull() ?: 0f
            val mask = BooleanArray(out.pixels.size)
            for (ty in 0 until d.size) for (tx in 0 until d.size) {
                val i = ty * d.size + tx
                // Steep alpha edges are where a resampled logo leaves a halo.
                val edgeHere = maxOf(edges[i], if (tx > 0) edges[i - 1] else 0f, if (ty > 0) edges[i - d.size] else 0f)
                val kept = keep?.contains(d.x + tx, d.y + ty) == true
                if (!kept && AlphaUnblender.touches(t.alpha[i], d.gain) && edgeHere >= EDGE_SHARE * peak) {
                    filled[i] = true
                    mask[(d.y + ty) * out.width + d.x + tx] = true
                    filledCount++
                }
            }
            if (filledCount > 0) Inpainter.fill(out, mask)
        }
        return Removal(out, changed, filledCount, region, filled)
    }

    /**
     * An erase that ran while the logo was still there may have carried some of its white into
     * the [filled] pixels. Fills the ones on and right around the logo again, in place, now that
     * their surroundings are clean. Does nothing when the erase did not reach the logo.
     */
    fun refill(image: RgbImage, d: Detection, filled: MarkedArea, filler: MaskFiller = Inpainter) {
        val mask = BooleanArray(image.pixels.size)
        var reached = false
        val around = d.size / 4
        for (y in max(0, d.y - around) until min(image.height, d.y + d.size + around)) {
            for (x in max(0, d.x - around) until min(image.width, d.x + d.size + around)) {
                if (!filled.contains(x, y)) continue
                mask[y * image.width + x] = true
                if (x in d.x until d.x + d.size && y in d.y until d.y + d.size) reached = true
            }
        }
        if (reached) filler.fill(image, mask)
    }

    /** Fills the brushed [mask] with [filler]. Everything changed is an estimate. */
    fun eraseMask(source: RgbImage, mask: BooleanArray, filler: MaskFiller = Inpainter): Removal {
        val out = source.copy()
        var minX = source.width; var minY = source.height; var maxX = -1; var maxY = -1
        var count = 0
        for (y in 0 until source.height) for (x in 0 until source.width) if (mask[y * source.width + x]) {
            count++
            minX = min(minX, x); maxX = max(maxX, x); minY = min(minY, y); maxY = max(maxY, y)
        }
        if (count == 0) return Removal(out, 0, 0, Region(0, 0, 0, 0), BooleanArray(0))
        filler.fill(out, mask)
        val region = Region(minX, minY, maxX - minX + 1, maxY - minY + 1)
        val filled = BooleanArray(region.width * region.height) { i ->
            mask[(region.y + i / region.width) * source.width + region.x + i % region.width]
        }
        return Removal(out, count, count, region, filled)
    }

    /** Detect and remove in one go. Returns null when no logo was found. */
    fun autoClean(source: RgbImage): Removal? = detect(source)?.let { remove(source, it) }

    private companion object {
        /** Share of the steepest outline gradient above which a pixel is re-estimated. */
        const val EDGE_SHARE = 0.35f
    }
}
