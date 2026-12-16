package com.streamdeck.player.feature.playerui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.Player
import com.streamdeck.player.core.datastore.AspectMode
import com.streamdeck.player.core.datastore.SubtitleStyle
import com.streamdeck.player.core.designsystem.SdTheme
import com.streamdeck.player.core.player.MiniPlayer
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * YouTube-style floating mini player shown over the browsing screens after the player is dragged down: a small 16:9
 * window (bottom right by default) with play / pause and close on the picture. Drag it anywhere — it settles in the
 * nearest corner; tap it to open the full player again on the same stream (no reload).
 *
 * Fills its parent but only the window takes touches. [insets] keeps it clear of the tab bar / system bars.
 */
@Composable
fun MiniPlayerBar(
    info: MiniPlayer.Info,
    player: Player?,
    onExpand: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    insets: PaddingValues = PaddingValues(),
) {
    val p = SdTheme.palette
    val playing = rememberIsPlaying(player)
    val expand by rememberUpdatedState(onExpand)
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    PauseWhenStopped(player)
    BoxWithConstraints(modifier.fillMaxSize().padding(insets).padding(MARGIN)) {
        val winW = with(density) { WINDOW_WIDTH.toPx() }
        val winH = winW * 9f / 16f
        val maxX = (constraints.maxWidth - winW).coerceAtLeast(0f)
        val maxY = (constraints.maxHeight - winH).coerceAtLeast(0f)
        // Window top-left inside the area: appears centred on where the finger let go, then settles in the nearest corner.
        val pos = remember {
            val x = (info.dropX * constraints.maxWidth - winW / 2).coerceIn(0f, maxX)
            val y = (info.dropY * constraints.maxHeight - winH / 2).coerceIn(0f, maxY)
            Animatable(Offset(x, y), Offset.VectorConverter)
        }
        LaunchedEffect(Unit) {
            pos.animateTo(Offset(if (pos.value.x < maxX / 2) 0f else maxX, if (pos.value.y < maxY / 2) 0f else maxY), spring(dampingRatio = 0.8f, stiffness = 400f))
        }
        val shape = RoundedCornerShape(12.dp)
        Box(
            Modifier
                .offset { IntOffset(pos.value.x.roundToInt(), pos.value.y.roundToInt()) }
                .width(WINDOW_WIDTH)
                .aspectRatio(16f / 9f)
                .shadow(10.dp, shape)
                .clip(shape)
                .background(Color.Black)
                .border(1.dp, p.stroke, shape)
                .pointerInput(maxX, maxY) {
                    detectDragGestures(
                        onDragEnd = {
                            // Settle in the nearest corner.
                            val target = Offset(if (pos.value.x < maxX / 2) 0f else maxX, if (pos.value.y < maxY / 2) 0f else maxY)
                            scope.launch { pos.animateTo(target, spring(dampingRatio = 0.8f, stiffness = 500f)) }
                        },
                    ) { change, drag ->
                        change.consume()
                        val n = pos.value + drag
                        scope.launch { pos.snapTo(Offset(n.x.coerceIn(0f, maxX), n.y.coerceIn(0f, maxY))) }
                    }
                }
                .pointerInput(Unit) { detectTapGestures { expand() } },
        ) {
            VideoSurface(player, AspectMode.FIT, SubtitleStyle())
            MiniButton(
                if (playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                stringResource(if (playing) R.string.pause else R.string.play),
                Modifier.align(Alignment.TopStart),
            ) { player?.let { it.playWhenReady = !it.playWhenReady } }
            MiniButton(Icons.Default.Close, stringResource(R.string.mini_close), Modifier.align(Alignment.TopEnd), onClose)
        }
    }
}

@Composable
private fun MiniButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.padding(4.dp).size(32.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.45f))
            .clickable(onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, label, tint = Color.White, modifier = Modifier.size(20.dp))
    }
}

/** The player screen's own background rule is gone with it, so the mini player pauses while the app is in the background. */
@Composable
private fun PauseWhenStopped(player: Player?) {
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner, player) {
        var pausedByUs = false
        val obs = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> if (player?.playWhenReady == true) { pausedByUs = true; player.playWhenReady = false }
                Lifecycle.Event.ON_START -> if (pausedByUs) { pausedByUs = false; player?.playWhenReady = true }
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
}

private val WINDOW_WIDTH = 192.dp
private val MARGIN = 12.dp
