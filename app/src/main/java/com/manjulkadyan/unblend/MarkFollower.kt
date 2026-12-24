package com.manjulkadyan.unblend

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.manjulkadyan.unblend.core.LumaFrame
import com.manjulkadyan.unblend.core.MarkTracker
import com.manjulkadyan.unblend.core.MarkedArea
import com.manjulkadyan.unblend.core.RgbImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Finds where a mark drawn on one frame is in all the others. */
object MarkFollower {

    /**
     * [frame] is the full-size, upright frame [area] was drawn on. Returns null when the mark
     * could not be followed. Reads the whole video two or three times.
     */
    suspend fun follow(
        context: Context,
        uri: Uri,
        area: MarkedArea,
        frame: Bitmap,
        durationMs: Long,
        onProgress: (Float) -> Unit,
    ): MarkTracker.Result? = withContext(Dispatchers.Default) {
        val px = IntArray(frame.width * frame.height)
        frame.getPixels(px, 0, frame.width, 0, 0, frame.width, frame.height)
        val marked = LumaFrame.of(RgbImage(frame.width, frame.height, px))
        val job = currentCoroutineContext()
        val length = (durationMs * 1000).coerceAtLeast(1)
        var shown = 0f
        MarkTracker(marked, area).track(LumaReader(context, uri) { job.ensureActive() }) { pass, timeUs ->
            // Most clips take two passes. A third one starts at 90%, so the bar never goes back.
            val done = (timeUs.toFloat() / length).coerceIn(0f, 1f)
            val p = if (pass < 2) (pass + done) * 0.45f else 0.9f + done * 0.1f
            if (p - shown >= 0.01f) { shown = p; onProgress(p) }
        }
    }
}
