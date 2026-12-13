package com.manjulkadyan.unmark

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.manjulkadyan.unmark.core.WatermarkEraser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicLong

enum class Status { Queued, Working, Removed, NotFound, Failed }

data class Item(
    val id: Long,
    val uri: Uri,
    val name: String,
    val mime: String?,
    val status: Status = Status.Queued,
    val thumb: Bitmap? = null,
    val cache: File? = null,
    val saved: Boolean = false,
    val error: String? = null,
)

/** Full-resolution state for the image open in the editor. */
data class Editor(
    val itemId: Long,
    val original: Bitmap,
    val result: Bitmap,
    val history: List<Bitmap> = emptyList(),
    val busy: Boolean = false,
)

data class UiState(
    val items: List<Item> = emptyList(),
    val editor: Editor? = null,
    val message: String? = null,
)

class MainViewModel(app: Application) : AndroidViewModel(app) {

    private val eraser = WatermarkEraser()
    private val ids = AtomicLong()
    private val queue = Mutex()
    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private val resolver get() = getApplication<Application>().contentResolver

    fun add(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val known = _state.value.items.map { it.uri }.toSet()
        val fresh = uris.distinct().filterNot { it in known }.take(MAX_BATCH).map { uri ->
            Item(
                id = ids.incrementAndGet(),
                uri = uri,
                name = runCatching { ImageIo.displayName(resolver, uri) }.getOrDefault("image"),
                mime = resolver.getType(uri),
            )
        }
        _state.update { it.copy(items = it.items + fresh) }
        fresh.forEach { item -> viewModelScope.launch { process(item.id) } }
    }

    /** Images are cleaned one at a time to keep memory flat on large batches. */
    private suspend fun process(id: Long) = queue.withLock {
        val item = find(id) ?: return@withLock
        updateItem(id) { it.copy(status = Status.Working) }
        try {
            val (thumb, file, found) = withContext(Dispatchers.Default) {
                val bitmap = ImageIo.decode(resolver, item.uri)
                val result = eraser.autoClean(ImageIo.toRgb(bitmap))
                val out = ImageIo.toBitmap(result.image)
                val file = ImageIo.writeCache(getApplication<Application>(), "item_$id", out)
                Triple(ImageIo.thumbnail(out), file, result.removed)
            }
            updateItem(id) {
                it.copy(status = if (found) Status.Removed else Status.NotFound, thumb = thumb, cache = file)
            }
        } catch (e: Exception) {
            updateItem(id) { it.copy(status = Status.Failed, error = e.message) }
        }
    }

    fun open(id: Long) {
        val item = find(id) ?: return
        val cache = item.cache ?: return
        viewModelScope.launch {
            try {
                val (original, result) = withContext(Dispatchers.IO) {
                    ImageIo.decode(resolver, item.uri) to ImageIo.readCache(cache)
                }
                _state.update { it.copy(editor = Editor(id, original, result)) }
            } catch (e: Exception) {
                toast("Could not open ${item.name}")
            }
        }
    }

    fun close() = _state.update { it.copy(editor = null) }

    /** Fills the brushed strokes. Points are in image pixels. */
    fun erase(strokes: List<List<Pair<Float, Float>>>, radius: Float) {
        val ed = _state.value.editor ?: return
        if (strokes.isEmpty() || ed.busy) return
        _state.update { it.copy(editor = ed.copy(busy = true)) }
        viewModelScope.launch {
            val out = withContext(Dispatchers.Default) {
                val src = ImageIo.toRgb(ed.result)
                val mask = BrushMask.rasterize(strokes, radius, src.width, src.height)
                ImageIo.toBitmap(eraser.eraseMask(src, mask))
            }
            commitResult(ed, out)
        }
    }

    /** Re-runs automatic detection on the current result (e.g. after a manual fix). */
    fun autoAgain() {
        val ed = _state.value.editor ?: return
        if (ed.busy) return
        _state.update { it.copy(editor = ed.copy(busy = true)) }
        viewModelScope.launch {
            val r = withContext(Dispatchers.Default) { eraser.autoClean(ImageIo.toRgb(ed.result)) }
            if (!r.removed) {
                _state.update { it.copy(editor = ed.copy(busy = false)) }
                toast("No logo found. Use the brush to paint over it.")
            } else {
                commitResult(ed, withContext(Dispatchers.Default) { ImageIo.toBitmap(r.image) })
            }
        }
    }

    private suspend fun commitResult(ed: Editor, out: Bitmap) {
        val file = withContext(Dispatchers.IO) { ImageIo.writeCache(getApplication<Application>(), "item_${ed.itemId}", out) }
        val thumb = withContext(Dispatchers.Default) { ImageIo.thumbnail(out) }
        _state.update { s ->
            s.copy(
                editor = ed.copy(result = out, history = (ed.history + ed.result).takeLast(MAX_UNDO), busy = false),
                items = s.items.map {
                    if (it.id == ed.itemId) it.copy(thumb = thumb, cache = file, status = Status.Removed, saved = false) else it
                },
            )
        }
    }

    fun undo() {
        val ed = _state.value.editor ?: return
        val previous = ed.history.lastOrNull() ?: return
        _state.update { it.copy(editor = ed.copy(result = previous, history = ed.history.dropLast(1))) }
        viewModelScope.launch {
            val file = withContext(Dispatchers.IO) { ImageIo.writeCache(getApplication<Application>(), "item_${ed.itemId}", previous) }
            updateItem(ed.itemId) { it.copy(cache = file, thumb = ImageIo.thumbnail(previous), saved = false) }
        }
    }

    fun saveCurrent() {
        val ed = _state.value.editor ?: return
        val item = find(ed.itemId) ?: return
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { ImageIo.saveToGallery(getApplication<Application>(), ed.result, item.name, item.mime) }.isSuccess
            }
            if (ok) updateItem(item.id) { it.copy(saved = true) }
            toast(if (ok) "Saved to Pictures/Unmark" else "Save failed")
        }
    }

    fun saveAll() {
        viewModelScope.launch {
            val ready = _state.value.items.filter { it.cache != null && !it.saved && it.status == Status.Removed }
            if (ready.isEmpty()) {
                toast("Nothing new to save")
                return@launch
            }
            var saved = 0
            for (item in ready) {
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        val bmp = ImageIo.readCache(item.cache!!)
                        ImageIo.saveToGallery(getApplication<Application>(), bmp, item.name, item.mime)
                    }.isSuccess
                }
                if (ok) {
                    saved++
                    updateItem(item.id) { it.copy(saved = true) }
                }
            }
            toast("Saved $saved of ${ready.size} to Pictures/Unmark")
        }
    }

    fun clear() {
        _state.value.items.forEach { it.cache?.delete() }
        _state.value = UiState()
    }

    fun consumeMessage() = _state.update { it.copy(message = null) }

    private fun toast(msg: String) = _state.update { it.copy(message = msg) }

    private fun find(id: Long) = _state.value.items.firstOrNull { it.id == id }

    private fun updateItem(id: Long, f: (Item) -> Item) =
        _state.update { s -> s.copy(items = s.items.map { if (it.id == id) f(it) else it }) }

    private companion object {
        const val MAX_BATCH = 30
        const val MAX_UNDO = 5
    }
}
