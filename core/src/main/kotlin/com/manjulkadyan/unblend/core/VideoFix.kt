package com.manjulkadyan.unblend.core

import kotlin.math.roundToInt

/**
 * What to change in every frame of a video: undo the blend of a found [mark], then fill an
 * [area] marked by hand. It always applies to the original video, never to a cleaned copy.
 *
 * With a [path] the area follows a mark that moves; without one it stays where it was drawn.
 */
data class VideoFix(val mark: OverlayMark? = null, val area: MarkedArea? = null, val path: MarkPath? = null) {
    init {
        require(mark != null || area != null) { "Nothing to fix" }
    }

    /**
     * Applies the fix to one still frame, the way the video export does. [timeUs] is the
     * frame's time from the start; it only matters with a [path].
     */
    fun apply(frame: RgbImage, timeUs: Long = area?.frameTimeUs ?: 0) {
        mark?.apply(frame)
        val at = offsetAt(timeUs) ?: return
        area?.let { EdgeFill.fill(frame, it, at.first, at.second) }
    }

    /** Whole pixels the area is moved by at [timeUs], or null when the mark is not there. */
    fun offsetAt(timeUs: Long): Pair<Int, Int>? {
        val p = path ?: return 0 to 0
        val i = p.indexAt(timeUs)
        return if (p.isShown(i)) p.dx(i).roundToInt() to p.dy(i).roundToInt() else null
    }
}
