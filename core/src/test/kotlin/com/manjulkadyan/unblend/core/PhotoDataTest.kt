package com.manjulkadyan.unblend.core

import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PhotoDataTest {

    private fun read(vararg tags: Pair<String, String>, at: DoubleArray? = null) = PhotoData.from(at, mapOf(*tags)::get)

    @Test
    fun `a file without tags is empty`() {
        val d = read()
        assertTrue(d.isEmpty)
        assertFalse(d.hasCamera)
        assertFalse(d.hasLocation)
    }

    @Test
    fun `phone photo lists camera, settings, date and location`() {
        val d = read(
            "Make" to "Google", "Model" to "Pixel 8", "ExposureTime" to "0.008333", "FNumber" to "1.68",
            "PhotographicSensitivity" to "50", "FocalLength" to "6900/1000",
            "DateTimeOriginal" to "2026:05:01 18:30:05", "GPSLatitude" to "12/1,58/1,0/1",
            at = doubleArrayOf(12.97, 77.59),
        )
        assertEquals("Google Pixel 8", d.camera)
        assertEquals(listOf("1/120 s", "f/1.7", "ISO 50", "6.9 mm"), d.settings)
        assertEquals(LocalDateTime.of(2026, 5, 1, 18, 30, 5), d.takenAt)
        assertEquals(PhotoLocation.At(12.97, 77.59), d.location)
    }

    @Test
    fun `values Android blanked count as a hidden location`() {
        val d = read(
            "GPSLatitude" to "0/0,0/0,0/0", "GPSLongitude" to "0/0,0/0,0/0",
            "GPSLatitudeRef" to "\u0000\u0000", "GPSVersionID" to "\u0000\u0000\u0000\u0000",
        )
        assertEquals(PhotoLocation.Hidden, d.location)
        assertFalse(d.isEmpty)
    }

    @Test
    fun `a camera without a GPS fix has no location`() {
        val noFix = read("GPSLatitude" to "0/0,0/0,0/0", "GPSVersionID" to "\u0002\u0002\u0000\u0000")
        assertEquals(PhotoLocation.None, noFix.location)
        val zeroes = read("GPSLatitude" to "0/1,0/1,0/1", "GPSLatitudeRef" to "N", "GPSLongitudeRef" to "E", at = doubleArrayOf(0.0, 0.0))
        assertEquals(PhotoLocation.None, zeroes.location)
    }

    @Test
    fun `the maker is not repeated and long exposures read in seconds`() {
        val d = read("Make" to "Canon", "Model" to "Canon EOS R6", "ExposureTime" to "2.5", "FNumber" to "0/0")
        assertEquals("Canon EOS R6", d.camera)
        assertEquals(listOf("2.5 s"), d.settings)
    }

    @Test
    fun `blank text and unset dates are ignored`() {
        val d = read("Artist" to "  \u0000", "DateTimeOriginal" to "0000:00:00 00:00:00", "DateTime" to "2026:01:02 03:04:05")
        assertNull(d.author)
        assertEquals(LocalDateTime.of(2026, 1, 2, 3, 4, 5), d.takenAt)
    }
}
