package com.manjulkadyan.unblend

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import com.manjulkadyan.unblend.core.Removal
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** One saved copy, as listed under Recent on the home screen. */
data class RecentEntry(
    val id: String,
    val uri: Uri,
    val name: String,
    val mime: String,
    val method: Removal.Method,
    val savedAt: Long,
    val thumb: File,
    /** True when only faces were blurred, so [method] says nothing. */
    val facesOnly: Boolean = false,
)

/**
 * The last saved copies, kept on this phone only: a small JSON index and one thumbnail
 * per entry in the app's private files. Backups are switched off for the whole app.
 * Call from a background thread.
 */
class RecentStore(context: Context) {

    private val dir = File(context.filesDir, "recent")
    private val index = File(dir, "index.json")
    private val resolver = context.contentResolver

    @Synchronized
    fun load(): List<RecentEntry> {
        if (!index.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(index.readText())
            (0 until arr.length()).mapNotNull { i -> runCatching { parse(arr.getJSONObject(i)) }.getOrNull() }
        }.getOrDefault(emptyList())
    }

    /** Adds [entry] first, writing [thumbnail] next to it. Returns the new list. */
    @Synchronized
    fun add(entry: RecentEntry, thumbnail: Bitmap): List<RecentEntry> {
        dir.mkdirs()
        runCatching { entry.thumb.outputStream().use { thumbnail.compress(Bitmap.CompressFormat.JPEG, 85, it) } }
        val list = (listOf(entry) + load().filterNot { it.uri == entry.uri })
        val kept = list.take(MAX_ENTRIES)
        list.drop(MAX_ENTRIES).forEach { it.thumb.delete() }
        write(kept)
        return kept
    }

    @Synchronized
    fun remove(ids: Set<String>): List<RecentEntry> {
        val (gone, kept) = load().partition { it.id in ids }
        gone.forEach { it.thumb.delete() }
        write(kept)
        return kept
    }

    @Synchronized
    fun clear() {
        dir.listFiles()?.forEach { it.delete() }
    }

    /** Drops entries whose saved copy was deleted from the gallery. Returns the new list. */
    fun pruneMissing(): List<RecentEntry> {
        val missing = load().filterNot { exists(it.uri) }.map { it.id }.toSet()
        return if (missing.isEmpty()) load() else remove(missing)
    }

    fun newThumbFile(id: String): File = File(dir, "$id.jpg")

    private fun exists(uri: Uri): Boolean = runCatching {
        resolver.query(uri, arrayOf(MediaStore.MediaColumns._ID), null, null, null)?.use { it.count > 0 } ?: true
    }.getOrDefault(true) // When the gallery can't be asked, keep the entry.

    private fun write(list: List<RecentEntry>) {
        dir.mkdirs()
        val arr = JSONArray()
        list.forEach { e ->
            arr.put(
                JSONObject()
                    .put("id", e.id).put("uri", e.uri.toString()).put("name", e.name).put("mime", e.mime)
                    .put("method", e.method.name).put("savedAt", e.savedAt).put("thumb", e.thumb.name)
                    .put("facesOnly", e.facesOnly),
            )
        }
        val tmp = File(dir, "index.json.tmp")
        tmp.writeText(arr.toString())
        if (!tmp.renameTo(index)) { index.delete(); tmp.renameTo(index) }
    }

    private fun parse(o: JSONObject) = RecentEntry(
        id = o.getString("id"),
        uri = Uri.parse(o.getString("uri")),
        name = o.getString("name"),
        mime = o.getString("mime"),
        method = Removal.Method.valueOf(o.getString("method")),
        savedAt = o.getLong("savedAt"),
        thumb = File(dir, o.getString("thumb")),
        facesOnly = o.optBoolean("facesOnly"),
    )

    private companion object {
        const val MAX_ENTRIES = 30
    }
}
