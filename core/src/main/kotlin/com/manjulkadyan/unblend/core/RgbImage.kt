package com.manjulkadyan.unblend.core

/**
 * Plain ARGB image buffer (one Int per pixel, 0xAARRGGBB) so the engine runs on
 * the JVM in tests and on Android without touching platform bitmap classes.
 */
class RgbImage(val width: Int, val height: Int, val pixels: IntArray = IntArray(width * height)) {
    init {
        require(width > 0 && height > 0) { "Image must not be empty" }
        require(pixels.size == width * height) { "Pixel buffer does not match ${width}x$height" }
    }

    fun copy(): RgbImage = RgbImage(width, height, pixels.copyOf())

    /** Luminance (0..255) of every pixel. */
    fun luminance(): FloatArray = FloatArray(pixels.size) { luma(pixels[it]) }

    companion object {
        fun luma(p: Int): Float =
            0.299f * ((p shr 16) and 0xFF) + 0.587f * ((p shr 8) and 0xFF) + 0.114f * (p and 0xFF)

        fun argb(a: Int, r: Int, g: Int, b: Int): Int = (a shl 24) or (r shl 16) or (g shl 8) or b

        fun clamp255(v: Float): Int = when {
            v <= 0f -> 0
            v >= 255f -> 255
            else -> (v + 0.5f).toInt()
        }
    }
}
