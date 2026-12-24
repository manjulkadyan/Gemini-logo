package com.manjulkadyan.unblend.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.BitmapFactory
import android.text.format.DateUtils
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.manjulkadyan.unblend.Item
import com.manjulkadyan.unblend.Kind
import com.manjulkadyan.unblend.MainViewModel
import com.manjulkadyan.unblend.RecentEntry
import com.manjulkadyan.unblend.R
import com.manjulkadyan.unblend.Scan
import com.manjulkadyan.unblend.core.Detection
import com.manjulkadyan.unblend.core.Removal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun HomeScreen(vm: MainViewModel, onPick: () -> Unit) {
    val c = Ub.colors
    val banner = com.manjulkadyan.unblend.monetize.bannerVisible()
    Column(Modifier.fillMaxSize().background(c.ground)) {
        AppBar(
            title = stringResource(R.string.app_name),
            navigation = {
                // Lockup from the logo board: 24 dp mark, 8 dp gap, name in SemiBold.
                Spacer(Modifier.width(Space.m))
                UnblendMark(Modifier.size(Size.icon))
                Spacer(Modifier.width(Space.xs))
            },
            actions = { UbIconButton(R.drawable.ic_settings, stringResource(R.string.settings), vm::openSettings) },
        )
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                .then(if (banner) Modifier else Modifier.navigationBarsPadding())
                .padding(start = Space.l, end = Space.l, top = Space.huge, bottom = Space.xl),
        ) {
            Text(stringResource(R.string.home_title), style = Ub.type.titleLg, color = c.ink)
            Spacer(Modifier.height(Space.m))
            Text(stringResource(R.string.home_body), style = Ub.type.body, color = c.inkMuted)
            Spacer(Modifier.height(Space.xxl))
            PrimaryButton(stringResource(R.string.choose_images), onPick, Modifier.fillMaxWidth(), icon = R.drawable.ic_image)
            Spacer(Modifier.height(Space.s))
            SecondaryButton(stringResource(R.string.paste_image), vm::paste, Modifier.fillMaxWidth(), icon = R.drawable.ic_paste)
            Spacer(Modifier.height(Space.m))
            Text(stringResource(R.string.home_share_hint), style = Ub.type.bodySm, color = c.inkMuted)
            Spacer(Modifier.height(Space.xxl))
            val recent = vm.recent
            if (recent.isEmpty()) {
                Text(stringResource(R.string.home_list_hint), style = Ub.type.bodySm, color = c.inkMuted)
                Spacer(Modifier.height(Space.s))
                Column(Modifier.fillMaxWidth().background(c.surface)) {
                    Hairline()
                    listOf(0.70f to 0.45f, 0.55f to 0.38f, 0.62f to 0.50f).forEach { (a, b) ->
                        SkeletonRow(a, b)
                        Hairline()
                    }
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.recent), style = Ub.type.caption, color = c.inkMuted, modifier = Modifier.weight(1f))
                    QuietButton(stringResource(R.string.clear), vm::clearRecent)
                }
                Column(Modifier.fillMaxWidth().background(c.surface)) {
                    Hairline()
                    recent.forEach { entry ->
                        RecentRow(vm, entry)
                        Hairline(Modifier.padding(start = Space.l + Size.thumb + Space.m))
                    }
                }
            }
        }
        com.manjulkadyan.unblend.monetize.HomeBanner()
    }
}

