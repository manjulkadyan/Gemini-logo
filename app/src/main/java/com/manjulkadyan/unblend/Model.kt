package com.manjulkadyan.unblend

import android.graphics.Bitmap
import android.net.Uri
import com.manjulkadyan.unblend.core.Detection
import com.manjulkadyan.unblend.core.MarkShape
import com.manjulkadyan.unblend.core.ObjectSelection
import com.manjulkadyan.unblend.core.Oval
import com.manjulkadyan.unblend.core.MarkedArea
import com.manjulkadyan.unblend.core.OverlayMark
import com.manjulkadyan.unblend.core.PhotoData
import com.manjulkadyan.unblend.core.Region
import com.manjulkadyan.unblend.core.Removal
import com.manjulkadyan.unblend.core.TextBox
import com.manjulkadyan.unblend.core.VideoFix
import java.io.File

enum class Kind { IMAGE, VIDEO }

/** What the scan found in a file. */
sealed interface Scan {
    data object Checking : Scan
    /**
     * [mark] is what gets removed. [detection] is set when the Gemini sparkle template
     * matched; it is null for a mark learned from a video's own frames.
     */
    data class Found(
        val detection: Detection?,
        val mark: OverlayMark,
        /** Every place the template matched, likeliest first. [detection] is one of them. */
        val candidates: List<Detection> = listOfNotNull(detection),
    ) : Scan {
        constructor(d: Detection, all: List<Detection> = listOf(d)) : this(d, OverlayMark.from(d), all)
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
    /** The area of each blurred face. Not counted in [changed] or [filled], which are about marks. */
    val faces: List<Region> = emptyList(),
    /** What was done to every frame. Null for an image. */
    val fix: VideoFix? = null,
    /** True when the mark that was found is among what was removed, not only something else. */
    val markRemoved: Boolean = false,
) {
    /** The pixels that were filled in an image, or in every frame of a video. */
    val filledArea: MarkedArea?
        get() = if (fix != null) fix.area else if (filled > 0) MarkedArea(region, filledMask) else null

    /** True when faces were blurred and nothing else was changed. */
    val facesOnly: Boolean get() = faces.isNotEmpty() && changed == 0

    /** Everything that changed: the mark and the blurred faces. */
    val touched: Region
        get() {
            val all = if (region.width > 0) faces + region else faces
            if (all.isEmpty()) return region
            val x = all.minOf { it.x }
            val y = all.minOf { it.y }
            return Region(x, y, all.maxOf { it.right } - x, all.maxOf { it.bottom } - y)
        }
}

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
    /** Hints about how this copy was made, for the re-compression warning. */
    val source: SourceInfo = SourceInfo(),
    /** Location and camera data inside the original file. Always empty for videos. */
    val photo: PhotoData = PhotoData(),
    /** True when removal would have looked worse, so the original was kept. */
    val keptOriginal: Boolean = false,
) {
    val detection: Detection? get() = (scan as? Scan.Found)?.detection
    val mark: OverlayMark? get() = (scan as? Scan.Found)?.mark
    /** A known mark is still on this file. Erasing something else or blurring faces does not change that. */
    val markLeft: Boolean by lazy(LazyThreadSafetyMode.NONE) {
        val m = mark
        m != null && cleaned?.markRemoved != true && cleaned?.filledArea?.let(m::isCoveredBy) != true
    }
    val isJpeg: Boolean get() = mime == "image/jpeg"
}

/**
 * How a file was probably made. A copy that went through a screenshot, a messenger or a
 * lossy re-save no longer holds the exact pixels the mark was blended onto.
 */
data class SourceInfo(
    /** Estimated JPEG quality, null for other formats. */
    val jpegQuality: Int? = null,
    val screenshot: Boolean = false,
    /** Name of the messaging app the file came through, if its name or folder says so. */
    val messenger: String? = null,
) {
    val recompressed: Boolean get() = jpegQuality != null && jpegQuality < MIN_GOOD_QUALITY

    companion object {
        /** Below this a JPEG was most likely re-saved after Gemini made it. */
        const val MIN_GOOD_QUALITY = 90
    }
}

sealed interface Screen {
    data object Home : Screen
    data object Queue : Screen
    data class Editor(val id: Long) : Screen
    data class PhotoData(val id: Long) : Screen
    data object Progress : Screen
    data object Results : Screen
    data object Settings : Screen
}

/** The sheet that offers to download an AI model, and shows the download. */
data class ModelRequest(
    val model: AiModel,
    val state: State = State.ASK,
    val progress: Float = 0f,
    /** Mobile data or another connection that may cost money. */
    val metered: Boolean = false,
    /** The tool can also work without the model, with a simpler result. */
    val hasQuick: Boolean = false,
) {
    enum class State { ASK, DOWNLOADING, FAILED, NO_SPACE }
}

/** An object picked by tapping. A tap can mean a part or the whole, so it has one or more [areas]. */
class PickedObject(private val areas: List<ObjectSelection>, private val index: Int = 0) {
    val area: ObjectSelection get() = areas[index]
    val hasOthers: Boolean get() = areas.size > 1

