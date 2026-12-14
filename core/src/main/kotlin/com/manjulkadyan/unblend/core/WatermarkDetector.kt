package com.manjulkadyan.unblend.core

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Where the logo sits, in source-image pixels. [score] is the template correlation
 * (-1..1), [gain] the fitted logo strength and [energyRatio] how much of the logo
 * outline the fit explains (lower is more certain).
 */
data class Detection(
    val x: Int,
    val y: Int,
    val size: Int,
    val score: Float,
    val gain: Float = 0f,
    val energyRatio: Float = 1f,
    val match: Match = Match.ORIGINAL,
    val variant: AlphaTemplate.Variant = AlphaTemplate.Variant.CLASSIC,
) {
    /** How the image relates to the untouched download the logo was stamped on. */
    enum class Match {
        /** Logo at a known size and place: the pixels can be restored exactly. */
        ORIGINAL,
        /** The whole image was scaled, so the logo edges are resampled. */
        RESIZED,
        /** Cropped or otherwise shifted: logo at native size but out of place. */
        CROPPED,
    }

    /** Horizontal and vertical third of the image the logo sits in. */
    fun place(imageWidth: Int, imageHeight: Int): Place {
        val cx = x + size / 2f
        val cy = y + size / 2f
        val col = when {
            cx < imageWidth / 3f -> 0
            cx > imageWidth * 2f / 3f -> 2
            else -> 1
        }
        val row = when {
            cy < imageHeight / 3f -> 0
            cy > imageHeight * 2f / 3f -> 2
            else -> 1
        }
        return Place.entries[row * 3 + col]
    }

    enum class Place { TOP_LEFT, TOP, TOP_RIGHT, LEFT, CENTER, RIGHT, BOTTOM_LEFT, BOTTOM, BOTTOM_RIGHT }
}

/**
 * Finds the visible sparkle logo. It first checks the fixed layouts Gemini uses for
 * untouched downloads, then runs a multi-scale search over the lower-right part of
 * the image so resized, cropped or re-compressed copies are still found.
 */
