package com.manjulkadyan.unblend.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.manjulkadyan.unblend.Item
import com.manjulkadyan.unblend.Kind
import com.manjulkadyan.unblend.MainViewModel
import com.manjulkadyan.unblend.PickPhotoWithLocation
import com.manjulkadyan.unblend.R
import com.manjulkadyan.unblend.core.PhotoData
import com.manjulkadyan.unblend.core.PhotoLocation
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** Lists the location and camera data inside a photo, and saves a copy without it. */
@Composable
fun PhotoDataScreen(vm: MainViewModel, id: Long) {
    val c = Ub.colors
    val item = vm.item(id)
    Column(Modifier.fillMaxSize().background(c.ground)) {
        AppBar(
            title = stringResource(R.string.hidden_data),
            navigation = { UbIconButton(R.drawable.ic_back, stringResource(R.string.back), { vm.back() }) },
        )
        if (item == null) return@Column
        val data = item.photo
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            if (data.isEmpty) {
                Column(Modifier.padding(Space.l)) {
                    Text(stringResource(R.string.hidden_data_none), style = Ub.type.bodyStrong, color = c.ink)
                    Spacer(Modifier.height(Space.xs))
                    Text(stringResource(R.string.hidden_data_none_body), style = Ub.type.bodySm, color = c.inkMuted)
                }
            } else {
                Text(
                    stringResource(R.string.hidden_data_intro, middleEllipsis(item.name, 28)),
                    style = Ub.type.body, color = c.inkMuted, modifier = Modifier.padding(Space.l),
                )
                Column(Modifier.fillMaxWidth().background(c.surface)) { DataRows(vm, item) }
                Text(
                    stringResource(R.string.hidden_data_copy_note),
                    style = Ub.type.bodySm, color = c.inkMuted, modifier = Modifier.padding(Space.l),
                )
            }
        }
        // Only for location or camera data, so this never turns into a tool that just strips AI labels.
        if (data.hasLocation || data.hasCamera) {
            Column(Modifier.fillMaxWidth().background(c.surface)) {
                Hairline()
                Column(Modifier.navigationBarsPadding().padding(Space.l)) {
                    QuotaChip(vm)
                    Spacer(Modifier.height(Space.m))
                    PrimaryButton(
                        stringResource(R.string.save_without_data), { vm.saveWithoutData(id) }, Modifier.fillMaxWidth(),
                        icon = R.drawable.ic_save, enabled = !vm.savingWithoutData,
                    )
                }
            }
        }
    }
}

@Composable
private fun DataRows(vm: MainViewModel, item: Item) {
    val data = item.photo
    val taken = data.takenAt?.format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT))
    val rows = listOf(
        R.string.data_taken to taken,
        R.string.data_camera to data.camera,
        R.string.data_lens to data.lens,
        R.string.data_settings to data.settings.joinToString(", ").ifEmpty { null },
        R.string.data_serial to data.serial,
        R.string.data_author to data.author,
        R.string.data_software to data.software,
        R.string.data_description to data.description,
    ).filter { it.second != null }

    when (val place = data.location) {
        is PhotoLocation.At -> SettingRow(
            stringResource(R.string.data_location),
            // Plain decimal degrees, the form every map app accepts.
            String.format(Locale.ROOT, "%.5f, %.5f", place.latitude, place.longitude), null,
        )
        PhotoLocation.Hidden -> HiddenLocationRow(vm, item)
        PhotoLocation.None -> Unit
    }
    rows.forEachIndexed { i, (label, value) ->
        if (i > 0 || data.hasLocation) Hairline(Modifier.padding(start = Space.l))
        SettingRow(stringResource(label), value, null)
    }
}

/** Android blanks the location in photos it hands to apps. Newer pickers can be asked to keep it. */
@Composable
private fun HiddenLocationRow(vm: MainViewModel, item: Item) {
    val picker = rememberLauncherForActivityResult(PickPhotoWithLocation()) { uri ->
        if (uri != null) vm.readLocationFrom(item.id, uri)
    }
    SettingRow(stringResource(R.string.data_location), stringResource(R.string.location_hidden), null)
    if (PickPhotoWithLocation.isSupported()) {
        QuietButton(
            stringResource(R.string.location_pick_again),
            { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
            Modifier.padding(horizontal = Space.xs),
        )
    }
}

/**
 * One line in the editor when the photo carries hidden data, with a way to see it. Once the mark
 * is [removed] the line is about the copy, which leaves the data out.
 */
@Composable
fun HiddenDataLine(vm: MainViewModel, item: Item, removed: Boolean = false) {
    if (item.kind != Kind.IMAGE || item.photo.isEmpty) return
    Row(verticalAlignment = Alignment.CenterVertically) {
        StatusLine(R.drawable.ic_info, stringResource(if (removed) leftOut(listOf(item.photo)) else summary(item.photo)), Ub.colors.inkMuted, Modifier.weight(1f))
        QuietButton(stringResource(R.string.see_hidden_data), { vm.openPhotoData(item.id) })
    }
}

private fun summary(d: PhotoData): Int = when {
    d.hasLocation && d.hasCamera -> R.string.holds_location_camera
    d.hasLocation -> R.string.holds_location
    d.hasCamera -> R.string.holds_camera
    else -> R.string.holds_other
}

/** Says in the save sheet which hidden data the saved copies leave out. Draws nothing when there is none. */
@Composable
fun LeftOutLine(items: List<Item>, modifier: Modifier = Modifier) {
    val found = items.map { it.photo }.filterNot { it.isEmpty }
    if (found.isEmpty()) return
    StatusLine(R.drawable.ic_check, stringResource(leftOut(found)), Ub.colors.restored, modifier)
}

private fun leftOut(found: List<PhotoData>): Int {
    val location = found.any { it.hasLocation }
    val camera = found.any { it.hasCamera }
    return when {
        location && camera -> R.string.left_out_location_camera
        location -> R.string.left_out_location
        camera -> R.string.left_out_camera
        else -> R.string.left_out_other
    }
}
