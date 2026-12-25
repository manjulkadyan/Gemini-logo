package com.manjulkadyan.unblend.core

import kotlin.math.abs
import kotlin.math.hypot

/**
 * One line of text in a photo: four corners in image pixels, in order around the box, so
 * tilted text keeps its shape. The first side runs along the line, as text finders report it.
 */
class TextBox(private val xs: FloatArray, private val ys: FloatArray) {
    init {
        require(xs.size == 4 && ys.size == 4) { "A text box has four corners" }
    }

    val left: Float get() = xs.min()
    val top: Float get() = ys.min()
    val right: Float get() = xs.max()
    val bottom: Float get() = ys.max()

    fun x(corner: Int): Float = xs[corner]
    fun y(corner: Int): Float = ys[corner]

    /** Height of the letters: the length of the side that runs across the line. */
    val height: Float get() = hypot(xs[3] - xs[0], ys[3] - ys[0])

    /** Twice the signed area. Its sign tells which way round the corners go. */
    private val turn: Float
        get() = (0..3).sumOf { i ->
            val j = (i + 1) % 4
            (xs[i] * ys[j] - xs[j] * ys[i]).toDouble()
        }.toFloat()

    val area: Float get() = abs(turn) / 2f

    /** True when the point is inside the box after every side moved outwards by [grow] pixels. */
    fun contains(px: Float, py: Float, grow: Float = 0f): Boolean {
        val sign = if (turn >= 0f) 1f else -1f
        for (i in 0..3) {
            val j = (i + 1) % 4
            val ex = xs[j] - xs[i]
            val ey = ys[j] - ys[i]
            val len = hypot(ex, ey)
            if (len < 1e-3f) return false
            val inside = sign * (ex * (py - ys[i]) - ey * (px - xs[i])) / len
            if (inside < -grow) return false
        }
        return true
    }

    /** Share of this box that lies inside [other], from a grid of sample points. */
    internal fun shareInside(other: TextBox): Float {
        var n = 0
        for (v in 0 until GRID) for (u in 0 until GRID) {
            val s = (u + 0.5f) / GRID
            val t = (v + 0.5f) / GRID
            fun at(a: FloatArray) = (a[0] * (1 - s) + a[1] * s) * (1 - t) + (a[3] * (1 - s) + a[2] * s) * t
            if (other.contains(at(xs), at(ys))) n++
        }
        return n.toFloat() / (GRID * GRID)
    }

    private companion object {
        const val GRID = 8
    }
}

object TextBoxes {

    /**
     * Joins the lines that finders for different scripts reported. Two finders often see the
     * same line, so a box that mostly lies inside a larger one is dropped. Reading order.
     */
    fun merge(found: List<List<TextBox>>): List<TextBox> {
        val kept = mutableListOf<TextBox>()
        for (b in found.flatten().filter { it.area >= 1f }.sortedByDescending { it.area }) {
            if (kept.none { b.shareInside(it) >= SAME_LINE }) kept += b
        }
        return kept.sortedWith(compareBy({ it.top }, { it.left }))
    }

    private const val SAME_LINE = 0.6f
}
