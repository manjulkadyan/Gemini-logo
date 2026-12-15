package com.manjulkadyan.unblend.core

import kotlin.math.abs

/**
 * Estimates the quality a JPEG was saved at from its luminance quantization table.
 * Most encoders scale the standard IJG table, so the quality whose scaled table has
 * the closest sum is a good estimate. Other encoders still land near their real setting.
 */
object JpegQuality {

    /** Standard IJG luminance table (Annex K of the JPEG spec). Order does not matter for sums. */
    private val STD_LUMA = intArrayOf(
        16, 11, 10, 16, 24, 40, 51, 61,
        12, 12, 14, 19, 26, 58, 60, 55,
        14, 13, 16, 24, 40, 57, 69, 56,
        14, 17, 22, 29, 51, 87, 80, 62,
        18, 22, 37, 56, 68, 109, 103, 77,
        24, 35, 55, 64, 81, 104, 113, 92,
        49, 64, 78, 87, 103, 121, 120, 101,
        72, 92, 95, 98, 112, 100, 103, 99,
    )

    /** The IJG table libjpeg writes for [quality] (1..100). */
    fun scaledTable(quality: Int): IntArray {
        val q = quality.coerceIn(1, 100)
        val scale = if (q < 50) 5000 / q else 200 - 2 * q
        return IntArray(64) { ((STD_LUMA[it] * scale + 50) / 100).coerceIn(1, 255) }
    }

    /**
     * Quality 1..100 from the start of a JPEG file, or null when [header] is not a JPEG
     * or holds no luminance table. The first 64 KB of a file is always enough.
     */
    fun estimate(header: ByteArray): Int? {
        val table = lumaTable(header) ?: return null
        val sum = table.sum()
        var best = 0
        var bestDiff = Int.MAX_VALUE
        for (q in 1..100) {
            val diff = abs(scaledTable(q).sum() - sum)
            if (diff < bestDiff) { bestDiff = diff; best = q }
        }
        return best
    }

    /** Reads quantization table 0 from the DQT segments before the image data. */
    internal fun lumaTable(b: ByteArray): IntArray? {
        fun u8(i: Int) = b[i].toInt() and 0xFF
        if (b.size < 4 || u8(0) != 0xFF || u8(1) != 0xD8) return null
        var i = 2
        while (i + 4 <= b.size) {
            if (u8(i) != 0xFF) return null
            val marker = u8(i + 1)
            if (marker == 0xFF) { i++; continue } // fill byte
            if (marker == 0xD9 || marker == 0xDA) return null // end of image or start of scan
            if (marker in 0xD0..0xD7 || marker == 0x01) { i += 2; continue } // no length
            val len = (u8(i + 2) shl 8) or u8(i + 3)
            if (len < 2) return null
            val end = i + 2 + len
            if (marker == 0xDB) {
                var p = i + 4
                while (p < end && p < b.size) {
                    val pq = u8(p) shr 4
                    val tq = u8(p) and 0x0F
                    val n = if (pq == 0) 64 else 128
                    if (p + 1 + n > b.size || p + 1 + n > end) return null
                    if (tq == 0) {
                        return IntArray(64) { k ->
                            if (pq == 0) u8(p + 1 + k) else (u8(p + 1 + 2 * k) shl 8) or u8(p + 2 + 2 * k)
                        }
                    }
                    p += 1 + n
                }
            }
            i = end
        }
        return null
    }
}
