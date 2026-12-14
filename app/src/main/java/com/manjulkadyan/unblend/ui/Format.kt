package com.manjulkadyan.unblend.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.manjulkadyan.unblend.ImageIo
import com.manjulkadyan.unblend.Item
import com.manjulkadyan.unblend.Kind
import com.manjulkadyan.unblend.R
import com.manjulkadyan.unblend.VideoIo
import com.manjulkadyan.unblend.core.Detection
import com.manjulkadyan.unblend.core.Region
import java.text.NumberFormat
import java.util.Locale

fun count(n: Int): String = NumberFormat.getIntegerInstance().format(n)

@Composable
fun bytesLabel(bytes: Long): String {
    if (bytes < 0) return "–"
    return if (bytes < 1_000_000) {
        stringResource(R.string.size_kb, String.format(Locale.getDefault(), "%.0f", bytes / 1000.0))
    } else {
        stringResource(R.string.size_mb, String.format(Locale.getDefault(), "%.1f", bytes / 1_000_000.0))
    }
}

@Composable
fun itemDetails(item: Item): String {
    val fmt = ImageIo.formatLabel(item.mime, item.name)
    return if (item.kind == Kind.VIDEO) {
        stringResource(R.string.video_details, item.width, item.height, fmt, VideoIo.formatDuration(item.durationMs), bytesLabel(item.bytes))
    } else {
        stringResource(R.string.file_details, item.width, item.height, fmt, bytesLabel(item.bytes))
    }
}

fun placeOf(region: Region, w: Int, h: Int): Detection.Place =
    Detection(region.x, region.y, maxOf(region.width, region.height), 0f).place(w, h)

@Composable
fun placeLabel(p: Detection.Place): String = stringResource(
    when (p) {
        Detection.Place.TOP_LEFT -> R.string.place_top_left
        Detection.Place.TOP -> R.string.place_top
        Detection.Place.TOP_RIGHT -> R.string.place_top_right
        Detection.Place.LEFT -> R.string.place_left
        Detection.Place.CENTER -> R.string.place_center
        Detection.Place.RIGHT -> R.string.place_right
        Detection.Place.BOTTOM_LEFT -> R.string.place_bottom_left
        Detection.Place.BOTTOM -> R.string.place_bottom
        Detection.Place.BOTTOM_RIGHT -> R.string.place_bottom_right
    },
)

fun String.capitalised(): String = replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString() }
