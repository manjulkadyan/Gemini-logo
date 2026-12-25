package com.manjulkadyan.unblend.core

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class TextBoxesTest {

    /** One flat colour: no letters to follow, so the mask covers whole boxes. */
    private fun boxMask(boxes: List<TextBox>, w: Int, h: Int) =
        TextMask.of(RgbImage(w, h, IntArray(w * h) { RgbImage.argb(255, 90, 90, 90) }), boxes)

    /** Vertical bars 4 px wide every 12 px stand in for letters. */
    private fun letters(w: Int, h: Int, b: TextBox, color: (Int) -> Int?): RgbImage =
        RgbImage(w, h, IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            val back = 80 + (x * 7 + y * 13) % 30
            val ink = if (b.contains(x + 0.5f, y + 0.5f) && x % 12 < 4) color(x) else null
            ink ?: RgbImage.argb(255, back, back + 10, back)
        })

    private fun box(l: Float, t: Float, r: Float, b: Float) =
        TextBox(floatArrayOf(l, r, r, l), floatArrayOf(t, t, b, b))

    private fun tilted(cx: Float, cy: Float, w: Float, h: Float, degrees: Double): TextBox {
        val c = cos(Math.toRadians(degrees)).toFloat()
        val s = sin(Math.toRadians(degrees)).toFloat()
        val u = floatArrayOf(-w / 2, w / 2, w / 2, -w / 2)
        val v = floatArrayOf(-h / 2, -h / 2, h / 2, h / 2)
        return TextBox(FloatArray(4) { cx + u[it] * c - v[it] * s }, FloatArray(4) { cy + u[it] * s + v[it] * c })
    }

    @Test
    fun maskCoversTheBoxAndASmallEdgeOnly() {
        val mask = boxMask(listOf(box(20f, 20f, 60f, 40f)), 100, 100)
        // Grows by 15 % of the 20 px height plus 2 px.
        for (y in 0 until 100) for (x in 0 until 100) {
            assertEquals(x in 15..64 && y in 15..44, mask[y * 100 + x], "at $x, $y")
        }
    }

    @Test
    fun tiltedMaskFollowsTheLineNotItsRectangle() {
        val b = tilted(100f, 100f, 120f, 16f, 30.0)
        val mask = boxMask(listOf(b), 200, 200)
        assertTrue(mask[100 * 200 + 100])
        // The top right corner of the upright rectangle around it holds no text.
        assertFalse(mask[(b.top.toInt() + 3) * 200 + b.right.toInt() - 3])
        val grown = (120 + 2 * 4.4) * (16 + 2 * 4.4)
        assertTrue(abs(mask.count { it } - grown) < grown * 0.03)
    }

    @Test
    fun cornerDirectionDoesNotMatter() {
        val mirrored = TextBox(floatArrayOf(60f, 20f, 20f, 60f), floatArrayOf(20f, 20f, 40f, 40f))
        val a = boxMask(listOf(mirrored), 100, 100)
        val b = boxMask(listOf(box(20f, 20f, 60f, 40f)), 100, 100)
        assertTrue(a.contentEquals(b))
    }

    @Test
    fun boxesPastTheEdgeAreCut() {
        val mask = boxMask(listOf(box(-10f, -5f, 20f, 10f), box(90f, 90f, 130f, 120f)), 100, 100)
        assertTrue(mask[0])
        assertTrue(mask[99 * 100 + 99])
        assertFalse(mask[50 * 100 + 50])
    }

    @Test
    fun sameLineFromTwoFindersIsKeptOnce() {
        val whole = box(10f, 10f, 110f, 30f)
        val part = box(12f, 11f, 50f, 29f)
        val other = box(10f, 60f, 80f, 80f)
        val merged = TextBoxes.merge(listOf(listOf(part, other), listOf(whole)))
        assertEquals(2, merged.size)
        assertSame(whole, merged[0])
        assertSame(other, merged[1])
    }

    @Test
    fun linesThatOnlyTouchStaySeparateAndEmptyBoxesGo() {
        val merged = TextBoxes.merge(listOf(listOf(box(0f, 0f, 50f, 20f), box(0f, 18f, 50f, 38f), box(5f, 5f, 5f, 5f))))
        assertEquals(2, merged.size)
    }

    @Test
    fun clearLettersAreFollowedAndTheGapsAreKept() {
        val b = box(24f, 40f, 216f, 60f)
        val white = RgbImage.argb(255, 250, 250, 250)
        val img = letters(240, 100, b) { x -> if (x in 100..115) null else white }
        val mask = TextMask.of(img, listOf(b))
        for (i in mask.indices) if (img.pixels[i] == white) assertTrue(mask[i])
        // The bars are 8 px apart and grow by 5 px, so only the space between "words" stays.
        assertFalse(mask[50 * 240 + 106])
        assertFalse(mask[30 * 240 + 100])
    }

    @Test
    fun aStretchInAnotherColourIsCoveredWhole() {
        val b = box(24f, 40f, 216f, 60f)
        val img = letters(240, 100, b) { x -> if (x > 170) RgbImage.argb(255, 20, 30, 60) else RgbImage.argb(255, 250, 250, 250) }
        val mask = TextMask.of(img, listOf(b))
        for (y in 40 until 60) for (x in 185 until 216) assertTrue(mask[y * 240 + x], "at $x, $y")
    }
}
