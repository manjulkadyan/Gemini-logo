package com.manjulkadyan.unblend.core

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertNull

class PngExifTest {

    /** A PNG with these chunks. Every checksum is wrong on purpose. */
    private fun png(vararg chunks: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).run {
            write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 13, 10, 26, 10))
            for ((type, body) in chunks) { writeInt(body.size); writeBytes(type); write(body); writeInt(0) }
        }
        return out.toByteArray()
    }

    @Test
    fun `finds the exif chunk after the image data`() {
        val file = png("IHDR" to ByteArray(13), "IDAT" to ByteArray(500), "eXIf" to byteArrayOf(1, 2, 3), "IEND" to ByteArray(0))
        assertContentEquals(byteArrayOf(1, 2, 3), PngExif.read(file.inputStream()))
    }

    @Test
    fun `no chunk, a cut file and other formats give null`() {
        assertNull(PngExif.read(png("IHDR" to ByteArray(13), "IEND" to ByteArray(0)).inputStream()))
        assertNull(PngExif.read(png("IDAT" to ByteArray(500)).copyOf(100).inputStream()))
        assertNull(PngExif.read(byteArrayOf(0xFF.toByte(), 0xD8.toByte()).inputStream()))
    }
}
