package com.manjulkadyan.unblend.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WatermarkEraserTest {

    /** Smooth gradients plus mild noise, a stand-in for a generated photo. */
    private fun scene(w: Int, h: Int, seed: Int = 1): RgbImage {
        val rnd = Random(seed)
        val px = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val r = 60 + 60 * sin(x / 37.0) + 40 * sin(y / 53.0) + rnd.nextInt(-4, 5)
            val g = 90 + 50 * sin((x + y) / 71.0) + rnd.nextInt(-4, 5)
            val b = 110 + 70 * sin(y / 29.0 + x / 97.0) + rnd.nextInt(-4, 5)
            px[y * w + x] = RgbImage.argb(255, r.toInt().coerceIn(0, 255), g.toInt().coerceIn(0, 255), b.toInt().coerceIn(0, 255))
        }
        return RgbImage(w, h, px)
    }

    /** Composites the logo the way Gemini does: out = a*255 + (1-a)*orig. */
    private fun stamp(img: RgbImage, x0: Int, y0: Int, size: Int, strength: Float = 1f): RgbImage {
        val out = img.copy()
        val t = AlphaTemplate.of(size)
        for (ty in 0 until size) for (tx in 0 until size) {
            val a = (t.alpha[ty * size + tx] * strength).coerceAtMost(1f)
            val i = (y0 + ty) * img.width + x0 + tx
            val p = out.pixels[i]
            fun ch(v: Int) = RgbImage.clamp255(a * 255f + (1 - a) * v)
            out.pixels[i] = RgbImage.argb(255, ch((p shr 16) and 0xFF), ch((p shr 8) and 0xFF), ch(p and 0xFF))
        }
        return out
    }

    private fun maxError(a: RgbImage, b: RgbImage, x0: Int, y0: Int, size: Int): Int {
        var m = 0
        for (y in y0 until y0 + size) for (x in x0 until x0 + size) {
            val p = a.pixels[y * a.width + x]; val q = b.pixels[y * b.width + x]
            for (s in intArrayOf(16, 8, 0)) m = max(m, abs(((p shr s) and 0xFF) - ((q shr s) and 0xFF)))
        }
        return m
    }

    @Test
    fun removesLogoAtStandardGeminiLayout() {
        val clean = scene(900, 700)
        val marked = stamp(clean, 900 - 32 - 48, 700 - 32 - 48, 48)
        val eraser = WatermarkEraser()
        val d = assertNotNull(eraser.detect(marked))
        val result = eraser.remove(marked, d)
        assertEquals(Detection.Match.ORIGINAL, d.match)
        assertEquals(Removal.Method.EXACT, result.method)
        assertTrue(result.changedPixels > 500)
        assertEquals(900 - 32 - 48, d.x)
        assertEquals(700 - 32 - 48, d.y)
        assertEquals(48, d.size)
        assertTrue(maxError(result.image, clean, d.x, d.y, 48) <= 4, "restored pixels should match the original")
    }

    @Test
    fun findsLogoInResizedCopy() {
        // A 1024 px download shrunk to 75%: logo 36 px with a proportional 24 px margin.
        val clean = scene(768, 600, seed = 7)
        val x = 768 - 24 - 36
        val y = 600 - 24 - 36
        val marked = stamp(clean, x, y, 36)
        val eraser = WatermarkEraser()
        val d = assertNotNull(eraser.detect(marked))
        val result = eraser.remove(marked, d)
        assertEquals(Detection.Match.RESIZED, d.match)
        assertEquals(Removal.Method.PARTLY_ESTIMATED, result.method)
        assertTrue(abs(d.x - x) <= 1 && abs(d.y - y) <= 1 && abs(d.size - 36) <= 1, "found $d")
        assertTrue(maxError(result.image, clean, x, y, 36) < maxError(marked, clean, x, y, 36) / 3)
    }

    @Test
    fun findsLogoInCroppedCopy() {
        // Original-size logo, but the right and bottom edges were cropped off.
        val clean = scene(1000, 800, seed = 11)
        val x = 1000 - 13 - 48
        val y = 800 - 21 - 48
        val marked = stamp(clean, x, y, 48)
        val eraser = WatermarkEraser()
        val d = assertNotNull(eraser.detect(marked))
        val result = eraser.remove(marked, d)
        assertEquals(Triple(x, y, 48), Triple(d.x, d.y, d.size))
        assertTrue(maxError(result.image, clean, x, y, 48) <= 4)
    }

    @Test
    fun fitsWeakerLogoStrength() {
        val clean = scene(1400, 1400, seed = 3)
        val x = 1400 - 64 - 96
        val marked = stamp(clean, x, x, 96, strength = 0.6f)
        val eraser = WatermarkEraser()
        val d = assertNotNull(eraser.detect(marked))
        val result = eraser.remove(marked, d)
        assertTrue(abs(d.gain - 0.6f) < 0.08f, "gain ${d.gain}")
        assertTrue(maxError(result.image, clean, x, x, 96) <= 6)
    }

    @Test
    fun leavesCleanImagesAlone() {
        for (seed in 1..4) {
            val clean = scene(1000, 750, seed)
            assertNull(WatermarkEraser().detect(clean), "false positive on seed $seed")
        }
    }

    @Test
    fun findsStaticLogoAcrossVideoFrames() {
        // 720p frame layout: 48 px logo, 72 px margin. Each frame has different content.
        val frames = (1..6).map { stamp(scene(1280, 720, seed = 20 + it), 1280 - 72 - 48, 720 - 72 - 48, 48, 0.9f) }
        val d = assertNotNull(WatermarkEraser().detectInFrames(frames))
        assertEquals(Triple(1280 - 72 - 48, 720 - 72 - 48, 48), Triple(d.x, d.y, d.size))
    }

    @Test
    fun packedAlphaMatchesCpuRemoval() {
        // Mirrors the video shader: decode the packed texel and invert in 0..1 floats.
        val clean = scene(1280, 720, seed = 3)
        val marked = stamp(clean, 1280 - 72 - 48, 720 - 72 - 48, 48)
        val eraser = WatermarkEraser()
        val d = assertNotNull(eraser.detect(marked))
        val cpu = eraser.remove(marked, d).image
        val packed = AlphaUnblender.packAlpha(AlphaUnblender.effectiveAlpha(d))
        val gpu = marked.copy()
        for (ty in 0 until d.size) for (tx in 0 until d.size) {
            val t = packed[ty * d.size + tx]
            val a = (((t shr 16) and 0xFF) + ((t shr 8) and 0xFF) / 255f) / 255f
            if (a <= 0f) continue
            val i = (d.y + ty) * gpu.width + d.x + tx
            val p = gpu.pixels[i]
            fun ch(v: Int) = RgbImage.clamp255(((v / 255f - a) / (1f - a)) * 255f)
            gpu.pixels[i] = RgbImage.argb(255, ch((p shr 16) and 0xFF), ch((p shr 8) and 0xFF), ch(p and 0xFF))
        }
        assertTrue(maxError(gpu, cpu, d.x, d.y, d.size) <= 1, "shader math drifts ${maxError(gpu, cpu, d.x, d.y, d.size)}")
    }

    @Test
    fun brushFillBlendsIntoSurroundings() {
        val w = 200; val h = 150
        val px = IntArray(w * h) { i ->
            val x = i % w; val y = i / w
            RgbImage.argb(255, x, y, 128)
        }
        val img = RgbImage(w, h, px)
        val dirty = img.copy()
        val mask = BooleanArray(w * h)
        for (y in 60 until 90) for (x in 80 until 120) {
            mask[y * w + x] = true
            dirty.pixels[y * w + x] = RgbImage.argb(255, 255, 255, 255)
        }
        val removal = WatermarkEraser().eraseMask(dirty, mask)
        assertEquals(30 * 40, removal.filledPixels)
        assertEquals(Removal.Method.ESTIMATED, removal.method)
        val out = removal.image
        assertTrue(maxError(out, img, 80, 60, 30) <= 6, "fill error ${maxError(out, img, 80, 60, 30)}")
        // Pixels outside the mask are untouched.
        assertEquals(dirty.pixels[0], out.pixels[0])
    }

    @Test
    fun firstCandidateIsTheDetection() {
        val clean = scene(900, 700, seed = 5)
        val marked = stamp(clean, 900 - 32 - 48, 700 - 32 - 48, 48)
        val detector = WatermarkDetector()
        assertEquals(detector.detect(marked), detector.detectAll(marked).first())
        val resized = stamp(scene(768, 600, seed = 7), 768 - 24 - 36, 600 - 24 - 36, 36)
        assertEquals(detector.detect(resized), detector.detectAll(resized).first())
        assertTrue(detector.detectAll(scene(1000, 750, 2)).isEmpty())
    }

    @Test
    fun offersEveryDistinctMark() {
        val clean = scene(1400, 1400, seed = 9)
        val big = 1400 - 192 - 96
        val small = 1400 - 32 - 48
        val marked = stamp(stamp(clean, big, big, 96), small, small, 48)
        val all = WatermarkDetector().detectAll(marked)
        assertEquals(2, all.size, "found $all")
        assertEquals(setOf(Triple(big, big, 96), Triple(small, small, 48)), all.map { Triple(it.x, it.y, it.size) }.toSet())
    }

    @Test
    fun smearGuardPassesGoodRemovals() {
        val eraser = WatermarkEraser()
        val cases = listOf(
            stamp(scene(900, 700), 900 - 32 - 48, 700 - 32 - 48, 48),
            stamp(scene(768, 600, seed = 7), 768 - 24 - 36, 600 - 24 - 36, 36),
            stamp(scene(1000, 800, seed = 11), 1000 - 13 - 48, 800 - 21 - 48, 48),
            stamp(scene(1400, 1400, seed = 3), 1400 - 64 - 96, 1400 - 64 - 96, 96, strength = 0.6f),
        )
        for ((i, marked) in cases.withIndex()) {
            val d = assertNotNull(eraser.detect(marked))
            val report = RemovalCheck.assess(marked, eraser.remove(marked, d).image, d)
            assertTrue(!report.worse, "case $i flagged: $report")
        }
    }

    /** Something next to the mark was erased first, and the fill took half of the mark with it. */
    @Test
    fun removesWhatIsLeftOfAPartlyFilledMark() {
        val eraser = WatermarkEraser()
        val untouched = stamp(scene(900, 700), 900 - 32 - 48, 700 - 32 - 48, 48)
        val resized = stamp(scene(768, 600, seed = 7), 768 - 24 - 36, 600 - 24 - 36, 36)
        for (marked in listOf(untouched, resized)) {
            val d = assertNotNull(eraser.detect(marked))
            assertEquals(if (marked === resized) Detection.Match.RESIZED else Detection.Match.ORIGINAL, d.match)
            val half = d.x + d.size / 2
            val area = MarkedArea(Region(half - 60, d.y - 20, 60, d.size + 40), BooleanArray(60 * (d.size + 40)) { true })
            val filled = eraser.eraseMask(marked, area.fullMask(marked.width, marked.height)).image
            val r = eraser.remove(filled, d, area)
            for (y in 0 until marked.height) for (x in 0 until marked.width) if (area.contains(x, y)) {
                assertEquals(filled.pixels[y * marked.width + x], r.image.pixels[y * marked.width + x], "filled pixel $x,$y")
            }
            assertTrue(r.changedPixels in 1 until eraser.remove(marked, d).changedPixels)
            assertTrue(!RemovalCheck.assess(filled, r.image, d, area).worse)
            // The other half ends up exactly as it does without the earlier fill.
            if (marked === untouched) {
                val whole = eraser.remove(marked, d).image
                for (y in d.y until d.y + d.size) for (x in half until d.x + d.size) {
                    assertEquals(whole.pixels[y * marked.width + x], r.image.pixels[y * marked.width + x], "unfilled pixel $x,$y")
                }
            }
        }
    }

    @Test
    fun refillTakesOutTheWhiteAnEarlierEraseCopiedFromTheMark() {
        val clean = scene(900, 700)
        val x0 = 900 - 32 - 48; val y0 = 700 - 32 - 48
        val marked = stamp(clean, x0, y0, 48)
        val eraser = WatermarkEraser()
        val d = assertNotNull(eraser.detect(marked))
        // The left half of the mark is erased, up to its middle, where it is brightest.
        val area = MarkedArea(Region(x0 - 20, y0 - 10, 44, 68), BooleanArray(44 * 68) { true })
        val erased = eraser.eraseMask(marked, area.fullMask(900, 700)).image
        val before = eraser.remove(erased, d, area).image
        val after = before.copy().also { eraser.refill(it, d, area) }
        fun error(img: RgbImage) = maxError(img, clean, x0, y0, 48)
        assertTrue(error(after) < error(before) / 2, "before ${error(before)}, after ${error(after)}")
        for (y in 0 until 700) for (x in 0 until 900) if (!area.contains(x, y)) {
            assertEquals(before.pixels[y * 900 + x], after.pixels[y * 900 + x])
        }
        // An erase somewhere else stays as it is.
        val far = MarkedArea(Region(100, 100, 50, 50), BooleanArray(2500) { true })
        assertTrue(before.copy().also { eraser.refill(it, d, far) }.pixels.contentEquals(before.pixels))
    }

    @Test
    fun markCountsAsGoneOnlyWhenNearlyAllOfItIsFilled() {
        val marked = stamp(scene(900, 700), 900 - 32 - 48, 700 - 32 - 48, 48)
        val m = OverlayMark.from(assertNotNull(WatermarkEraser().detect(marked)))
        fun box(x: Int, y: Int, w: Int, h: Int) = MarkedArea(Region(x, y, w, h), BooleanArray(w * h) { true })
        assertTrue(m.isCoveredBy(box(m.x - 5, m.y - 5, 58, 58)))
        assertTrue(!m.isCoveredBy(box(m.x, m.y, 24, 48)), "half of it")
        assertTrue(!m.isCoveredBy(box(100, 100, 200, 200)), "somewhere else")
    }

    @Test
    fun smearGuardCatchesRemovalWhereThereIsNoMark() {
        // A wrong guess: full-strength removal on a spot with no logo leaves a dark sparkle.
        val clean = scene(900, 700, seed = 4)
        val d = Detection(900 - 32 - 48, 700 - 32 - 48, 48, 0f, gain = 1f)
        val report = RemovalCheck.assess(clean, WatermarkEraser().remove(clean, d).image, d)
        assertTrue(report.worse, "not flagged: $report")
    }

    @Test
    fun smearGuardCatchesOverStrongRemoval() {
        // The logo is there, but removing it at far too much strength scars the image.
        val clean = scene(900, 700, seed = 6)
        val x = 900 - 32 - 48
        val marked = stamp(clean, x, 700 - 32 - 48, 48, strength = 0.5f)
        val d = Detection(x, 700 - 32 - 48, 48, 0f, gain = 1.6f)
        val report = RemovalCheck.assess(marked, WatermarkEraser().remove(marked, d).image, d)
        assertTrue(report.worse, "not flagged: $report")
    }
}
