package com.manjulkadyan.unblend.core

import kotlin.math.max
import kotlin.math.min

/**
 * Fills masked pixels from their surroundings with a coarse-to-fine diffusion
 * (a membrane fill on an image pyramid). Fast enough for brush strokes on a phone
 * and fully offline. Best on small areas such as logos, text and specks.
 */
object Inpainter : MaskFiller {

    /** Areas that fit together in a square of this side are filled in one crop. */
    private const val AREA_ROOM = 256

    override fun fill(image: RgbImage, mask: BooleanArray) {
        require(mask.size == image.pixels.size) { "Mask does not match image" }
        val w = image.width
        val h = image.height
        // One crop per separate area, so marks in two corners do not need the whole photo as floats.
        for (area in MaskAreas.find(mask, w, h, AREA_ROOM)) fillArea(image, mask, area)
    }

    /** Works only on [area] plus a ring of known context. Masked pixels of other areas stay unknown. */
    private fun fillArea(image: RgbImage, mask: BooleanArray, area: Region) {
        val w = image.width
        val h = image.height
        val minX = area.x; val minY = area.y; val maxX = area.right - 1; val maxY = area.bottom - 1
        val pad = max(8, max(maxX - minX, maxY - minY) / 2)
        val x0 = max(0, minX - pad); val y0 = max(0, minY - pad)
        val x1 = min(w - 1, maxX + pad); val y1 = min(h - 1, maxY + pad)
        val rw = x1 - x0 + 1
        val rh = y1 - y0 + 1
        val r = FloatArray(rw * rh); val g = FloatArray(rw * rh); val b = FloatArray(rw * rh)
        val m = BooleanArray(rw * rh)
        for (y in 0 until rh) for (x in 0 until rw) {
            val p = image.pixels[(y + y0) * w + x + x0]
            val i = y * rw + x
            r[i] = ((p shr 16) and 0xFF).toFloat()
            g[i] = ((p shr 8) and 0xFF).toFloat()
            b[i] = (p and 0xFF).toFloat()
            m[i] = mask[(y + y0) * w + x + x0]
        }
        if (m.all { it }) return

        diffuse(arrayOf(r, g, b), m, rw, rh)

        for (y in 0 until rh) for (x in 0 until rw) {
            val i = y * rw + x
            if (!m[i]) continue
            val idx = (y + y0) * w + x + x0
            val a = (image.pixels[idx] ushr 24) and 0xFF
            image.pixels[idx] = RgbImage.argb(a, RgbImage.clamp255(r[i]), RgbImage.clamp255(g[i]), RgbImage.clamp255(b[i]))
        }
    }

    /** Spreads the known values of each channel smoothly into the cells where [mask] is true. */
    internal fun diffuse(ch: Array<FloatArray>, mask: BooleanArray, w: Int, h: Int) {
        if (mask.none { it }) return
        if (w <= 4 || h <= 4) {
            seedWithMean(ch, mask)
            relax(ch, mask, w, h, 200)
            return
        }
        val sw = (w + 1) / 2
        val sh = (h + 1) / 2
        val child = Array(ch.size) { FloatArray(sw * sh) }
        val childMask = BooleanArray(sw * sh)
        for (y in 0 until sh) for (x in 0 until sw) {
            var n = 0
            val sums = FloatArray(ch.size)
            for (dy in 0..1) for (dx in 0..1) {
                val px = 2 * x + dx; val py = 2 * y + dy
                if (px >= w || py >= h) continue
                val i = py * w + px
                if (mask[i]) continue
                n++
                for (c in ch.indices) sums[c] += ch[c][i]
            }
            val ci = y * sw + x
            if (n == 0) childMask[ci] = true
            else for (c in ch.indices) child[c][ci] = sums[c] / n
        }
        if (childMask.all { it }) {
            seedWithMean(ch, mask)
        } else {
            diffuse(child, childMask, sw, sh)
            for (y in 0 until h) for (x in 0 until w) {
                val i = y * w + x
                if (!mask[i]) continue
                val ci = min(y / 2, sh - 1) * sw + min(x / 2, sw - 1)
                for (c in ch.indices) ch[c][i] = child[c][ci]
            }
        }
        relax(ch, mask, w, h, 24)
    }

    private fun seedWithMean(ch: Array<FloatArray>, mask: BooleanArray) {
        for (c in ch.indices) {
            var sum = 0.0; var n = 0
            for (i in mask.indices) if (!mask[i]) { sum += ch[c][i]; n++ }
            val mean = if (n > 0) (sum / n).toFloat() else 128f
            for (i in mask.indices) if (mask[i]) ch[c][i] = mean
        }
    }

    /** Gauss-Seidel smoothing of the masked pixels only; known pixels act as boundary. */
    private fun relax(ch: Array<FloatArray>, mask: BooleanArray, w: Int, h: Int, iterations: Int) {
        repeat(iterations) {
            for (y in 0 until h) for (x in 0 until w) {
                val i = y * w + x
                if (!mask[i]) continue
                for (c in ch.indices) {
                    val a = ch[c]
                    var sum = 0f; var n = 0
                    if (x > 0) { sum += a[i - 1]; n++ }
                    if (x < w - 1) { sum += a[i + 1]; n++ }
                    if (y > 0) { sum += a[i - w]; n++ }
                    if (y < h - 1) { sum += a[i + w]; n++ }
                    if (n > 0) a[i] = sum / n
                }
            }
        }
    }
}
