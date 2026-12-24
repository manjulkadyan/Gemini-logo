package com.manjulkadyan.unblend

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import com.manjulkadyan.unblend.core.MovingArea
import com.manjulkadyan.unblend.core.VideoFix
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Re-encodes a video with the marks removed from every frame. Sound is kept as is. */
@UnstableApi
object VideoRemover {

    suspend fun remove(
        context: Context,
        source: Uri,
        fix: VideoFix,
        output: File,
        onProgress: (Float) -> Unit,
    ): File = withContext(Dispatchers.Main) {
        output.parentFile?.mkdirs()
        output.delete()
        suspendCancellableCoroutine { cont ->
            val handler = Handler(Looper.getMainLooper())
            lateinit var poll: Runnable
            val transformer = Transformer.Builder(context.applicationContext)
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        handler.removeCallbacks(poll)
                        onProgress(1f)
                        if (cont.isActive) cont.resume(output)
                    }

                    override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                        handler.removeCallbacks(poll)
                        output.delete()
                        if (cont.isActive) cont.resumeWithException(exportException)
                    }
                })
                .build()
            val item = EditedMediaItem.Builder(MediaItem.fromUri(source))
                .setEffects(Effects(emptyList(), effects(fix)))
                .build()
            val holder = ProgressHolder()
            poll = Runnable {
                if (transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) {
                    onProgress(holder.progress / 100f)
                }
                handler.postDelayed(poll, 250)
            }
            transformer.start(item, output.absolutePath)
            handler.post(poll)
            cont.invokeOnCancellation {
                handler.post {
                    handler.removeCallbacks(poll)
                    transformer.cancel()
                    output.delete()
                }
            }
        }
    }

    private fun effects(fix: VideoFix): List<Effect> =
        listOfNotNull(fix.mark?.let(::UnblendEffect), fix.area?.let { MarkedAreaEffect(it) }) +
            fix.moving.map { MarkedAreaEffect(it.area, offsets(it)) }

    /**
     * Paths count time from the first frame, and an encoder may start its clock elsewhere,
     * so the first frame it asks about is taken as zero.
     */
    private fun offsets(m: MovingArea): (Long) -> AreaOffset? {
        var first: Long? = null
        return { timeUs ->
            val start = first ?: timeUs.also { first = it }
            m.offsetAt(timeUs - start)?.let { (dx, dy) -> AreaOffset(dx, dy) }
        }
    }
}
