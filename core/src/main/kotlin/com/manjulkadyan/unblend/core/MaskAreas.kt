package com.manjulkadyan.unblend.core

import kotlin.math.max
import kotlin.math.min

/** Splits a mask into its separate areas, so each can be filled in a crop of its own. */
internal object MaskAreas {

    /**
     * Bounding boxes of the areas. Boxes that fit together in a square of [room] pixels are
     * joined, so the letters of a word are filled in one run.
     */
    fun find(mask: BooleanArray, w: Int, h: Int, room: Int): List<Region> {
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

    private val DX = intArrayOf(1, -1, 0, 0)
    private val DY = intArrayOf(0, 0, 1, -1)
}
