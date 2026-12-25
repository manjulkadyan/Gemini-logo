package com.manjulkadyan.unblend.core

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** An upright ellipse in image pixels: centre and half width and height. */
data class Oval(val cx: Float, val cy: Float, val rx: Float, val ry: Float) {

    fun contains(x: Float, y: Float): Boolean = distance(x, y) <= 1f

    /** 0 at the centre, 1 on the outline. */
    internal fun distance(x: Float, y: Float): Float {
        val dx = (x - cx) / rx
        val dy = (y - cy) / ry
        return sqrt(dx * dx + dy * dy)
    }

    /** The pixels the oval covers in a [w] x [h] image, or null when it lies outside. */
    fun bounds(w: Int, h: Int, grow: Float = 1f): Region? {
        val x0 = floor(cx - rx * grow).toInt().coerceIn(0, w)
        val y0 = floor(cy - ry * grow).toInt().coerceIn(0, h)
        val x1 = ceil(cx + rx * grow).toInt().coerceIn(0, w)
        val y1 = ceil(cy + ry * grow).toInt().coerceIn(0, h)
        return if (x1 <= x0 || y1 <= y0) null else Region(x0, y0, x1 - x0, y1 - y0)
    }

    companion object {
        /**
         * The oval for a detected face box. Boxes end at the brows and the chin, and an oval cuts
         * the corners off its box, so it is grown to take in the hairline, the jaw and the ears.
         */
        fun aroundFace(box: Region): Oval = Oval(
            cx = box.x + box.width / 2f,
            cy = box.y + box.height * 0.46f,
            rx = box.width * 0.64f,
            ry = box.height * 0.72f,
        )
    }
}

/** [regions] holds the area of each blurred oval, clipped to the image. */
class Blurred(val image: RgbImage, val regions: List<Region>)

/**
 * Blurs ovals so strongly that features are gone, not just softened. The strength follows the
 * size of each oval, so a face is equally unreadable in a small and in a large photo.
 */
object FaceBlur {

    fun blur(source: RgbImage, ovals: List<Oval>): Blurred {
        val out = source.copy()
        // One after the other on the same image, so where two ovals meet nothing sharp comes back.
        return Blurred(out, ovals.mapNotNull { blurOval(out, it) })
    }

    private fun blurOval(image: RgbImage, oval: Oval): Region? {
        val w = image.width
        val h = image.height
        val touched = oval.bounds(w, h, 1f + FEATHER) ?: return null
        val radius = max(2f, min(oval.rx, oval.ry) * STRENGTH)

        // A wide blur holds no fine detail, so it is worked out on a small copy and scaled back up.
        val step = max(1, (radius / SMALL_RADIUS).toInt())
        val r = max(1, (radius / step).roundToInt())
        val margin = 3 * r * step
        val x0 = max(0, touched.x - margin)
        val y0 = max(0, touched.y - margin)
        val sw = (min(w, touched.right + margin) - x0 + step - 1) / step
        val sh = (min(h, touched.bottom + margin) - y0 + step - 1) / step
        val small = shrink(image, x0, y0, sw, sh, step)
        for (channel in small) repeat(PASSES) { boxBlur(channel, sw, sh, r) }

        for (y in touched.y until touched.bottom) {
            val fy = ((y - y0 + 0.5f) / step - 0.5f).coerceIn(0f, sh - 1f)
            val ty = min(fy.toInt(), max(0, sh - 2))
            val wy = fy - ty
            val below = if (sh > 1) sw else 0
            for (x in touched.x until touched.right) {
                val d = oval.distance(x + 0.5f, y + 0.5f)
                if (d >= 1f + FEATHER) continue
                val mix = if (d <= 1f) 1f else 1f - (d - 1f) / FEATHER
                val fx = ((x - x0 + 0.5f) / step - 0.5f).coerceIn(0f, sw - 1f)
                val tx = min(fx.toInt(), max(0, sw - 2))
                val wx = fx - tx
                val right = if (sw > 1) 1 else 0
                val i = ty * sw + tx
                fun sample(c: FloatArray): Float {
                    val top = c[i] + (c[i + right] - c[i]) * wx
                    val bottom = c[i + below] + (c[i + below + right] - c[i + below]) * wx
                    return top + (bottom - top) * wy
                }
                val at = y * w + x
                val p = image.pixels[at]
                fun blend(old: Int, c: FloatArray) = RgbImage.clamp255(old + (sample(c) - old) * mix)
                image.pixels[at] = RgbImage.argb(
                    p ushr 24,
                    blend((p shr 16) and 0xFF, small[0]),
                    blend((p shr 8) and 0xFF, small[1]),
                    blend(p and 0xFF, small[2]),
                )
            }
        }
        return oval.bounds(w, h) ?: touched
    }

    /** Red, green and blue of the area at [x0], [y0], each value the mean of [step] x [step] pixels. */
    private fun shrink(image: RgbImage, x0: Int, y0: Int, sw: Int, sh: Int, step: Int): Array<FloatArray> {
        val out = Array(3) { FloatArray(sw * sh) }
        for (sy in 0 until sh) for (sx in 0 until sw) {
            var r = 0; var g = 0; var b = 0; var n = 0
            for (y in y0 + sy * step until min(image.height, y0 + (sy + 1) * step)) {
                for (x in x0 + sx * step until min(image.width, x0 + (sx + 1) * step)) {
                    val p = image.pixels[y * image.width + x]
                    r += (p shr 16) and 0xFF; g += (p shr 8) and 0xFF; b += p and 0xFF
                    n++
                }
            }
            val i = sy * sw + sx
            out[0][i] = r.toFloat() / n; out[1][i] = g.toFloat() / n; out[2][i] = b.toFloat() / n
        }
        return out
    }

    /** One box blur across and one down. Edges repeat the last pixel. */
    private fun boxBlur(c: FloatArray, w: Int, h: Int, r: Int) {
        val line = FloatArray(max(w, h))
        for (y in 0 until h) blurLine(c, y * w, 1, w, r, line)
        for (x in 0 until w) blurLine(c, x, w, h, r, line)
    }

    private fun blurLine(c: FloatArray, start: Int, stride: Int, n: Int, r: Int, line: FloatArray) {
        for (i in 0 until n) line[i] = c[start + i * stride]
        var sum = 0f
        for (i in -r..r) sum += line[i.coerceIn(0, n - 1)]
        val size = 2 * r + 1
        for (i in 0 until n) {
            c[start + i * stride] = sum / size
            sum += line[min(n - 1, i + r + 1)] - line[max(0, i - r)]
        }
    }

    /** Box radius as a share of the oval's shorter half side. */
    private const val STRENGTH = 0.32f
    /** Width of the soft edge outside the oval, as a share of its half sides. */
    private const val FEATHER = 0.12f
    private const val SMALL_RADIUS = 6f
    /** Three box blurs come close to a Gaussian. */
    private const val PASSES = 3
}
