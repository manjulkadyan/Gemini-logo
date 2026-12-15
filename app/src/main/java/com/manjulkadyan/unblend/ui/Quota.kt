package com.manjulkadyan.unblend.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.manjulkadyan.unblend.Item
import com.manjulkadyan.unblend.MainViewModel
import com.manjulkadyan.unblend.R
import com.manjulkadyan.unblend.monetize.PaywallSource

/**
 * "N free saves left today", next to the save buttons. A tap opens the paywall. Hidden for Pro,
 * and when Remote Config turns it off.
 */
@Composable
fun QuotaChip(vm: MainViewModel, modifier: Modifier = Modifier) {
    if (vm.pro || !vm.quotaChipEnabled || !vm.paywallEnabled) return
    val c = Ub.colors
    val left = vm.savesLeft
    val shape = RoundedCornerShape(Radius.control)
    Row(
        modifier.heightIn(min = 40.dp).clip(shape).border(1.dp, c.line, shape)
            .clickable(role = Role.Button) { vm.openProSheet(PaywallSource.QUOTA_CHIP) }
            .padding(horizontal = Space.m, vertical = Space.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_save), null, tint = if (left > 0) c.inkMuted else c.mark, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(Space.s))
        Text(
            if (left > 0) pluralStringResource(R.plurals.quota_chip, left, left) else stringResource(R.string.quota_chip_none),
            style = Ub.type.caption, color = if (left > 0) c.ink else c.mark,
        )
    }
}

/**
 * Says up front when a save is larger than the free saves left, for example
 * "2 free, 3 need 1 ad". Draws nothing when every file is free.
 */
@Composable
fun SaveSplitLine(vm: MainViewModel, ids: List<Long>, modifier: Modifier = Modifier) {
    val text = saveSplitText(vm, ids) ?: return
    StatusLine(R.drawable.ic_info, text, Ub.colors.mark, modifier)
}

@Composable
fun saveSplitText(vm: MainViewModel, ids: List<Long>): String? {
    if (vm.pro || ids.isEmpty()) return null
    val cost = vm.costOf(ids)
    val over = cost - vm.savesLeft
    if (over <= 0) return null
    val free = ids.size - over
    return if (vm.rewardedEnabled) {
        val ads = (over + vm.savesPerAd - 1) / vm.savesPerAd
        pluralStringResource(R.plurals.save_split, over, free, over, pluralStringResource(R.plurals.ads_count, ads, ads))
    } else {
        pluralStringResource(R.plurals.save_split_wait, over, free, over)
    }
}

/** The chip and the split line, stacked above a save button. */
@Composable
fun QuotaBar(vm: MainViewModel, ids: List<Long>) {
    if (vm.pro) return
    val split = saveSplitText(vm, ids)
    val chip = vm.quotaChipEnabled && vm.paywallEnabled
    if (!chip && split == null) return
    Column {
        QuotaChip(vm)
        if (split != null) {
            if (chip) Spacer(Modifier.height(Space.s))
            StatusLine(R.drawable.ic_info, split, Ub.colors.mark)
        }
        Spacer(Modifier.height(Space.m))
    }
}

/** "Saved" once the copy is in the gallery, "Waiting" while it waits for a free save or an ad. */
@Composable
fun SaveMark(vm: MainViewModel, item: Item, modifier: Modifier = Modifier) {
    val c = Ub.colors
    when {
        item.savedUri != null -> StatusLine(R.drawable.ic_check, stringResource(R.string.status_saved), c.restored, modifier, strong = true)
        item.id in vm.waiting -> StatusLine(R.drawable.ic_lock, stringResource(R.string.status_save_waiting), c.mark, modifier, strong = true)
    }
}
