package com.manjulkadyan.unblend.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.manjulkadyan.unblend.BuildConfig
import com.manjulkadyan.unblend.CropPreset
import com.manjulkadyan.unblend.FormatPref
import com.manjulkadyan.unblend.ImageIo
import com.manjulkadyan.unblend.Kind
import com.manjulkadyan.unblend.MainViewModel
import com.manjulkadyan.unblend.ModelRequest
import com.manjulkadyan.unblend.ProPlan
import com.manjulkadyan.unblend.R
import com.manjulkadyan.unblend.SaveRequest
import com.manjulkadyan.unblend.monetize.Ads
import com.manjulkadyan.unblend.monetize.Billing
import com.manjulkadyan.unblend.monetize.PlanPrice
import com.manjulkadyan.unblend.monetize.findActivity
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UbSheet(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    val c = Ub.colors
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = Radius.sheet, topEnd = Radius.sheet),
        containerColor = c.surface,
        contentColor = c.ink,
        scrimColor = c.scrim,
        tonalElevation = 0.dp,
        dragHandle = {
            Box(Modifier.padding(top = Space.s, bottom = Space.xs).size(32.dp, 4.dp).clip(RoundedCornerShape(2.dp)).background(c.line))
        },
    ) {
        Column(Modifier.navigationBarsPadding().padding(start = Space.xl, end = Space.xl, top = Space.m, bottom = Space.l)) {
            content()
        }
    }
}

@Composable
fun RadioRow(title: String, detail: String?, selected: Boolean, onClick: () -> Unit) {
    val c = Ub.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(vertical = Space.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(
            selected = selected, onClick = null,
            colors = RadioButtonDefaults.colors(selectedColor = c.ink, unselectedColor = c.lineStrong),
        )
        Spacer(Modifier.width(Space.m))
        Column {
            Text(title, style = Ub.type.bodyStrong, color = c.ink)
            if (detail != null) Text(detail, style = Ub.type.bodySm, color = c.inkMuted)
        }
    }
}

@Composable
fun SaveSheet(vm: MainViewModel, req: SaveRequest) {
    val c = Ub.colors
    val items = req.ids.mapNotNull { vm.item(it) }
    if (items.isEmpty()) return
    var format by remember(req) { mutableStateOf(req.format) }
    var crop by remember(req) { mutableStateOf(req.crop) }
    val single = items.singleOrNull()
    val anyImage = items.any { it.kind == Kind.IMAGE }
    UbSheet(vm::dismissSaveSheet) {
        Text(
            if (single != null) stringResource(R.string.save_a_copy)
            else pluralStringResource(R.plurals.save_copies, items.size, items.size),
            style = Ub.type.title, color = c.ink,
        )
        Spacer(Modifier.height(Space.s))
        Text(
            if (single != null) stringResource(R.string.save_sheet_body_one, middleEllipsis(single.name, 28))
            else stringResource(R.string.save_sheet_body_many),
            style = Ub.type.body, color = c.inkMuted,
        )
        Spacer(Modifier.height(Space.l))
        Text(stringResource(R.string.format), style = Ub.type.caption, color = c.inkMuted)
        when {
            single != null && single.kind == Kind.VIDEO -> {
                RadioRow(stringResource(R.string.format_mp4), stringResource(R.string.format_detail, single.width, single.height, bytesLabel(single.bytes)), true) {}
            }
            single != null -> {
                val sameIsJpeg = single.isJpeg
                val sameFmt = if (sameIsJpeg) FormatPref.JPEG else FormatPref.PNG
                val otherFmt = if (sameIsJpeg) FormatPref.PNG else FormatPref.JPEG
                val sameSelected = format == FormatPref.SAME || format == sameFmt
                val sameBytes = ImageIo.estimateBytes(single.width, single.height, sameIsJpeg, single.bytes, single.mime in setOf("image/jpeg", "image/png"))
                val otherBytes = ImageIo.estimateBytes(single.width, single.height, !sameIsJpeg, single.bytes, false)
                RadioRow(
                    stringResource(if (sameIsJpeg) R.string.format_jpeg_same else R.string.format_png_same),
                    stringResource(R.string.format_detail, single.width, single.height, bytesLabel(sameBytes)),
                    sameSelected,
                ) { format = FormatPref.SAME }
                RadioRow(
                    stringResource(if (sameIsJpeg) R.string.format_png_lossless else R.string.format_jpeg_smaller),
                    stringResource(R.string.format_detail, single.width, single.height, bytesLabel(otherBytes)),
                    !sameSelected,
                ) { format = otherFmt }
            }
            else -> {
                RadioRow(stringResource(R.string.format_same_each), stringResource(R.string.format_same_each_detail), format != FormatPref.JPEG) { format = FormatPref.SAME }
                RadioRow(stringResource(R.string.format_jpeg_all), stringResource(R.string.format_jpeg_all_detail), format == FormatPref.JPEG) { format = FormatPref.JPEG }
            }
        }
        if (anyImage) {
            Spacer(Modifier.height(Space.m))
            Text(stringResource(R.string.size), style = Ub.type.caption, color = c.inkMuted)
            Spacer(Modifier.height(Space.xs))
            CropChips(crop) { crop = it }
            Spacer(Modifier.height(Space.xs))
            Text(
                stringResource(
                    when (crop) {
                        CropPreset.ORIGINAL -> R.string.crop_original_detail
                        CropPreset.SQUARE -> R.string.crop_square_detail
                        CropPreset.POST -> R.string.crop_post_detail
                        CropPreset.STORY -> R.string.crop_story_detail
                        CropPreset.PHONE -> R.string.crop_phone_detail
                    },
                ),
                style = Ub.type.bodySm, color = c.inkMuted,
            )
        }
        LeftOutLine(items, Modifier.padding(top = Space.m))
        if (!vm.hasSaved) {
            Spacer(Modifier.height(Space.m))
            ProvenanceNote()
        }
        Spacer(Modifier.height(Space.xl))
        SaveSplitLine(vm, req.ids, Modifier.padding(bottom = Space.m))
        Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
            SecondaryButton(stringResource(R.string.cancel), vm::dismissSaveSheet, Modifier.weight(1f))
            PrimaryButton(
                if (single != null) stringResource(R.string.save_copy) else pluralStringResource(R.plurals.save_copies, items.size, items.size),
                { vm.confirmSave(req.copy(format = format, crop = crop)) }, Modifier.weight(1f), icon = R.drawable.ic_save,
            )
        }
    }
}

