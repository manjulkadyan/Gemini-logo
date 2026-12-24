package com.manjulkadyan.unblend.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Brightness of one video frame, one byte per pixel, upright. */
class LumaFrame(val width: Int, val height: Int, val data: ByteArray) {
    init {
        require(data.size >= width * height) { "Buffer is smaller than ${width}x$height" }
    }

    fun at(x: Int, y: Int): Int = data[y * width + x].toInt() and 0xFF

    companion object {
        fun of(image: RgbImage): LumaFrame {
            val l = image.luminance()
            return LumaFrame(image.width, image.height, ByteArray(l.size) { RgbImage.clamp255(l[it]).toByte() })
        }
    }
}

/** Plays a video's frames in order. Called more than once, each time from the start. */
fun interface FrameSource {
    fun forEach(block: (timeUs: Long, frame: LumaFrame) -> Unit)
}

/**
 * Follows a mark that jumps between places or glides over a video, starting from one
 * frame in which a person marked it. The mark must keep its size and shape.
 *
 * What stays the same wherever the mark goes is the direction of its edges; the scene
 * behind it does not. So the tracker compares edge directions at the mark's strongest
 * edge pixels only:
 *
 * 1. First pass: look near the last place, and over the whole frame when that match is
 *    poor or it is time for a check.
 * 2. The scene that was behind the mark in the marked frame is taken out of the outline,
 *    from the moment the mark left or reached that place, or else by lining up the matched
 *    patches and taking their median.
 * 3. Second pass: the same search with this cleaner outline gives the final path.
 */
class MarkTracker(private val marked: LumaFrame, private val drawn: MarkedArea) {

    private val region = drawn.region
    private val mask = drawn.mask

    /** Least shrinking for the whole-frame search, which keeps large frames affordable. */
    private val finest = max(1, ceil(sqrt(marked.width.toFloat() * marked.height / MAX_SEARCH_PIXELS)).toInt())

    init {
        require(region.x >= 0 && region.y >= 0 && region.right <= marked.width && region.bottom <= marked.height) { "Region leaves the frame" }
    }

    /**
     * The [path] of the mark and the [area] to clean along it. The area is the drawn one cut
     * down to the mark's own strokes when they came out clearly, so more of the picture stays.
     */
    class Result(val path: MarkPath, val area: MarkedArea)

    /** Follows the mark. Null when it has too little outline or is hardly ever found again. */
    fun track(source: FrameSource, onProgress: (pass: Int, timeUs: Long) -> Unit = { _, _ -> }): Result? {
        val rough = Outline.of(marked, region, mask, finest) ?: return null
        val watch = Watch()
        val firstPool = PatchPool()
        val first = run(source, rough, firstPool, watch) { onProgress(0, it) }
        if (first.isEmpty()) return null
        val change = watch.outline()
        var pool = PatchPool()
        var second = run(source, change ?: firstPool.outline(region, finest) ?: rough, pool) { onProgress(1, it) }
        if (!settled(second)) {
            // The change at the marked place was no good, or left the outline incomplete.
            val better = (if (change != null && found(second) < second.size / 2) firstPool else pool).outline(region, finest)
            if (better != null) {
                val lastPool = PatchPool()
                val third = run(source, better, lastPool) { onProgress(2, it) }
                if (found(third) > found(second)) { second = third; pool = lastPool }
            }
        }
        if (found(second) < max(1, (second.size * MIN_HITS).toInt())) return null
        return Result(toPath(second), strokes(pool) ?: drawn)
    }

