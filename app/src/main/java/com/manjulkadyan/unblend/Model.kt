package com.manjulkadyan.unblend

import android.graphics.Bitmap
import android.net.Uri
import com.manjulkadyan.unblend.core.Detection
import com.manjulkadyan.unblend.core.OverlayMark
import com.manjulkadyan.unblend.core.Region
import com.manjulkadyan.unblend.core.Removal
import java.io.File

enum class Kind { IMAGE, VIDEO }

/** What the scan found in a file. */
sealed interface Scan {
    data object Checking : Scan
    /**
     * [mark] is what gets removed. [detection] is set when the Gemini sparkle template
     * matched; it is null for a mark learned from a video's own frames.
     */
    data class Found(val detection: Detection?, val mark: OverlayMark) : Scan {
        constructor(d: Detection) : this(d, OverlayMark.from(d))
    }
    data object NotFound : Scan
    data class CantOpen(val reason: Int) : Scan
}

/**
 * A cleaned copy waiting in the app cache. [filledMask] covers [region] and marks the
 * pixels that were estimated; every other changed pixel was restored exactly.
 */
class Cleaned(
    val file: File,
    val method: Removal.Method,
    val changed: Int,
    val filled: Int,
    val region: Region,
    val filledMask: BooleanArray,
)

data class Item(
    val id: Long,
    val uri: Uri,
    val name: String,
    val mime: String?,
    val kind: Kind,
    val width: Int = 0,
    val height: Int = 0,
    val bytes: Long = -1,
    val durationMs: Long = 0,
    val thumb: Bitmap? = null,
    val scan: Scan = Scan.Checking,
    val cleaned: Cleaned? = null,
    val savedUri: Uri? = null,
) {
    val detection: Detection? get() = (scan as? Scan.Found)?.detection
    val mark: OverlayMark? get() = (scan as? Scan.Found)?.mark
    val isJpeg: Boolean get() = mime == "image/jpeg"
}

sealed interface Screen {
    data object Home : Screen
    data object Queue : Screen
    data class Editor(val id: Long) : Screen
    data object Progress : Screen
    data object Results : Screen
    data object Settings : Screen
}

enum class EditMode { AUTO, BRUSH }
enum class EditView { EDIT, COMPARE, CHANGES }

/** One step in the editor's undo history. Index 0 is always the original. */
class Version(val image: Bitmap, val cleaned: Cleaned?)

data class EditorState(
    val id: Long,
    val loading: Boolean = true,
    val versions: List<Version> = emptyList(),
    val index: Int = 0,
    val mode: EditMode = EditMode.AUTO,
    val view: EditView = EditView.EDIT,
    val strokes: List<List<Pair<Float, Float>>> = emptyList(),
    val brushPx: Float = 32f,
    val brushedPixels: Int = 0,
    val showMark: Boolean = true,
    val working: Boolean = false,
    val progress: Float? = null,
) {
    val current: Version? get() = versions.getOrNull(index)
    val original: Version? get() = versions.firstOrNull()
    val canUndo: Boolean get() = index > 0 && !working
    val canRedo: Boolean get() = index < versions.size - 1 && !working
}

data class BatchState(
    val ids: List<Long>,
    val current: Long? = null,
    val currentProgress: Float = 0f,
    val finished: Set<Long> = emptySet(),
    val failed: Set<Long> = emptySet(),
    val running: Boolean = true,
    val stopped: Boolean = false,
)

/** Pending save, kept while the sheet or the free-limit sheet is open. */
data class SaveRequest(val ids: List<Long>, val format: FormatPref)

sealed interface Snack {
    data class Saved(val count: Int, val folder: String, val open: Uri?, val openMime: String?) : Snack
    data class SaveFailed(val name: String, val storageFull: Boolean, val needBytes: Long, val retry: SaveRequest) : Snack
    data class Message(val text: Int) : Snack
    data class RemoveFailed(val name: String) : Snack
}
