package com.manjulkadyan.unmark.core

/** Outcome of an automatic clean. [detection] is null when no logo was found. */
data class CleanResult(val image: RgbImage, val detection: Detection?, val alphaGain: Float) {
    val removed: Boolean get() = detection != null
}

/**
 * Entry point used by the app: automatic logo removal plus manual brush erase.
 * Invisible SynthID marks and C2PA metadata are deliberately left alone.
 */
class WatermarkEraser(private val detector: WatermarkDetector = WatermarkDetector()) {

    fun autoClean(source: RgbImage): CleanResult {
        val detection = detector.detect(source) ?: return CleanResult(source.copy(), null, 0f)
        val out = source.copy()
        AlphaUnblender.apply(out, detection, detection.gain)
        return CleanResult(out, detection, detection.gain)
    }

    /** Fills the brushed [mask] from surrounding pixels and returns a new image. */
    fun eraseMask(source: RgbImage, mask: BooleanArray): RgbImage {
        val out = source.copy()
        Inpainter.inpaint(out, mask)
        return out
    }
}
