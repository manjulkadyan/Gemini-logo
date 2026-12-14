package com.manjulkadyan.unblend.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Learns a fixed white mark, such as the "Veo" word on Gemini videos, from the video
 * itself. Over a handful of frames the scene moves but the mark does not, so:
 *
 * 1. Edges that stay put in most frames (median gradient over time) outline the mark.
 * 2. For each frame the background under the mark is estimated from the pixels around
 *    it, which gives one guess of the blend strength per pixel. The median over frames
 *    cancels most of the guessing error.
 * 3. The learned mark is accepted only if undoing it removes most of those still edges.
 *
 * Frames are crops of one corner of the video; [cropX]/[cropY] place the crop in the frame.
 */
class StaticMarkLearner(
    private val maxEdgeRatio: Float = 0.6f,
) {

    class Result(val mark: OverlayMark, val edgeRatio: Float)

    fun learn(frames: List<RgbImage>, cropX: Int, cropY: Int): Result? {
        if (frames.size < MIN_FRAMES) return null
        val w = frames[0].width
        val h = frames[0].height
        if (frames.any { it.width != w || it.height != h } || w < 16 || h < 16) return null
        val n = frames.size

        val grads = frames.map { gradient(it.luminance(), w, h) }
        val still = medianOver(grads, w * h)
        val noise = still.sortedArray()[w * h / 2]
        val threshold = max(EDGE_FLOOR, noise * 4f)
        val edges = BooleanArray(w * h) { still[it] > threshold }

        val box = biggestCluster(edges, still, w, h) ?: return null
        val pad = 4
        val bx = max(1, box.x - pad)
        val by = max(1, box.y - pad)
        val bw = min(w - 1, box.right + pad) - bx
        val bh = min(h - 1, box.bottom + pad) - by
        if (bw < 6 || bh < 6 || bw > w * 0.8f || bh > h * 0.8f) return null
        // The scene around the mark must change between frames, or a still scene
        // detail could pass for a mark and nothing can be learned anyway.
        if (ringMotion(frames, bx, by, bw, bh, w, h) < MIN_MOTION) return null

        // Per frame: fill the box from its surroundings, then solve for the blend strength.
        val samples = Array(bw * bh) { FloatArray(n) }
        val weights = Array(bw * bh) { FloatArray(n) }
        val mask = BooleanArray(w * h)
        for (yy in by until by + bh) for (xx in bx until bx + bw) mask[yy * w + xx] = true
        for ((t, f) in frames.withIndex()) {
            val bg = f.copy()
            Inpainter.inpaint(bg, mask)
            for (yy in 0 until bh) for (xx in 0 until bw) {
                val i = (by + yy) * w + bx + xx
                val p = f.pixels[i]
                val q = bg.pixels[i]
                var num = 0f
                var den = 0f
                for (s in intArrayOf(16, 8, 0)) {
                    val obs = ((p shr s) and 0xFF).toFloat()
                    val back = ((q shr s) and 0xFF).toFloat()
                    val room = 255f - back
                    num += (obs - back) * room
                    den += room * room
                }
                val k = yy * bw + xx
                samples[k][t] = if (den > 1f) num / den else 0f
                weights[k][t] = den
            }
        }
        val alpha = FloatArray(bw * bh) { k -> weightedMedian(samples[k], weights[k]) }

        // Keep the strength only on and near the still edges; elsewhere it is guessing noise.
        val near = dilate(edges, w, h, 2)
        for (yy in 0 until bh) for (xx in 0 until bw) {
            val k = yy * bw + xx
            val a = alpha[k]
            val onMark = near[(by + yy) * w + bx + xx]
            alpha[k] = when {
                a < MIN_ALPHA -> 0f
                !onMark && a < SOLID_ALPHA -> 0f
                else -> min(a, MAX_ALPHA)
            }
        }
        if (alpha.count { it > 0f } < 12) return null

        val mark = OverlayMark(cropX + bx, cropY + by, bw, bh, alpha, learned = true)
        val ratio = edgeRatio(frames, mark, cropX, cropY, still, edges, w, h)
        if (ratio > maxEdgeRatio) return null
        return Result(mark, ratio)
    }

    /** Still-edge energy left after removal, divided by the energy before. */
    private fun edgeRatio(
        frames: List<RgbImage>, mark: OverlayMark, cropX: Int, cropY: Int,
        still: FloatArray, edges: BooleanArray, w: Int, h: Int,
    ): Float {
        val local = OverlayMark(mark.x - cropX, mark.y - cropY, mark.width, mark.height, mark.alpha, true)
        val after = frames.map { f -> f.copy().also { local.apply(it) } }
        val stillAfter = medianOver(after.map { gradient(it.luminance(), w, h) }, w * h)
        var before = 0f
        var left = 0f
        for (yy in local.y until local.y + local.height) for (xx in local.x until local.x + local.width) {
            val i = yy * w + xx
            if (!edges[i]) continue
            before += still[i]
            left += stillAfter[i]
        }
        return if (before <= 0f) 1f else left / before
    }

    /** Median over the ring around the box of each pixel's spread over time. */
    private fun ringMotion(frames: List<RgbImage>, bx: Int, by: Int, bw: Int, bh: Int, w: Int, h: Int): Float {
        val spreads = ArrayList<Float>()
        val lums = frames.map { it.luminance() }
        val r = 3
        for (y in max(0, by - r) until min(h, by + bh + r)) for (x in max(0, bx - r) until min(w, bx + bw + r)) {
            val inside = x >= bx && x < bx + bw && y >= by && y < by + bh
            if (inside) continue
            var lo = 255f
            var hi = 0f
            for (l in lums) { val v = l[y * w + x]; lo = min(lo, v); hi = max(hi, v) }
            spreads += hi - lo
        }
        if (spreads.isEmpty()) return 0f
        spreads.sort()
        return spreads[spreads.size / 2]
    }

    private fun gradient(l: FloatArray, w: Int, h: Int): FloatArray {
        val g = FloatArray(w * h)
        for (y in 0 until h - 1) for (x in 0 until w - 1) {
            val i = y * w + x
            g[i] = abs(l[i + 1] - l[i]) + abs(l[i + w] - l[i])
        }
        return g
    }

    private fun medianOver(series: List<FloatArray>, size: Int): FloatArray {
        val buf = FloatArray(series.size)
        return FloatArray(size) { i ->
            for (t in series.indices) buf[t] = series[t][i]
            buf.sort()
            buf[buf.size / 2]
        }
    }

    private fun weightedMedian(v: FloatArray, wt: FloatArray): Float {
        val idx = v.indices.filter { wt[it] > MIN_ROOM }.sortedBy { v[it] }
        if (idx.isEmpty()) return 0f
        val total = idx.sumOf { wt[it].toDouble() }
        var acc = 0.0
        for (i in idx) {
            acc += wt[i]
            if (acc >= total / 2) return v[i]
        }
        return v[idx.last()]
    }

    private fun dilate(m: BooleanArray, w: Int, h: Int, r: Int): BooleanArray {
        val out = BooleanArray(w * h)
        for (y in 0 until h) for (x in 0 until w) if (m[y * w + x]) {
            for (yy in max(0, y - r)..min(h - 1, y + r)) for (xx in max(0, x - r)..min(w - 1, x + r)) out[yy * w + xx] = true
        }
        return out
    }

    /**
     * Groups still edges that sit close together (letters of a word) and returns the
     * bounding box of the group with the most edge energy.
     */
    private fun biggestCluster(edges: BooleanArray, still: FloatArray, w: Int, h: Int): Region? {
        val merged = dilate(edges, w, h, MERGE_RADIUS)
        val label = IntArray(w * h) { -1 }
        var best: Region? = null
        var bestScore = 0f
        val stack = IntArray(w * h)
        var next = 0
        for (start in 0 until w * h) {
            if (!merged[start] || label[start] >= 0) continue
            var sp = 0
            stack[sp++] = start
            label[start] = next
            var minX = w; var minY = h; var maxX = -1; var maxY = -1
            var score = 0f
            while (sp > 0) {
                val i = stack[--sp]
                val x = i % w
                val y = i / w
                if (edges[i]) {
                    score += still[i]
                    minX = min(minX, x); maxX = max(maxX, x); minY = min(minY, y); maxY = max(maxY, y)
                }
                if (x > 0 && merged[i - 1] && label[i - 1] < 0) { label[i - 1] = next; stack[sp++] = i - 1 }
                if (x < w - 1 && merged[i + 1] && label[i + 1] < 0) { label[i + 1] = next; stack[sp++] = i + 1 }
                if (y > 0 && merged[i - w] && label[i - w] < 0) { label[i - w] = next; stack[sp++] = i - w }
                if (y < h - 1 && merged[i + w] && label[i + w] < 0) { label[i + w] = next; stack[sp++] = i + w }
            }
            next++
            if (maxX >= 0 && score > bestScore) {
                bestScore = score
                best = Region(minX, minY, maxX - minX + 1, maxY - minY + 1)
            }
        }
        return best
    }

    companion object {
        const val MIN_FRAMES = 5
        private const val EDGE_FLOOR = 10f
        private const val MERGE_RADIUS = 5
        private const val MIN_ALPHA = 0.03f
        private const val SOLID_ALPHA = 0.12f
        private const val MAX_ALPHA = 0.95f
        private const val MIN_ROOM = 400f
        private const val MIN_MOTION = 24f
    }
}
