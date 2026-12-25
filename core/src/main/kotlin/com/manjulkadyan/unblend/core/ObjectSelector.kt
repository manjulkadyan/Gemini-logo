package com.manjulkadyan.unblend.core

import kotlin.math.max
import kotlin.math.min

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

    /**
     * The object at ([tapX], [tapY]) in image pixels, or null when no clear object is there.
     * The outline is as the model draws it. Call [widened] before filling the area.
     */
    fun select(image: RgbImage, tapX: Float, tapY: Float): ObjectSelection? {
        if (tapX < 0 || tapY < 0 || tapX >= image.width || tapY >= image.height) return null
        val whole = Region(0, 0, image.width, image.height)
        val first = look(image, whole, tapX, tapY) ?: return null
        val zoom = zoomOn(first.region, image)
        val found = (if (zoom != null) look(image, zoom, tapX, tapY) else null) ?: first
        // Nearly the whole picture is a background, and there would be nothing left to fill it from.
        return found.takeIf { it.pixels <= MAX_SHARE * image.pixels.size }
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
        return selectionFrom(p, SIDE, view, 0.5f)
    }

    /** Scales [view] to the model's square and adds the tap hint. */
    private fun input(image: RgbImage, view: Region, hx: Float, hy: Float): FloatArray {
        val out = FloatArray(SIDE * SIDE * 4)
        image.scaled(view, SIDE) { i, r, g, b ->
            val o = i * 4
            out[o] = r / 255f; out[o + 1] = g / 255f; out[o + 2] = b / 255f
            val dx = i % SIDE - hx; val dy = i / SIDE - hy
            if (dx * dx + dy * dy <= HINT_RADIUS * HINT_RADIUS) out[o + 3] = 1f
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

    companion object {
        /** Side of the model's square input and output. */
        const val SIDE = 512
        private const val HINT_RADIUS = 6f
        /** How far off an object a tap may land, in model pixels. */
        private const val REACH = 8
        /** Smaller specks than this, in model pixels, are noise. */
        private const val MIN_PART = 12
        /** A larger share of the picture than this is its background. */
        internal const val MAX_SHARE = 0.6f
        private const val ZOOM_MARGIN = 2f
        private const val ZOOM_WORTH = 0.8f
        private const val MIN_ZOOM_SIDE = 64
    }
}
