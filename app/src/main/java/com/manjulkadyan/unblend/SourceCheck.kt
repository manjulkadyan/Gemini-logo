package com.manjulkadyan.unblend

import android.content.ContentResolver
import android.net.Uri
import android.provider.MediaStore
import com.manjulkadyan.unblend.core.JpegQuality

/** Reads the hints that say a file is not the untouched download. Never throws. */
object SourceCheck {

    /** The first 64 KB of a JPEG always holds its quantization tables. */
    private const val HEADER_BYTES = 64 * 1024

    private val WHATSAPP_NAME = Regex("^(IMG|VID)-\\d{8}-WA\\d+", RegexOption.IGNORE_CASE)

    fun inspect(resolver: ContentResolver, uri: Uri, name: String, mime: String?): SourceInfo {
        val folder = relativePath(resolver, uri).orEmpty()
        val quality = if (mime == "image/jpeg") readHeader(resolver, uri)?.let(JpegQuality::estimate) else null
        val screenshot = name.contains("screenshot", ignoreCase = true) ||
            name.contains("screen_shot", ignoreCase = true) ||
            folder.contains("screenshot", ignoreCase = true)
        val messenger = when {
            WHATSAPP_NAME.containsMatchIn(name) || folder.contains("whatsapp", ignoreCase = true) -> "WhatsApp"
            folder.contains("telegram", ignoreCase = true) -> "Telegram"
            else -> null
        }
        return SourceInfo(quality, screenshot, messenger)
    }

    private fun readHeader(resolver: ContentResolver, uri: Uri): ByteArray? = runCatching {
        resolver.openInputStream(uri)?.use { input ->
            val buf = ByteArray(HEADER_BYTES)
            var n = 0
            while (n < buf.size) {
                val r = input.read(buf, n, buf.size - n)
                if (r < 0) break
                n += r
            }
            buf.copyOf(n)
        }
    }.getOrNull()

    /** Gallery folder, such as Pictures/Screenshots/. Only MediaStore files have one. */
    private fun relativePath(resolver: ContentResolver, uri: Uri): String? = runCatching {
        resolver.query(uri, arrayOf(MediaStore.MediaColumns.RELATIVE_PATH), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getString(0) else null
        }
    }.getOrNull()
}
