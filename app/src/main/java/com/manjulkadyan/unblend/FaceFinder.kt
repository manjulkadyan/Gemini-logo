package com.manjulkadyan.unblend

import android.content.Context
import android.graphics.Bitmap
import com.google.android.gms.common.moduleinstall.InstallStatusListener
import com.google.android.gms.common.moduleinstall.ModuleInstall
import com.google.android.gms.common.moduleinstall.ModuleInstallRequest
import com.google.android.gms.common.moduleinstall.ModuleInstallStatusUpdate.InstallState
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetector
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.manjulkadyan.unblend.core.Oval
import com.manjulkadyan.unblend.core.Region
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import java.io.IOException

/**
 * Finds faces with ML Kit. Google Play services downloads the model on first use and keeps it, so
 * the app stays small. After that it works offline. The image never leaves the phone. It only finds
 * where faces are; it can't tell whose they are.
 */
object FaceFinder {

    /** Smallest face searched for, as a share of the image width. ML Kit's default misses faces in group photos. */
    private const val MIN_FACE = 0.03f
    private const val DOWNLOAD_TIMEOUT_MS = 60_000L

    private fun detector(): FaceDetector = FaceDetection.getClient(
        FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
            .setMinFaceSize(MIN_FACE)
            .build(),
    )

    /** Returns once the model is on the phone. [onDownload] runs if it has to be downloaded first. */
    suspend fun prepare(context: Context, onDownload: () -> Unit) = detector().use { detector ->
        withTimeout(DOWNLOAD_TIMEOUT_MS) {
            val client = ModuleInstall.getClient(context)
            if (client.areModulesAvailable(detector).await().areModulesAvailable()) return@withTimeout
            onDownload()
            val done = CompletableDeferred<Unit>()
            val listener = InstallStatusListener { update ->
                when (update.installState) {
                    InstallState.STATE_COMPLETED -> done.complete(Unit)
                    InstallState.STATE_FAILED, InstallState.STATE_CANCELED ->
                        done.completeExceptionally(IOException("Face model download failed, code ${update.errorCode}"))
                }
            }
            try {
                val request = ModuleInstallRequest.newBuilder().addApi(detector).setListener(listener).build()
                if (!client.installModules(request).await().areModulesAlreadyInstalled()) done.await()
            } finally {
                client.unregisterListener(listener)
            }
        }
    }

    /** One oval per face, left to right. Call [prepare] first. */
    suspend fun find(bitmap: Bitmap): List<Oval> = detector().use { detector ->
        detector.process(InputImage.fromBitmap(bitmap, 0)).await()
            .map { it.boundingBox }
            .filter { it.width() > 0 && it.height() > 0 }
            .sortedBy { it.left }
            .map { Oval.aroundFace(Region(it.left, it.top, it.width(), it.height())) }
    }
}
