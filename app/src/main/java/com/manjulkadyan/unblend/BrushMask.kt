package com.manjulkadyan.unblend

import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Turns finger strokes (image pixel coordinates) into a per-pixel mask. */
object BrushMask {
    fun rasterize(strokes: List<List<Pair<Float, Float>>>, radius: Float, w: Int, h: Int): BooleanArray {
        val mask = BooleanArray(w * h)
        for (stroke in strokes) {
            if (stroke.isEmpty()) continue
            var prev = stroke.first()
            dab(mask, w, h, prev.first, prev.second, radius)
            for (p in stroke.drop(1)) {
                val dist = hypot(p.first - prev.first, p.second - prev.second)
                val steps = max(1, ceil(dist / max(1f, radius / 2f)).toInt())
                for (i in 1..steps) {
                    val t = i.toFloat() / steps
                    dab(mask, w, h, prev.first + (p.first - prev.first) * t, prev.second + (p.second - prev.second) * t, radius)
                }
                prev = p
            }
        }
        return mask
    }

    private fun dab(mask: BooleanArray, w: Int, h: Int, cx: Float, cy: Float, r: Float) {
        val r2 = r * r
        for (y in max(0, (cy - r).toInt())..min(h - 1, (cy + r).toInt())) {
            for (x in max(0, (cx - r).toInt())..min(w - 1, (cx + r).toInt())) {
                val dx = x + 0.5f - cx
                val dy = y + 0.5f - cy
                if (dx * dx + dy * dy <= r2) mask[y * w + x] = true
            }
        }
    }
}
