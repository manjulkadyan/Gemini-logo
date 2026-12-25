package com.manjulkadyan.unblend.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AreaPickerTest {
    private val grid = AreaPicker.GRID

    /** Answers every tap with the given squares, in model output cells, and their scores. */
    private class Squares(val squares: List<Pair<Region, Float>>) : AreaModel {
        var reads = 0
        override fun read(picture: FloatArray) { reads++ }
        override fun areas(prompt: FloatArray): AreaModel.Areas {
            val n = AreaPicker.GRID
            val planes = FloatArray(3 * n * n) { -5f }
            squares.forEachIndexed { k, (r, _) ->
                for (y in r.y until r.bottom) for (x in r.x until r.right) planes[k * n * n + y * n + x] = 5f
            }
            return AreaModel.Areas(planes, FloatArray(3) { squares[it].second })
        }
    }

    /** The simpler look: lights up one square of its own picture, or nothing. */
    private fun guide(r: Region?) = ObjectSelector { input ->
        FloatArray(input.size / 4) { i ->
            val x = i % ObjectSelector.SIDE; val y = i / ObjectSelector.SIDE
            if (r != null && x >= r.x && y >= r.y && x < r.right && y < r.bottom) 1f else 0f
        }
    }

    private val part = Region(110, 110, 20, 20)
    private val whole = Region(60, 60, 130, 130)
    private val more = Region(30, 30, 180, 180)
    private val image = RgbImage(512, 512)

    @Test
    fun theGuideDecidesWhichAreaComesFirst() {
        val model = Squares(listOf(part to 0.95f, whole to 0.8f, more to 0.6f))
        val list = AreaPicker(model, guide(Region(120, 120, 260, 260))).pick("a", image, 240f, 240f)
        assertEquals(3, list.size)
        assertEquals(260, list[0].region.width, "the whole object first")
        assertTrue(list[1].pixels > list[2].pixels, "then large before small")
    }

    @Test
    fun withoutAGuideTheBestScoreComesFirst() {
        val model = Squares(listOf(part to 0.95f, whole to 0.8f, more to 0.6f))
        assertEquals(40, AreaPicker(model, guide(null)).pick("a", image, 240f, 240f)[0].region.width)
    }

    @Test
    fun leavesOutRepeatsAndTheBackground() {
        val model = Squares(listOf(whole to 0.9f, Region(60, 60, 131, 130) to 0.8f, Region(0, 0, grid, grid) to 0.9f))
        assertEquals(1, AreaPicker(model, guide(null)).pick("a", image, 240f, 240f).size)
    }

    @Test
    fun readsAPictureOnlyOnce() {
        val model = Squares(listOf(part to 0.9f, whole to 0.8f, more to 0.7f))
        val picker = AreaPicker(model, guide(null))
        val a = Any(); val b = Any()
        picker.pick(a, image, 240f, 240f); picker.pick(a, image, 250f, 250f)
        assertEquals(1, model.reads)
        picker.pick(b, image, 240f, 240f)
        assertEquals(2, model.reads)
        picker.forget(); picker.pick(b, image, 240f, 240f)
        assertEquals(3, model.reads)
        assertTrue(picker.pick(b, image, -1f, 5f).isEmpty())
    }

    @Test
    fun widensTheEdgeInsideTheImage() {
        val s = ObjectSelection(Region(0, 10, 3, 3), BooleanArray(9) { true }).widened(1000, 500)
        assertEquals(Region(0, 2, 11, 19), s.region)
        assertEquals(11 * 19, s.pixels)
        val far = ObjectSelection(Region(50, 50, 3, 3), BooleanArray(9) { true })
        assertEquals(0f, s.overlap(far)); assertEquals(1f, far.overlap(far))
    }
}