/** Ready-to-post shapes as a row of chips that scrolls sideways on narrow phones. */
@Composable
private fun CropChips(selected: CropPreset, onPick: (CropPreset) -> Unit) {
    val c = Ub.colors
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
        CropPreset.entries.forEach { p ->
            val label = when (p) {
                CropPreset.ORIGINAL -> stringResource(R.string.crop_original)
                CropPreset.SQUARE -> stringResource(R.string.crop_square)
                CropPreset.POST -> stringResource(R.string.crop_post)
                CropPreset.STORY -> stringResource(R.string.crop_story)
                CropPreset.PHONE -> stringResource(R.string.crop_phone)
            }
            val on = p == selected
            Box(
                Modifier.heightIn(min = 40.dp).clip(RoundedCornerShape(Radius.control))
                    .background(if (on) c.ink else c.surface)
                    .border(1.dp, if (on) c.ink else c.line, RoundedCornerShape(Radius.control))
                    .selectable(selected = on, role = Role.RadioButton, onClick = { onPick(p) })
                    .padding(horizontal = Space.m, vertical = Space.s),
                contentAlignment = Alignment.Center,
            ) {
                Text(label, style = Ub.type.label, color = if (on) c.onInk else c.ink)
            }
        }
    }
}

/**
 * Monthly, yearly or lifetime, with the matching unlock button. Remote Config picks the plan
 * selected first and can hide lifetime. Every price comes from Google Play.
 */
