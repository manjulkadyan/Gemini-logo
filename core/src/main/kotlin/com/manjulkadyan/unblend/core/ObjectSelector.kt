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
}

/**
 * A segmentation network. Input: [ObjectSelector.SIDE] squared pixels of R, G, B and tap
 * hint, each 0..1. Output: for every pixel, how likely it belongs to the tapped object, 0..1.
 */
fun interface TapModel {
    fun run(input: FloatArray): FloatArray
}

/**
 * Turns a tap into the outline of the object under it. The model sees a small picture, so
 * a small object is looked at twice: once in the whole image, then zoomed in.
 */
class ObjectSelector(private val model: TapModel) {

    /** The object at ([tapX], [tapY]) in image pixels, or null when no clear object is there. */
    fun select(image: RgbImage, tapX: Float, tapY: Float): ObjectSelection? {
        if (tapX < 0 || tapY < 0 || tapX >= image.width || tapY >= image.height) return null
        val whole = Region(0, 0, image.width, image.height)
        val first = look(image, whole, tapX, tapY) ?: return null
        val zoom = zoomOn(first.region, image)
        val found = (if (zoom != null) look(image, zoom, tapX, tapY) else null) ?: first
        // Nearly the whole picture is a background, and there would be nothing left to fill it from.
        if (found.pixels > MAX_SHARE * image.pixels.size) return null
        // The outline runs along the object's soft edge. Take that edge too, or a halo stays behind.
        val modelPixel = max((zoom ?: whole).width, (zoom ?: whole).height).toFloat() / SIDE
        return grow(found, max(MIN_GROW, ceil(GROW * modelPixel).toInt()), image.width, image.height)
    }

    /** A square around [r] with room on each side, or null when it would not zoom in enough to help. */
    private fun zoomOn(r: Region, image: RgbImage): Region? {
        val side = max(MIN_ZOOM_SIDE, (max(r.width, r.height) * ZOOM_MARGIN).toInt())
        if (side >= ZOOM_WORTH * max(image.width, image.height)) return null
        val w = min(side, image.width)
        val h = min(side, image.height)
        val x = (r.x + r.width / 2 - w / 2).coerceIn(0, image.width - w)
        val y = (r.y + r.height / 2 - h / 2).coerceIn(0, image.height - h)
        return Region(x, y, w, h)
    }

    private fun look(image: RgbImage, view: Region, tapX: Float, tapY: Float): ObjectSelection? {
        val hx = (tapX - view.x) * SIDE / view.width
        val hy = (tapY - view.y) * SIDE / view.height
        val p = model.run(input(image, view, hx, hy))
        check(p.size == SIDE * SIDE) { "Unexpected model output" }
        val part = partAt(p, hx.toInt(), hy.toInt()) ?: return null
        // Other objects the model lit up are dropped. The tapped one keeps its soft edge.
        for (i in p.indices) if (p[i] > 0.5f && !part[i]) p[i] = 0f
        return enlarge(p, view)
    }

    /** Scales [view] to the model's square and adds the tap hint. */
    private fun input(image: RgbImage, view: Region, hx: Float, hy: Float): FloatArray {
        val out = FloatArray(SIDE * SIDE * 4)
        val sx = view.width.toFloat() / SIDE
        val sy = view.height.toFloat() / SIDE
        for (y in 0 until SIDE) {
            // Averages every source pixel under the output pixel, or blends neighbours when enlarging.
            val cy = view.y + (y + 0.5f) * sy - 0.5f
            val ry = max(1f, sy)
            val y0 = max(view.y, ceil(cy - ry).toInt()); val y1 = min(view.bottom - 1, floor(cy + ry).toInt())
            for (x in 0 until SIDE) {
                val cx = view.x + (x + 0.5f) * sx - 0.5f
                val rx = max(1f, sx)
                val x0 = max(view.x, ceil(cx - rx).toInt()); val x1 = min(view.right - 1, floor(cx + rx).toInt())
                var r = 0f; var g = 0f; var b = 0f; var sum = 0f
                for (py in y0..y1) {
                    val wy = 1f - abs(py - cy) / ry
                    for (px in x0..x1) {
                        val w = wy * (1f - abs(px - cx) / rx)
                        if (w <= 0f) continue
                        val c = image.pixels[py * image.width + px]
                        r += w * ((c shr 16) and 0xFF); g += w * ((c shr 8) and 0xFF); b += w * (c and 0xFF)
                        sum += w
                    }
                }
                val o = (y * SIDE + x) * 4
                if (sum > 0f) {
                    out[o] = r / sum / 255f; out[o + 1] = g / sum / 255f; out[o + 2] = b / sum / 255f
                }
                val dx = x - hx; val dy = y - hy
                if (dx * dx + dy * dy <= HINT_RADIUS * HINT_RADIUS) out[o + 3] = 1f
            }
        }
        return out
    }

