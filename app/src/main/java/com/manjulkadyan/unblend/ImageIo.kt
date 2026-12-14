package com.manjulkadyan.unblend

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.MediaStore
import android.provider.OpenableColumns
import com.manjulkadyan.unblend.core.RgbImage
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

/** Decoding, conversion and saving. Everything stays on the device. */
object ImageIo {

    /** Longest side kept in memory. Gemini's largest output is 4096 px. */
    const val MAX_SIDE = 4096

    fun decode(resolver: ContentResolver, uri: Uri, maxSide: Int = MAX_SIDE): Bitmap {
        val source = ImageDecoder.createSource(resolver, uri)
        return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
            val longest = max(info.size.width, info.size.height)
            if (longest > maxSide) {
                val scale = maxSide.toFloat() / longest
                decoder.setTargetSize(
                    (info.size.width * scale).roundToInt().coerceAtLeast(1),
                    (info.size.height * scale).roundToInt().coerceAtLeast(1),
                )
            }
        }.let { if (it.config == Bitmap.Config.ARGB_8888) it else it.copy(Bitmap.Config.ARGB_8888, false) }
    }

    fun toRgb(bitmap: Bitmap): RgbImage {
        val px = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(px, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        return RgbImage(bitmap.width, bitmap.height, px)
    }

    fun toBitmap(image: RgbImage): Bitmap =
        Bitmap.createBitmap(image.pixels, image.width, image.height, Bitmap.Config.ARGB_8888)

    fun thumbnail(bitmap: Bitmap, maxSide: Int = 360): Bitmap {
        val longest = max(bitmap.width, bitmap.height)
        if (longest <= maxSide) return bitmap
        val scale = maxSide.toFloat() / longest
        return Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * scale).roundToInt().coerceAtLeast(1),
            (bitmap.height * scale).roundToInt().coerceAtLeast(1),
            true,
        )
    }

    /**
     * The real file name. Asks for OpenableColumns.DISPLAY_NAME first, then the MediaStore
     * name columns. The picker can hide the name behind its media number, so a bare number
     * counts as no name. The URI path is the last resort.
     */
    fun displayName(resolver: ContentResolver, uri: Uri): String {
        val columns = arrayOf(
            OpenableColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.TITLE,
        ).distinct()
        var numbered: String? = null
        for (column in columns) {
            val name = queryString(resolver, uri, column) ?: continue
            if (isMediaNumber(name)) numbered = numbered ?: name else return name
        }
        return numbered ?: uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { null } ?: "image"
    }

    private fun queryString(resolver: ContentResolver, uri: Uri, column: String): String? = runCatching {
        resolver.query(uri, arrayOf(column), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getString(0)?.ifBlank { null } else null
        }
    }.getOrNull()

    /** True for names like 1000025274 or 1000025274.mp4, which are MediaStore numbers. */
    internal fun isMediaNumber(name: String): Boolean =
        name.substringBeforeLast('.').let { it.length >= 6 && it.all(Char::isDigit) }

    fun fileSize(resolver: ContentResolver, uri: Uri): Long {
        resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) return c.getLong(0)
        }
        return runCatching { resolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L }.getOrDefault(-1L)
    }

    /** Reads only the header to get the image size. */
    fun bounds(resolver: ContentResolver, uri: Uri): Pair<Int, Int>? = runCatching {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        if (opts.outWidth > 0 && opts.outHeight > 0) opts.outWidth to opts.outHeight else null
    }.getOrNull()

    /** Short format label for a mime type, e.g. PNG. */
    fun formatLabel(mime: String?, name: String): String = when {
        mime == "image/png" -> "PNG"
        mime == "image/jpeg" -> "JPEG"
        mime == "image/webp" -> "WebP"
        mime == "image/heic" || mime == "image/heif" -> "HEIC"
        mime == "video/mp4" -> "MP4"
        mime == "video/webm" -> "WebM"
        mime == "video/quicktime" -> "MOV"
        else -> name.substringAfterLast('.', "").uppercase().ifBlank { "File" }
    }

    /** Rough size of the saved copy, used only for "about" labels. */
    fun estimateBytes(width: Int, height: Int, jpeg: Boolean, sourceBytes: Long, sameFormat: Boolean): Long =
        if (sameFormat && sourceBytes > 0) sourceBytes
        else if (jpeg) (width.toLong() * height * 0.4).toLong()
        else (width.toLong() * height * 1.5).toLong()

    fun outputName(sourceName: String, suffix: Boolean, ext: String): String {
        val base = sourceName.substringBeforeLast('.').ifBlank { "image" }
        return if (suffix) "${base}_unblended.$ext" else "$base.$ext"
    }

    /** Lossless working copy in the app cache, so a batch never holds every image in memory. */
    fun writeCache(context: Context, key: String, bitmap: Bitmap): File {
        val dir = File(context.cacheDir, "cleaned").apply { mkdirs() }
        val file = File(dir, "$key.png")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return file
    }

    fun readCache(file: File): Bitmap =
        BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }) ?: error("Could not read ${file.name}")

    const val IMAGE_DIR = "Pictures/Unblend"
    const val VIDEO_DIR = "Movies/Unblend"

    /** Writes a new file to Pictures/Unblend. The original is never touched. */
    fun saveImage(context: Context, bitmap: Bitmap, displayName: String, jpeg: Boolean): Uri {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Images.Media.MIME_TYPE, if (jpeg) "image/jpeg" else "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, IMAGE_DIR)
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: error("Could not create a gallery entry")
        try {
            resolver.openOutputStream(uri)?.use { out ->
                val format = if (jpeg) Bitmap.CompressFormat.JPEG else Bitmap.CompressFormat.PNG
                check(bitmap.compress(format, if (jpeg) 95 else 100, out)) { "Encoding failed" }
            } ?: error("Could not open the gallery entry")
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
        return uri
    }

    /** Copies a finished video from the cache to Movies/Unblend. */
    fun saveVideo(context: Context, file: File, displayName: String): Uri {
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, VIDEO_DIR)
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            ?: error("Could not create a gallery entry")
        try {
            resolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } }
                ?: error("Could not open the gallery entry")
            values.clear()
            values.put(MediaStore.Video.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
        return uri
    }
}
