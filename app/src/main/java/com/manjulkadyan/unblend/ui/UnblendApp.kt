package com.manjulkadyan.unblend.ui

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.manjulkadyan.unblend.MainViewModel
import com.manjulkadyan.unblend.R
import com.manjulkadyan.unblend.Screen
import com.manjulkadyan.unblend.Snack
import com.google.android.play.core.review.ReviewManagerFactory
import com.google.android.play.core.ktx.launchReview
import com.google.android.play.core.ktx.requestReview
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.manjulkadyan.unblend.monetize.Ads
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

@Composable
fun UnblendApp(vm: MainViewModel) {
    val c = Ub.colors
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MAX_PICK)) { uris ->
        vm.add(uris)
    }
    val pick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) }
    val context = LocalContext.current

    // From the Quick Settings tile, the widget or a launcher shortcut.
    LaunchedEffect(vm.pickRequested) {
        if (vm.pickRequested) {
            vm.pickerShown()
            pick()
        }
    }

    // Asked once, just before the first work that can run in the background.
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(vm.askNotifications) {
        if (vm.askNotifications && Build.VERSION.SDK_INT >= 33) {
            vm.notificationsAsked()
            notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    // Google Play decides whether the review card actually shows.
    LaunchedEffect(vm.askReview) {
        if (!vm.askReview) return@LaunchedEffect
        vm.reviewShown()
        val activity = context as? Activity ?: return@LaunchedEffect
        runCatching {
            val manager = ReviewManagerFactory.create(activity)
            manager.launchReview(activity, manager.requestReview())
        }
    }

    // A full-screen ad after a batch save. Ads decides if one is due.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(vm.askInterstitial) {
        if (!vm.askInterstitial) return@LaunchedEffect
        // Never on top of the "Saved" message: wait until it closes (5 seconds, or a tap).
        withTimeoutOrNull(30_000) { snapshotFlow { vm.snack }.first { it == null } }
        delay(600)
        // Only while the app is on screen, not behind a share sheet or the app that "Open" started.
        if (vm.snack == null && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            (context as? Activity)?.let(Ads::maybeShowInterstitial)
        }
        // Reset last: the key change cancels this effect, which before cancelled the delay.
        vm.interstitialShown()
    }

    BackHandler(enabled = vm.backStack.size > 1 || vm.screen == Screen.Queue) { vm.back() }

    // Compose gives the first button focus when a screen opens, which draws a grey box.
    // Clear it on touch screens. A keyboard or D-pad still moves focus as usual.
    val focus = LocalFocusManager.current
    val input = LocalInputModeManager.current
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(vm.screen, windowFocused) {
        if (!windowFocused) return@LaunchedEffect
        withFrameNanos { }
        if (input.inputMode == InputMode.Touch) focus.clearFocus(force = true)
    }

    Box(Modifier.fillMaxSize().background(c.ground)) {
        when (val s = vm.screen) {
            Screen.Home -> HomeScreen(vm, pick)
            Screen.Queue -> QueueScreen(vm, pick)
            is Screen.Editor -> EditorScreen(vm, s.id)
            is Screen.PhotoData -> PhotoDataScreen(vm, s.id)
            Screen.Progress -> ProgressScreen(vm)
            Screen.Results -> ResultsScreen(vm)
            Screen.Settings -> SettingsScreen(vm)
        }
        SnackHost(vm, Modifier.align(Alignment.BottomCenter))
    }
    vm.saveSheet?.let { SaveSheet(vm, it) }
    vm.freeLimit?.let { FreeLimitSheet(vm, it) }
    if (vm.proSheet) ProSheet(vm)
    if (vm.confirmLeave) LeaveSheet(vm)
    vm.modelRequest?.let { ModelSheet(vm, it) }
}

@Composable
private fun SnackHost(vm: MainViewModel, modifier: Modifier) {
    val c = Ub.colors
    val context = LocalContext.current
    val snack = vm.snack
    LaunchedEffect(snack) {
        if (snack != null) {
            delay(if (snack is Snack.SaveFailed) 8000 else 5000)
            vm.dismissSnack()
        }
    }
    AnimatedVisibility(
        visible = snack != null, modifier = modifier,
        enter = fadeIn(tween(Motion.MEDIUM, easing = Motion.easing)),
        exit = fadeOut(tween(Motion.SHORT, easing = Motion.easing)),
    ) {
        val s = snack ?: return@AnimatedVisibility
        var icon: Int? = null
        var action: Pair<String, () -> Unit>? = null
        val text = when (s) {
            is Snack.Saved -> {
                icon = R.drawable.ic_check
                if (s.open != null) action = stringResource(R.string.open) to {
                    val intent = Intent(Intent.ACTION_VIEW).setDataAndType(s.open, s.openMime)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                    // Coming back from the viewer is not a new visit, so no app open ad.
                    Ads.skipNextAppOpen()
                    try { context.startActivity(intent) } catch (_: ActivityNotFoundException) {}
                    vm.dismissSnack()
                }
                pluralStringResource(R.plurals.saved_copies, s.count, s.count, s.folder)
            }
            is Snack.SaveFailed -> {
                icon = R.drawable.ic_alert
                action = stringResource(R.string.retry) to { vm.retry(s.retry) }
                stringResource(
                    R.string.save_failed, middleEllipsis(s.name, 24),
                    if (s.storageFull) stringResource(R.string.save_failed_full, bytesLabel(s.needBytes)) else stringResource(R.string.save_failed_other),
                )
            }
            is Snack.RemoveFailed -> {
                icon = R.drawable.ic_alert
                stringResource(
                    R.string.remove_failed, middleEllipsis(s.name, 24),
                    stringResource(if (s.video) R.string.video_failed_reason else R.string.image_failed_reason),
                )
            }
            is Snack.KeptOriginal -> {
                icon = R.drawable.ic_alert
                stringResource(R.string.kept_original, middleEllipsis(s.name, 24))
            }
            is Snack.Message -> stringResource(s.text)
            is Snack.Upsell -> {
                icon = R.drawable.ic_lock
                action = stringResource(R.string.see_pro) to { vm.openUpsell(s.source) }
                stringResource(s.text)
            }
        }
        Row(
            Modifier.navigationBarsPadding().padding(Space.l).fillMaxWidth()
                .clip(RoundedCornerShape(Radius.menu)).background(c.ink)
                .padding(start = Space.l, end = Space.xs, top = Space.xs, bottom = Space.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                Icon(painterResource(icon), null, tint = c.onInk, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(Space.m))
            }
            Text(text, style = Ub.type.bodySm, color = c.onInk, modifier = Modifier.weight(1f).padding(vertical = Space.s))
            if (action != null) {
                val (label, run) = action
                Box(
                    Modifier.clip(RoundedCornerShape(Radius.control)).clickable(onClick = run)
                        .padding(horizontal = Space.m, vertical = Space.m),
                ) {
                    Text(label, style = Ub.type.label.copy(textDecoration = TextDecoration.Underline), color = c.onInk)
                }
            } else {
                Spacer(Modifier.width(Space.m))
            }
        }
    }
}

private const val MAX_PICK = 20
