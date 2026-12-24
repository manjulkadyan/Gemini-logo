package com.manjulkadyan.unblend

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.manjulkadyan.unblend.core.RgbImage

/** Reads video facts and still frames on the device. */
object VideoIo {

    class Probe(
        val width: Int,
        val height: Int,
        val rotation: Int,
        val durationMs: Long,
        val poster: Bitmap,
    )

    /** Time of the frame the editor shows, in microseconds. */
    fun posterTimeUs(durationMs: Long): Long = durationMs * 1000 / 2

    fun probe(context: Context, uri: Uri): Probe {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(context, uri)
            val w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            val dur = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val poster = frameAt(r, posterTimeUs(dur)) ?: error("No frame")
            return Probe(w, h, rot, dur, poster)
        } finally {
            r.release()
        }
    }

    /** The full-size frame nearest to [timeUs], or null when the video gives none there. */
    fun still(context: Context, uri: Uri, timeUs: Long): Bitmap? {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(context, uri)
            return frameAt(r, timeUs)
        } finally {
            r.release()
        }
    }

    /** The same corner of many frames, placed at ([x], [y]) in the full frame. */
    class CornerFrames(val x: Int, val y: Int, val frames: List<RgbImage>)

    /** Mean of the sampled frames (for the sparkle template) and the four corners (for learning). */
    class Sample(val mean: RgbImage?, val corners: List<CornerFrames>)

    /**
     * Samples frames spread across the clip. Only the corners are kept per frame, which
     * is where AI apps put their marks, so memory stays small even for long 1080p clips.
     */
    fun sample(context: Context, uri: Uri, durationMs: Long, width: Int, height: Int): Sample {
        val count = if (width.toLong() * height > 2_100_000L) 10 else 16
        val cw = (width * CORNER_W).toInt().coerceAtLeast(16)
        val ch = (height * CORNER_H).toInt().coerceAtLeast(16)
        val origins = listOf(
            width - cw to height - ch, // bottom right first: where Veo puts its mark
            0 to height - ch,
            width - cw to 0,
            0 to 0,
        )
        val crops = origins.map { ArrayList<RgbImage>(count) }
        val n = width * height
        val r = IntArray(n); val g = IntArray(n); val b = IntArray(n)
        var used = 0
        val row = IntArray(width)
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            for (i in 0 until count) {
                val t = durationMs * 1000 * (i + 1) / (count + 1)
                val bmp = frameAt(retriever, t) ?: continue
                if (bmp.width != width || bmp.height != height) { bmp.recycle(); continue }
                for (y in 0 until height) {
                    bmp.getPixels(row, 0, width, 0, y, width, 1)
                    val o = y * width
                    for (x in 0 until width) {
                        val p = row[x]
                        r[o + x] += (p shr 16) and 0xFF; g[o + x] += (p shr 8) and 0xFF; b[o + x] += p and 0xFF
                    }
                }
                origins.forEachIndexed { k, (ox, oy) ->
                    val px = IntArray(cw * ch)
                    bmp.getPixels(px, 0, cw, ox, oy, cw, ch)
                    crops[k] += RgbImage(cw, ch, px)
                }
                bmp.recycle()
                used++
            }
        } finally {
            retriever.release()
        }
        val mean = if (used == 0) null else RgbImage(width, height, IntArray(n) { RgbImage.argb(255, r[it] / used, g[it] / used, b[it] / used) })
        return Sample(mean, origins.mapIndexed { k, (ox, oy) -> CornerFrames(ox, oy, crops[k]) })
    }

    private const val CORNER_W = 0.3f
    private const val CORNER_H = 0.25f

    private fun frameAt(r: MediaMetadataRetriever, timeUs: Long): Bitmap? {
        val f = r.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST) ?: return null
        return if (f.config == Bitmap.Config.ARGB_8888) f else f.copy(Bitmap.Config.ARGB_8888, false).also { f.recycle() }
    }

    fun formatDuration(ms: Long): String {
        val s = (ms + 500) / 1000
        return "%d:%02d".format(s / 60, s % 60)
    }
}
