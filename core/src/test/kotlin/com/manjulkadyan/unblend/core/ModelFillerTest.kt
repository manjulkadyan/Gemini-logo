package com.manjulkadyan.unblend.core

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ModelFillerTest {

    /** Stands in for the network: checks the input layout and paints the hole one colour. */
    private class FakeModel(override val size: Int = 64, private val paint: Float = 0.5f, private val shift: Float = 0f) : FillModel {
        var runs = 0
        override fun run(image: FloatArray, hole: FloatArray): FloatArray {
            runs++
            val n = size * size
            assertEquals(3 * n, image.size)
            assertEquals(n, hole.size)
            return FloatArray(3 * n) { i ->
                if (hole[i % n] == 1f) {
                    assertEquals(0f, image[i], "the hole must be blank")
                    paint + shift
                } else {
                    assertEquals(0f, hole[i % n])
                    image[i] + shift
                }
            }
        }
    }

    private fun flat(w: Int, h: Int, v: Int) = RgbImage(w, h, IntArray(w * h) { RgbImage.argb(255, v, v, v) })

    private fun box(w: Int, h: Int, x: Int, y: Int, bw: Int, bh: Int) =
        BooleanArray(w * h) { it % w in x until x + bw && it / w in y until y + bh }

    private fun red(p: Int) = (p shr 16) and 0xFF

    @Test
    fun changesOnlyTheMask() {
        val w = 300; val h = 200
        val image = RgbImage(w, h, IntArray(w * h) { RgbImage.argb(200, it % 256, it / w, 7) })
        val before = image.copy()
        val mask = box(w, h, 290, 5, 10, 12)
        ModelFiller(FakeModel()).fill(image, mask)
        for (i in mask.indices) {
            if (!mask[i]) assertEquals(before.pixels[i], image.pixels[i])
            assertEquals(200, image.pixels[i] ushr 24, "alpha is kept")
        }
        assertTrue(mask.indices.any { mask[it] && before.pixels[it] != image.pixels[it] })
    }

    @Test
    fun takesOffTheColourShiftOfTheModel() {
        val w = 200; val h = 200
        val image = flat(w, h, 128)
        val mask = box(w, h, 90, 90, 20, 20)
        for (i in mask.indices) if (mask[i]) image.pixels[i] = RgbImage.argb(255, 255, 255, 255)
        // Everything comes back 0.025 (about 6 levels) too bright. The true value is 128.
        ModelFiller(FakeModel(paint = 128 / 255f, shift = 0.025f)).fill(image, mask)
        for (i in mask.indices) assertTrue(abs(red(image.pixels[i]) - 128) <= 1, "pixel is ${red(image.pixels[i])}")
    }

    @Test
    fun fillsWhenTheMaskIsLargeOrTheImageIsSmall() {
        for ((w, h) in listOf(20 to 30, 1 to 40, 900 to 50, 500 to 400)) {
            val image = flat(w, h, 255)
            val mask = box(w, h, 0, 0, w, h / 2)
            ModelFiller(FakeModel(paint = 0f)).fill(image, mask)
            // Next to the edge the colour blends towards the white outside, so only most of it is dark.
            val dark = mask.indices.count { mask[it] && red(image.pixels[it]) < 60 }
            assertTrue(dark >= mask.count { it } * 9 / 10, "$w x $h: only $dark dark pixels")
        }
    }

    @Test
    fun aMaskOverTheWholeImageDoesNotCrash() {
        val image = flat(100, 80, 90)
        ModelFiller(FakeModel()).fill(image, BooleanArray(100 * 80) { true })
        assertEquals(flat(100, 80, 90).pixels.toList(), image.pixels.toList())
    }

    @Test
    fun thinLinesStayAtFullResolutionAndThickAreasGetContext() {
        val w = 2000; val h = 1000
        val filler = ModelFiller(FakeModel(size = 512))
        val line = box(w, h, 100, 500, 1500, 20)
        val lineWindows = filler.windows(Region(100, 500, 1500, 20), line, w, h)
        assertTrue(lineWindows.size > 1 && lineWindows.all { it.side == 512 })
        val block = box(w, h, 100, 100, 300, 300)
        assertEquals(listOf(900), filler.windows(Region(100, 100, 300, 300), block, w, h).map { it.side })
    }

    @Test
    fun nearbyStrokesShareARunAndFarOnesDoNot() {
        val w = 800; val h = 400
        val near = box(w, h, 10, 10, 10, 10).also { m -> box(w, h, 30, 12, 8, 8).forEachIndexed { i, b -> if (b) m[i] = true } }
        val far = box(w, h, 10, 10, 10, 10).also { m -> box(w, h, 700, 300, 8, 8).forEachIndexed { i, b -> if (b) m[i] = true } }
        val a = FakeModel()
        ModelFiller(a).fill(flat(w, h, 50), near)
        assertEquals(1, a.runs)
        val b = FakeModel()
        ModelFiller(b).fill(flat(w, h, 50), far)
        assertEquals(2, b.runs)
    }

    @Test
    fun aBrokenPictureIsAnError() {
        assertFailsWith<IllegalStateException> {
            ModelFiller(FakeModel(paint = Float.NaN)).fill(flat(100, 100, 50), box(100, 100, 40, 40, 10, 10))
        }
    }
}
