package com.manjulkadyan.unblend.core

/**
 * What to change in every frame of a video: undo the blend of a found [mark], then fill an
 * [area] marked by hand. It always applies to the original video, never to a cleaned copy.
 */
data class VideoFix(val mark: OverlayMark? = null, val area: MarkedArea? = null) {
    init {
        require(mark != null || area != null) { "Nothing to fix" }
    }

    /** Applies the fix to one still frame, the way the video export does. */
    fun apply(frame: RgbImage) {
        mark?.apply(frame)
        area?.let { EdgeFill.fill(frame, it) }
    }
}
