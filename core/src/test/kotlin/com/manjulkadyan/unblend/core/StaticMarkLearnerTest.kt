package com.manjulkadyan.unblend.core

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StaticMarkLearnerTest {

    /** A panning, textured scene: each frame shows a different part of it. */
    private fun frame(w: Int, h: Int, t: Int): RgbImage {
        val rnd = Random(t)
        val px = IntArray(w * h)
        val ox = t * 37
        val oy = t * 11
        for (y in 0 until h) for (x in 0 until w) {
            val u = x + ox
            val v = y + oy
            val r = 110 + 90 * sin(u / 13.0) * sin(v / 17.0) + rnd.nextInt(-3, 4)
            val g = 100 + 80 * sin((u + 2 * v) / 23.0) + rnd.nextInt(-3, 4)
            val b = 90 + 70 * sin(u / 9.0 + v / 31.0) + rnd.nextInt(-3, 4)
            px[y * w + x] = RgbImage.argb(255, r.toInt().coerceIn(0, 255), g.toInt().coerceIn(0, 255), b.toInt().coerceIn(0, 255))
        }
        return RgbImage(w, h, px)
    }

    private fun segDist(px: Double, py: Double, ax: Double, ay: Double, bx: Double, by: Double): Double {
        val dx = bx - ax; val dy = by - ay
        val t = (((px - ax) * dx + (py - ay) * dy) / (dx * dx + dy * dy)).coerceIn(0.0, 1.0)
        return hypot(px - (ax + t * dx), py - (ay + t * dy))
    }

    /** A word-like mark ("V", "e", "o" strokes), anti-aliased, max strength [peak]. */
    private fun wordAlpha(w: Int, h: Int, peak: Float): FloatArray {
        val a = FloatArray(w * h)
        val stroke = 2.2
        for (y in 0 until h) for (x in 0 until w) {
            var cover = 0.0
            for (sy in 0 until 4) for (sx in 0 until 4) {
                val px = x + (sx + 0.5) / 4
                val py = y + (sy + 0.5) / 4
                val dV = min(segDist(px, py, 2.0, 3.0, 9.0, 21.0), segDist(px, py, 9.0, 21.0, 16.0, 3.0))
                val dE = min(abs(hypot(px - 26.0, py - 15.0) - 6.0), segDist(px, py, 20.0, 15.0, 32.0, 15.0))
                val dO = abs(hypot(px - 42.0, py - 15.0) - 6.0)
                if (min(dV, min(dE, dO)) <= stroke / 2) cover += 1.0 / 16
            }
            a[y * w + x] = (cover * peak).toFloat()
        }
        return a
    }

    private fun stamp(img: RgbImage, x0: Int, y0: Int, w: Int, h: Int, a: FloatArray): RgbImage {
        val out = img.copy()
        for (y in 0 until h) for (x in 0 until w) {
            val al = a[y * w + x]
            if (al <= 0f) continue
            val i = (y0 + y) * img.width + x0 + x
            val p = out.pixels[i]
            fun ch(v: Int) = RgbImage.clamp255(al * 255f + (1 - al) * v)
            out.pixels[i] = RgbImage.argb(255, ch((p shr 16) and 0xFF), ch((p shr 8) and 0xFF), ch(p and 0xFF))
        }
        return out
    }

    private fun maxErr(a: RgbImage, b: RgbImage, r: Region): Pair<Int, Double> {
        var m = 0
        var sum = 0.0
        var n = 0
        for (y in r.y until r.bottom) for (x in r.x until r.right) {
            val p = a.pixels[y * a.width + x]; val q = b.pixels[y * b.width + x]
            for (s in intArrayOf(16, 8, 0)) {
                val d = abs(((p shr s) and 0xFF) - ((q shr s) and 0xFF))
                m = max(m, d); sum += d; n++
            }
        }
        return m to sum / n
    }

    @Test
    fun learnsWordMarkFromMovingFrames() {
        val w = 300; val h = 160
        val mw = 50; val mh = 26
        val mx = w - 30 - mw; val my = h - 24 - mh
        val alpha = wordAlpha(mw, mh, 0.6f)
        val clean = (0 until 12).map { frame(w, h, it) }
        val marked = clean.map { stamp(it, mx, my, mw, mh, alpha) }
        val res = assertNotNull(StaticMarkLearner().learn(marked, cropX = 100, cropY = 50))
        val m = res.mark
        assertTrue(m.learned)
        assertTrue(abs(m.x - 100 - mx) <= 6 && abs(m.y - 50 - my) <= 6, "found at ${m.x},${m.y}")
        // Undo on a frame the learner never saw.
        val unseenClean = frame(w, h, 40)
        val unseen = stamp(unseenClean, mx, my, mw, mh, alpha)
        val local = OverlayMark(m.x - 100, m.y - 50, m.width, m.height, m.alpha, true)
        val fixed = unseen.copy().also { local.apply(it) }
        val (before, beforeMean) = maxErr(unseen, unseenClean, Region(mx, my, mw, mh))
        val (after, afterMean) = maxErr(fixed, unseenClean, Region(mx, my, mw, mh))
        println("learned ${m.width}x${m.height} ratio=${res.edgeRatio} err max $before->$after mean ${"%.2f".format(beforeMean)}->${"%.2f".format(afterMean)}")
        assertTrue(afterMean < beforeMean * 0.25, "mean error should drop a lot")
        assertTrue(after < before / 2, "worst pixel should improve")
    }

    @Test
    fun ignoresVideoWithoutMark() {
        val frames = (0 until 12).map { frame(300, 160, it) }
        assertNull(StaticMarkLearner().learn(frames, 0, 0))
    }

    @Test
    fun ignoresStillSceneDetails() {
        // A still camera: the scene's own edges never move, so nothing should be learned.
        val base = frame(300, 160, 3)
        val frames = (0 until 12).map { t ->
            val rnd = Random(100 + t)
            RgbImage(300, 160, IntArray(base.pixels.size) { i ->
                val p = base.pixels[i]
                val d = rnd.nextInt(-2, 3)
                RgbImage.argb(255, (((p shr 16) and 0xFF) + d).coerceIn(0, 255), (((p shr 8) and 0xFF) + d).coerceIn(0, 255), ((p and 0xFF) + d).coerceIn(0, 255))
            })
        }
        assertNull(StaticMarkLearner().learn(frames, 0, 0))
    }
}
