package com.manjulkadyan.unblend.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import com.manjulkadyan.unblend.FormatPref
import com.manjulkadyan.unblend.ImageIo
import com.manjulkadyan.unblend.Item
import com.manjulkadyan.unblend.Kind
import com.manjulkadyan.unblend.MainViewModel
import com.manjulkadyan.unblend.R
import com.manjulkadyan.unblend.Scan
import com.manjulkadyan.unblend.core.Removal

@Composable
fun ProgressScreen(vm: MainViewModel) {
    val c = Ub.colors
    val b = vm.batch ?: return
    val rows = b.ids.mapNotNull { vm.item(it) } + vm.items.filter { it.scan is Scan.NotFound }
    val total = b.ids.size
    val doneCount = b.finished.size + b.failed.size + b.kept.size
    val current = b.current?.let { vm.item(it) }
    Column(Modifier.fillMaxSize().background(c.ground)) {
        AppBar(
            title = stringResource(R.string.removing_marks),
            navigation = { UbIconButton(R.drawable.ic_close, stringResource(R.string.close), { vm.back() }) },
        )
        Text(
            stringResource(R.string.progress_note), style = Ub.type.bodySm, color = c.ink,
            modifier = Modifier.fillMaxWidth().background(c.sunken).padding(horizontal = Space.l, vertical = Space.m),
        )
        LazyColumn(Modifier.weight(1f)) {
            items(rows, key = { it.id }) { item ->
                Row(Modifier.fillMaxWidth().background(c.surface).padding(horizontal = Space.l, vertical = Space.m)) {
                    Thumb(item)
                    Spacer(Modifier.width(Space.m))
                    Column(Modifier.weight(1f)) {
                        Text(middleEllipsis(item.name), style = Ub.type.bodyStrong, color = c.ink, maxLines = 1, overflow = TextOverflow.Clip)
                        Spacer(Modifier.height(Space.xs))
                        when {
                            (item.cleaned != null && !item.markLeft) || item.id in b.kept -> ItemStatus(item)
                            item.scan is Scan.NotFound -> ItemStatus(item, skippedText = true)
                            item.id == b.current -> {
                                StatusLine(R.drawable.ic_find, stringResource(R.string.status_removing), c.ink)
                                Spacer(Modifier.height(Space.xs))
                                ThinProgress(if (item.kind == Kind.VIDEO) b.currentProgress else 0.5f)
                            }
                            item.id in b.failed -> StatusLine(R.drawable.ic_alert, stringResource(R.string.status_cant_open), c.mark)
                            b.stopped -> StatusLine(R.drawable.ic_not_found, stringResource(R.string.status_stopped), c.inkMuted)
                            else -> StatusLine(R.drawable.ic_not_found, stringResource(R.string.status_waiting), c.inkMuted)
                        }
                    }
                }
                Hairline(Modifier.padding(start = Space.l + Size.thumb + Space.m))
            }
        }
        Column(Modifier.fillMaxWidth().background(c.surface)) {
            Hairline()
            Column(Modifier.navigationBarsPadding().padding(Space.l)) {
                Text(
                    stringResource(R.string.removing_n_of_m, (doneCount + if (current != null) 1 else 0).coerceAtMost(total), total),
                    style = Ub.type.bodyStrong, color = c.ink,
                )
                if (current != null) {
                    Text(middleEllipsis(current.name), style = Ub.type.bodySm, color = c.inkMuted)
                }
                Spacer(Modifier.height(Space.s))
                ThinProgress(if (total == 0) 1f else (doneCount + b.currentProgress.coerceIn(0f, 0.99f) * (if (current != null) 1 else 0)) / total)
                Spacer(Modifier.height(Space.m))
                Row(horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.CenterVertically) {
                    SecondaryButton(stringResource(R.string.stop), vm::stopBatch, Modifier.weight(1f), enabled = b.running)
                    QuietButton(stringResource(R.string.see_results), vm::seeResults, Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
fun ResultsScreen(vm: MainViewModel) {
    val c = Ub.colors
    val items = vm.items.filter { it.scan !is Scan.CantOpen }
    val cleaned = items.filter { it.cleaned != null }
    val removed = cleaned.filterNot { it.cleaned!!.facesOnly || it.markLeft }
    val blurred = cleaned.count { it.cleaned!!.facesOnly }
    val exact = removed.count { it.cleaned!!.method == Removal.Method.EXACT }
    val partly = removed.count { it.cleaned!!.method == Removal.Method.PARTLY_ESTIMATED }
    val estimated = removed.count { it.cleaned!!.method == Removal.Method.ESTIMATED }
    Column(Modifier.fillMaxSize().background(c.ground)) {
        AppBar(
            title = stringResource(R.string.results),
            navigation = { UbIconButton(R.drawable.ic_close, stringResource(R.string.close), { vm.back() }) },
        )
        LazyColumn(Modifier.weight(1f)) {
            item {
                Column(Modifier.padding(horizontal = Space.xl, vertical = Space.xl)) {
                    Text(
                        if (removed.isEmpty()) stringResource(R.string.results_none)
                        else pluralStringResource(R.plurals.marks_removed, removed.size, removed.size),
                        style = Ub.type.titleLg, color = c.ink,
                    )
                    Spacer(Modifier.height(Space.s))
                    val parts = buildList {
                        if (exact > 0) add(stringResource(R.string.results_exactly, exact))
                        if (partly > 0) add(stringResource(R.string.results_partly, partly))
                        if (estimated > 0) add(stringResource(R.string.results_estimated, estimated))
                        if (blurred > 0) add(stringResource(R.string.results_faces, blurred))
                    }
                    val lead = if (parts.isEmpty()) "" else parts.joinToString(", ").capitalised() + ". "
                    Text(lead + stringResource(R.string.results_tail), style = Ub.type.body, color = c.inkMuted)
                }
                Hairline()
            }
            items(items, key = { it.id }) { item ->
                Row(
                    Modifier.fillMaxWidth().background(c.surface).clickable { vm.openEditor(item.id) }
                        .padding(horizontal = Space.l, vertical = Space.m),
                ) {
                    Thumb(item)
                    Spacer(Modifier.width(Space.m))
                    Column(Modifier.weight(1f)) {
                        Text(middleEllipsis(item.name), style = Ub.type.bodyStrong, color = c.ink, maxLines = 1, overflow = TextOverflow.Clip)
                        if (item.cleaned != null) {
                            Text(savesAs(item, vm.format), style = Ub.type.bodySm, color = c.inkMuted)
                            Spacer(Modifier.height(Space.xs))
                            ItemStatus(item)
                            SaveMark(vm, item, Modifier.padding(top = Space.xs))
                        } else {
                            Text(stringResource(R.string.not_changed), style = Ub.type.bodySm, color = c.inkMuted)
                            Spacer(Modifier.height(Space.xs))
                            ItemStatus(item)
                        }
                    }
                }
                Hairline(Modifier.padding(start = Space.l + Size.thumb + Space.m))
            }
        }
        Column(Modifier.fillMaxWidth().background(c.surface)) {
            Hairline()
            Column(Modifier.navigationBarsPadding().padding(Space.l)) {
            if (cleaned.isNotEmpty()) QuotaBar(vm, cleaned.map { it.id })
            Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                SecondaryButton(stringResource(R.string.review_each), vm::reviewEach, Modifier.weight(1f), enabled = cleaned.isNotEmpty())
                PrimaryButton(
                    pluralStringResource(R.plurals.save_copies, cleaned.size, cleaned.size),
                    { vm.requestSave(cleaned.map { it.id }) }, Modifier.weight(1f), enabled = cleaned.isNotEmpty(),
                )
            }
            }
        }
    }
}

@Composable
fun savesAs(item: Item, format: FormatPref): String {
    if (item.kind == Kind.VIDEO) {
        return stringResource(R.string.saves_as, "MP4", bytesLabel(item.bytes))
    }
    val jpeg = when (format) {
        FormatPref.SAME -> item.isJpeg
        FormatPref.JPEG -> true
        FormatPref.PNG -> false
    }
    val same = jpeg == item.isJpeg && item.mime in setOf("image/jpeg", "image/png")
    val est = ImageIo.estimateBytes(item.width, item.height, jpeg, item.bytes, same)
    return stringResource(R.string.saves_as, if (jpeg) "JPEG" else "PNG", bytesLabel(est))
}