    /**
     * The drawn area cut down to the mark itself. The lined-up edges say how brightness
     * changes from pixel to pixel; adding them up again gives the mark on an empty
     * background, solid parts included.
     */
    private fun strokes(pool: PatchPool): MarkedArea? {
        val (gx, gy) = pool.edges(region) ?: return null
        val w = region.width
        val h = region.height
        val v = MarkShapeSolver.solve(gx, gy, w, h)
        val peak = FloatArray(v.size) { abs(v[it]) }.apply { sort() }.let { it[(it.size * 0.99f).toInt().coerceAtMost(it.size - 1)] }
        if (peak < MIN_PEAK) return null
        val limit = max(MIN_EDGE / 2, peak * STROKE_SHARE)
        val tight = BooleanArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            if (abs(v[y * w + x]) < limit) continue
            for (yy in max(0, y - GROW)..min(h - 1, y + GROW)) for (xx in max(0, x - GROW)..min(w - 1, x + GROW)) tight[yy * w + xx] = true
        }
        for (i in tight.indices) tight[i] = tight[i] && mask[i]
        if (tight.count { it } !in MIN_POINTS..(drawn.count * MAX_STROKES).toInt()) return null
        return MarkedArea(region, tight, drawn.frameTimeUs)
    }


    private fun found(hits: List<Hit>) = hits.count { it.score >= SURE }

    private fun settled(hits: List<Hit>) = found(hits) >= hits.size * ENOUGH_HITS

    private class Hit(val timeUs: Long, val x: Float, val y: Float, val score: Float)

    private fun run(source: FrameSource, outline: Outline, pool: PatchPool, watch: Watch? = null, onFrame: (Long) -> Unit): List<Hit> {
        val hits = ArrayList<Hit>()
        val shrink = outline.shrink
        val coarse = Grad(marked.width / shrink, marked.height / shrink, outline.coarseW / 2, outline.coarseH / 2)
        var last: Hit? = null
        var sinceCheck = 0
        var lost = 0
        source.forEach { timeUs, f ->
            onFrame(timeUs)
            if (f.width != marked.width || f.height != marked.height) return@forEach
            watch?.see(f, outline)
            val near = last?.takeIf { it.score >= SURE }?.let { refine(f, outline, it.x.roundToInt(), it.y.roundToInt(), NEAR, timeUs) }
            val poor = near == null || near.score < SURE || near.score < last!!.score - DROP
            var hit = near
            // Once the mark has been gone for a while, look for it in every third frame only.
            val due = if (poor) lost < LOST_AFTER || lost % 3 == 0 else ++sinceCheck >= CHECK_EVERY
            if (due) {
                sinceCheck = 0
                coarse.fill(f, shrink)
                for ((cx, cy) in search(coarse, outline)) {
                    val far = refine(f, outline, cx * shrink, cy * shrink, shrink + 1, timeUs)
                    if (hit == null || far.score > hit.score + (if (hit === near) SWITCH else 0f)) hit = far
                }
            }
            if (hit == null) hit = Hit(timeUs, region.x.toFloat(), region.y.toFloat(), 0f)
            hits += hit
            // A poor frame keeps the last sure place as the one to look near.
            lost = if (hit.score >= SURE) 0 else lost + 1
            if (hit.score >= SURE) {
                last = hit
                pool.offer(f, hit.x.roundToInt(), hit.y.roundToInt(), region)
            }
        }
        return hits
    }

    /** The best few places in the whole frame, in coarse pixels. They may stick out of it. */
    private fun search(g: Grad, o: Outline): List<Pair<Int, Int>> {
        val w = g.w - o.coarseW
        val h = g.h - o.coarseH
        if (w < 0 || h < 0) return emptyList()
        val n = o.cx.size
        val at = IntArray(n) { o.cy[it] * g.w + o.cx[it] }
        val bx = IntArray(TOP); val by = IntArray(TOP); val bs = FloatArray(TOP) { -1f }
        for (y in 0..h) for (x in 0..w) {
            val base = y * g.w + x
            var dot = 0f
            var energy = 0f
            for (k in 0 until n) {
                val i = base + at[k]
                val gx = g.gx[i]; val gy = g.gy[i]
                dot += gx * o.cgx[k] + gy * o.cgy[k]
                energy += gx * gx + gy * gy
            }
            if (dot <= 0f) continue
            val s = dot / (o.coarseNorm * sqrt(energy + n * FLOOR))
            if (s <= bs[TOP - 1]) continue
            // Neighbours of a better place are the same peak.
            var same = -1
            for (k in 0 until TOP) if (bs[k] >= 0f && abs(bx[k] - x) <= 2 && abs(by[k] - y) <= 2) { same = k; break }
            if (same >= 0 && bs[same] >= s) continue
            var k = if (same >= 0) same else TOP - 1
            while (k > 0 && bs[k - 1] < s) { bs[k] = bs[k - 1]; bx[k] = bx[k - 1]; by[k] = by[k - 1]; k-- }
            bs[k] = s; bx[k] = x; by[k] = y
        }
        return (0 until TOP).filter { bs[it] > 0f }.map { bx[it] - g.padX to by[it] - g.padY }
    }

    /** Best full-size place within [radius] of ([x0], [y0]), with a sub-pixel peak. */
    private fun refine(f: LumaFrame, o: Outline, x0: Int, y0: Int, radius: Int, timeUs: Long): Hit {
        // A loosely drawn box may stick out of the frame when the mark sits near the side.
        val minX = -region.width / 2
        val minY = -region.height / 2
        val maxX = f.width - region.width - minX
        val maxY = f.height - region.height - minY
        var x = x0.coerceIn(minX, maxX)
        var y = y0.coerceIn(minY, maxY)
        var best = o.score(f, x, y)
        if (radius > 2) {
            // Edges are a few pixels wide, so a grid of 2 cannot step over the peak.
            val ox = x; val oy = y
            for (yy in max(minY, oy - radius)..min(maxY, oy + radius) step 2) for (xx in max(minX, ox - radius)..min(maxX, ox + radius) step 2) {
                val s = o.score(f, xx, yy)
                if (s > best) { best = s; x = xx; y = yy }
            }
        }
        while (true) {
            var bx = x; var by = y
            for (yy in max(minY, y - 1)..min(maxY, y + 1)) for (xx in max(minX, x - 1)..min(maxX, x + 1)) {
                val s = o.score(f, xx, yy)
                if (s > best) { best = s; bx = xx; by = yy }
            }
            if (bx == x && by == y) break
            x = bx; y = by
        }
        val fx = if (x in minX + 1 until maxX) peak(o.score(f, x - 1, y), best, o.score(f, x + 1, y)) else 0f
        val fy = if (y in minY + 1 until maxY) peak(o.score(f, x, y - 1), best, o.score(f, x, y + 1)) else 0f
        return Hit(timeUs, x + fx, y + fy, best)
    }

    private fun peak(a: Float, b: Float, c: Float): Float {
        val d = a - 2 * b + c
        return if (d >= -1e-6f) 0f else (0.5f * (a - c) / d).coerceIn(-0.5f, 0.5f)
    }

    // From hits to a path --------------------------------------------------------

    private fun toPath(hits: List<Hit>): MarkPath {
        val n = hits.size
        val sure = sureFrames(hits)
        val x = FloatArray(n) { hits[it].x }
        val y = FloatArray(n) { hits[it].y }
        val shown = sure.copyOf()

        // A mark over a bright or busy scene can be lost for a while. Take the place from
        // before or after the gap. It is still at the one before only while it matches there
        // about as well as it just did.
        var i = 0
        while (i < n) {
            if (sure[i]) { i++; continue }
            var end = i
            while (end < n && !sure[end]) end++
            val before = i - 1
            val after = if (end < n) end else -1
            val gapUs = hits[min(end, n - 1)].timeUs - hits[max(before, 0)].timeUs
            val same = before >= 0 && after >= 0 && hypot(x[after] - x[before], y[after] - y[before]) <= NEAR
            if (same || gapUs <= MAX_GAP_US) {
                var switched = before < 0
                for (k in i until end) {
                    if (same) {
                        val t = (k - before).toFloat() / (after - before)
                        x[k] = x[before] + t * (x[after] - x[before]); y[k] = y[before] + t * (y[after] - y[before])
                    } else {
                        if (!switched && after >= 0) {
                            val stays = hypot(hits[k].x - x[before], hits[k].y - y[before]) <= NEAR && hits[k].score >= hits[before].score - DROP
                            switched = !stays
                        }
                        val from = if (switched || before < 0) after else before
                        x[k] = x[from]; y[k] = y[from]
                    }
                    shown[k] = true
                }
            } else {
                // It really was gone. It may have faded, so clean a few frames at both ends.
                if (before >= 0) for (k in i until min(end, i + PAD)) { x[k] = x[before]; y[k] = y[before]; shown[k] = true }
                if (after >= 0) for (k in max(i, end - PAD) until end) { x[k] = x[after]; y[k] = y[after]; shown[k] = true }
            }
            i = end
        }
        steady(x, y, shown)
        return MarkPath(
            LongArray(n) { hits[it].timeUs - hits[0].timeUs },
            FloatArray(n) { x[it] - region.x }, FloatArray(n) { y[it] - region.y }, shown,
        )
    }

    /**
     * Frames whose place can be trusted: strong matches, and runs of fair matches that
     * agree with each other from frame to frame, which chance matches do not.
     */
    private fun sureFrames(hits: List<Hit>): BooleanArray {
        val sure = BooleanArray(hits.size) { hits[it].score >= SURE }
        var from = 0
        while (from < hits.size) {
            var to = from
            while (to < hits.size && hits[to].score >= FAIR &&
                (to == from || hypot(hits[to].x - hits[to - 1].x, hits[to].y - hits[to - 1].y) <= NEAR)
            ) to++
            if (to - from >= FAIR_RUN) for (k in from until to) sure[k] = true
            from = max(to, from + 1)
        }
        return sure
    }

    /** Holds a resting mark perfectly still and takes the shake out of a gliding one. */
    private fun steady(x: FloatArray, y: FloatArray, shown: BooleanArray) {
        val n = x.size
        var from = 0
        while (from < n) {
            if (!shown[from]) { from++; continue }
            var to = from + 1
            while (to < n && shown[to] && hypot(x[to] - x[to - 1], y[to] - y[to - 1]) <= MarkPath.JUMP_PX) to++
            val xs = x.copyOfRange(from, to)
            val ys = y.copyOfRange(from, to)
            val mx = xs.sortedArray().let { it[it.size / 2] }
            val my = ys.sortedArray().let { it[it.size / 2] }
            val away = xs.indices.count { hypot(xs[it] - mx, ys[it] - my) > MarkPath.STILL_PX }
            if (away <= xs.size / 50) {
                for (k in from until to) { x[k] = mx; y[k] = my }
            } else {
                for (k in xs.indices) {
                    val r = min(2, min(k, xs.size - 1 - k))
                    x[from + k] = (k - r..k + r).map { xs[it] }.sorted()[r]
                    y[from + k] = (k - r..k + r).map { ys[it] }.sorted()[r]
                }
            }
            from = to
        }
    }

    /** Edge strengths of a shrunk frame, with an empty margin all round. */
    private class Grad(private val inW: Int, private val inH: Int, val padX: Int, val padY: Int) {
        val w = inW + 2 * padX
        val h = inH + 2 * padY
        val gx = FloatArray(w * h)
        val gy = FloatArray(w * h)
        private val small = FloatArray(inW * inH)

        fun fill(f: LumaFrame, s: Int) {
            shrink(f, inW, inH, s, small)
            for (y in 1 until inH - 1) for (x in 1 until inW - 1) {
                val i = y * inW + x
                val o = (y + padY) * w + x + padX
                gx[o] = clip(small[i + 1] - small[i - 1]); gy[o] = clip(small[i + inW] - small[i - inW])
            }
        }
    }

    /** The mark's strongest edge pixels, at full size and shrunk for the whole-frame search. */
    private class Outline(
        val fx: IntArray, val fy: IntArray, val fgx: FloatArray, val fgy: FloatArray,
        val cx: IntArray, val cy: IntArray, val cgx: FloatArray, val cgy: FloatArray,
        val coarseW: Int, val coarseH: Int, val shrink: Int,
    ) {
        private val norm = norm(fgx, fgy)
        val coarseNorm = norm(cgx, cgy)

        /**
         * Agreement of the frame's edges at ([x], [y]) with the outline, 1 being perfect.
         * Parts off the frame are left out, unless that is most of the mark.
         */
        fun score(f: LumaFrame, x: Int, y: Int): Float {
            val w = f.width
            val d = f.data
            var dot = 0f
            var energy = 0f
            var hidden = 0f
            var seen = 0
            for (k in fx.indices) {
                val px = x + fx[k]; val py = y + fy[k]
                if (px < 1 || py < 1 || px >= w - 1 || py >= f.height - 1) {
                    hidden += fgx[k] * fgx[k] + fgy[k] * fgy[k]
                    continue
                }
                seen++
                val i = py * w + px
                val gx = clip(((d[i + 1].toInt() and 0xFF) - (d[i - 1].toInt() and 0xFF)).toFloat())
                val gy = clip(((d[i + w].toInt() and 0xFF) - (d[i - w].toInt() and 0xFF)).toFloat())
                dot += gx * fgx[k] + gy * fgy[k]
                energy += gx * gx + gy * gy
            }
            val total = norm * norm
            if (hidden > total * MAX_HIDDEN) return 0f
            return dot / sqrt((total - hidden) * (energy + seen * FLOOR))
        }

        companion object {
            fun of(f: LumaFrame, r: Region, mask: BooleanArray?, finest: Int): Outline? {
                val gx = FloatArray(r.width * r.height)
                val gy = FloatArray(gx.size)
                patchGrad(f, r.x, r.y, r.width, r.height, gx, gy)
                clip(gx); clip(gy)
                return build(gx, gy, r.width, r.height, mask, finest)
            }

            /** [gx]/[gy] are the edges of the marked rectangle; null if it is almost flat. */
            fun build(gx: FloatArray, gy: FloatArray, w: Int, h: Int, mask: BooleanArray?, finest: Int): Outline? {
                val full = strongest(gx, gy, w, h, mask, FULL_POINTS) ?: return null
                // Shrink by the size of the mark, not of the box, which may be much larger.
                val side = min(extent(full) { it % w }, extent(full) { it / w })
                val s = max(finest, side / COARSE_SIDE).coerceAtMost(max(1, min(w, h) / 4))
                val cw = w / s
                val ch = h / s
                val sx = FloatArray(cw * ch)
                val sy = FloatArray(cw * ch)
                for (y in 0 until ch) for (x in 0 until cw) {
                    var ax = 0f; var ay = 0f; var n = 0
                    for (yy in y * s until y * s + s) for (xx in x * s until x * s + s) {
                        val i = yy * w + xx
                        if (mask != null && !mask[i]) continue
                        ax += gx[i]; ay += gy[i]; n++
                    }
                    if (n > 0) { sx[y * cw + x] = clip(ax / (s * s) * s); sy[y * cw + x] = clip(ay / (s * s) * s) }
                }
                val small = strongest(sx, sy, cw, ch, null, COARSE_POINTS) ?: return null
                fun pick(a: FloatArray, idx: IntArray) = FloatArray(idx.size) { a[idx[it]] }
                fun xs(idx: IntArray, w: Int) = IntArray(idx.size) { idx[it] % w }
                fun ys(idx: IntArray, w: Int) = IntArray(idx.size) { idx[it] / w }
                return Outline(
                    xs(full, w), ys(full, w), pick(gx, full), pick(gy, full),
                    xs(small, cw), ys(small, cw), pick(sx, small), pick(sy, small), cw, ch, s,
                )
            }

            /** Length that holds most of the points, leaving out stray ones. */
            private inline fun extent(points: IntArray, of: (Int) -> Int): Int {
                val v = IntArray(points.size) { of(points[it]) }.apply { sort() }
                return (v[v.size * 9 / 10] - v[v.size / 10]) * 5 / 4 + 1
            }

            private fun strongest(gx: FloatArray, gy: FloatArray, w: Int, h: Int, mask: BooleanArray?, limit: Int): IntArray? {
                val e = FloatArray(w * h) { if (mask != null && !mask[it]) 0f else gx[it] * gx[it] + gy[it] * gy[it] }
                val idx = e.indices.filter { e[it] >= MIN_EDGE * MIN_EDGE }.sortedByDescending { e[it] }.take(limit)
                return if (idx.size < MIN_POINTS) null else idx.toIntArray()
            }

            private fun norm(a: FloatArray, b: FloatArray): Float {
                var s = 0f
                for (i in a.indices) s += a[i] * a[i] + b[i] * b[i]
                return sqrt(s)
            }
        }
    }

    /**
     * Watches the marked place for the moment the mark leaves or arrives. The scene hardly
     * changes in that quarter of a second, so the difference of the two is the mark alone.
     * This is what tells mark from scene when the camera stands still.
     */
    private inner class Watch {
        private inner class Seen(val score: Float) {
            val gx = FloatArray(region.width * region.height)
            val gy = FloatArray(gx.size)
        }
        private val recent = ArrayDeque<Seen>()
        private var best = 0f
        private var with: Seen? = null
        private var without: Seen? = null

        fun see(f: LumaFrame, o: Outline) {
            val now = Seen(o.score(f, region.x, region.y))
            patchGrad(f, region.x, region.y, region.width, region.height, now.gx, now.gy)
            for (old in recent) {
                if (max(now.score, old.score) < SURE) continue
                val change = abs(now.score - old.score)
                if (change <= best) continue
                best = change
                with = if (now.score > old.score) now else old
                without = if (now.score > old.score) old else now
            }
            recent.addLast(now)
            if (recent.size > LAG) recent.removeFirst()
        }

        fun outline(): Outline? {
            if (best < DROP) return null
            val a = with ?: return null
            val b = without ?: return null
            val gx = FloatArray(a.gx.size) { clip(a.gx[it] - b.gx[it]) }
            val gy = FloatArray(a.gy.size) { clip(a.gy[it] - b.gy[it]) }
            return Outline.build(gx, gy, region.width, region.height, mask, finest)
        }
    }

    /**
     * Lined-up edge patches from the first pass. A few are kept per place the mark was
     * at, so a long rest in one place does not make the scene behind it look like mark.
     */
    private class PatchPool {
        private class Patch(val x: Int, val y: Int, val gx: FloatArray, val gy: FloatArray)
        private val patches = ArrayList<Patch>()
        private var stride = 1
        private var seen = 0
        private var lastX = Int.MIN_VALUE / 2
        private var lastY = 0

        fun offer(f: LumaFrame, x: Int, y: Int, r: Region) {
            val moved = hypot((x - lastX).toFloat(), (y - lastY).toFloat()) >= min(r.width, r.height) / 4f
            if (!moved && ++seen % stride != 0) return
            lastX = x; lastY = y
            val gx = FloatArray(r.width * r.height)
            val gy = FloatArray(gx.size)
            patchGrad(f, x, y, r.width, r.height, gx, gy)
            patches += Patch(x, y, gx, gy)
            if (patches.size > LIMIT) { thin(); stride *= 2 }
        }

        /** Drops patches from the most crowded places first. */
        private fun thin() {
            while (patches.size > LIMIT / 2) {
                val crowd = patches.groupBy { (it.x / 16) to (it.y / 16) }.values.maxByOrNull { it.size }!!
                patches.remove(crowd[crowd.size / 2])
            }
        }

        fun outline(r: Region, finest: Int): Outline? {
            val (gx, gy) = edges(r) ?: return null
            clip(gx); clip(gy)
            // Pixels outside the drawn mask are allowed here: what lines up everywhere is mark.
            return Outline.build(gx, gy, r.width, r.height, null, finest)
        }

        /** Edges common to the patches, sideways and downwards. */
        fun edges(r: Region): Pair<FloatArray, FloatArray>? {
            if (patches.size < MIN_PATCHES) return null
            val groups = patches.groupBy { (it.x / 16) to (it.y / 16) }.values
            val share = max(3, MIN_PATCHES / groups.size + 1)
            val used = groups.flatMap { g -> if (g.size <= share) g else List(share) { g[it * g.size / share] } }
            if (used.size < MIN_PATCHES) return null
            val buf = FloatArray(used.size)
            // Scene edges differ from patch to patch. A median that is small beside that
            // spread is chance, not mark.
            val doubt = CHANCE / sqrt(used.size.toFloat())
            fun median(i: Int, of: (Patch) -> FloatArray): Float {
                for (k in used.indices) buf[k] = of(used[k])[i]
                buf.sort()
                val m = buf[buf.size / 2]
                for (k in buf.indices) buf[k] = abs(buf[k] - m)
                buf.sort()
                return if (abs(m) < doubt * buf[buf.size / 2]) 0f else m
            }
            val gx = FloatArray(r.width * r.height) { i -> median(i) { it.gx } }
            val gy = FloatArray(gx.size) { i -> median(i) { it.gy } }
            return gx to gy
        }

        private companion object {
            const val LIMIT = 48
            const val MIN_PATCHES = 7
            /** About two standard errors of a median, counted in typical distances from it. */
            const val CHANCE = 3.7f
        }
    }

    internal companion object {
        /** Match from which a frame counts as found. */
        private const val SURE = 0.6f
        /** Match from which a frame counts when its neighbours agree. */
        private const val FAIR = 0.43f
        /** Brightness the mark must add or take away for its shape to be trusted. */
        private const val MIN_PEAK = 12f
        /** Share of the mark's peak brightness that still counts as mark. */
        private const val STROKE_SHARE = 0.12f
        /** Pixels added round the strokes, for compression noise and sub-pixel motion. */
        private const val GROW = 3
        private const val MAX_STROKES = 0.9f
        private const val FAIR_RUN = 5
        private const val ENOUGH_HITS = 0.97f
        /** Share of the mark's outline that may be off the frame. */
        private const val MAX_HIDDEN = 0.5f
        /** A drop this large from the last match triggers a whole-frame search. */
        private const val DROP = 0.12f
        /** How much better a far place must match to leave the near one. */
        private const val SWITCH = 0.08f
        private const val CHECK_EVERY = 12
        private const val LOST_AFTER = 6
        /** Frames cleaned before the mark is first seen and after it is last seen. */
        private const val PAD = 3
        private const val NEAR = 6
        /** Frames over which a mark may fade in or out. */
        private const val LAG = 6
        private const val TOP = 5
        private const val MIN_HITS = 0.1f
        private const val MAX_GAP_US = 700_000L
        private const val MAX_SEARCH_PIXELS = 250_000
        private const val COARSE_SIDE = 10
        private const val COARSE_POINTS = 96
        private const val FULL_POINTS = 1200
        private const val MIN_POINTS = 24
        private const val MIN_EDGE = 6f
        /** Strong scene edges count no more than the mark's own. */
        private const val CLIP = 48f
        /** Keeps noise in flat areas from looking like a match. */
        private const val FLOOR = 36f

        private fun clip(v: Float) = v.coerceIn(-CLIP, CLIP)

        private fun clip(a: FloatArray) { for (i in a.indices) a[i] = clip(a[i]) }

        private fun patchGrad(f: LumaFrame, x0: Int, y0: Int, w: Int, h: Int, gx: FloatArray, gy: FloatArray) {
            for (y in 0 until h) for (x in 0 until w) {
                val px = x0 + x; val py = y0 + y
                if (px < 1 || py < 1 || px >= f.width - 1 || py >= f.height - 1) continue
                gx[y * w + x] = (f.at(px + 1, py) - f.at(px - 1, py)).toFloat()
                gy[y * w + x] = (f.at(px, py + 1) - f.at(px, py - 1)).toFloat()
            }
        }

        private fun shrink(f: LumaFrame, w: Int, h: Int, s: Int, out: FloatArray) {
            val area = (s * s).toFloat()
            for (y in 0 until h) for (x in 0 until w) {
                var sum = 0
                for (yy in y * s until y * s + s) {
                    val o = yy * f.width
                    for (xx in o + x * s until o + x * s + s) sum += f.data[xx].toInt() and 0xFF
                }
                out[y * w + x] = sum / area
            }
        }
    }
}