    fun next() = PickedObject(areas, (index + 1) % areas.size)
    fun contains(x: Int, y: Int): Boolean = area.contains(x, y)
}

/** What the editor is doing. The [photoOnly] ones are not offered for a video. */
enum class EditMode(val photoOnly: Boolean = false) { AUTO, BRUSH, OBJECT(true), TEXT(true), FACES(true) }
enum class EditView { EDIT, COMPARE, CHANGES, PLAY }

/** What a finger draws in brush mode. */
enum class MarkTool { BOX, BRUSH, ERASER }

/** The lines of text found in the version on screen, and which of them to remove. */
sealed interface TextSearch {
    data class Running(val downloading: Boolean = false) : TextSearch
    data class Found(val boxes: List<TextBox>, val selected: Set<Int>) : TextSearch
    /** [notReady]: the text models are not on the phone yet. */
    data class Failed(val notReady: Boolean) : TextSearch
}

/** A face in the editor. Only the ones that are [on] get blurred. */
data class FaceSpot(val oval: Oval, val on: Boolean = true, val drawn: Boolean = false)

/** One step in the editor's undo history. Index 0 is always the original. */
class Version(val image: Bitmap, val cleaned: Cleaned?)

data class EditorState(
    val id: Long,
    val loading: Boolean = true,
    val versions: List<Version> = emptyList(),
    val index: Int = 0,
    val mode: EditMode = EditMode.AUTO,
    val view: EditView = EditView.EDIT,
    val tool: MarkTool = MarkTool.BRUSH,
    /** What was drawn by hand and not filled yet, oldest first. */
    val shapes: List<MarkShape> = emptyList(),
    /** Shapes taken back with undo, latest last. */
    val undoneShapes: List<MarkShape> = emptyList(),
    val brushPx: Float = 32f,
    val markedPixels: Int = 0,
    /** Objects picked by tapping, in the order they were tapped. */
    val objects: List<PickedObject> = emptyList(),
    /** Where the tap being looked at landed, in image pixels. */
    val tap: Pair<Float, Float>? = null,
    /** Null until the Text tool has looked at this version. */
    val text: TextSearch? = null,
    val showMark: Boolean = true,
    /** Faces in the current version, null until they are looked for. */
    val faces: List<FaceSpot>? = null,
    /** The face model is being downloaded, which happens once. */
    val facesDownloading: Boolean = false,
    /** The last look for faces failed, so an empty [faces] doesn't mean there are none. */
    val facesFailed: Boolean = false,
    val working: Boolean = false,
    val progress: Float? = null,
    /** Videos: time of the frame on show, in microseconds from the start. */
    val frameTimeUs: Long = 0,
    /** Videos: the marked thing moves, so find it in every frame before filling. */
    val follow: Boolean = false,
    /** True while a moving mark is being looked for, before the video is cleaned. */
    val finding: Boolean = false,
) {
    val current: Version? get() = versions.getOrNull(index)
    val original: Version? get() = versions.firstOrNull()
    val facesOn: Int get() = faces.orEmpty().count { it.on }
    /** Undo takes back drawn shapes first, then whole edits. */
    val canUndo: Boolean get() = (shapes.isNotEmpty() || index > 0) && !working
    val canRedo: Boolean get() = (undoneShapes.isNotEmpty() || index < versions.size - 1) && !working
}

data class BatchState(
    val ids: List<Long>,
    val current: Long? = null,
    val currentProgress: Float = 0f,
    val finished: Set<Long> = emptySet(),
    val failed: Set<Long> = emptySet(),
    /** Files where removal would have looked worse, so nothing changed. */
    val kept: Set<Long> = emptySet(),
    val running: Boolean = true,
    val stopped: Boolean = false,
)

/** What happens to a cleaned file when it leaves the app. */
enum class Export {
    SAVE, SHARE, COPY,
    /** Saves the original picture as a new file, without its hidden data. */
    SAVE_WITHOUT_DATA,
}

/**
 * Ready-to-post shapes, width to height. A centre crop is taken when saving. [PHONE]
 * uses this phone's screen, for a wallpaper.
 */
enum class CropPreset(val w: Int, val h: Int) {
    ORIGINAL(0, 0), SQUARE(1, 1), POST(4, 5), STORY(9, 16), PHONE(0, 0),
}

/** Pending save, share or copy, kept while the sheet or the free-limit sheet is open. */
data class SaveRequest(
    val ids: List<Long>,
    val format: FormatPref,
    val action: Export = Export.SAVE,
    val crop: CropPreset = CropPreset.ORIGINAL,
)

sealed interface Snack {
    data class Saved(val count: Int, val folder: String, val open: Uri?, val openMime: String?) : Snack
    data class SaveFailed(val name: String, val storageFull: Boolean, val needBytes: Long, val retry: SaveRequest) : Snack
    data class Message(val text: Int) : Snack
    /** A soft Pro offer with a button that opens the paywall from [source]. */
    data class Upsell(val text: Int, val source: String) : Snack
    data class RemoveFailed(val name: String, val video: Boolean) : Snack
    /** The removal would have looked worse than the mark, so the original was kept. */
    data class KeptOriginal(val name: String) : Snack
}
