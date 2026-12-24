package com.manjulkadyan.unblend.core

import kotlin.math.abs
import kotlin.math.hypot

/**
 * Where a moving mark is in every frame, as an offset in pixels from the place it was
 * marked. Times count from the first frame, so they line up with any player or encoder
 * that also counts from there. Between two frames the nearer one is used.
 */
class MarkPath(
    private val timesUs: LongArray,
    private val dx: FloatArray,
    private val dy: FloatArray,
    private val shown: BooleanArray,
) {
    init {
        require(timesUs.isNotEmpty()) { "Path is empty" }
        require(dx.size == timesUs.size && dy.size == timesUs.size && shown.size == timesUs.size) { "Path arrays differ in length" }
    }

    /** A stretch of time in which the mark stays at one place or glides without jumping. */
    class Stop(val startUs: Long, val endUs: Long, val dx: Float, val dy: Float, val drifts: Boolean)

    val size: Int get() = timesUs.size

    /** Share of frames in which the mark was located. */
    val coverage: Float get() = shown.count { it }.toFloat() / size

    /** True when the mark never leaves the place it was marked at. */
    val still: Boolean get() = timesUs.indices.all { !shown[it] || (abs(dx[it]) < 1f && abs(dy[it]) < 1f) }

    fun timeUs(i: Int): Long = timesUs[i]
    fun isShown(i: Int): Boolean = shown[i]
    fun dx(i: Int): Float = dx[i]
    fun dy(i: Int): Float = dy[i]

    /** Index of the frame nearest to [timeUs]. */
    fun indexAt(timeUs: Long): Int {
        val k = timesUs.binarySearch(timeUs)
        if (k >= 0) return k
        val next = -k - 1
        if (next == 0) return 0
        if (next == size) return size - 1
        return if (timeUs - timesUs[next - 1] <= timesUs[next] - timeUs) next - 1 else next
    }

    /** The stretches between jumps and disappearances, for a timeline. */
    fun stops(): List<Stop> {
        val out = ArrayList<Stop>()
        var from = -1
        for (i in 0..size) {
            val ends = i == size || !shown[i] || (from >= 0 && jumped(i - 1, i))
            if (ends && from >= 0) {
                val mid = (from + i - 1) / 2
                val drifts = (from until i).any { hypot(dx[it] - dx[mid], dy[it] - dy[mid]) > STILL_PX }
                out += Stop(timesUs[from], if (i < size) timesUs[i] else timesUs[size - 1], dx[mid], dy[mid], drifts)
                from = -1
            }
            if (i < size && shown[i] && from < 0) from = i
        }
        return out
    }

    private fun jumped(a: Int, b: Int) = hypot(dx[b] - dx[a], dy[b] - dy[a]) > JUMP_PX

    companion object {
        /** A larger move than this from one frame to the next is a jump, not a drift. */
        const val JUMP_PX = 24f
        internal const val STILL_PX = 1.5f
    }
}
