package com.manjulkadyan.unblend.core

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * An inpainting network that works on one square picture. Kept apart from [ModelFiller] so the
 * picture handling can be tested without the network.
 */
interface FillModel {
    /** Side of the square input and output, in pixels. */
    val size: Int

    /**
     * [input] has four planes of [size] x [size]: keep - 0.5, then R, G and B in -1..1 times keep,
     * where keep is 0 in the hole and 1 elsewhere. Returns R, G and B planes in -1..1.
     */
    fun run(input: FloatArray): FloatArray
}

/**
 * Fills a mask with a [FillModel]. The model sees a small square, so the mask is covered with
 * square windows: at full resolution where the brushed area is thin (text, a logo, a wire), and
 * scaled down only where the area itself is too thick to give the model enough context.
 */
class ModelFiller(
    private val model: FillModel,
    /** Called with the share done, 0 to 1. It may throw to stop the fill. */
    private val onProgress: (Float) -> Unit = {},
) : MaskFiller {

    /** A square of the image, in image pixels. It can reach past the image on small images. */
    internal class Window(val x: Int, val y: Int, val side: Int)

    override fun fill(image: RgbImage, mask: BooleanArray) {
        require(mask.size == image.pixels.size) { "Mask does not match image" }
        val w = image.width
        val h = image.height
        // Pixels still to fill. A window treats what earlier windows filled as known, so
        // neighbouring windows continue each other.
        val left = mask.copyOf()
        val all = parts(mask, w, h).flatMap { windows(it, mask, w, h) }
        onProgress(0f)
        for ((n, win) in all.withIndex()) {
            fillWindow(image, left, win)
            onProgress((n + 1f) / all.size)
        }
        // Windows cover every masked pixel, so nothing should be left.
        if (left.any { it }) Inpainter.fill(image, left)
    }

    private fun fillWindow(image: RgbImage, left: BooleanArray, win: Window) {
        val n = model.size
        val w = image.width
        val h = image.height
        val scale = win.side.toFloat() / n
        val keep = FloatArray(n * n)
        val rgb = Array(3) { FloatArray(n * n) }
        var holes = 0
        for (ty in 0 until n) {
            val y0 = (ty * scale).toInt()
            val y1 = max(y0 + 1, min(win.side, ceil((ty + 1) * scale).toInt()))
            for (tx in 0 until n) {
                val x0 = (tx * scale).toInt()
                val x1 = max(x0 + 1, min(win.side, ceil((tx + 1) * scale).toInt()))
                var r = 0f; var g = 0f; var b = 0f
                var count = 0
                var hole = false
                for (y in y0 until y1) {
                    val row = mirror(win.y + y, h) * w
                    for (x in x0 until x1) {
                        val i = row + mirror(win.x + x, w)
                        if (left[i]) { hole = true; continue }
                        val p = image.pixels[i]
                        r += (p shr 16) and 0xFF; g += (p shr 8) and 0xFF; b += p and 0xFF
                        count++
                    }
                }
                val t = ty * n + tx
                // One masked pixel makes the whole cell a hole, so the mark never leaks in.
                if (hole || count == 0) {
                    holes++
                } else {
                    keep[t] = 1f
                    rgb[0][t] = r / count / 127.5f - 1f
                    rgb[1][t] = g / count / 127.5f - 1f
                    rgb[2][t] = b / count / 127.5f - 1f
                }
            }
        }
        if (holes == 0 || holes == n * n) return

        val input = FloatArray(4 * n * n)
        for (i in 0 until n * n) {
            input[i] = keep[i] - 0.5f
            for (c in 0 until 3) input[(c + 1) * n * n + i] = rgb[c][i]
        }
        val out = model.run(input)
        check(out.size == 3 * n * n) { "Model returned ${out.size} values" }
        // Not a number would turn into black pixels. Some GPU drivers do that to half floats.
        check(out.all { it.isFinite() }) { "Model returned a broken picture" }

        val planes = Array(3) { c -> out.copyOfRange(c * n * n, (c + 1) * n * n) }
        matchSeam(planes, rgb, keep, n)

        for (y in max(0, win.y) until min(h, win.y + win.side)) {
            val fy = ((y - win.y + 0.5f) / scale - 0.5f).coerceIn(0f, n - 1f)
            for (x in max(0, win.x) until min(w, win.x + win.side)) {
                val i = y * w + x
                if (!left[i]) continue
                val fx = ((x - win.x + 0.5f) / scale - 0.5f).coerceIn(0f, n - 1f)
                val a = (image.pixels[i] ushr 24) and 0xFF
                image.pixels[i] = RgbImage.argb(
                    a, level(planes[0], fx, fy, n), level(planes[1], fx, fy, n), level(planes[2], fx, fy, n),
                )
                left[i] = false
            }
        }
    }

    /**
     * The network redraws the known pixels slightly off in colour, and the hole with them. The
     * error is known everywhere outside the hole, so it is spread smoothly into the hole and
     * taken off. Without this the filled patch has a visible edge on skies and walls.
     */
    private fun matchSeam(planes: Array<FloatArray>, rgb: Array<FloatArray>, keep: FloatArray, n: Int) {
        val hole = BooleanArray(n * n) { keep[it] == 0f }
        val error = Array(3) { c ->
            FloatArray(n * n) { i -> if (hole[i]) 0f else (rgb[c][i] - planes[c][i]).coerceIn(-MAX_SHIFT, MAX_SHIFT) }
        }
        Inpainter.diffuse(error, hole, n, n)
        for (c in 0 until 3) for (i in 0 until n * n) {
            planes[c][i] = if (hole[i]) planes[c][i] + error[c][i] else rgb[c][i]
        }
    }

    private fun level(plane: FloatArray, fx: Float, fy: Float, n: Int): Int {
        val x0 = fx.toInt(); val y0 = fy.toInt()
        val x1 = min(n - 1, x0 + 1); val y1 = min(n - 1, y0 + 1)
        val ax = fx - x0; val ay = fy - y0
        val top = plane[y0 * n + x0] * (1 - ax) + plane[y0 * n + x1] * ax
        val bottom = plane[y1 * n + x0] * (1 - ax) + plane[y1 * n + x1] * ax
        return RgbImage.clamp255((top * (1 - ay) + bottom * ay + 1f) * 127.5f)
    }

    /** Windows that together cover [part], in reading order. */
    internal fun windows(part: Region, mask: BooleanArray, w: Int, h: Int): List<Window> {
        val thick = thickness(part, mask, w)
        // Two thirds of a window should be context, in both directions.
        var side = max(model.size, 3 * thick)
        while (true) {
            val step = side / 2
            val nx = cells(part.width, side, step)
            val ny = cells(part.height, side, step)
            val list = ArrayList<Window>()
            for (cy in 0 until ny) for (cx in 0 until nx) {
                // Split evenly, and centre each window on its share of the area.
                val x0 = part.x + part.width * cx / nx; val x1 = part.x + part.width * (cx + 1) / nx
                val y0 = part.y + part.height * cy / ny; val y1 = part.y + part.height * (cy + 1) / ny
                if (!anyMasked(mask, w, x0, y0, x1, y1)) continue
                list += Window(place((x0 + x1) / 2, side, w), place((y0 + y1) / 2, side, h), side)
            }
            if (list.size <= MAX_WINDOWS) return list
            side += side / 2
        }
    }

    private fun cells(length: Int, side: Int, step: Int): Int =
        if (length <= side * 2 / 3) 1 else (length + step - 1) / step

    /** Centres a window on [center], moved inside the image. An image smaller than the window is centred in it. */
    private fun place(center: Int, side: Int, length: Int): Int =
        if (side >= length) (length - side) / 2 else (center - side / 2).coerceIn(0, length - side)

    private fun anyMasked(mask: BooleanArray, w: Int, x0: Int, y0: Int, x1: Int, y1: Int): Boolean {
        for (y in y0 until y1) for (x in x0 until x1) if (mask[y * w + x]) return true
        return false
    }

    /** Side of the largest fully masked square in [part]. */
    private fun thickness(part: Region, mask: BooleanArray, w: Int): Int {
        var above = IntArray(part.width + 1)
        var best = 0
        for (y in part.y until part.bottom) {
            val row = IntArray(part.width + 1)
            for (x in 0 until part.width) {
                if (!mask[y * w + part.x + x]) continue
                row[x + 1] = 1 + min(row[x], min(above[x], above[x + 1]))
                best = max(best, row[x + 1])
            }
            above = row
        }
        return best
    }

    /**
     * Bounding boxes of the separate brushed areas. Boxes that one window could hold together
     * are joined, so the letters of a word are filled in one run.
     */
    internal fun parts(mask: BooleanArray, w: Int, h: Int): List<Region> {
        val boxes = ArrayList<IntArray>()
        val seen = BooleanArray(mask.size)
        var stack = IntArray(1024)
        for (start in mask.indices) {
            if (!mask[start] || seen[start]) continue
            var top = 0
            stack[top++] = start
            seen[start] = true
            val box = intArrayOf(start % w, start / w, start % w, start / w)
            while (top > 0) {
                val i = stack[--top]
                val x = i % w; val y = i / w
                box[0] = min(box[0], x); box[1] = min(box[1], y); box[2] = max(box[2], x); box[3] = max(box[3], y)
                for (d in 0 until 4) {
                    val nx = x + DX[d]; val ny = y + DY[d]
                    if (nx < 0 || ny < 0 || nx >= w || ny >= h) continue
                    val j = ny * w + nx
                    if (!mask[j] || seen[j]) continue
                    seen[j] = true
                    if (top == stack.size) stack = stack.copyOf(top * 2)
                    stack[top++] = j
                }
            }
            boxes += box
        }
        val room = model.size * 2 / 3
        var a = 0
        while (a < boxes.size) {
            var joined = false
            var b = a + 1
            while (b < boxes.size) {
                val p = boxes[a]; val q = boxes[b]
                val u = intArrayOf(min(p[0], q[0]), min(p[1], q[1]), max(p[2], q[2]), max(p[3], q[3]))
                if (u[2] - u[0] < room && u[3] - u[1] < room || overlaps(p, q)) {
                    boxes[a] = u
                    boxes.removeAt(b)
                    joined = true
                } else b++
            }
            if (!joined) a++
        }
        return boxes.map { Region(it[0], it[1], it[2] - it[0] + 1, it[3] - it[1] + 1) }
    }

    private fun overlaps(p: IntArray, q: IntArray): Boolean =
        p[0] <= q[2] && q[0] <= p[2] && p[1] <= q[3] && q[1] <= p[3]

    private companion object {
        /** Above this many windows a wider, coarser window is used, to bound the time. */
        const val MAX_WINDOWS = 12

        /** Largest colour correction at the seam, in model units (about 20 levels of 255). */
        const val MAX_SHIFT = 0.16f

        val DX = intArrayOf(1, -1, 0, 0)
        val DY = intArrayOf(0, 0, 1, -1)

        /** Reflects a coordinate that falls outside the image back into it. */
        fun mirror(v: Int, length: Int): Int {
            if (length == 1) return 0
            val period = 2 * (length - 1)
            val m = ((v % period) + period) % period
            return if (m < length) m else period - m
        }
    }
}
