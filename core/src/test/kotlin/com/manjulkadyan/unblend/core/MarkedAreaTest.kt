package com.manjulkadyan.unblend.core

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MarkedAreaTest {
    private fun box(x0: Int, y0: Int, x1: Int, y1: Int) =
        MarkShape.Box(MarkPoint(x0.toFloat(), y0.toFloat()), MarkPoint(x1.toFloat(), y1.toFloat()))

    private fun stroke(x: Float, y: Float, r: Float, erase: Boolean = false) =
        MarkShape.Stroke(listOf(MarkPoint(x, y)), r, erase)

    @Test fun boxCoversItsPixelsInAnyCornerOrder() {
        val a = MarkedArea.of(listOf(box(30, 20, 10, 12)), 100, 50, frameTimeUs = 7)!!
        assertEquals(Region(10, 12, 20, 8), a.region)
        assertEquals(160, a.count)
        assertEquals(7, a.frameTimeUs)
    }

    @Test fun shapesAreCutAtTheFrame() {
        val a = MarkedArea.of(listOf(box(-20, -5, 500, 10)), 100, 50)!!
        assertEquals(Region(0, 0, 100, 10), a.region)
        assertNull(MarkedArea.of(listOf(box(200, 200, 300, 300)), 100, 50))
    }

    @Test fun eraserOnlyTakesAwayWhatWasDrawnBefore() {
        val drawn = listOf(box(10, 10, 40, 40), stroke(25f, 25f, 5f, erase = true))
        val hole = MarkedArea.of(drawn, 100, 50)!!
        assertFalse(hole.contains(25, 25))
        assertTrue(hole.contains(11, 11))
        assertTrue(MarkedArea.of(drawn + stroke(25f, 25f, 2f), 100, 50)!!.contains(25, 25))
        assertNull(MarkedArea.of(listOf(stroke(25f, 25f, 5f), stroke(25f, 25f, 9f, erase = true)), 100, 50))
    }

    @Test fun fastStrokesHaveNoGaps() {
        val s = MarkShape.Stroke(listOf(MarkPoint(10f, 25f), MarkPoint(90f, 25f)), 4f)
        val a = MarkedArea.of(listOf(s), 100, 50)!!
        for (x in 10..89) assertTrue(a.contains(x, 25), "gap at $x")
    }

    @Test fun plusKeepsBothAreas() {
        val a = MarkedArea.of(listOf(box(5, 5, 10, 10)), 60, 40, 3)!!
        val b = MarkedArea.of(listOf(box(30, 20, 40, 30)), 60, 40, 9)!!
        val both = a + b
        assertEquals(Region(5, 5, 35, 25), both.region)
        assertEquals(a.count + b.count, both.count)
        assertEquals(3, both.frameTimeUs)
        val expected = MarkedArea.of(listOf(box(5, 5, 10, 10), box(30, 20, 40, 30)), 60, 40)!!
        assertContentEquals(expected.fullMask(60, 40), both.fullMask(60, 40))
    }

    @Test fun distancesMatchBruteForce() {
        val rnd = Random(4)
        val shapes = List(6) { stroke(rnd.nextFloat() * 40, rnd.nextFloat() * 30, 3f + rnd.nextFloat() * 8, erase = it == 4) }
        val a = MarkedArea.of(shapes, 40, 30)!!
        val d = a.distances()
        val r = a.region
        for (y in r.y until r.bottom) for (x in r.x until r.right) {
            var best = if (a.contains(x, y)) Float.MAX_VALUE else 0f
            for (v in r.y - 1..r.bottom) for (u in r.x - 1..r.right) {
                if (!a.contains(u, v)) best = minOf(best, hypot((u - x).toFloat(), (v - y).toFloat()))
            }
            assertEquals(best, d[(y - r.y) * r.width + x - r.x], 0.001f)
        }
    }

    @Test fun edgeFillFollowsAGradientAndLeavesTheRestAlone() {
        val clean = RgbImage(160, 90).also { img ->
            for (i in img.pixels.indices) img.pixels[i] = RgbImage.argb(255, 40 + i % 160, 60 + i / 160, 120)
        }
        val a = MarkedArea.of(listOf(box(60, 30, 110, 50), stroke(110f, 40f, 12f)), 160, 90)!!
        val img = clean.copy()
        for (i in img.pixels.indices) if (a.contains(i % 160, i / 160)) img.pixels[i] = -1
        EdgeFill.fill(img, a)
        for (i in img.pixels.indices) {
            if (!a.contains(i % 160, i / 160)) assertEquals(clean.pixels[i], img.pixels[i])
            else assertTrue(abs(RgbImage.luma(img.pixels[i]) - RgbImage.luma(clean.pixels[i])) < 5f, "pixel ${i % 160},${i / 160}")
        }
    }

    @Test fun edgeFillWorksAtTheFrameCornerAndWhenMoved() {
        val grey = RgbImage.argb(255, 90, 90, 90)
        val a = MarkedArea.of(listOf(box(80, 30, 100, 50)), 100, 50)!!
        for ((dx, dy) in listOf(0 to 0, -30 to -10, 8 to 8)) {
            val img = RgbImage(100, 50, IntArray(5000) { if (a.contains(it % 100 - dx, it / 100 - dy)) -1 else grey })
            EdgeFill.fill(img, a, dx, dy)
            assertTrue(img.pixels.all { it == grey }, "moved by $dx, $dy")
        }
    }

    @Test fun fillingTheWholeFrameChangesNothing() {
        val a = MarkedArea.of(listOf(box(0, 0, 20, 20)), 20, 20)!!
        val img = RgbImage(20, 20, IntArray(400) { -it - 1 or (255 shl 24) })
        val before = img.pixels.copyOf()
        EdgeFill.fill(img, a)
        assertContentEquals(before, img.pixels)
    }
}
