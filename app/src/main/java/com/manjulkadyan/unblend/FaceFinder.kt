package com.manjulkadyan.unblend

import android.graphics.Bitmap
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.manjulkadyan.unblend.core.Oval
import com.manjulkadyan.unblend.core.Region

/**
 * Finds faces with the ML Kit model that ships inside the app, so it works offline and the image
 * stays on the phone. It only finds where faces are; it can't tell whose they are.
 */
object FaceFinder {

    /** Smallest face searched for, as a share of the image width. ML Kit's default misses faces in group photos. */
    private const val MIN_FACE = 0.03f

    /** One oval per face, left to right. Blocks, so call it from a background thread. */
    fun find(bitmap: Bitmap): List<Oval> {
        val options = FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
            .setMinFaceSize(MIN_FACE)
            .build()
        return FaceDetection.getClient(options).use { detector ->
            Tasks.await(detector.process(InputImage.fromBitmap(bitmap, 0)))
                .map { it.boundingBox }
                .filter { it.width() > 0 && it.height() > 0 }
                .sortedBy { it.left }
                .map { Oval.aroundFace(Region(it.left, it.top, it.width(), it.height())) }
        }
    }
}
