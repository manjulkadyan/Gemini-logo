package com.manjulkadyan.unblend

import android.content.Context
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import com.manjulkadyan.unblend.core.FrameSource
import com.manjulkadyan.unblend.core.LumaFrame

/**
 * Decodes every frame of a video and hands over its brightness only, turned upright.
 * Much faster than asking for stills, which matters when each frame has to be looked at.
 *
 * The same buffer is reused for every frame, so a frame is only valid inside the callback.
 */
class LumaReader(
    private val context: Context,
    private val uri: Uri,
    /** Asked before each frame. Throw from here to stop early. */
    private val ensureActive: () -> Unit = {},
) : FrameSource {

    override fun forEach(block: (timeUs: Long, frame: LumaFrame) -> Unit) {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
            } ?: error("No video track")
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val rotation = if (format.containsKey(MediaFormat.KEY_ROTATION)) format.getInteger(MediaFormat.KEY_ROTATION) else 0
            format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!).apply {
                configure(format, null, null, 0)
                start()
            }
            decode(extractor, codec, rotation, block)
        } finally {
            codec?.release()
            extractor.release()
        }
    }

    private fun decode(extractor: MediaExtractor, codec: MediaCodec, rotation: Int, block: (Long, LumaFrame) -> Unit) {
        val info = MediaCodec.BufferInfo()
        var fed = false
        var frame: LumaFrame? = null
        var row = ByteArray(0)
        while (true) {
            ensureActive()
            if (!fed) {
                val i = codec.dequeueInputBuffer(if (frame == null) WAIT_US else 0)
                if (i >= 0) {
                    val n = extractor.readSampleData(codec.getInputBuffer(i)!!, 0)
                    if (n < 0) {
                        codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        fed = true
                    } else {
                        codec.queueInputBuffer(i, 0, n, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }
            val o = codec.dequeueOutputBuffer(info, WAIT_US)
            if (o < 0) continue
            try {
                if (info.size > 0) {
                    val image = codec.getOutputImage(o) ?: error("Decoder gives no readable frames")
                    image.use {
                        val crop = it.cropRect
                        val turned = rotation == 90 || rotation == 270
                        val w = if (turned) crop.height() else crop.width()
                        val h = if (turned) crop.width() else crop.height()
                        val f = frame?.takeIf { old -> old.width == w && old.height == h } ?: LumaFrame(w, h, ByteArray(w * h))
                        frame = f
                        val need = crop.width() * it.planes[0].pixelStride
                        if (row.size < need) row = ByteArray(need)
                        copy(it, rotation, f, row)
                        block(info.presentationTimeUs, f)
                    }
                }
            } finally {
                codec.releaseOutputBuffer(o, false)
            }
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
        }
    }

    private fun copy(image: Image, rotation: Int, out: LumaFrame, row: ByteArray) {
        val plane = image.planes[0]
        val buf = plane.buffer
        val crop = image.cropRect
        val step = plane.pixelStride
        // 10-bit frames hold two bytes per pixel with the high byte last.
        val high = if (image.format == YCBCR_P010) 1 else 0
        val w = crop.width()
        val h = crop.height()
        val len = (w - 1) * step + 1 + high
        val d = out.data
        for (y in 0 until h) {
            buf.position((crop.top + y) * plane.rowStride + crop.left * step)
            if (rotation == 0 && step == 1) { buf.get(d, y * w, w); continue }
            buf.get(row, 0, len)
            for (x in 0 until w) {
                val at = when (rotation) {
                    90 -> x * h + (h - 1 - y)
                    180 -> (h - 1 - y) * w + (w - 1 - x)
                    270 -> (w - 1 - x) * h + y
                    else -> y * w + x
                }
                d[at] = row[x * step + high]
            }
        }
    }

    private companion object {
        const val WAIT_US = 10_000L
        /** ImageFormat.YCBCR_P010, which has a name only from Android 12 on. */
        const val YCBCR_P010 = 0x36
    }
}