    /** The connected part of [p] that holds the tap or, for a finger just off target, the nearest one. */
    private fun partAt(p: FloatArray, tx: Int, ty: Int): BooleanArray? {
        var start = -1
        var best = Int.MAX_VALUE
        for (y in max(0, ty - REACH)..min(SIDE - 1, ty + REACH)) for (x in max(0, tx - REACH)..min(SIDE - 1, tx + REACH)) {
            val d = (x - tx) * (x - tx) + (y - ty) * (y - ty)
            if (d < best && p[y * SIDE + x] > 0.5f) { best = d; start = y * SIDE + x }
        }
        if (start < 0) return null
        val part = BooleanArray(p.size)
        val queue = IntArray(p.size)
        var head = 0; var tail = 0
        fun visit(i: Int) {
            if (!part[i] && p[i] > 0.5f) { part[i] = true; queue[tail++] = i }
        }
        visit(start)
        while (head < tail) {
            val i = queue[head++]
            val x = i % SIDE
            if (x > 0) visit(i - 1)
            if (x < SIDE - 1) visit(i + 1)
            if (i >= SIDE) visit(i - SIDE)
            if (i < p.size - SIDE) visit(i + SIDE)
        }
        return if (tail >= MIN_PART) part else null
    }

    /** Scales the model's answer back to image pixels, smoothly, and keeps what is above one half. */
    private fun enlarge(p: FloatArray, view: Region): ObjectSelection? {
        val full = BooleanArray(view.width * view.height)
        var minX = view.width; var minY = view.height; var maxX = -1; var maxY = -1
        for (y in 0 until view.height) {
            val fy = ((y + 0.5f) * SIDE / view.height - 0.5f).coerceIn(0f, SIDE - 1f)
            val y0 = fy.toInt(); val y1 = min(SIDE - 1, y0 + 1); val ty = fy - y0
            for (x in 0 until view.width) {
                val fx = ((x + 0.5f) * SIDE / view.width - 0.5f).coerceIn(0f, SIDE - 1f)
                val x0 = fx.toInt(); val x1 = min(SIDE - 1, x0 + 1); val tx = fx - x0
                val top = p[y0 * SIDE + x0] * (1 - tx) + p[y0 * SIDE + x1] * tx
                val low = p[y1 * SIDE + x0] * (1 - tx) + p[y1 * SIDE + x1] * tx
                if (top * (1 - ty) + low * ty > 0.5f) {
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

    /** Widens the selection by [by] pixels on every side, inside the image. */
    private fun grow(s: ObjectSelection, by: Int, imageW: Int, imageH: Int): ObjectSelection {
        val x0 = max(0, s.region.x - by); val y0 = max(0, s.region.y - by)
        val r = Region(x0, y0, min(imageW, s.region.right + by) - x0, min(imageH, s.region.bottom + by) - y0)
        val rows = BooleanArray(r.width * r.height)
        for (y in 0 until r.height) spread(by, r.width, { s.contains(r.x + it, r.y + y) }) { rows[y * r.width + it] = true }
        val out = BooleanArray(rows.size)
        for (x in 0 until r.width) spread(by, r.height, { rows[it * r.width + x] }) { out[it * r.width + x] = true }
        return ObjectSelection(r, out)
    }

    /** Calls [set] for every index within [by] of one where [on] is true, in one pass each way. */
    private inline fun spread(by: Int, n: Int, on: (Int) -> Boolean, set: (Int) -> Unit) {
        val hits = BooleanArray(n) { on(it) }
        var last = -by - 1
        for (i in 0 until n) { if (hits[i]) last = i; if (i - last <= by) set(i) }
        last = n + by
        for (i in n - 1 downTo 0) { if (hits[i]) last = i; if (last - i <= by) set(i) }
    }

    companion object {
        /** Side of the model's square input and output. */
        const val SIDE = 512
        private const val HINT_RADIUS = 6f
        /** How far off an object a tap may land, in model pixels. */
        private const val REACH = 8
        /** Smaller specks than this, in model pixels, are noise. */
        private const val MIN_PART = 12
        private const val MAX_SHARE = 0.6f
        private const val ZOOM_MARGIN = 2f
        private const val ZOOM_WORTH = 0.8f
        private const val MIN_ZOOM_SIDE = 64
        private const val GROW = 1.5f
        private const val MIN_GROW = 2
    }
}
