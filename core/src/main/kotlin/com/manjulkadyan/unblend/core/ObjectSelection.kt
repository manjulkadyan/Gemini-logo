package com.manjulkadyan.unblend.core

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** One selected object: [mask] covers [region], row by row. */
class ObjectSelection(val region: Region, val mask: BooleanArray) {
    val pixels: Int = mask.count { it }

    fun contains(x: Int, y: Int): Boolean =
        x >= region.x && y >= region.y && x < region.right && y < region.bottom &&
            mask[(y - region.y) * region.width + x - region.x]

    /** Marks this object's pixels in [target], a mask of the whole image. */
    fun paintInto(target: BooleanArray, imageWidth: Int) {
        for (y in 0 until region.height) for (x in 0 until region.width) {
            if (mask[y * region.width + x]) target[(region.y + y) * imageWidth + region.x + x] = true
        }
    }

    /**
     * The same area with a wider edge, inside the image. The outline runs along the object's soft
     * edge, and a fill draws the object back from whatever is left of that edge.
     */
    fun widened(imageWidth: Int, imageHeight: Int): ObjectSelection {
        val by = max(MIN_EDGE, (max(imageWidth, imageHeight) * EDGE_SHARE).toInt())
        val x0 = max(0, region.x - by); val y0 = max(0, region.y - by)
        val r = Region(x0, y0, min(imageWidth, region.right + by) - x0, min(imageHeight, region.bottom + by) - y0)
        val rows = BooleanArray(r.width * r.height)
        for (y in 0 until r.height) spread(by, r.width, { contains(r.x + it, r.y + y) }) { rows[y * r.width + it] = true }
        val out = BooleanArray(rows.size)
        for (x in 0 until r.width) spread(by, r.height, { rows[it * r.width + x] }) { out[it * r.width + x] = true }
        return ObjectSelection(r, out)
    }

    /** Overlap with [other]: 0 when they do not touch, 1 when they are the same. */
    fun overlap(other: ObjectSelection): Float {
        var both = 0
        for (y in max(region.y, other.region.y) until min(region.bottom, other.region.bottom)) {
            for (x in max(region.x, other.region.x) until min(region.right, other.region.right)) {
                if (contains(x, y) && other.contains(x, y)) both++
            }
        }
        return both.toFloat() / max(1, pixels + other.pixels - both)
    }

    /** Calls [set] for every index within [by] of one where [on] is true, in one pass each way. */
    private inline fun spread(by: Int, n: Int, on: (Int) -> Boolean, set: (Int) -> Unit) {
        val hits = BooleanArray(n) { on(it) }
        var last = -by - 1
        for (i in 0 until n) { if (hits[i]) last = i; if (i - last <= by) set(i) }
        last = n + by
        for (i in n - 1 downTo 0) { if (hits[i]) last = i; if (last - i <= by) set(i) }
    }

    private companion object {
        /** Width of the extra edge, as a share of the image's longest side. */
        const val EDGE_SHARE = 0.008f
        const val MIN_EDGE = 4
    }
}

/**
 * Scales [view] to a square of [side] pixels, averaging when it shrinks and blending when it
 * grows. [put] gets each output index with its red, green and blue, 0 to 255.
 */
internal inline fun RgbImage.scaled(view: Region, side: Int, put: (Int, Float, Float, Float) -> Unit) {
    val sx = view.width.toFloat() / side
    val sy = view.height.toFloat() / side
    val rx = max(1f, sx)
    val ry = max(1f, sy)
    for (y in 0 until side) {
        val cy = view.y + (y + 0.5f) * sy - 0.5f
        val y0 = max(view.y, ceil(cy - ry).toInt()); val y1 = min(view.bottom - 1, floor(cy + ry).toInt())
        for (x in 0 until side) {
            val cx = view.x + (x + 0.5f) * sx - 0.5f
            val x0 = max(view.x, ceil(cx - rx).toInt()); val x1 = min(view.right - 1, floor(cx + rx).toInt())
            var r = 0f; var g = 0f; var b = 0f; var sum = 0f
            for (py in y0..y1) {
                val wy = 1f - abs(py - cy) / ry
                for (px in x0..x1) {
                    val w = wy * (1f - abs(px - cx) / rx)
                    if (w <= 0f) continue
                    val c = pixels[py * width + px]
                    r += w * ((c shr 16) and 0xFF); g += w * ((c shr 8) and 0xFF); b += w * (c and 0xFF)
                    sum += w
                }
            }
            if (sum > 0f) put(y * side + x, r / sum, g / sum, b / sum) else put(y * side + x, 0f, 0f, 0f)
        }
    }
}

/**
 * Scales a [side] x [side] plane of model output, starting at [offset] in [p], back to [view] and
 * keeps what is above [cut]. Null when nothing is.
 */
internal fun selectionFrom(p: FloatArray, side: Int, view: Region, cut: Float, offset: Int = 0): ObjectSelection? {
    val full = BooleanArray(view.width * view.height)
    var minX = view.width; var minY = view.height; var maxX = -1; var maxY = -1
    for (y in 0 until view.height) {
        val fy = ((y + 0.5f) * side / view.height - 0.5f).coerceIn(0f, side - 1f)
        val y0 = fy.toInt(); val y1 = min(side - 1, y0 + 1); val ty = fy - y0
        for (x in 0 until view.width) {
            val fx = ((x + 0.5f) * side / view.width - 0.5f).coerceIn(0f, side - 1f)
            val x0 = fx.toInt(); val x1 = min(side - 1, x0 + 1); val tx = fx - x0
            val top = p[offset + y0 * side + x0] * (1 - tx) + p[offset + y0 * side + x1] * tx
            val low = p[offset + y1 * side + x0] * (1 - tx) + p[offset + y1 * side + x1] * tx
            if (top * (1 - ty) + low * ty > cut) {
                full[y * view.width + x] = true
                minX = min(minX, x); maxX = max(maxX, x); minY = min(minY, y); maxY = max(maxY, y)
            }
        }
    }
    if (maxX < 0) return null
    val r = Region(minX, minY, maxX - minX + 1, maxY - minY + 1)
    val mask = BooleanArray(r.width * r.height) { full[(r.y + it / r.width) * view.width + r.x + it % r.width] }
    return ObjectSelection(Region(view.x + r.x, view.y + r.y, r.width, r.height), mask)
}