class WatermarkDetector(
    private val knownLayoutMaxRatio: Float = 0.88f,
    private val searchMaxRatio: Float = 0.70f,
    private val searchMinScore: Float = 0.30f,
) {

    private data class Layout(val size: Int, val margin: Int)

    fun detect(image: RgbImage): Detection? = detectAll(image, 1).firstOrNull()

    /**
     * Every distinct place the logo may be, most likely first, at most [limit]. The first
     * entry is what [detect] returns. Candidates that overlap a likelier one are dropped.
     */
    fun detectAll(image: RgbImage, limit: Int = MAX_CANDIDATES): List<Detection> {
        val w = image.width
        val h = image.height
        val gray = image.luminance()

        // 1. Fixed layouts of untouched downloads, allowing a couple of pixels of drift.
        val known = ArrayList<Detection>()
        for (layout in KNOWN_LAYOUTS) {
            val x0 = w - layout.margin - layout.size
            val y0 = h - layout.margin - layout.size
            if (x0 < 0 || y0 < 0) continue
            val t = AlphaTemplate.of(layout.size)
            val candidates = ArrayList<Detection>()
            for (y in max(0, y0 - 2)..min(h - layout.size, y0 + 2)) {
                for (x in max(0, x0 - 2)..min(w - layout.size, x0 + 2)) {
                    candidates.add(Detection(x, y, layout.size, ncc(gray, w, x, y, t, 1)))
                }
            }
            val shortlist = candidates.sortedByDescending { it.score }.take(3) +
                candidates.first { it.x == x0 && it.y == y0 }
            for (c in shortlist.distinct()) {
                val fitted = fit(gray, w, c.copy(match = Detection.Match.ORIGINAL))
                if (fitted.gain >= MIN_GAIN && fitted.energyRatio < knownLayoutMaxRatio) known.add(fitted)
            }
        }
        // Stable sort: on equal fits the earlier layout wins, as it always has.
        val pool = ArrayList(known.sortedBy { it.energyRatio })
        val confident = pool.firstOrNull()?.let { it.energyRatio < CONFIDENT_RATIO } == true

        // 2. Resized or cropped copies: search the lower-right part at many scales.
        // Skipped when an untouched layout already fits this well.
        if (!confident) {
            pool.addAll(search(gray, w, h))
            // A searched fit replaces a known one only when strictly better.
            val sorted = pool.sortedBy { it.energyRatio }
            pool.clear(); pool.addAll(sorted)
        }

        val picked = ArrayList<Detection>()
        for (d in pool) {
            if (picked.size >= limit) break
            if (picked.none { overlaps(it, d) }) picked.add(d)
        }
        return picked.map { refineVariant(gray, w, h, it) }
    }

    /** Tries the newer logo render at and around the winning spot; keeps whichever fits better. */
    private fun refineVariant(gray: FloatArray, w: Int, h: Int, d: Detection): Detection {
        var best = d
        for (y in max(0, d.y - 1)..min(h - d.size, d.y + 1)) {
            for (x in max(0, d.x - 1)..min(w - d.size, d.x + 1)) {
                val f = AlphaUnblender.fitGain(gray, w, x, y, d.size, variant = AlphaTemplate.Variant.MAY_2026)
                if (f.gain >= MIN_GAIN && f.energyRatio < best.energyRatio) {
                    best = d.copy(
                        x = x, y = y, gain = f.gain, energyRatio = f.energyRatio,
                        variant = AlphaTemplate.Variant.MAY_2026,
                    )
                }
            }
        }
        return best
    }

    private fun fit(gray: FloatArray, w: Int, d: Detection): Detection {
        val f = AlphaUnblender.fitGain(gray, w, d.x, d.y, d.size)
        return d.copy(gain = f.gain, energyRatio = f.energyRatio)
    }

    /**
     * Search for edited copies. Uniform resizing keeps the logo's margin-to-size ratio,
     * so every logo size is tried at those scaled layouts. Cropping keeps the original
     * logo size but moves it, so the native sizes are scanned near the corner.
     * Candidates are ranked by correlation and the strength fit makes the final call.
     * Returns every fit that passes, best first.
     */
    private fun search(gray: FloatArray, w: Int, h: Int): List<Detection> {
        val top = ArrayList<Detection>()

        val maxSize = min(MAX_LOGO, min(w, h) / 3)
        for (size in MIN_LOGO..maxSize) {
            val t = AlphaTemplate.of(size)
            val stride = if (size >= 40) 2 else 1
            for (ratio in MARGIN_RATIOS) {
                val margin = (size * ratio).roundToInt()
                val x0 = w - margin - size
                val y0 = h - margin - size
                if (x0 < 0 || y0 < 0) continue
                var local: Detection? = null
                for (y in max(0, y0 - 2)..min(h - size, y0 + 2)) {
                    for (x in max(0, x0 - 2)..min(w - size, x0 + 2)) {
                        val score = ncc(gray, w, x, y, t, stride)
                        if (local == null || score > local.score) local = Detection(x, y, size, score)
                    }
                }
                local?.let { keepTop(top, it.copy(match = Detection.Match.RESIZED)) }
            }
        }

        for (size in NATIVE_SIZES) {
            if (size > w || size > h) continue
            val t = AlphaTemplate.of(size)
            val reach = min(CROP_REACH * size / 48, min(w, h) / 2)
            var y = max(0, h - size - reach)
            while (y <= h - size) {
                var x = max(0, w - size - reach)
                while (x <= w - size) {
                    val score = ncc(gray, w, x, y, t, 2)
                    if (score > 0.15f) keepTop(top, Detection(x, y, size, score, match = Detection.Match.CROPPED))
                    x += 2
                }
                y += 2
            }
        }

        val passing = ArrayList<Detection>()
        for (c in top) {
            if (c.score < searchMinScore) continue
            for (cand in refineTop(gray, w, h, c.x, c.y, c.size, posRadius = 2, sizeRadius = 1)) {
                // A cropped candidate that settled at a scaled size is really a resized copy.
                val match = if (c.match == Detection.Match.CROPPED && cand.size !in NATIVE_SIZES) {
                    Detection.Match.RESIZED
                } else c.match
                val fitted = fit(gray, w, cand.copy(match = match))
                if (fitted.gain < MIN_GAIN || fitted.energyRatio >= searchMaxRatio) continue
                passing.add(fitted)
            }
        }
        // Stable: among equal fits the first found stays first, as before.
        return passing.sortedBy { it.energyRatio }
    }

    private fun keepTop(top: ArrayList<Detection>, d: Detection) {
        // Merge with an overlapping candidate instead of keeping near-duplicates.
        val i = top.indexOfFirst { overlaps(it, d) }
        if (i >= 0) {
            if (top[i].score < d.score) top[i] = d
            return
        }
        if (top.size < TOP_K) {
            top.add(d)
        } else {
            val worst = top.indices.minBy { top[it].score }
            if (top[worst].score < d.score) top[worst] = d
        }
    }

    private fun overlaps(a: Detection, b: Detection): Boolean {
        val ix = min(a.x + a.size, b.x + b.size) - max(a.x, b.x)
        val iy = min(a.y + a.size, b.y + b.size) - max(a.y, b.y)
        return ix > 0 && iy > 0 && ix * iy > 0.3f * min(a.size * a.size, b.size * b.size)
    }

    /** Exhaustive local search around a candidate at stride 1. */
    private fun refine(
        gray: FloatArray, w: Int, h: Int, x0: Int, y0: Int, size0: Int, posRadius: Int, sizeRadius: Int,
    ): Detection? {
        var best: Detection? = null
        for (size in (size0 - sizeRadius)..(size0 + sizeRadius)) {
            if (size < 8 || size > w || size > h) continue
            val t = AlphaTemplate.of(size)
            for (y in max(0, y0 - posRadius)..min(h - size, y0 + posRadius)) {
                for (x in max(0, x0 - posRadius)..min(w - size, x0 + posRadius)) {
                    val score = ncc(gray, w, x, y, t, 1)
                    if (best == null || score > best.score) best = Detection(x, y, size, score)
                }
            }
        }
        return best
    }

    private fun refineTop(
        gray: FloatArray, w: Int, h: Int, x0: Int, y0: Int, size0: Int, posRadius: Int, sizeRadius: Int,
    ): List<Detection> {
        val perSize = ArrayList<Detection>()
        for (size in (size0 - sizeRadius)..(size0 + sizeRadius)) {
            refine(gray, w, h, x0, y0, size, posRadius, 0)?.let(perSize::add)
        }
        return perSize
    }

    companion object {
        /** Logo layouts seen in untouched Gemini downloads: (logo size, right/bottom margin). */
        private val KNOWN_LAYOUTS = listOf(
            Layout(48, 32), Layout(96, 64), Layout(96, 192), Layout(48, 96),
            Layout(36, 96), Layout(48, 89), Layout(46, 32),
            // Video frames (1080p and 720p).
            Layout(72, 108), Layout(72, 144), Layout(48, 72),
        )
        /** A known-layout fit this good is accepted without running the slower search. */
        private const val CONFIDENT_RATIO = 0.5f
        private const val MIN_GAIN = 0.15f
        private const val MIN_LOGO = 16
        private const val MAX_LOGO = 260
        /** Right/bottom margin divided by logo size for each known layout. */
        private val MARGIN_RATIOS = floatArrayOf(2f / 3f, 2f, 89f / 48f, 82f / 42f, 1.5f)
        /** Logo sizes of untouched downloads, scanned when an image was only cropped. */
        private val NATIVE_SIZES = intArrayOf(48, 96)
        /** How far from the corner (px, for a 48 px logo) a cropped logo may sit. */
        private const val CROP_REACH = 200
        private const val TOP_K = 24
        /** Places offered to the person when the first guess is wrong. */
        const val MAX_CANDIDATES = 4

        internal fun ncc(gray: FloatArray, w: Int, x: Int, y: Int, t: AlphaTemplate, stride: Int): Float {
            val size = t.size
            val tc = t.centred
            var st = 0.0; var sp = 0.0; var stt = 0.0; var spp = 0.0; var stp = 0.0
            var n = 0
            var ty = 0
            while (ty < size) {
                val row = (y + ty) * w + x
                val trow = ty * size
                var tx = 0
                while (tx < size) {
                    val a = tc[trow + tx].toDouble()
                    val p = gray[row + tx].toDouble()
                    st += a; sp += p; stt += a * a; spp += p * p; stp += a * p
                    n++
                    tx += stride
                }
                ty += stride
            }
            val cov = stp - st * sp / n
            val vt = stt - st * st / n
            val vp = spp - sp * sp / n
            if (vt <= 1e-9 || vp <= 1e-3) return 0f
            return (cov / sqrt(vt * vp)).toFloat()
        }
    }
}

