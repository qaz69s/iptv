package com.streamdeck.player.feature.playerui

import androidx.compose.ui.graphics.asImageBitmap
import com.streamdeck.player.core.designsystem.SdMotion
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.animation.core.tween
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
    /** Where the portrait player's video sits (window px from the top) — the window grows back to it when tapped. */
    expandTop: Float = 0f,
    /** The player screen's video view has taken over: the window can go. */
    onHandedOver: () -> Unit = {},
) {
    val handedOverCb by rememberUpdatedState(onHandedOver)
    val p = SdTheme.palette
    val playing = rememberIsPlaying(player)
    val expand by rememberUpdatedState(onExpand)
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    PauseWhenStopped(player)
    // Area origin in the window, so positions handed over from / back to the player (window px) line up.
    var origin by remember { mutableStateOf(Offset.Zero) }
    BoxWithConstraints(
        modifier.fillMaxSize().padding(insets).padding(MARGIN).onGloballyPositioned { origin = it.positionInRoot() },
    ) {
        val winW = with(density) { WINDOW_WIDTH.toPx() }
        val winH = winW * 9f / 16f
        val minY = with(density) { TOP_CLEARANCE.toPx() }.coerceAtMost((constraints.maxHeight - winH).coerceAtLeast(0f))
        val maxX = (constraints.maxWidth - winW).coerceAtLeast(0f)
        val maxY = (constraints.maxHeight - winH).coerceAtLeast(minY)
        fun corner(at: Offset) = Offset(if (at.x < maxX / 2) 0f else maxX, if (at.y < (minY + maxY) / 2) minY else maxY)
        // Starts exactly where the shrunk video was (no jump), then glides to the nearest corner; bottom right otherwise.
        val handedOver = !info.fromX.isNaN() && !info.fromWidth.isNaN() && info.fromWidth > 0f
        val pos = remember(info) { Animatable(Offset(maxX, maxY), Offset.VectorConverter) }
        val width = remember(info) { Animatable(winW) }
        var expanding by remember(info) { mutableStateOf(false) }
        // Our own surface goes black the moment the player screen takes the stream, so the last picture covers it.
        var handoffStill by remember(info) { mutableStateOf<android.graphics.Bitmap?>(null) }
        // Not drawn until it is placed where the video was (otherwise one frame flashes in the bottom-right corner).
        var placed by remember(info) { mutableStateOf(!handedOver) }
        LaunchedEffect(info, origin) {
            if (handedOver && origin != Offset.Zero) {
                pos.snapTo(Offset(info.fromX - origin.x, info.fromY - origin.y))
                width.snapTo(info.fromWidth)
                placed = true
                launch { width.animateTo(winW, spring(dampingRatio = 0.85f, stiffness = 380f)) }
                pos.animateTo(corner(pos.value), spring(dampingRatio = 0.85f, stiffness = 380f))
            }
        }
        // A layout change (tab bar shown / hidden) keeps the window inside the area.
        LaunchedEffect(maxX, maxY, minY) {
            if (!expanding && !pos.isRunning) pos.snapTo(Offset(pos.value.x.coerceIn(0f, maxX), pos.value.y.coerceIn(minY, maxY)))
        }
        val grow: () -> Unit = {
            if (!expanding) {
                expanding = true
                scope.launch {
                    // Grows back into the player's video position, then the player opens around it.
                    val fullW = constraints.maxWidth + with(density) { (MARGIN * 2).toPx() } + insetsHorizontal(insets, density)
                    launch { width.animateTo(fullW, SdMotion.spec()) }
                    pos.animateTo(Offset(-origin.x, expandTop - origin.y), SdMotion.spec())
                    FrameHandoff.capture {
                        handoffStill = FrameHandoff.peek()
                        FrameHandoff.onNextAttach = { handedOverCb() }
                        expand()
                    }
                }
            }
        }
        val shape = RoundedCornerShape(if (expanding) 0.dp else 12.dp)
        Box(
            Modifier
                .offset { IntOffset(pos.value.x.roundToInt(), pos.value.y.roundToInt()) }
                // Laid out once at its resting size; growing / shrinking is a GPU scale (no re-layout of the video).
                .size(WINDOW_WIDTH, WINDOW_WIDTH * 9f / 16f)
                .graphicsLayer {
                    transformOrigin = TransformOrigin(0f, 0f)
                    alpha = if (placed) 1f else 0f
                    scaleX = width.value / winW
                    scaleY = scaleX
                    this.shape = shape
                    clip = true
                    shadowElevation = if (expanding) 0f else 10.dp.toPx()
                }
                .background(Color.Black)
                .border(if (expanding) 0.dp else 1.dp, p.stroke, shape)
                .pointerInput(maxX, maxY, minY) {
                    detectDragGestures(
                        onDragEnd = { scope.launch { pos.animateTo(corner(pos.value), spring(dampingRatio = 0.8f, stiffness = 500f)) } },
                    ) { change, drag ->
                        change.consume()
                        if (expanding) return@detectDragGestures
                        val n = pos.value + drag
                        scope.launch { pos.snapTo(Offset(n.x.coerceIn(0f, maxX), n.y.coerceIn(minY, maxY))) }
                    }
                }
                .pointerInput(Unit) { detectTapGestures { grow() } },
        ) {
            VideoSurface(player, AspectMode.FIT, SubtitleStyle())
            handoffStill?.let {
                androidx.compose.foundation.Image(
                    it.asImageBitmap(), null, Modifier.fillMaxSize(),
                    contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                )
            }
            if (!expanding) {
                MiniButton(
                    if (playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                    stringResource(if (playing) R.string.pause else R.string.play),
                    Modifier.align(Alignment.TopStart),
                ) { player?.let { it.playWhenReady = !it.playWhenReady } }
                MiniButton(Icons.Default.Close, stringResource(R.string.mini_close), Modifier.align(Alignment.TopEnd), onClose)
            }
        }
    }
}

private fun insetsHorizontal(insets: PaddingValues, density: androidx.compose.ui.unit.Density): Float = with(density) {
    (insets.calculateLeftPadding(androidx.compose.ui.unit.LayoutDirection.Ltr) + insets.calculateRightPadding(androidx.compose.ui.unit.LayoutDirection.Ltr)).toPx()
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

/** The window's top corners stay below the app title and search bar. */
private val TOP_CLEARANCE = 112.dp

/** Height the browsing lists leave free at the bottom while the window is shown (window + margins). */
val MINI_PLAYER_LIST_INSET = WINDOW_WIDTH * 9f / 16f + MARGIN * 2