@Composable
private fun RecentRow(vm: MainViewModel, entry: RecentEntry) {
    val c = Ub.colors
    val context = LocalContext.current
    val thumb by produceState<ImageBitmap?>(null, entry.thumb) {
        value = withContext(Dispatchers.IO) {
            runCatching { BitmapFactory.decodeFile(entry.thumb.absolutePath)?.asImageBitmap() }.getOrNull()
        }
    }
    val open = {
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(entry.uri, entry.mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try { context.startActivity(intent) } catch (_: ActivityNotFoundException) { vm.openRecentFailed() }
    }
    Row(
        Modifier.fillMaxWidth().clickable(onClick = open).padding(start = Space.l, end = Space.xs, top = Space.m, bottom = Space.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(Size.thumb).background(c.canvas)) {
            thumb?.let { Image(it, null, Modifier.size(Size.thumb), contentScale = ContentScale.Crop) }
        }
        Spacer(Modifier.width(Space.m))
        Column(Modifier.weight(1f)) {
            Text(middleEllipsis(entry.name), style = Ub.type.bodyStrong, color = c.ink, maxLines = 1, overflow = TextOverflow.Clip)
            val date = remember(entry.savedAt) {
                DateUtils.formatDateTime(context, entry.savedAt, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH)
            }
            val how = if (entry.facesOnly) stringResource(R.string.status_faces_blurred) else when (entry.method) {
                Removal.Method.EXACT -> stringResource(R.string.status_removed_exactly)
                Removal.Method.PARTLY_ESTIMATED -> stringResource(R.string.status_partly_estimated)
                Removal.Method.ESTIMATED -> stringResource(R.string.status_estimated)
            }
            Text(stringResource(R.string.recent_detail, date, how), style = Ub.type.bodySm, color = c.inkMuted)
        }
        UbIconButton(R.drawable.ic_share, stringResource(R.string.share), { vm.shareRecent(entry) })
    }
}

@Composable
fun QueueScreen(vm: MainViewModel, onPick: () -> Unit) {
    val c = Ub.colors
    val items = vm.items
    val checking = items.count { it.scan is Scan.Checking }
    val found = items.count { it.scan is Scan.Found }
    val notFound = items.filter { it.scan is Scan.NotFound }
    val pending = vm.pendingIds.size
    val cleaned = vm.cleanedIds.size
    val anyVideo = items.any { it.kind == Kind.VIDEO }
    Column(Modifier.fillMaxSize().background(c.ground)) {
        AppBar(
            title = if (anyVideo) pluralStringResource(R.plurals.queue_title_files, items.size, items.size)
            else pluralStringResource(R.plurals.queue_title, items.size, items.size),
            navigation = { UbIconButton(R.drawable.ic_close, stringResource(R.string.close), vm::leaveQueue) },
            actions = { UbIconButton(R.drawable.ic_add, stringResource(R.string.add_images), onPick) },
        )
        val banner = when {
            checking > 0 -> stringResource(R.string.queue_checking, items.size - checking, items.size)
            found > 0 -> stringResource(R.string.queue_summary, found, items.size)
            else -> stringResource(R.string.queue_none_found)
        }
        Text(
            banner, style = Ub.type.bodySm, color = c.ink,
            modifier = Modifier.fillMaxWidth().background(c.sunken).padding(horizontal = Space.l, vertical = Space.m),
        )
        LazyColumn(Modifier.weight(1f)) {
            items(items, key = { it.id }) { item ->
                QueueRow(
                    vm = vm,
                    item = item,
                    onClick = { vm.openEditor(item.id) },
                    onRemove = { vm.removeItem(item.id) },
                )
                Hairline(Modifier.padding(start = Space.l + Size.thumb + Space.m))
            }
        }
        Column(Modifier.fillMaxWidth().background(c.surface)) {
            Hairline()
            Column(Modifier.navigationBarsPadding().padding(Space.l)) {
                if (notFound.isNotEmpty() && checking == 0) {
                    Text(
                        if (notFound.size == 1) stringResource(R.string.queue_one_without, middleEllipsis(notFound[0].name, 24))
                        else pluralStringResource(R.plurals.queue_many_without, notFound.size, notFound.size),
                        style = Ub.type.bodySm, color = c.inkMuted,
                    )
                    Spacer(Modifier.height(Space.m))
                }
                if (pending == 0 && cleaned > 0) QuotaBar(vm, vm.cleanedIds)
                when {
                    pending > 0 -> PrimaryButton(pluralStringResource(R.plurals.remove_marks, pending, pending), vm::startBatch, Modifier.fillMaxWidth())
                    cleaned > 0 -> PrimaryButton(pluralStringResource(R.plurals.save_copies, cleaned, cleaned), { vm.requestSave(vm.cleanedIds) }, Modifier.fillMaxWidth(), icon = R.drawable.ic_save)
                    else -> PrimaryButton(pluralStringResource(R.plurals.remove_marks, 0, 0), {}, Modifier.fillMaxWidth(), enabled = false)
                }
            }
        }
    }
}

@Composable
fun Thumb(item: Item, modifier: Modifier = Modifier) {
    val c = Ub.colors
    Box(modifier.size(Size.thumb).background(c.canvas), contentAlignment = Alignment.Center) {
        val bmp = item.thumb
        if (bmp != null) {
            val img = remember(bmp) { bmp.asImageBitmap() }
            Image(img, null, Modifier.size(Size.thumb), contentScale = ContentScale.Crop)
        }
        if (item.kind == Kind.VIDEO) {
            Box(
                Modifier.align(Alignment.BottomStart).padding(Space.xs).clip(RoundedCornerShape(Radius.control))
                    .background(androidx.compose.ui.graphics.Color(0xB3000000)).padding(2.dp),
            ) {
                Icon(painterResource(R.drawable.ic_video), null, tint = androidx.compose.ui.graphics.Color.White, modifier = Modifier.size(14.dp))
            }
        }
    }
}

@Composable
private fun QueueRow(vm: MainViewModel, item: Item, onClick: () -> Unit, onRemove: () -> Unit) {
    val c = Ub.colors
    val clickable = item.scan is Scan.Found || item.scan is Scan.NotFound
    Row(
        Modifier.fillMaxWidth().background(c.surface)
            .then(if (clickable) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = Space.l, vertical = Space.m),
        verticalAlignment = Alignment.Top,
    ) {
        Thumb(item)
        Spacer(Modifier.width(Space.m))
        Column(Modifier.weight(1f)) {
            Text(middleEllipsis(item.name), style = Ub.type.bodyStrong, color = c.ink, maxLines = 1, overflow = TextOverflow.Clip)
            if (item.width > 0) Text(itemDetails(item), style = Ub.type.bodySm, color = c.inkMuted)
            Spacer(Modifier.height(Space.xs))
            ItemStatus(item)
            SaveMark(vm, item, Modifier.padding(top = Space.xs))
            val scan = item.scan
            if (scan is Scan.CantOpen) {
                Text(stringResource(scan.reason), style = Ub.type.bodySm, color = c.inkMuted)
            }
            if (scan is Scan.Checking) {
                Spacer(Modifier.height(Space.xs))
                ThinProgress(0.3f)
            }
        }
        if (item.scan is Scan.CantOpen) {
            UbIconButton(R.drawable.ic_close, stringResource(R.string.remove_from_list), onRemove)
        }
    }
}

/** What happened to an item, in words, with the matching icon and colour. */
@Composable
fun ItemStatus(item: Item, skippedText: Boolean = false) {
    val c = Ub.colors
    val cleaned = item.cleaned
    when {
        cleaned?.facesOnly == true -> StatusLine(R.drawable.ic_face, stringResource(R.string.status_faces_blurred), c.restored)
        cleaned != null -> when (cleaned.method) {
            Removal.Method.EXACT -> StatusLine(R.drawable.ic_check, stringResource(R.string.status_removed_exactly), c.restored)
            Removal.Method.PARTLY_ESTIMATED -> StatusLine(R.drawable.ic_estimate, stringResource(R.string.status_partly_estimated), c.restored)
            Removal.Method.ESTIMATED -> StatusLine(R.drawable.ic_estimate, stringResource(R.string.status_estimated), c.restored)
        }
        item.keptOriginal -> StatusLine(R.drawable.ic_alert, stringResource(R.string.status_kept_original), c.mark)
        else -> when (val s = item.scan) {
            Scan.Checking -> StatusLine(R.drawable.ic_find, stringResource(R.string.status_checking), c.inkMuted)
            is Scan.Found -> StatusLine(
                R.drawable.ic_find,
                when (s.detection?.match) {
                    Detection.Match.RESIZED -> stringResource(R.string.status_found_resized)
                    Detection.Match.CROPPED -> stringResource(R.string.status_found_cropped)
                    else -> stringResource(R.string.status_found_at, placeLabel(placeOf(s.mark.region, item.width, item.height)))
                },
                c.mark,
            )
            Scan.NotFound -> StatusLine(
                R.drawable.ic_not_found,
                stringResource(if (skippedText) R.string.status_skipped else R.string.status_not_found), c.inkMuted,
            )
            is Scan.CantOpen -> StatusLine(R.drawable.ic_alert, stringResource(R.string.status_cant_open), c.mark)
        }
    }
}
