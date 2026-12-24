package com.manjulkadyan.unblend.core

import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.roundToInt

/** Where the photo was taken, as far as the file tells. */
sealed interface PhotoLocation {
    data object None : PhotoLocation

    /** The file holds a location, but Android blanked it before this app could read it. */
    data object Hidden : PhotoLocation

    data class At(val latitude: Double, val longitude: Double) : PhotoLocation
}

/**
 * The location and camera data a photo file carries. Built from raw Exif text values, so it
 * needs no Android classes. A null field was not in the file.
 */
data class PhotoData(
    val location: PhotoLocation = PhotoLocation.None,
    val camera: String? = null,
    val lens: String? = null,
    /** Shutter speed, aperture, ISO and focal length, in that order. */
    val settings: List<String> = emptyList(),
    val takenAt: LocalDateTime? = null,
    val serial: String? = null,
    val author: String? = null,
    val software: String? = null,
    val description: String? = null,
) {
    val hasLocation: Boolean get() = location != PhotoLocation.None
    val hasCamera: Boolean get() = camera != null || lens != null || serial != null || settings.isNotEmpty()
    val isEmpty: Boolean get() = this == NOTHING

    companion object {
        private val NOTHING = PhotoData()
        private val EXIF_DATE = DateTimeFormatter.ofPattern("uuuu:MM:dd HH:mm:ss")

        /**
         * [tag] returns the text of an Exif tag by its standard name, or null.
         * [latLong] is the decoded position, or null when there is none that makes sense.
         */
        fun from(latLong: DoubleArray?, tag: (String) -> String?): PhotoData {
            fun text(name: String) = tag(name)?.clean()
            return PhotoData(
                location = location(latLong, tag),
                camera = camera(text("Make"), text("Model")),
                lens = text("LensModel"),
                settings = listOfNotNull(
                    number(tag("ExposureTime"))?.let(::shutter),
                    number(tag("FNumber"))?.let { "f/${short(it)}" },
                    number(tag("PhotographicSensitivity"))?.let { "ISO ${it.roundToInt()}" },
                    number(tag("FocalLength"))?.let { "${short(it)} mm" },
                ),
                takenAt = date(text("DateTimeOriginal")) ?: date(text("DateTimeDigitized")) ?: date(text("DateTime")),
                serial = text("BodySerialNumber"),
                author = listOfNotNull(text("CameraOwnerName"), text("Artist"), text("Copyright"))
                    .distinct().joinToString(", ").ifEmpty { null },
                software = text("Software"),
                description = text("ImageDescription"),
            )
        }

        /**
         * Without the location permission Android serves the file with every GPS value set to
         * zero, but the tags stay. A camera that had no GPS fix also writes empty positions, but
         * it keeps the GPS version, so only an all-zero version counts as hidden.
         */
        private fun location(latLong: DoubleArray?, tag: (String) -> String?): PhotoLocation {
            if (latLong != null && latLong.size == 2) {
                val (lat, lon) = latLong
                val valid = abs(lat) <= 90 && abs(lon) <= 180 && (lat != 0.0 || lon != 0.0)
                if (valid) return PhotoLocation.At(lat, lon)
            }
            tag("GPSLatitude") ?: return PhotoLocation.None
            val blankRefs = tag("GPSLatitudeRef").clean() == null && tag("GPSLongitudeRef").clean() == null
            val version = tag("GPSVersionID")
            val blankVersion = version == null || version.none { it in '1'..'9' || it.code in 1..9 }
            return if (blankRefs && blankVersion) PhotoLocation.Hidden else PhotoLocation.None
        }

        private fun camera(make: String?, model: String?): String? = when {
            make == null -> model
            model == null -> make
            // "Canon" + "Canon EOS R6" needs no second "Canon".
            model.startsWith(make, ignoreCase = true) -> model
            else -> "$make $model"
        }

        /** Cameras fill unknown dates with zeros or spaces, which do not parse. */
        private fun date(s: String?): LocalDateTime? = s?.let { runCatching { LocalDateTime.parse(it, EXIF_DATE) }.getOrNull() }

        /** Reads "0.0083" and "1/120". Null for zero, 0/0 and anything unreadable. */
        private fun number(s: String?): Double? {
            val parts = s.clean()?.split('/') ?: return null
            val top = parts[0].toDoubleOrNull() ?: return null
            val bottom = if (parts.size > 1) parts[1].toDoubleOrNull() ?: return null else 1.0
            return (top / bottom).takeIf { it.isFinite() && it > 0 }
        }

        private fun shutter(seconds: Double): String =
            if (seconds < 0.3) "1/${(1 / seconds).roundToInt()} s" else "${short(seconds)} s"

        /** One decimal at most, and none when it is zero: 1.8, 50. */
        private fun short(v: Double): String {
            val tenths = (v * 10).roundToInt()
            return if (tenths % 10 == 0) "${tenths / 10}" else "${tenths / 10}.${tenths % 10}"
        }

        private fun String?.clean(): String? = this?.filterNot { it.isISOControl() }?.trim()?.ifEmpty { null }
    }
}