@Composable
private fun PlanPicker(vm: MainViewModel) {
    val c = Ub.colors
    // A release build without a RevenueCat key cannot sell Pro, so it shows no buy button.
    if (!vm.billingReady && !BuildConfig.DEBUG) {
        Text(stringResource(R.string.purchases_not_ready), style = Ub.type.body, color = c.inkMuted)
        return
    }
    val context = LocalContext.current
    val openUrl = rememberOpenUrl(vm)
    val plan = vm.plan
    val prices = vm.prices
    // A debug build without a key has no prices. Its button turns Pro on, to test the paid flow.
    val testBuild = !vm.billingReady
    val loading = !testBuild && prices.isEmpty()
    LaunchedEffect(loading) { if (loading) vm.refreshBilling() }
    val placeholder = if (testBuild) null else stringResource(R.string.prices_loading)
    val monthly = prices[ProPlan.MONTHLY]
    val yearly = prices[ProPlan.YEARLY]
    val lifetime = prices[ProPlan.LIFETIME]
    // While prices load, every plan shows. After that, a plan the offering does not have is hidden.
    val shows: (PlanPrice?) -> Boolean = { testBuild || loading || it != null }
    if (shows(monthly)) {
        RadioRow(
            stringResource(R.string.plan_monthly),
            monthly?.let { stringResource(R.string.plan_monthly_detail, it.formatted) } ?: placeholder,
            plan == ProPlan.MONTHLY,
        ) { vm.selectPlan(ProPlan.MONTHLY) }
    }
    if (shows(yearly)) {
        val saving = Billing.yearlySaving()
        RadioRow(
            stringResource(R.string.plan_yearly),
            yearly?.let {
                if (saving != null) stringResource(R.string.plan_yearly_detail, it.formatted, saving)
                else stringResource(R.string.plan_yearly_detail_plain, it.formatted)
            } ?: placeholder,
            plan == ProPlan.YEARLY,
        ) { vm.selectPlan(ProPlan.YEARLY) }
    }
    if (vm.lifetimeEnabled && shows(lifetime)) {
        RadioRow(
            stringResource(R.string.plan_lifetime),
            lifetime?.let { stringResource(R.string.plan_lifetime_launch_detail, it.formatted) } ?: placeholder,
            plan == ProPlan.LIFETIME,
        ) { vm.selectPlan(ProPlan.LIFETIME) }
    }
    Spacer(Modifier.height(Space.m))
    vm.purchaseNote?.let { note ->
        Text(
            stringResource(note), style = Ub.type.bodyStrong, color = c.ink,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        Spacer(Modifier.height(Space.m))
    }
    val price = prices[plan]?.formatted
    PrimaryButton(
        when {
            price == null -> stringResource(if (loading) R.string.prices_loading else R.string.unlock_pro)
            plan == ProPlan.MONTHLY -> stringResource(R.string.unlock_pro_monthly, price)
            plan == ProPlan.YEARLY -> stringResource(R.string.unlock_pro_yearly, price)
            else -> stringResource(R.string.unlock_pro_lifetime, price)
        },
        { vm.unlockPro(context.findActivity(), plan) }, Modifier.fillMaxWidth(), icon = R.drawable.ic_lock,
        // A second purchase while the first one is being confirmed could charge twice.
        enabled = (testBuild || price != null) && !vm.billingBusy && vm.purchaseNote != R.string.purchase_pending,
    )
    Spacer(Modifier.height(Space.s))
    Text(
        stringResource(if (plan == ProPlan.LIFETIME) R.string.pro_terms_lifetime else R.string.pro_terms),
        style = Ub.type.bodySm, color = c.inkMuted,
    )
    Spacer(Modifier.height(Space.xs))
    QuietButton(stringResource(R.string.restore_purchase), vm::restorePurchase, Modifier.fillMaxWidth(), enabled = !vm.billingBusy)
    Row(Modifier.fillMaxWidth()) {
        QuietButton(stringResource(R.string.terms_of_service), { openUrl(Links.TERMS) }, Modifier.weight(1f))
        QuietButton(stringResource(R.string.privacy_policy), { openUrl(Links.PRIVACY) }, Modifier.weight(1f))
    }
}


@Composable
fun FreeLimitSheet(vm: MainViewModel, req: SaveRequest) {
    val c = Ub.colors
    UbSheet(vm::dismissFreeLimit) {
        Text(stringResource(R.string.free_used_title), style = Ub.type.title, color = c.ink)
        Spacer(Modifier.height(Space.s))
        Text(pluralStringResource(R.plurals.free_used_body, req.ids.size, req.ids.size), style = Ub.type.body, color = c.inkMuted)
        val batch = vm.limitBatch.mapNotNull { vm.item(it) }
        if (batch.size > 1) {
            Spacer(Modifier.height(Space.m))
            val saved = batch.count { it.savedUri != null }
            Text(
                stringResource(R.string.limit_progress, saved, batch.size, batch.size - saved),
                style = Ub.type.bodyStrong, color = c.ink,
            )
            Spacer(Modifier.height(Space.s))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                batch.forEach { item ->
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Thumb(item, Modifier.clip(RoundedCornerShape(Radius.control)))
                        Spacer(Modifier.height(Space.xs))
                        SaveMark(vm, item)
                    }
                }
            }
        }
        val context = LocalContext.current
        if (vm.paywallEnabled) {
            Spacer(Modifier.height(Space.m))
            PlanPicker(vm)
        }
        Spacer(Modifier.height(Space.l))
        if (vm.rewardedEnabled) {
            val ready by Ads.rewardedReady.collectAsState()
            // One failed load must not leave the button on "Ad loading" for good. Ask again while the
            // sheet is open, with longer and longer gaps.
            LaunchedEffect(ready) {
                if (ready) return@LaunchedEffect
                val activity = context.findActivity() ?: return@LaunchedEffect
                var wait = AD_RETRY_FIRST_MS
                while (true) {
                    Ads.ensureRewarded(activity)
                    delay(wait)
                    wait = (wait * 2).coerceAtMost(AD_RETRY_MAX_MS)
                }
            }
            val available = ready || vm.rewardedAvailable
            val pending = req.ids.size
            val granted = minOf(pending, vm.savesPerAd)
            SecondaryButton(
                when {
                    !available -> stringResource(R.string.ad_loading)
                    granted < pending -> stringResource(R.string.watch_ad_some, granted, pending)
                    else -> pluralStringResource(R.plurals.watch_ad_all, pending, pending)
                },
                { vm.watchAd(context.findActivity()) }, Modifier.fillMaxWidth(), icon = R.drawable.ic_play,
                enabled = available,
            )
            Spacer(Modifier.height(Space.s))
        }
        QuietButton(stringResource(R.string.not_now), vm::dismissFreeLimit, Modifier.fillMaxWidth())
    }
}

