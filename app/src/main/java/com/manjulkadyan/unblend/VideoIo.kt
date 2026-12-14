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

    /** Frames used to find a static logo: spread across the clip, skipping the very ends. */
    const val DETECT_FRAMES = 6

    fun probe(context: Context, uri: Uri): Probe {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(context, uri)
            val w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            val dur = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val poster = frameAt(r, dur * 1000 / 2) ?: error("No frame")
            return Probe(w, h, rot, dur, poster)
        } finally {
            r.release()
        }
    }

    /** Full-size frames for detection, converted for the engine. */
    fun detectionFrames(context: Context, uri: Uri, durationMs: Long): List<RgbImage> {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(context, uri)
            val out = ArrayList<RgbImage>(DETECT_FRAMES)
            for (i in 0 until DETECT_FRAMES) {
                val t = durationMs * 1000 * (i + 1) / (DETECT_FRAMES + 1)
                val bmp = frameAt(r, t) ?: continue
                out += ImageIo.toRgb(bmp)
                bmp.recycle()
            }
            return out
        } finally {
            r.release()
        }
    }

    private fun frameAt(r: MediaMetadataRetriever, timeUs: Long): Bitmap? {
        val f = r.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST) ?: return null
        return if (f.config == Bitmap.Config.ARGB_8888) f else f.copy(Bitmap.Config.ARGB_8888, false).also { f.recycle() }
    }

    fun formatDuration(ms: Long): String {
        val s = (ms + 500) / 1000
        return "%d:%02d".format(s / 60, s % 60)
    }
}
