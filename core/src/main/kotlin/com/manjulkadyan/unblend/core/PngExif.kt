package com.manjulkadyan.unblend.core

import java.io.DataInputStream
import java.io.EOFException
import java.io.InputStream

/** Finds the Exif chunk of a PNG without checking its checksum. */
object PngExif {
    private val SIGNATURE = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10)
    const val SIGNATURE_BYTES = 8
    /** Exif data is a few KB. A larger length means a damaged file. */
    private const val MAX_CHUNK = 16 * 1024 * 1024

    /** Reads the first eight bytes of [input]. */
    fun isPng(input: InputStream): Boolean {
        val head = ByteArray(SIGNATURE_BYTES)
        var n = 0
        while (n < head.size) {
            val r = input.read(head, n, head.size - n)
            if (r < 0) return false
            n += r
        }
        return head.contentEquals(SIGNATURE)
    }

    /** The content of the eXIf chunk, or null when the PNG has none. */
    fun read(input: InputStream): ByteArray? {
        if (!isPng(input)) return null
        val data = DataInputStream(input)
        try {
            while (true) {
                val length = data.readInt()
                val type = ByteArray(4).also(data::readFully).toString(Charsets.US_ASCII)
                if (length < 0 || type == "IEND") return null
                if (type == "eXIf") return if (length > MAX_CHUNK) null else ByteArray(length).also(data::readFully)
                skip(data, length + 4L) // The chunk and its checksum.
            }
        } catch (_: EOFException) {
            return null
        }
    }

    private fun skip(data: DataInputStream, count: Long) {
        var left = count
        while (left > 0) {
            val n = data.skip(left)
            if (n > 0) left -= n else { data.readByte(); left-- }
        }
    }
}