private const val AD_RETRY_FIRST_MS = 5_000L
private const val AD_RETRY_MAX_MS = 60_000L

/** Asked before the file list closes while it still holds cleaned copies that were never saved. */
@Composable
fun LeaveSheet(vm: MainViewModel) {
    val c = Ub.colors
    UbSheet(vm::stayInQueue) {
        Text(stringResource(R.string.leave_title), style = Ub.type.title, color = c.ink)
        Spacer(Modifier.height(Space.s))
        Text(stringResource(R.string.leave_body), style = Ub.type.body, color = c.inkMuted)
        Spacer(Modifier.height(Space.xl))
        Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
            SecondaryButton(stringResource(R.string.leave), vm::closeQueue, Modifier.weight(1f))
            PrimaryButton(stringResource(R.string.leave_stay), vm::stayInQueue, Modifier.weight(1f))
        }
    }
}

/** Offers the one-time download of an AI model, then shows it running. */
@Composable
fun ModelSheet(vm: MainViewModel, r: ModelRequest) {
    val c = Ub.colors
    val size = bytesLabel(r.model.bytes)
    UbSheet(vm::dismissModelRequest) {
        Text(stringResource(r.model.title), style = Ub.type.title, color = c.ink)
        Spacer(Modifier.height(Space.s))
        Text(stringResource(r.model.body, size), style = Ub.type.body, color = c.inkMuted)
        if (r.metered && r.state != ModelRequest.State.DOWNLOADING) {
            Spacer(Modifier.height(Space.m))
            StatusLine(R.drawable.ic_info, stringResource(R.string.model_metered), c.ink)
        }
        when (r.state) {
            ModelRequest.State.FAILED -> {
                Spacer(Modifier.height(Space.m))
                StatusLine(R.drawable.ic_alert, stringResource(R.string.model_failed), c.mark)
            }
            ModelRequest.State.NO_SPACE -> {
                Spacer(Modifier.height(Space.m))
                StatusLine(R.drawable.ic_alert, stringResource(R.string.model_no_space), c.mark)
            }
            else -> Unit
        }
        Spacer(Modifier.height(Space.xl))
        if (r.state == ModelRequest.State.DOWNLOADING) {
            Text(stringResource(R.string.model_downloading, (r.progress * 100).toInt()), style = Ub.type.label, color = c.ink)
            Spacer(Modifier.height(Space.s))
            ThinProgress(r.progress)
            Spacer(Modifier.height(Space.l))
            SecondaryButton(stringResource(R.string.model_stop), vm::dismissModelRequest, Modifier.fillMaxWidth())
        } else {
            PrimaryButton(
                if (r.state == ModelRequest.State.ASK) stringResource(R.string.model_download, size) else stringResource(R.string.model_retry),
                vm::downloadModel, Modifier.fillMaxWidth(),
            )
            if (r.hasQuick) {
                Spacer(Modifier.height(Space.s))
                SecondaryButton(stringResource(R.string.quick_fill), vm::useQuickFill, Modifier.fillMaxWidth())
                Spacer(Modifier.height(Space.s))
                Text(stringResource(R.string.quick_fill_detail), style = Ub.type.caption, color = c.inkMuted)
            }
        }
    }
}

@Composable
fun ProSheet(vm: MainViewModel) {
    val c = Ub.colors
    UbSheet(vm::dismissProSheet) {
        Text(stringResource(R.string.unblend_pro), style = Ub.type.title, color = c.ink)
        Spacer(Modifier.height(Space.s))
        Text(stringResource(R.string.pro_sheet_body), style = Ub.type.body, color = c.inkMuted)
        Spacer(Modifier.height(Space.m))
        PlanPicker(vm)
    }
}

/** Simple list of choices in a sheet, used by settings. */
@Composable
fun <T> ChoiceSheet(title: String, options: List<Pair<T, String>>, selected: T, onPick: (T) -> Unit, onDismiss: () -> Unit) {
    UbSheet(onDismiss) {
        Text(title, style = Ub.type.title, color = Ub.colors.ink)
        Spacer(Modifier.height(Space.s))
        options.forEach { (value, label) ->
            RadioRow(label, null, value == selected) { onPick(value); onDismiss() }
        }
    }
}
