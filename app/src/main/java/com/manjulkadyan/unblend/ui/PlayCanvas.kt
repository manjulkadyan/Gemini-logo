package com.manjulkadyan.unblend.ui

import android.net.Uri
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.manjulkadyan.unblend.Item
import com.manjulkadyan.unblend.MainViewModel
import com.manjulkadyan.unblend.R
import com.manjulkadyan.unblend.VideoIo
import kotlinx.coroutines.delay
import java.io.File

/** Plays the cleaned copy from the app cache, over and over, so it can be checked before saving. */
@OptIn(UnstableApi::class)
@Composable
fun PlayCanvas(vm: MainViewModel, item: Item, file: File) {
    val c = Ub.colors
    val context = LocalContext.current
    var playing by remember(file) { mutableStateOf(true) }
    var position by remember(file) { mutableLongStateOf(0L) }
    val player = remember(file) {
        ExoPlayer.Builder(context).build().apply {
            val sound = AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build()
            setAudioAttributes(sound, /* handleAudioFocus = */ true)
            setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
            repeatMode = Player.REPEAT_MODE_ONE
            playWhenReady = true
            prepare()
        }
    }
    DisposableEffect(player) {
        player.addListener(object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) { playing = playWhenReady }
            override fun onPlayerError(error: PlaybackException) { vm.playFailed() }
        })
        onDispose { player.release() }
    }
    LaunchedEffect(player) {
        while (true) {
            position = player.currentPosition
            delay(100)
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { player.pause() }
    // A sheet over the video should not talk over it.
    val covered = vm.saveSheet != null || vm.freeLimit != null || vm.proSheet
    LaunchedEffect(player, covered) { if (covered) player.pause() }

    val total = item.durationMs.coerceAtLeast(1)
    val toggleLabel = stringResource(if (playing) R.string.pause else R.string.play)
    Column(Modifier.fillMaxSize().background(c.canvas)) {
        Box(
            Modifier.weight(1f).fillMaxWidth()
                .clickable { if (player.playWhenReady) player.pause() else player.play() }
                .semantics { contentDescription = toggleLabel },
            contentAlignment = Alignment.Center,
        ) {
            AndroidView(
                factory = { TextureView(it) },
                update = { player.setVideoTextureView(it) },
                modifier = Modifier.padding(Space.l).aspectRatio(item.width.coerceAtLeast(1).toFloat() / item.height.coerceAtLeast(1)),
            )
            if (!playing) {
                Box(Modifier.size(56.dp).clip(CircleShape).background(c.surface), contentAlignment = Alignment.Center) {
                    Icon(painterResource(R.drawable.ic_play), null, tint = c.ink, modifier = Modifier.size(24.dp))
                }
            }
            CanvasChip(
                VideoIo.formatDuration(position) + " / " + VideoIo.formatDuration(item.durationMs),
                Modifier.align(Alignment.TopStart).padding(Space.m),
            )
        }
        Slider(
            value = (position.toFloat() / total).coerceIn(0f, 1f),
            onValueChange = { position = (it * total).toLong(); player.seekTo(position) },
            modifier = Modifier.padding(horizontal = Space.l),
            colors = SliderDefaults.colors(thumbColor = c.onCanvas, activeTrackColor = c.onCanvas, inactiveTrackColor = c.inkMuted),
        )
    }
}
