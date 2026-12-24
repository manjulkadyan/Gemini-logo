package com.manjulkadyan.unblend.core

import kotlin.math.roundToInt

/** A hand-marked [area] that follows a mark along its [path]. */
class MovingArea(val area: MarkedArea, val path: MarkPath) {

    /** Whole pixels the area is moved by at [timeUs] from the first frame, or null when the mark is not there. */
    fun offsetAt(timeUs: Long): Pair<Int, Int>? {
        val i = path.indexAt(timeUs)
        return if (path.isShown(i)) path.dx(i).roundToInt() to path.dy(i).roundToInt() else null
    }

    /** The area where the mark is at [timeUs], or null when it is not there. It may stick out of the frame. */
    fun at(timeUs: Long): MarkedArea? = offsetAt(timeUs)?.let { (dx, dy) ->
        val r = area.region
        MarkedArea(Region(r.x + dx, r.y + dy, r.width, r.height), area.mask, timeUs)
    }
}

/**
 * What to change in every frame of a video: undo the blend of a found [mark], then fill an
 * [area] marked by hand, then fill the areas that follow [moving] marks. It always applies
 * to the original video, never to a cleaned copy.
 */
data class VideoFix(val mark: OverlayMark? = null, val area: MarkedArea? = null, val moving: List<MovingArea> = emptyList()) {
    init {
        require(mark != null || area != null || moving.isNotEmpty()) { "Nothing to fix" }
    }

    /** Applies the fix to the still frame at [timeUs], the way the video export does. */
    fun apply(frame: RgbImage, timeUs: Long) {
        mark?.apply(frame)
        area?.let { EdgeFill.fill(frame, it) }
        for (m in moving) m.offsetAt(timeUs)?.let { (dx, dy) -> EdgeFill.fill(frame, m.area, dx, dy) }
    }
}
