package com.manjulkadyan.unblend.core

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MarkTrackerTest {
    private val w = 240
    private val h = 320
    private val mw = 46
    private val mh = 22

    /** A "K", an "O" ring and a bar, white and see-through. */
    private val shape = FloatArray(mw * mh) { i ->
        val x = i % mw; val y = i / mw
        val k = x in 3..5 && y in 3..18 || abs(x - 6 - abs(y - 10.5) * 0.9) < 1.6 && y in 3..18
        val ring = abs(hypot(x - 26.0, y - 10.5) - 6.0) < 1.6
        val bar = x in 38..41 && y in 3..18
        if (k || ring || bar) 0.55f else 0f
    }

    /** Textured scene that pans by [pan] pixels per frame, with grain. */
    private fun scene(t: Int, pan: Int): FloatArray {
        val rnd = Random(t)
        return FloatArray(w * h) { i ->
            val u = i % w + t * pan; val v = i / w + t * pan / 3
            (105 + 45 * sin(u / 11.0) * sin(v / 14.0) + 25 * sin((u + 2 * v) / 19.0) + rnd.nextInt(-3, 4)).toFloat()
        }
    }

    private fun frame(t: Int, pan: Int, at: Pair<Int, Int>?): LumaFrame {
        val s = scene(t, pan)
        if (at != null) for (y in 0 until mh) for (x in 0 until mw) {
            val fx = at.first + x; val fy = at.second + y
            if (fx !in 0 until w || fy !in 0 until h) continue
            val a = shape[y * mw + x]
            s[fy * w + fx] = a * 255f + (1 - a) * s[fy * w + fx]
        }
        return LumaFrame(w, h, ByteArray(w * h) { RgbImage.clamp255(s[it]).toByte() })
    }

    private fun track(n: Int, pan: Int, markedAt: Int, box: Region? = null, place: (Int) -> Pair<Int, Int>?): MarkTracker.Result? {
        val (x, y) = place(markedAt)!!
        val r = box ?: Region(x, y, mw, mh)
        val area = MarkedArea(r, BooleanArray(r.width * r.height) { true }, markedAt * STEP)
        // Starts late on purpose: the path must count from the first frame.
        return MarkTracker(frame(markedAt, pan, place(markedAt)), area).track({ block -> for (t in 0 until n) block(500_000 + t * STEP, frame(t, pan, place(t))) })
    }

    private fun assertFollows(path: MarkPath, n: Int, markedAt: Int, place: (Int) -> Pair<Int, Int>?) {
        val (x0, y0) = place(markedAt)!!
        for (t in 0 until n) {
            val i = path.indexAt(t * STEP)
            val p = place(t) ?: continue
            assertTrue(path.isShown(i), "lost at frame $t")
            val off = hypot(path.dx(i) + x0 - p.first, path.dy(i) + y0 - p.second)
            assertTrue(off <= 1.5f, "off by $off at frame $t")
        }
    }

    private val spots = listOf(12 to 20, 180 to 150, 20 to 285, 100 to 90)
    private val jumping = { t: Int -> spots[(t / 15) % spots.size] }

    @Test
    fun followsJumps() {
        val res = assertNotNull(track(60, pan = 5, markedAt = 20, place = jumping))
        assertFollows(res.path, 60, 20, jumping)
        val stops = res.path.stops()
        assertEquals(4, stops.size)
        assertEquals(15 * STEP, stops[1].startUs)
        assertTrue(stops.none { it.drifts })
    }

    @Test
    fun followsJumpsOverStillScene() {
        val res = assertNotNull(track(60, pan = 0, markedAt = 20, place = jumping))
        assertFollows(res.path, 60, 20, jumping)
    }

    @Test
    fun followsDrift() {
        val drift = { t: Int -> 10 + t * 2 to 40 + t * 3 }
        val res = assertNotNull(track(60, pan = 5, markedAt = 30, place = drift))
        assertFollows(res.path, 60, 30, drift)
        assertTrue(res.path.stops().single().drifts)
    }

    @Test
    fun looseBoxNearTheEdgeStillFollows() {
        // The box reaches further than the mark ever can, so later places need it to stick out.
        val res = assertNotNull(track(60, pan = 0, markedAt = 50, box = Region(80, 70, 90, 62), place = jumping))
        assertFollows(res.path, 60, 50, jumping)
    }

    @Test
    fun leavesFramesWithoutTheMarkAlone() {
        val place = { t: Int -> if (t in 20 until 45) null else if (t < 20) spots[0] else spots[1] }
        val res = assertNotNull(track(70, pan = 5, markedAt = 10, place = place))
        assertFollows(res.path, 70, 10, place)
        assertTrue((24 until 41).none { res.path.isShown(it) }, "filled where there is no mark")
    }

    @Test
    fun givesUpWhenTheMarkIsNeverSeenAgain() {
        assertNull(track(60, pan = 5, markedAt = 10) { t -> if (t in 9..11) spots[1] else null })
    }

    @Test
    fun givesUpOnAFlatArea() {
        val grey = LumaFrame(w, h, ByteArray(w * h) { 90 })
        val area = MarkedArea(Region(20, 20, 40, 20), BooleanArray(800) { true })
        assertNull(MarkTracker(grey, area).track({ block -> repeat(20) { block(it * STEP, grey) } }))
    }

    @Test
    fun cutsTheAreaDownToTheStrokes() {
        val res = assertNotNull(track(60, pan = 5, markedAt = 50, box = Region(80, 70, 90, 62), place = jumping))
        val a = res.area
        assertEquals(50 * STEP, a.frameTimeUs)
        for (i in shape.indices) if (shape[i] > 0f) {
            assertTrue(a.contains(100 + i % mw, 90 + i / mw), "stroke pixel ${i % mw},${i / mw} left out")
        }
        assertTrue(a.count < 90 * 62 / 3, "kept ${a.count} of ${90 * 62}")
    }

    @Test
    fun fixMovesTheAreaAlongThePath() {
        val res = assertNotNull(track(60, pan = 5, markedAt = 20, place = jumping))
        val fix = VideoFix(moving = listOf(MovingArea(res.area, res.path)))
        val t = 40
        fun rgb(f: LumaFrame) = RgbImage(w, h, IntArray(w * h) { val v = f.data[it].toInt() and 0xFF; RgbImage.argb(255, v, v, v) })
        val before = rgb(frame(t, 5, jumping(t)))
        val after = before.copy().also { fix.apply(it, t * STEP) }
        val clean = rgb(frame(t, 5, null))
        val (x, y) = jumping(t)
        fun error(img: RgbImage): Float {
            var worst = 0f
            for (yy in y until min(h, y + mh)) for (xx in x until min(w, x + mw)) {
                val i = yy * w + xx
                worst = max(worst, abs(RgbImage.luma(img.pixels[i]) - RgbImage.luma(clean.pixels[i])))
            }
            return worst
        }
        assertTrue(error(after) < error(before) * 0.5f, "${error(before)} -> ${error(after)}")
    }

    private companion object {
        const val STEP = 41_667L
    }
}