/** Rebuilds brightness from its changes between neighbours, with zero all round the rectangle. */
internal object MarkShapeSolver {

    /** [gx] and [gy] are differences over two pixels, as in `value(x + 1) - value(x - 1)`. */
    fun solve(gx: FloatArray, gy: FloatArray, w: Int, h: Int): FloatArray {
        // Least squares fit: the Laplacian of the result equals the divergence of the edges.
        val div = FloatArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x
            fun step(g: FloatArray, a: Int, b: Int) = (g[a] + g[b]) / 4f
            var d = 0f
            if (x < w - 1) d += step(gx, i, i + 1)
            if (x > 0) d -= step(gx, i - 1, i)
            if (y < h - 1) d += step(gy, i, i + w)
            if (y > 0) d -= step(gy, i - w, i)
            div[i] = d
        }
        val v = FloatArray(w * h)
        val n = min(w, h)
        val omega = (2.0 / (1.0 + sin(PI / (n + 1)))).toFloat()
        repeat(min(400, 4 * n)) {
            for (y in 0 until h) for (x in 0 until w) {
                val i = y * w + x
                val sum = (if (x > 0) v[i - 1] else 0f) + (if (x < w - 1) v[i + 1] else 0f) +
                    (if (y > 0) v[i - w] else 0f) + (if (y < h - 1) v[i + w] else 0f)
                v[i] += omega * ((sum - div[i]) / 4f - v[i])
            }
        }
        return v
    }
}
