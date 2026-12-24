package com.manjulkadyan.unblend.core

import java.util.stream.IntStream
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sin

/**
 * Fills a marked area from the colours around its edge, for video. Each pixel looks out in
 * [RAYS] directions and mixes the colours it meets, near ones counting more. The result is
 * smooth and joins the picture at the edge.
 *
 * Every pixel is worked out on its own from the untouched frame, so a phone's GPU can do it
 * for each frame while the video is encoded. The app's shader does the same steps with the
 * same numbers. Change them together.
 */
object EdgeFill {
    const val RAYS = 32
    const val MAX_STEPS = 48

    /** Fills [area], moved by ([dx], [dy]), in place. Pixels with no picture around them stay as they are. */
    fun fill(image: RgbImage, area: MarkedArea, dx: Int = 0, dy: Int = 0) {
        val source = image.pixels.copyOf()
        val dist = area.distances()
        val r = area.region
        val w = image.width
        val h = image.height

        /** Distance to the edge at a frame position; 0 when it is not marked. */
        fun distanceAt(x: Float, y: Float): Float {
            val lx = floor(x).toInt() - r.x - dx
            val ly = floor(y).toInt() - r.y - dy
            return if (lx < 0 || ly < 0 || lx >= r.width || ly >= r.height) 0f else dist[ly * r.width + lx]
        }

        fun inFrame(x: Float, y: Float) = x >= 0f && y >= 0f && x < w && y < h

        fun fillPixel(lx: Int, ly: Int) {
            if (!area.mask[ly * r.width + lx]) return
            val px = r.x + dx + lx
            val py = r.y + dy + ly
            if (px !in 0 until w || py !in 0 until h) return
            val cx = px + 0.5f
            val cy = py + 0.5f
            var red = 0f; var green = 0f; var blue = 0f; var total = 0f
            for (k in 0 until RAYS) {
                val angle = (2.0 * PI * (k + 0.5) / RAYS).toFloat()
                val ux = cos(angle)
                val uy = sin(angle)
                var t = 0f
                var hit = false
                for (s in 0 until MAX_STEPS) {
                    val d = distanceAt(cx + ux * t, cy + uy * t)
                    if (d <= 0f) { hit = true; break }
                    // No unmarked pixel is nearer than d, so the ray can jump that far.
                    t += max(d - 0.5f, 1f)
                }
                if (!hit) continue
                // Three samples side by side just past the edge, spread like the rays are here.
                val spread = t * (PI / RAYS).toFloat() * 0.67f
                for (j in -1..1) {
                    val out = t + if (j == 0) 1.5f else 3f
                    val sx = cx + ux * out - uy * spread * j
                    val sy = cy + uy * out + ux * spread * j
                    if (!inFrame(sx, sy) || distanceAt(sx, sy) > 0f) continue
                    val p = source[floor(sy).toInt() * w + floor(sx).toInt()]
                    val weight = 1f / t
                    red += ((p shr 16) and 0xFF) * weight
                    green += ((p shr 8) and 0xFF) * weight
                    blue += (p and 0xFF) * weight
                    total += weight
                }
            }
            if (total <= 0f) return
            val i = py * w + px
            image.pixels[i] = RgbImage.argb(
                (source[i] ushr 24) and 0xFF,
                RgbImage.clamp255(red / total), RgbImage.clamp255(green / total), RgbImage.clamp255(blue / total),
            )
        }

        // Rows only read the untouched copy, so they can run side by side.
        IntStream.range(0, r.height).parallel().forEach { ly -> for (lx in 0 until r.width) fillPixel(lx, ly) }
    }
}
