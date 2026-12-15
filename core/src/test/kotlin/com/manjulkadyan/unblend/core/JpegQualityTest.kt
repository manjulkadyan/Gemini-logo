package com.manjulkadyan.unblend.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class JpegQualityTest {

    /** SOI, an APP0 segment, then one DQT segment holding the given tables. */
    private fun header(vararg tables: Pair<Int, IntArray>): ByteArray {
        val out = ArrayList<Int>()
        out += listOf(0xFF, 0xD8)
        out += listOf(0xFF, 0xE0, 0x00, 0x06, 0x4A, 0x46, 0x49, 0x46) // APP0, 4 bytes of payload
        val body = ArrayList<Int>()
        for ((id, t) in tables) { body += id; body += t.toList() }
        val len = body.size + 2
        out += listOf(0xFF, 0xDB, len shr 8, len and 0xFF)
        out += body
        out += listOf(0xFF, 0xDA, 0x00, 0x02)
        return ByteArray(out.size) { out[it].toByte() }
    }

    @Test
    fun readsIjgQualities() {
        for (q in listOf(30, 50, 70, 75, 85, 90, 95, 100)) {
            assertEquals(q, JpegQuality.estimate(header(0 to JpegQuality.scaledTable(q), 1 to IntArray(64) { 99 })))
        }
    }

    @Test
    fun usesTheLuminanceTableEvenWhenSecond() {
        assertEquals(70, JpegQuality.estimate(header(1 to IntArray(64) { 1 }, 0 to JpegQuality.scaledTable(70))))
    }

    @Test
    fun ignoresOtherFiles() {
        assertNull(JpegQuality.estimate(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)))
        assertNull(JpegQuality.estimate(ByteArray(0)))
        assertNull(JpegQuality.estimate(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xDA.toByte(), 0, 2)))
    }
}
