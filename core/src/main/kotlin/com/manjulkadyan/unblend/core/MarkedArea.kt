package com.manjulkadyan.unblend.core

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** A place in upright image or frame pixels. */
data class MarkPoint(val x: Float, val y: Float)

/** One thing a person drew over a mark, in image pixels. Shapes apply in order. */
sealed interface MarkShape {
    /** Two opposite corners, in any order. */
    data class Box(val a: MarkPoint, val b: MarkPoint) : MarkShape

    /** A finger stroke, or a dab when there is one point. [erase] takes away from what was drawn before it. */
    data class Stroke(val points: List<MarkPoint>, val radius: Float, val erase: Boolean = false) : MarkShape
}

/**
 * The pixels a person marked by hand. [mask] covers [region], row by row, in upright frame
 * pixels, and [region] is the smallest rectangle that holds every marked pixel.
 *
 * On a video the area was drawn on the frame at [frameTimeUs]. It stays in place unless the
 * effect that fills it is told to move it.
 */
class MarkedArea(val region: Region, val mask: BooleanArray, val frameTimeUs: Long = 0) {
    init {
        require(region.width > 0 && region.height > 0) { "Nothing is marked" }
        require(mask.size == region.width * region.height) { "Mask does not match region" }
    }

    val count: Int = mask.count { it }

    /** True when (x, y), in frame pixels, is marked. */
    fun contains(x: Int, y: Int): Boolean =
        x >= region.x && y >= region.y && x < region.right && y < region.bottom &&
            mask[(y - region.y) * region.width + x - region.x]

    /** Both areas together. Keeps this area's [frameTimeUs]. */
    operator fun plus(other: MarkedArea): MarkedArea {
        val x0 = min(region.x, other.region.x); val y0 = min(region.y, other.region.y)
        val w = max(region.right, other.region.right) - x0
        val h = max(region.bottom, other.region.bottom) - y0
        val both = BooleanArray(w * h) { i ->
            val x = x0 + i % w; val y = y0 + i / w
            contains(x, y) || other.contains(x, y)
        }
        return MarkedArea(Region(x0, y0, w, h), both, frameTimeUs)
    }

    /** The mask over a whole [width] x [height] frame. */
    fun fullMask(width: Int, height: Int): BooleanArray {
        val full = BooleanArray(width * height)
        for (y in max(0, region.y) until min(height, region.bottom)) {
            for (x in max(0, region.x) until min(width, region.right)) {
                full[y * width + x] = mask[(y - region.y) * region.width + x - region.x]
            }
        }
        return full
    }

    /**
     * Distance in pixels from each pixel of [region] to the nearest pixel that is not marked.
     * It is 0 where nothing is marked. Everything outside [region] counts as not marked.
     */
    fun distances(): FloatArray {
        val w = region.width + 2
        val h = region.height + 2
        val far = (w + h).toFloat() * (w + h)
        val d = FloatArray(w * h) { i ->
            val x = i % w - 1; val y = i / w - 1
            val on = x in 0 until region.width && y in 0 until region.height && mask[y * region.width + x]
            if (on) far else 0f
        }
        // Squared distances, one axis at a time (Felzenszwalb and Huttenlocher).
        val n = max(w, h)
        val line = FloatArray(n)
        val v = IntArray(n)
        val z = FloatArray(n + 1)
        for (x in 0 until w) squaredDistances(d, x, w, h, line, v, z)
        for (y in 0 until h) squaredDistances(d, y * w, 1, w, line, v, z)
        return FloatArray(mask.size) { i ->
            sqrt(d[(i / region.width + 1) * w + i % region.width + 1])
        }
    }

