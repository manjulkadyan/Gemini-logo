package com.manjulkadyan.unblend.core

import kotlin.math.max
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ObjectSelectorTest {
    /** Stands in for the network: everything red is "object", wherever the tap is. */
    private class RedModel : TapModel {
        var runs = 0
        var hint = 0
        override fun run(input: FloatArray): FloatArray {
            runs++
            hint = (0 until input.size / 4).count { input[it * 4 + 3] > 0f }
            return FloatArray(input.size / 4) { if (input[it * 4] > 0.5f && input[it * 4 + 1] < 0.5f) 0.9f else 0.1f }
        }
    }

    private fun scene(w: Int, h: Int, vararg red: Region): RgbImage {
        val img = RgbImage(w, h, IntArray(w * h) { RgbImage.argb(255, 60, 160, 60) })
        for (r in red) for (y in r.y until r.bottom) for (x in r.x until r.right) img.pixels[y * w + x] = RgbImage.argb(255, 230, 20, 20)
        return img
    }

    private fun assertCovers(s: ObjectSelection, r: Region, slack: Int) {
        for (y in r.y until r.bottom) for (x in r.x until r.right) assertTrue(s.contains(x, y), "missing $x,$y")
        assertTrue(s.region.x >= r.x - slack && s.region.y >= r.y - slack, "too wide: ${s.region}")
        assertTrue(s.region.right <= r.right + slack && s.region.bottom <= r.bottom + slack, "too wide: ${s.region}")
    }

    @Test
    fun selectsOnlyTheTappedObject() {
        val a = Region(200, 150, 300, 260); val b = Region(900, 400, 260, 300)
        val s = assertNotNull(ObjectSelector(RedModel()).select(scene(1400, 900, a, b), 300f, 250f))
        assertCovers(s, a, 12)
        assertFalse(s.contains(1000, 500))
    }

    @Test
    fun zoomsInOnSmallObjectsForATighterOutline() {
        val r = Region(3000, 1200, 80, 60)
        val model = RedModel()
        val s = assertNotNull(ObjectSelector(model).select(scene(4000, 2200, r), 3040f, 1230f))
        assertEquals(2, model.runs)
        assertCovers(s, r, 5)
    }

    @Test
    fun doesNotZoomWhenTheObjectFillsThePicture() {
        val model = RedModel()
        assertNotNull(ObjectSelector(model).select(scene(800, 800, Region(150, 150, 500, 500)), 400f, 400f))
        assertEquals(1, model.runs)
        assertTrue(model.hint in 90..130, "hint covers ${model.hint}")
    }

    @Test
    fun emptyBackgroundAndMissesGiveNothing() {
        val selector = ObjectSelector(RedModel())
        val img = scene(1000, 1000, Region(100, 100, 200, 200))
        assertNull(selector.select(img, 800f, 800f))
        assertNull(selector.select(img, -5f, 10f))
        assertNull(selector.select(img, 1000f, 10f))
        // A tap a few pixels beside the object still counts.
        assertNotNull(selector.select(img, 306f, 200f))
    }

    @Test
    fun refusesToSelectNearlyTheWholePicture() {
        assertNull(ObjectSelector(RedModel()).select(scene(600, 600, Region(20, 20, 560, 560)), 300f, 300f))
    }

    @Test
    fun staysInsideTheImageAtItsEdges() {
        val r = Region(0, 0, 90, 70)
        val s = assertNotNull(ObjectSelector(RedModel()).select(scene(700, 300, r), 2f, 2f))
        assertCovers(s, r, 8)
        assertEquals(0, min(s.region.x, s.region.y))
        assertEquals(0, max(s.region.x, s.region.y))
        val mask = BooleanArray(700 * 300)
        s.paintInto(mask, 700)
        assertEquals(s.pixels, mask.count { it })
    }
}
