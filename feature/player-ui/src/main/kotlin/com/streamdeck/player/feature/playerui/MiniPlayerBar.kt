package com.streamdeck.player.feature.playerui

import androidx.compose.ui.graphics.asImageBitmap
import com.streamdeck.player.core.designsystem.SdMotion
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import android.view.HapticFeedbackConstants
import androidx.compose.ui.platform.LocalView
import androidx.compose.animation.core.VectorConverter
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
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
    val closeCb by rememberUpdatedState(onClose)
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
                launch { width.animateTo(winW, SdMotion.spatial()) }
                pos.animateTo(corner(pos.value), SdMotion.spatial())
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
                    launch { width.animateTo(fullW, SdMotion.enter(SdMotion.MEDIUM_MS)) }
                    pos.animateTo(Offset(-origin.x, expandTop - origin.y), SdMotion.enter(SdMotion.MEDIUM_MS))
                    FrameHandoff.capture {
                        handoffStill = FrameHandoff.peek()
                        FrameHandoff.onNextAttach = { handedOverCb() }
                        expand()
                    }
                }
            }
        }
        // Swiped off the side: slides out and fades, then closes (YouTube). Pressed: dips slightly.
        val dismiss = remember(info) { Animatable(0f) }
        // Position while a finger drags the window (null otherwise); the animated position takes over on release.
        var live by remember(info) { mutableStateOf<Offset?>(null) }
        val press = remember(info) { Animatable(0f) }
        // Close target at the bottom centre while dragging: drop the window on it to close.
        val view = LocalView.current
        val targetR = with(density) { TARGET_SIZE.toPx() } / 2f
        val targetCenter = Offset(constraints.maxWidth / 2f, constraints.maxHeight - targetR)
        var overTarget by remember(info) { mutableStateOf(false) }
        fun isOver(at: Offset): Boolean {
            val c = at + Offset(winW / 2f, winH / 2f)
            return (c - targetCenter).getDistance() < targetR + winH * 0.55f
        }
        val sink = remember(info) { Animatable(0f) }
        val shape = RoundedCornerShape(if (expanding) 0.dp else CORNER)
        Box(
            Modifier
                .offset { (live ?: pos.value).let { IntOffset(it.x.roundToInt(), it.y.roundToInt()) } }
                // Laid out once at its resting size; growing / shrinking is a GPU scale (no re-layout of the video).
                .size(WINDOW_WIDTH, WINDOW_WIDTH * 9f / 16f)
                .graphicsLayer {
                    val base = width.value / winW
                    val pressScale = (1f - PRESS_DIP * press.value) * (1f - SINK_SHRINK * sink.value)
                    // Scale around the window's centre while pressed, around its corner while growing.
                    transformOrigin = TransformOrigin(0f, 0f)
                    alpha = if (placed) 1f - dismiss.value else 0f
                    scaleX = base * pressScale
                    scaleY = scaleX
                    translationX = winW * base * (1f - pressScale) / 2f
                    translationY = winH * base * (1f - pressScale) / 2f
                    this.shape = shape
                    clip = true
                    shadowElevation = if (expanding) 0f else (10f + 6f * press.value).dp.toPx()
                }
                .background(Color.Black)
                .border(if (expanding) 0.dp else 1.dp, Color.White.copy(alpha = 0.10f), shape)
                .pointerInput(maxX, maxY, minY) {
                    // One gesture loop for tap, drag and fling: the window follows the finger directly (no coroutine per
                    // move), then lands where the throw points with the throw's own speed — a corner, or off the side to close.
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        if (expanding) return@awaitEachGesture
                        scope.launch { press.animateTo(1f, SdMotion.spatialSnappy()) }
                        val tracker = VelocityTracker().apply { addPosition(down.uptimeMillis, down.position + pos.value) }
                        var moved = false
                        var travel = Offset.Zero
                        var lifted = false
                        while (true) {
                            val e = awaitPointerEvent()
                            val c = e.changes.firstOrNull { it.id == down.id } ?: break
                            if (!c.pressed) { lifted = !c.isConsumed; break }
                            val d = c.positionChange()
                            travel += d
                            if (!moved && travel.getDistance() > viewConfiguration.touchSlop) moved = true
                            if (moved) {
                                c.consume()
                                val at = live ?: pos.value
                                tracker.addPosition(c.uptimeMillis, c.position + at)
                                // Rubber band past the top / bottom; free sideways so it can be thrown off. A plain
                                // state write: read only by the offset lambda, so following the finger is layout-free.
                                val n = at + d
                                val next = Offset(n.x, rubber(n.y, minY, constraints.maxHeight - winH * 0.5f))
                                live = next
                                val over = isOver(next)
                                if (over != overTarget) {
                                    overTarget = over
                                    if (over) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                    scope.launch { sink.animateTo(if (over) 1f else 0f, SdMotion.spatialSnappy()) }
                                }
                            }
                        }
                        scope.launch { press.animateTo(0f, SdMotion.spatialSnappy()) }
                        if (!moved) {
                            if (lifted) grow()
                            return@awaitEachGesture
                        }
                        val releasedAt = live ?: pos.value
                        val v = tracker.calculateVelocity()
                        val velocity = Offset(v.x, v.y)
                        // Where the throw would coast to (friction projection), decides the target.
                        val projected = releasedAt + velocity * FLING_PROJECTION_S
                        val dropOnTarget = overTarget
                        overTarget = false
                        // Off the side: either thrown that way, or simply let go with most of it already off screen.
                        val offSide = projected.x < -winW * DISMISS_REACH || projected.x > maxX + winW * DISMISS_REACH
                        val mostlyOff = releasedAt.x < -winW * 0.5f || releasedAt.x > maxX + winW * 0.5f
                        if (dropOnTarget) {
                            view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                            scope.launch {
                                pos.snapTo(releasedAt)
                                live = null
                                launch { dismiss.animateTo(1f, SdMotion.exit(SdMotion.SHORT_MS + 60)) }
                                // Sucked into the target's centre as it fades.
                                pos.animateTo(targetCenter - Offset(winW / 2f, winH / 2f), SdMotion.exit(SdMotion.SHORT_MS + 60))
                                closeCb()
                            }
                        } else if (mostlyOff || (offSide && kotlin.math.abs(v.x) > kotlin.math.abs(v.y))) {
                            val outX = if (projected.x < 0f) -winW * 1.2f else maxX + winW * 1.2f
                            scope.launch {
                                pos.snapTo(releasedAt)
                                live = null
                                launch { dismiss.animateTo(1f, SdMotion.exit(SdMotion.MEDIUM_MS)) }
                                pos.animateTo(Offset(outX, releasedAt.y.coerceIn(minY, maxY)), SdMotion.exit(SdMotion.MEDIUM_MS), velocity)
                                closeCb()
                            }
                        } else {
                            scope.launch {
                                pos.snapTo(releasedAt)
                                live = null
                                launch { sink.animateTo(0f, SdMotion.spatialSnappy()) }
                                pos.animateTo(corner(projected), SdMotion.spatial(), velocity)
                            }
                        }
                    }
                },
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
        AnimatedVisibility(
            visible = live != null,
            enter = fadeIn(SdMotion.enter()) + scaleIn(SdMotion.spatialSnappy(), initialScale = 0.6f),
            exit = fadeOut(SdMotion.exit()) + scaleOut(SdMotion.exit(), targetScale = 0.6f),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            Box(
                Modifier.size(TARGET_SIZE)
                    .graphicsLayer {
                        val g = 1f + 0.25f * sink.value
                        scaleX = g
                        scaleY = g
                    }
                    .clip(CircleShape)
                    .background(if (overTarget) Color(0xFFE5323F) else Color.Black.copy(alpha = 0.6f))
                    .border(1.dp, Color.White.copy(alpha = 0.18f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Default.Close, stringResource(R.string.mini_close), tint = Color.White, modifier = Modifier.size(26.dp))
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
        modifier.padding(4.dp).size(32.dp).clip(CircleShape).glass(CircleShape)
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

/** Pulls a value back towards [min]..[max] with resistance past the ends (a rubber band). */
private fun rubber(v: Float, min: Float, max: Float): Float = when {
    v < min -> min - (min - v) * RUBBER
    v > max -> max + (v - max) * RUBBER
    else -> v
}

private const val RUBBER = 0.35f
private const val SINK_SHRINK = 0.2f
private val TARGET_SIZE = 56.dp
private const val PRESS_DIP = 0.04f

/** Seconds of coasting a fling is projected over to pick its landing corner. */
private const val FLING_PROJECTION_S = 0.18f

/** How far past the edge (in window widths) a throw must point to close the window. */
private const val DISMISS_REACH = 0.35f
private val CORNER = 14.dp

private val WINDOW_WIDTH = 192.dp
private val MARGIN = 12.dp

/** The window's top corners stay below the app title and search bar. */
private val TOP_CLEARANCE = 112.dp

/** Height the browsing lists leave free at the bottom while the window is shown (window + margins). */
val MINI_PLAYER_LIST_INSET = WINDOW_WIDTH * 9f / 16f + MARGIN * 2

