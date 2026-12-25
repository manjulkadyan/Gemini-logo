package com.manjulkadyan.unblend.core

import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FaceBlurTest {

    /** Stripes [period] pixels wide: strong detail that a weak blur would leave readable. */
    private fun stripes(w: Int, h: Int, period: Int) = RgbImage(w, h, IntArray(w * h) {
        val v = if ((it % w) / period % 2 == 0) 30 else 220
        RgbImage.argb(255, v, v, v)
    })

    private fun noise(w: Int, h: Int, seed: Int = 1): RgbImage {
        val r = Random(seed)
        return RgbImage(w, h, IntArray(w * h) { r.nextInt() })
    }

    /** Darkest to brightest inside the oval. */
    private fun contrast(image: RgbImage, o: Oval): Float {
        val v = buildList {
            for (y in 0 until image.height) for (x in 0 until image.width) {
                if (o.contains(x + 0.5f, y + 0.5f)) add(RgbImage.luma(image.pixels[y * image.width + x]))
            }
        }
        return v.max() - v.min()
    }

    /** Largest change between neighbouring 8 px stripes inside the oval; 190 in the source. */
    private fun stripeSteps(image: RgbImage, o: Oval): Float {
        var most = 0f
        for (y in 0 until image.height) for (x in 0 until image.width - 8) {
            if (!o.contains(x + 0.5f, y + 0.5f) || !o.contains(x + 8.5f, y + 0.5f)) continue
            val i = y * image.width + x
            most = maxOf(most, abs(RgbImage.luma(image.pixels[i]) - RgbImage.luma(image.pixels[i + 8])))
        }
        return most
    }

    @Test
    fun `eye sized detail is gone at every face size`() {
        for (size in listOf(24, 60, 200, 900)) {
            val o = Oval(size * 2f, size * 2f, size * 0.64f, size * 0.72f)
            // An eye is about a fifth of a face wide.
            val src = stripes(size * 4, size * 4, size / 5)
            val out = FaceBlur.blur(src, listOf(o)).image
            assertTrue(contrast(src, o) > 180f)
            assertTrue(contrast(out, o) < 12f, "face of $size px keeps ${contrast(out, o)}")
        }
    }

    @Test
    fun `pixels outside the soft edge do not change`() {
        val src = noise(300, 200)
        val before = src.pixels.copyOf()
        val o = Oval(120f, 90f, 40f, 50f)
        val out = FaceBlur.blur(src, listOf(o)).image
        assertTrue(before.contentEquals(src.pixels), "the source must stay as it was")
        for (y in 0 until 200) for (x in 0 until 300) {
            if (o.distance(x + 0.5f, y + 0.5f) >= 1.13f) assertEquals(src.pixels[y * 300 + x], out.pixels[y * 300 + x])
        }
    }

    @Test
    fun `transparency is kept`() {
        val src = noise(80, 80)
        val out = FaceBlur.blur(src, listOf(Oval(40f, 40f, 30f, 30f))).image
        for (i in src.pixels.indices) assertEquals(src.pixels[i] ushr 24, out.pixels[i] ushr 24)
    }

    @Test
    fun `a flat colour stays flat`() {
        val flat = RgbImage.argb(255, 200, 150, 90)
        val src = RgbImage(500, 500, IntArray(500 * 500) { flat })
        val out = FaceBlur.blur(src, listOf(Oval(250f, 250f, 200f, 220f))).image
        for (p in out.pixels) {
            assertTrue(abs(((p shr 16) and 0xFF) - 200) <= 1 && abs(((p shr 8) and 0xFF) - 150) <= 1 && abs((p and 0xFF) - 90) <= 1)
        }
    }

    @Test
    fun `faces cut off by the image edge are blurred and those outside are skipped`() {
        val src = stripes(200, 200, 8)
        val corner = Oval(0f, 0f, 40f, 40f)
        val edge = Oval(200f, 100f, 40f, 40f)
        val r = FaceBlur.blur(src, listOf(corner, Oval(-300f, 50f, 20f, 20f), edge))
        assertEquals(listOf(Region(0, 0, 40, 40), Region(160, 60, 40, 80)), r.regions)
        // The outermost stripe weighs more here, which tints the edge but shows no stripes.
        for (o in listOf(corner, edge)) assertTrue(stripeSteps(r.image, o) < 20f, "steps of ${stripeSteps(r.image, o)}")
    }

    @Test
    fun `nothing sharp comes back where two faces overlap`() {
        val src = stripes(300, 200, 8)
        val a = Oval(120f, 100f, 50f, 60f)
        val b = Oval(180f, 100f, 50f, 60f)
        val out = FaceBlur.blur(src, listOf(a, b)).image
        assertTrue(contrast(out, a) < 12f)
        assertTrue(contrast(out, b) < 12f)
    }

    @Test
    fun `tiny images work`() {
        for (n in 1..4) FaceBlur.blur(noise(n, n), listOf(Oval(n / 2f, n / 2f, n / 2f, n / 2f)))
    }

    @Test
    fun `the oval takes in the whole face box edge to edge`() {
        val o = Oval.aroundFace(Region(100, 100, 100, 100))
        assertTrue(o.contains(150f, 100f) && o.contains(150f, 200f))
        assertTrue(o.contains(100f, 146f) && o.contains(200f, 146f))
        // Hair above the brows.
        assertTrue(o.contains(150f, 80f))
    }
}