    private fun squaredDistances(d: FloatArray, start: Int, step: Int, n: Int, f: FloatArray, v: IntArray, z: FloatArray) {
        for (i in 0 until n) f[i] = d[start + i * step]
        var k = 0
        v[0] = 0
        z[0] = Float.NEGATIVE_INFINITY
        z[1] = Float.POSITIVE_INFINITY
        for (q in 1 until n) {
            var s = crossing(f, q, v[k])
            while (s <= z[k]) {
                k--
                s = crossing(f, q, v[k])
            }
            k++
            v[k] = q
            z[k] = s
            z[k + 1] = Float.POSITIVE_INFINITY
        }
        k = 0
        for (q in 0 until n) {
            while (z[k + 1] < q) k++
            val o = q - v[k]
            d[start + q * step] = o * o + f[v[k]]
        }
    }

    private fun crossing(f: FloatArray, q: Int, p: Int): Float =
        ((f[q] + q.toFloat() * q) - (f[p] + p.toFloat() * p)) / (2f * (q - p))

    companion object {
        /** Draws [shapes] in order onto a [width] x [height] frame. Null when nothing stays marked. */
        fun of(shapes: List<MarkShape>, width: Int, height: Int, frameTimeUs: Long = 0): MarkedArea? {
            val full = BooleanArray(width * height)
            for (s in shapes) when (s) {
                is MarkShape.Box -> box(full, width, height, s)
                is MarkShape.Stroke -> stroke(full, width, height, s)
            }
            return of(full, width, height, frameTimeUs)
        }

        /** Crops a whole-frame mask to what is marked. Null when nothing is. */
        fun of(full: BooleanArray, width: Int, height: Int, frameTimeUs: Long = 0): MarkedArea? {
            require(full.size == width * height) { "Mask does not match frame" }
            var x0 = width; var y0 = height; var x1 = -1; var y1 = -1
            for (y in 0 until height) for (x in 0 until width) if (full[y * width + x]) {
                x0 = min(x0, x); x1 = max(x1, x); y0 = min(y0, y); y1 = max(y1, y)
            }
            if (x1 < 0) return null
            val r = Region(x0, y0, x1 - x0 + 1, y1 - y0 + 1)
            val mask = BooleanArray(r.width * r.height) { full[(y0 + it / r.width) * width + x0 + it % r.width] }
            return MarkedArea(r, mask, frameTimeUs)
        }

        private fun box(full: BooleanArray, w: Int, h: Int, s: MarkShape.Box) {
            val x0 = floor(min(s.a.x, s.b.x)).toInt().coerceIn(0, w)
            val x1 = ceil(max(s.a.x, s.b.x)).toInt().coerceIn(0, w)
            val y0 = floor(min(s.a.y, s.b.y)).toInt().coerceIn(0, h)
            val y1 = ceil(max(s.a.y, s.b.y)).toInt().coerceIn(0, h)
            for (y in y0 until y1) full.fill(true, y * w + x0, y * w + x1)
        }

        private fun stroke(full: BooleanArray, w: Int, h: Int, s: MarkShape.Stroke) {
            var prev = s.points.firstOrNull() ?: return
            dab(full, w, h, prev.x, prev.y, s.radius, !s.erase)
            for (p in s.points.drop(1)) {
                val steps = max(1, ceil(hypot(p.x - prev.x, p.y - prev.y) / max(1f, s.radius / 2f)).toInt())
                for (i in 1..steps) {
                    val t = i.toFloat() / steps
                    dab(full, w, h, prev.x + (p.x - prev.x) * t, prev.y + (p.y - prev.y) * t, s.radius, !s.erase)
                }
                prev = p
            }
        }

        private fun dab(full: BooleanArray, w: Int, h: Int, cx: Float, cy: Float, r: Float, on: Boolean) {
            for (y in max(0, (cy - r).toInt())..min(h - 1, (cy + r).toInt())) {
                for (x in max(0, (cx - r).toInt())..min(w - 1, (cx + r).toInt())) {
                    val dx = x + 0.5f - cx
                    val dy = y + 0.5f - cy
                    if (dx * dx + dy * dy <= r * r) full[y * w + x] = on
                }
            }
        }
    }
}
