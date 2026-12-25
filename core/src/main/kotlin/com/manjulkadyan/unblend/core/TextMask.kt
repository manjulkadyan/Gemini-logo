package com.manjulkadyan.unblend.core

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Picks the pixels to fill so that lines of text disappear. Where the letters have a clear
 * colour of their own the mask follows their shapes, which leaves the fill more of the real
 * photo to work from. Where they do not, it covers the whole line.
 */
object TextMask {

    /** One entry per pixel of [image], true where text in [boxes] should be filled. */
    fun of(image: RgbImage, boxes: List<TextBox>): BooleanArray {
        val mask = BooleanArray(image.pixels.size)
        for (b in boxes) paint(image, b, mask)
        return mask
    }

    private fun paint(image: RgbImage, b: TextBox, mask: BooleanArray) {
        // Finders hug the letters and leave out outlines, glows and soft edges.
        val grow = b.height * GROW_SHARE + GROW_PX
        val ring = grow + max(3f, b.height * RING_SHARE)
        val inside = ArrayList<Int>()
        val area = ArrayList<Int>()
        val around = ArrayList<Int>()
        val w = image.width
        // A sharp corner can reach further than the ring is wide, so search a wider rectangle.
        for (y in max(0, floor(b.top - 2 * ring).toInt())..min(image.height - 1, ceil(b.bottom + 2 * ring).toInt())) {
            for (x in max(0, floor(b.left - 2 * ring).toInt())..min(w - 1, ceil(b.right + 2 * ring).toInt())) {
                val px = x + 0.5f
                val py = y + 0.5f
                if (!b.contains(px, py, ring)) continue
                val i = y * w + x
                when {
                    b.contains(px, py, grow) -> {
                        area += i
                        if (b.contains(px, py)) inside += i
                    }
                    else -> around += i
                }
            }
        }
        val letters = letters(image, inside, around)
        if (letters == null) {
            for (i in area) mask[i] = true
            return
        }

        // A stretch of the line without a letter in that colour may hold one in another colour,
        // a logo or an emoji, so it is covered whole. Spaces between words are shorter than this.
        val ux = b.x(1) - b.x(0)
        val uy = b.y(1) - b.y(0)
        val length = hypot(ux, uy)
        val cells = max(1, (length / max(1f, b.height)).toInt())
        fun cell(i: Int): Int {
            val along = ((i % w + 0.5f - b.x(0)) * ux + (i / w + 0.5f - b.y(0)) * uy) / (length * length)
            return (along * cells).toInt().coerceIn(0, cells - 1)
        }
        val seen = BooleanArray(cells)
        for (i in inside) if (letters.isText(image.pixels[i])) seen[cell(i)] = true

        val reach = ceil(b.height * LETTER_GROW_SHARE + LETTER_GROW_PX).toInt()
        val inArea = HashSet<Int>(area)
        for (i in area) {
            if (!seen[cell(i)]) mask[i] = true
            if (!letters.isText(image.pixels[i])) continue
            mask[i] = true
            // Growing from the edge of a letter is enough: its middle is covered already.
            val x = i % w
            val edge = x == 0 || x == w - 1 || i < w || i >= mask.size - w ||
                !letters.isText(image.pixels[i - 1]) || !letters.isText(image.pixels[i + 1]) ||
                !letters.isText(image.pixels[i - w]) || !letters.isText(image.pixels[i + w])
            if (!edge) continue
            for (dy in -reach..reach) for (dx in -reach..reach) {
                if (dx * dx + dy * dy > reach * reach || x + dx !in 0 until w) continue
                val j = i + dy * w + dx
                if (j in inArea) mask[j] = true
            }
        }
    }

    /** The colour of the letters and of what is behind them, as red, green and blue. */
    private class Letters(private val text: FloatArray, private val back: FloatArray) {
        fun isText(p: Int): Boolean = distance(p, text) < distance(p, back)
    }

    /**
     * Splits the line into two colours and decides which one is the text. Null when the split
     * is not convincing: the text must stand out, have one colour, and be rare around the line.
     */
    private fun letters(image: RgbImage, inside: List<Int>, around: List<Int>): Letters? {
        if (inside.size < MIN_PIXELS || around.isEmpty()) return null
        val px = image.pixels
        val byLight = inside.sortedBy { RgbImage.luma(px[it]) }
        val centres = arrayOf(rgb(px[byLight[byLight.size / 20]]), rgb(px[byLight[byLight.size * 19 / 20]]))
        repeat(ROUNDS) {
            val sum = Array(2) { FloatArray(3) }
            val n = IntArray(2)
            for (i in inside) {
                val k = if (distance(px[i], centres[0]) < distance(px[i], centres[1])) 0 else 1
                val c = rgb(px[i])
                for (ch in 0..2) sum[k][ch] += c[ch]
                n[k]++
            }
            if (n[0] == 0 || n[1] == 0) return null
            for (k in 0..1) for (ch in 0..2) centres[k][ch] = sum[k][ch] / n[k]
        }
        val aroundFirst = around.count { distance(px[it], centres[0]) < distance(px[it], centres[1]) }.toFloat() / around.size
        val text = if (aroundFirst < 0.5f) 0 else 1
        val found = Letters(centres[text], centres[1 - text])
        val letterPixels = inside.filter { found.isText(px[it]) }
        val share = letterPixels.size.toFloat() / inside.size
        val gap = sqrt(distance(RgbImage.argb(255, centres[0][0].toInt(), centres[0][1].toInt(), centres[0][2].toInt()), centres[1]))
        val spread = sqrt(letterPixels.sumOf { distance(px[it], centres[text]).toDouble() } / max(1, letterPixels.size)).toFloat()
        val clear = gap >= MIN_GAP && spread <= gap * MAX_SPREAD &&
            share in MIN_SHARE..MAX_SHARE && min(aroundFirst, 1 - aroundFirst) <= MAX_AROUND
        return if (clear) found else null
    }

    private fun rgb(p: Int) = floatArrayOf(((p shr 16) and 0xFF).toFloat(), ((p shr 8) and 0xFF).toFloat(), (p and 0xFF).toFloat())

    /** Squared colour distance. */
    private fun distance(p: Int, c: FloatArray): Float {
        val r = ((p shr 16) and 0xFF) - c[0]
        val g = ((p shr 8) and 0xFF) - c[1]
        val b = (p and 0xFF) - c[2]
        return r * r + g * g + b * b
    }

    private const val GROW_SHARE = 0.15f
    private const val GROW_PX = 2f
    private const val RING_SHARE = 0.35f
    private const val LETTER_GROW_SHARE = 0.08f
    private const val LETTER_GROW_PX = 3f
    private const val ROUNDS = 6
    private const val MIN_PIXELS = 64
    private const val MIN_GAP = 60f
    private const val MAX_SPREAD = 0.4f
    private const val MIN_SHARE = 0.05f
    private const val MAX_SHARE = 0.65f
    private const val MAX_AROUND = 0.15f
}
