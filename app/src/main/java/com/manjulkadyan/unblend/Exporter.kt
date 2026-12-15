package com.manjulkadyan.unblend

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File

/**
 * Hands cleaned files to other apps: the share sheet and the clipboard. Files go out
 * through this app's FileProvider from a small export folder, under the same name the
 * saved copy would get, so the other app sees photo_unblended.png and not a cache key.
 */
object Exporter {

    private const val EXPORT_DIR = "export"
    const val PASTE_DIR = "pasted"
    private const val MAX_AGE_MS = 24L * 60 * 60 * 1000

    fun authority(context: Context) = "${context.packageName}.files"

    /** Copies [source] into the export folder as [name] and returns a shareable content URI. */
    fun stage(context: Context, source: File, name: String): Uri {
        val dir = File(context.cacheDir, EXPORT_DIR).apply { mkdirs() }
        // Older exports have long been read by the app they went to.
        val now = System.currentTimeMillis()
        dir.listFiles()?.forEach { if (now - it.lastModified() > MAX_AGE_MS) it.delete() }
        val out = File(dir, safeName(name))
        source.inputStream().use { input -> out.outputStream().use { input.copyTo(it) } }
        return FileProvider.getUriForFile(context, authority(context), out)
    }

    /** Content URI for a file in the app cache, which must be under a FileProvider path. */
    fun uriFor(context: Context, file: File): Uri = FileProvider.getUriForFile(context, authority(context), file)

    fun share(context: Context, uri: Uri, mime: String) {
        val send = Intent(Intent.ACTION_SEND)
            .setType(mime)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        // The chooser passes the grant on only when the URI is also in the clip data.
        send.clipData = ClipData.newRawUri("", uri)
        val chooser = Intent.createChooser(send, null)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        com.manjulkadyan.unblend.monetize.Ads.skipNextAppOpen()
        context.startActivity(chooser)
    }

    fun copy(context: Context, uri: Uri, label: String) {
        val cm = context.getSystemService(ClipboardManager::class.java)
        cm.setPrimaryClip(ClipData.newUri(context.contentResolver, label, uri))
    }

    /** Keeps letters, digits, dot, dash and underscore; a name never escapes the folder. */
    internal fun safeName(name: String): String =
        name.map { if (it.isLetterOrDigit() || it in "._-") it else '_' }.joinToString("")
            .trimStart('.').ifBlank { "image" }
}
