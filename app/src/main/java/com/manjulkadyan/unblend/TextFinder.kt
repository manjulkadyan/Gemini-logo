package com.manjulkadyan.unblend

import android.content.Context
import android.graphics.Bitmap
import com.google.android.gms.common.moduleinstall.InstallStatusListener
import com.google.android.gms.common.moduleinstall.ModuleInstall
import com.google.android.gms.common.moduleinstall.ModuleInstallClient
import com.google.android.gms.common.moduleinstall.ModuleInstallRequest
import com.google.android.gms.common.moduleinstall.ModuleInstallStatusUpdate.InstallState
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.manjulkadyan.unblend.core.TextBox
import com.manjulkadyan.unblend.core.TextBoxes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Finds lines of text in a photo with Google's ML Kit, on the phone. The text models live in
 * Google Play services, which fetches them when the app is installed, so they add almost
 * nothing to the app. Only the place of each line is used; what it says is never kept.
 */
object TextFinder {

    /** The text models are not on this phone and could not be fetched. */
    class NotReadyException : Exception("Text models are not available")

    /**
     * Every line of text in [image], in reading order. [onDownload] runs when the models have
     * to be fetched first. Throws [NotReadyException] when none can be used.
     */
    suspend fun find(context: Context, image: Bitmap, onDownload: () -> Unit): List<TextBox> {
        // One finder per script. Each also reads Latin letters.
        val finders = listOf(
            TextRecognizerOptions.DEFAULT_OPTIONS,
            DevanagariTextRecognizerOptions.Builder().build(),
            KoreanTextRecognizerOptions.Builder().build(),
            JapaneseTextRecognizerOptions.Builder().build(),
            ChineseTextRecognizerOptions.Builder().build(),
        ).map { TextRecognition.getClient(it) }
        try {
            val modules = ModuleInstall.getClient(context)
            var ready = finders.filter { isReady(modules, it) }
            if (ready.size < finders.size) {
                // Scripts that are missing must not hold up the ones that are here.
                if (ready.isEmpty()) {
                    onDownload()
                    withTimeoutOrNull(DOWNLOAD_TIMEOUT_MS) { install(modules, finders) }
                    ready = finders.filter { isReady(modules, it) }
                } else {
                    modules.deferredInstall(*(finders - ready.toSet()).toTypedArray())
                }
            }
            if (ready.isEmpty()) throw NotReadyException()
            val input = InputImage.fromBitmap(image, 0)
            // One script that fails must not hide what the others found.
            val results = ready.map { attempt { it.process(input).await() } }
            if (results.all { it.isFailure }) throw results.first().exceptionOrNull()!!
            return TextBoxes.merge(results.mapNotNull { it.getOrNull() }.map(::boxes))
        } finally {
            finders.forEach { it.close() }
        }
    }

    private fun boxes(text: Text): List<TextBox> = text.textBlocks.flatMap { it.lines }.mapNotNull { line ->
        val p = line.cornerPoints?.takeIf { it.size == 4 } ?: return@mapNotNull null
        TextBox(FloatArray(4) { p[it].x.toFloat() }, FloatArray(4) { p[it].y.toFloat() })
    }

    private suspend fun isReady(modules: ModuleInstallClient, finder: TextRecognizer): Boolean =
        attempt { modules.areModulesAvailable(finder).await().areModulesAvailable() }.getOrDefault(false)

    /** Returns when Google Play services has fetched the models, or could not. */
    private suspend fun install(modules: ModuleInstallClient, finders: List<TextRecognizer>) {
        var listener: InstallStatusListener? = null
        try {
            suspendCancellableCoroutine { done ->
                fun finish() { if (done.isActive) done.resume(Unit) }
                val l = InstallStatusListener { update ->
                    when (update.installState) {
                        InstallState.STATE_COMPLETED, InstallState.STATE_FAILED, InstallState.STATE_CANCELED -> finish()
                    }
                }
                listener = l
                val request = ModuleInstallRequest.newBuilder().setListener(l)
                finders.forEach { request.addApi(it) }
                modules.installModules(request.build())
                    .addOnSuccessListener { if (it.areModulesAlreadyInstalled()) finish() }
                    .addOnFailureListener { finish() }
            }
        } finally {
            listener?.let { modules.unregisterListener(it) }
        }
    }

    /** Like runCatching, but a cancelled search stays cancelled. */
    private inline fun <T> attempt(block: () -> T): Result<T> =
        runCatching(block).onFailure { if (it is CancellationException) throw it }

    private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { c ->
        addOnCompleteListener { t ->
            val e = t.exception
            when {
                !c.isActive -> Unit
                e != null -> c.resumeWithException(e)
                t.isCanceled -> c.cancel()
                else -> c.resume(t.result)
            }
        }
    }

    private const val DOWNLOAD_TIMEOUT_MS = 60_000L
}
