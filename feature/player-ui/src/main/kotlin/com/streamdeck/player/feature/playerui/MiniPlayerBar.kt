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
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.animation.core.tween
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.withFrameNanos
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay

/**
 * Floating mini player shown over the browsing screens after the player is dragged down, behaving like Android's own
 * Picture-in-Picture window: drag it anywhere (it settles in the nearest corner), pinch or double-tap to resize, tap to
 * show the controls (expand in the middle, close top right, play / pause at the bottom), drag it onto the close target
 * at the bottom to dismiss — the window snaps magnetically onto the target like the system one. When the app goes to
 * the background the activity enters real Picture-in-Picture and this draws the video full-window ([inPip]).
 *
 * Fills its parent but only the window takes touches. [insets] keeps it clear of the tab bar / system bars.
 */
@Suppress("LongMethod", "CyclomaticComplexMethod")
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
    /** The activity is in system Picture-in-Picture: show only the video, filling the PiP window. */
    inPip: Boolean = false,
    /** The window's bounds on screen (window px), for the system PiP window to grow out of. */
    onWindowBounds: (android.graphics.Rect) -> Unit = {},
    /** Set when the system PiP window was expanded: grow back into the player as if the window had been tapped. */
    pipExpand: kotlinx.coroutines.flow.MutableStateFlow<Boolean>? = null,
    /** Top left of the controls (system PiP settings button). */
    onSettings: () -> Unit = {},
    /** Bottom row: previous / next channel. */
    onPrevious: () -> Unit = {},
    onNext: () -> Unit = {},
) {
    val boundsCb by rememberUpdatedState(onWindowBounds)
    val handedOverCb by rememberUpdatedState(onHandedOver)
    val closeCb by rememberUpdatedState(onClose)
    val playing = rememberIsPlaying(player)
    val expand by rememberUpdatedState(onExpand)
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    PauseWhenStopped(player)
    if (inPip) {
        // The shared video view fills the PiP window (black behind it comes from the video stage).
        Box(Modifier.fillMaxSize()) { VideoSlot(page = false, player, AspectMode.FIT, SubtitleStyle()) }
        return
    }
    // Area origin in the window, so positions handed over from / back to the player (window px) line up.
    var origin by remember { mutableStateOf(Offset.Zero) }
    val baseW = with(density) { WINDOW_WIDTH.toPx() }
    // The window's current width (pinch / double-tap); kept while the window lives, so a resize sticks.
    var curW by remember { mutableFloatStateOf(baseW) }
    BoxWithConstraints(
        modifier.fillMaxSize().padding(insets).padding(MARGIN).onGloballyPositioned { origin = it.positionInRoot() },
    ) {
        val areaW by rememberUpdatedState(constraints.maxWidth.toFloat())
        val areaH by rememberUpdatedState(constraints.maxHeight.toFloat())
        val minW = baseW * MIN_SCALE
        fun maxW() = (areaW * MAX_WIDTH_FRACTION).coerceAtLeast(minW)
        fun hOf(w: Float) = w * 9f / 16f
        fun minY(w: Float) = with(density) { TOP_CLEARANCE.toPx() }.coerceAtMost((areaH - hOf(w)).coerceAtLeast(0f))
        fun maxX(w: Float) = (areaW - w).coerceAtLeast(0f)
        fun maxY(w: Float) = (areaH - hOf(w)).coerceAtLeast(minY(w))
        fun corner(at: Offset, w: Float = curW): Offset {
            val c = at + Offset(w / 2f, hOf(w) / 2f)
            return Offset(if (c.x < areaW / 2f) 0f else maxX(w), if (c.y < areaH / 2f) minY(w) else maxY(w))
        }
        // Starts exactly where the shrunk video was (no jump), then glides to the nearest corner; bottom right otherwise.
        val handedOver = !info.fromX.isNaN() && !info.fromWidth.isNaN() && info.fromWidth > 0f
        val pos = remember(info.session) { Animatable(Offset(maxX(curW), maxY(curW)), Offset.VectorConverter) }
        // Drawn width while growing out of / back into the player (a GPU scale over the laid-out window).
        val width = remember(info.session) { Animatable(curW) }
        var expanding by remember(info.session) { mutableStateOf(false) }
        // Not drawn until it is placed where the video was (otherwise one frame flashes in the bottom-right corner).
        var placed by remember(info.session) { mutableStateOf(!handedOver) }
        var controls by remember(info.session) { mutableStateOf(false) }
        // Bumped by a control press so the menu stays up a little longer (system PiP behaviour).
        var pokeControls by remember(info.session) { androidx.compose.runtime.mutableIntStateOf(0) }
        LaunchedEffect(info.session, origin) {
            if (handedOver && origin != Offset.Zero) {
                pos.snapTo(Offset(info.fromX - origin.x, info.fromY - origin.y))
                width.snapTo(info.fromWidth)
                placed = true
                launch { width.animateTo(curW, SdMotion.spatial()) }
                pos.animateTo(corner(pos.value), SdMotion.spatial())
            }
        }
        // A layout change (tab bar shown / hidden) keeps the window inside the area.
        LaunchedEffect(areaW, areaH) {
            if (!expanding && !pos.isRunning) {
                curW = curW.coerceIn(minW, maxW())
                pos.snapTo(Offset(pos.value.x.coerceIn(0f, maxX(curW)), pos.value.y.coerceIn(minY(curW), maxY(curW))))
            }
        }
        // Controls fade out on their own after a few seconds while playing (system PiP behaviour).
        LaunchedEffect(controls, playing, pokeControls) {
            if (controls && playing) { delay(CONTROLS_TIMEOUT_MS); controls = false }
        }
        val grow: () -> Unit = {
            if (!expanding) {
                expanding = true
                controls = false
                scope.launch {
                    width.snapTo(curW)
                    // Grows back into the player's video position, then the player opens around it.
                    val fullW = areaW + with(density) { (MARGIN * 2).toPx() } + insetsHorizontal(insets, density)
                    launch { width.animateTo(fullW, SdMotion.enter(SdMotion.MEDIUM_MS)) }
                    pos.animateTo(Offset(-origin.x, expandTop - origin.y), SdMotion.enter(SdMotion.MEDIUM_MS))
                    // The video view is the same one; the window only goes once the page's slot holds the picture.
                    FrameHandoff.onNextAttach = { handedOverCb() }
                    expand()
                }
            }
        }
        // Back from system PiP (full screen tapped): wait until the activity is full size again, then grow into the player.
        val expandRequested = pipExpand?.collectAsState()?.value == true
        LaunchedEffect(expandRequested, origin, areaW, areaH) {
            if (expandRequested && origin != Offset.Zero && areaW > 0f) {
                withFrameNanos { }
                pipExpand?.value = false
                grow()
            }
        }
        // Position while a finger drags the window (null otherwise); the animated position takes over on release.
        var live by remember(info.session) { mutableStateOf<Offset?>(null) }
        // Double tap: toggles between the default size and a large one, keeping the window in its corner.
        val toggleSize: () -> Unit = {
            scope.launch {
                val big = (baseW * BIG_SCALE).coerceAtMost(maxW())
                val target = if (curW < (baseW + big) / 2f) big else baseW
                val anchor = corner(pos.value)
                val toRight = anchor.x > 0f
                val toBottom = anchor.y > minY(curW)
                val from = curW
                fun anchored(w: Float) = Offset(if (toRight) maxX(w) else 0f, if (toBottom) maxY(w) else minY(w))
                Animatable(from).animateTo(target, SdMotion.spatial()) {
                    curW = value
                    live = anchored(value)
                }
                pos.snapTo(anchored(target))
                live = null
            }
        }
        // Swiped off the side: slides out and fades, then closes. Pressed: dips slightly.
        val dismiss = remember(info.session) { Animatable(0f) }
        val press = remember(info.session) { Animatable(0f) }
        // Close target at the bottom centre while dragging (system PiP style): near it, the window snaps onto it.
        val view = LocalView.current
        val targetR = with(density) { TARGET_SIZE.toPx() } / 2f
        fun targetCenter() = Offset(areaW / 2f, areaH - targetR - with(density) { TARGET_LIFT.toPx() })
        fun attachPos(w: Float) = targetCenter() - Offset(w / 2f, hOf(w) / 2f)
        var overTarget by remember(info.session) { mutableStateOf(false) }
        fun isOver(at: Offset, wasOver: Boolean): Boolean {
            val c = at + Offset(curW / 2f, hOf(curW) / 2f)
            val reach = targetR * (if (wasOver) MAGNET_RELEASE else MAGNET_REACH)
            return (c - targetCenter()).getDistance() < reach
        }
        // 0 = follows the finger, 1 = stuck on the close target.
        val magnet = remember(info.session) { Animatable(0f) }
        var dragging by remember(info.session) { mutableStateOf(false) }
        // Rounded like the system PiP window; the video stage clips the SurfaceView to the same radius.
        val cornerPx = with(density) { CORNER.toPx() }
        val shape = RoundedCornerShape(CORNER)
        Box(
            Modifier
                .offset {
                    val f = live ?: pos.value
                    val m = magnet.value
                    val at = if (m > 0f) f + (attachPos(curW) - f) * m else f
                    IntOffset(at.x.roundToInt(), at.y.roundToInt())
                }
                .size(with(density) { curW.toDp() }, with(density) { hOf(curW).toDp() })
                .graphicsLayer {
                    val base = if (width.isRunning || expanding) width.value / curW else 1f
                    val pressScale = (1f - PRESS_DIP * press.value) * (1f - SINK_SHRINK * magnet.value)
                    transformOrigin = TransformOrigin(0f, 0f)
                    alpha = if (placed) 1f - dismiss.value else 0f
                    scaleX = base * pressScale
                    scaleY = scaleX
                    translationX = curW * base * (1f - pressScale) / 2f
                    translationY = hOf(curW) * base * (1f - pressScale) / 2f
                    this.shape = shape
                    clip = true
                }
                .onGloballyPositioned { c ->
                    val b = c.boundsInWindow()
                    boundsCb(android.graphics.Rect(b.left.roundToInt(), b.top.roundToInt(), b.right.roundToInt(), b.bottom.roundToInt()))
                }
                .pointerInput(Unit) {
                    val doubleTapMs = viewConfiguration.doubleTapTimeoutMillis
                    var lastTapAt = 0L
                    var tapJob: Job? = null
                    // One gesture loop for tap / double tap, drag, fling and pinch.
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        if (expanding) return@awaitEachGesture
                        scope.launch { press.animateTo(1f, SdMotion.spatialSnappy()) }
                        val tracker = VelocityTracker().apply { addPosition(down.uptimeMillis, down.position + pos.value) }
                        var moved = false
                        var travel = Offset.Zero
                        var lifted = false
                        var pinching = false
                        var startDist = 0f
                        var startW = curW
                        while (true) {
                            val e = awaitPointerEvent()
                            val pressed = e.changes.filter { it.pressed }
                            if (pressed.size >= 2) {
                                val dist = (pressed[0].position - pressed[1].position).getDistance()
                                if (!pinching) {
                                    pinching = true
                                    dragging = false
                                    moved = true
                                    controls = false
                                    startDist = dist
                                    startW = curW
                                    if (overTarget) { overTarget = false; scope.launch { magnet.animateTo(0f, SdMotion.spatialSnappy()) } }
                                    if (live == null) live = pos.value
                                } else if (startDist > 0f) {
                                    val nw = (startW * dist / startDist).coerceIn(minW, maxW())
                                    val at = live ?: pos.value
                                    // Resizes around the window's centre.
                                    val c = at + Offset(curW / 2f, hOf(curW) / 2f)
                                    curW = nw
                                    live = c - Offset(nw / 2f, hOf(nw) / 2f)
                                }
                                e.changes.forEach { it.consume() }
                                continue
                            }
                            if (pinching) {
                                if (pressed.isEmpty()) break
                                continue
                            }
                            val c = e.changes.firstOrNull { it.id == down.id } ?: break
                            if (!c.pressed) { lifted = !c.isConsumed; break }
                            val d = c.positionChange()
                            travel += d
                            if (!moved && travel.getDistance() > viewConfiguration.touchSlop) { moved = true; controls = false; dragging = true }
                            if (moved) {
                                c.consume()
                                val at = live ?: pos.value
                                tracker.addPosition(c.uptimeMillis, c.position + at)
                                val n = at + d
                                val next = Offset(n.x, rubber(n.y, minY(curW), areaH - hOf(curW) * 0.5f))
                                live = next
                                val over = isOver(next, overTarget)
                                if (over != overTarget) {
                                    overTarget = over
                                    view.performHapticFeedback(if (over) HapticFeedbackConstants.CONTEXT_CLICK else HapticFeedbackConstants.CLOCK_TICK)
                                    scope.launch { magnet.animateTo(if (over) 1f else 0f, SdMotion.spatialSnappy()) }
                                }
                            }
                        }
                        scope.launch { press.animateTo(0f, SdMotion.spatialSnappy()) }
                        dragging = false
                        if (pinching) {
                            val at = live ?: pos.value
                            scope.launch {
                                pos.snapTo(at)
                                live = null
                                pos.animateTo(corner(at), SdMotion.spatial())
                            }
                            return@awaitEachGesture
                        }
                        if (!moved) {
                            if (lifted) {
                                val t = down.uptimeMillis
                                if (t - lastTapAt < doubleTapMs) {
                                    tapJob?.cancel()
                                    lastTapAt = 0L
                                    toggleSize()
                                } else {
                                    lastTapAt = t
                                    tapJob = scope.launch { delay(doubleTapMs); controls = !controls }
                                }
                            }
                            return@awaitEachGesture
                        }
                        val finger = live ?: pos.value
                        val shown = finger + (attachPos(curW) - finger) * magnet.value
                        val v = tracker.calculateVelocity()
                        val velocity = Offset(v.x, v.y)
                        // Where the throw would coast to (friction projection), decides the target.
                        val projected = finger + velocity * FLING_PROJECTION_S
                        val dropOnTarget = overTarget
                        overTarget = false
                        val w = curW
                        val offSide = projected.x < -w * DISMISS_REACH || projected.x > maxX(w) + w * DISMISS_REACH
                        val mostlyOff = finger.x < -w * 0.5f || finger.x > maxX(w) + w * 0.5f
                        if (dropOnTarget) {
                            scope.launch {
                                pos.snapTo(shown)
                                live = null
                                magnet.snapTo(0f)
                                launch { dismiss.animateTo(1f, SdMotion.exit(SdMotion.SHORT_MS + 60)) }
                                // Sinks into the target as it fades.
                                pos.animateTo(attachPos(w), SdMotion.exit(SdMotion.SHORT_MS + 60))
                                closeCb()
                            }
                        } else if (mostlyOff || (offSide && kotlin.math.abs(v.x) > kotlin.math.abs(v.y))) {
                            val outX = if (projected.x < 0f) -w * 1.2f else maxX(w) + w * 1.2f
                            scope.launch {
                                pos.snapTo(finger)
                                live = null
                                launch { dismiss.animateTo(1f, SdMotion.exit(SdMotion.MEDIUM_MS)) }
                                pos.animateTo(Offset(outX, finger.y.coerceIn(minY(w), maxY(w))), SdMotion.exit(SdMotion.MEDIUM_MS), velocity)
                                closeCb()
                            }
                        } else {
                            scope.launch {
                                pos.snapTo(shown)
                                live = null
                                launch { magnet.animateTo(0f, SdMotion.spatialSnappy()) }
                                pos.animateTo(corner(projected), SdMotion.spatial(), velocity)
                            }
                        }
                    }
                },
        ) {
            // Transparent: the app's single video view is laid out here, following every move, scale and dip of the
            // window; its shadow and the fade-out of a dismiss are drawn by the video stage too.
            VideoSlot(
                page = false, player, AspectMode.FIT, SubtitleStyle(),
                enabled = placed,
                alpha = { 1f - dismiss.value },
                elevation = { if (expanding) 0f else with(density) { (10f + 6f * press.value).dp.toPx() } },
                // Corners flatten as the window grows back into the (square) player page.
                corner = {
                    val grow = if (width.isRunning || expanding) (curW / width.value.coerceAtLeast(1f)).coerceIn(0f, 1f) else 1f
                    val base = if (width.isRunning || expanding) width.value / curW else 1f
                    val pressScale = (1f - PRESS_DIP * press.value) * (1f - SINK_SHRINK * magnet.value)
                    cornerPx * grow * base * pressScale
                },
            )
            // System PiP menu: dimmed picture, settings top left, close top right, expand in the middle,
            // previous / play-pause / next along the bottom.
            AnimatedVisibility(
                visible = controls && !expanding && !dragging,
                enter = fadeIn(SdMotion.enter()),
                exit = fadeOut(SdMotion.exit()),
                modifier = Modifier.fillMaxSize(),
            ) {
                Box(Modifier.fillMaxSize().clip(shape).background(Color.Black.copy(alpha = 0.3f)).padding(4.dp)) {
                    PipIcon(Icons.Outlined.Settings, stringResource(R.string.player_settings), Modifier.align(Alignment.TopStart)) {
                        controls = false
                        onSettings()
                    }
                    PipIcon(Icons.Default.Close, stringResource(R.string.mini_close), Modifier.align(Alignment.TopEnd)) { closeCb() }
                    PipIcon(Icons.Default.Fullscreen, stringResource(R.string.mini_expand), Modifier.align(Alignment.Center), big = true) { grow() }
                    Row(
                        Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom = 2.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PipIcon(Icons.Default.SkipPrevious, stringResource(R.string.mini_previous), Modifier) { pokeControls++; onPrevious() }
                        PipIcon(
                            if (playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                            stringResource(if (playing) R.string.pause else R.string.play),
                            Modifier,
                        ) { pokeControls++; player?.let { it.playWhenReady = !it.playWhenReady } }
                        PipIcon(Icons.Default.SkipNext, stringResource(R.string.mini_next), Modifier) { pokeControls++; onNext() }
                    }
                }
            }
        }
        // Dismiss area while dragging: a soft dark gradient along the bottom with the close target in it.
        AnimatedVisibility(
            visible = dragging,
            enter = fadeIn(SdMotion.enter()),
            exit = fadeOut(SdMotion.exit()),
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
        ) {
            Box(
                Modifier.fillMaxWidth().height(DISMISS_GRADIENT)
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.45f)))),
            )
        }
        AnimatedVisibility(
            visible = dragging,
            enter = fadeIn(SdMotion.enter()) + scaleIn(SdMotion.spatialSnappy(), initialScale = 0.6f),
            exit = fadeOut(SdMotion.exit()) + scaleOut(SdMotion.exit(), targetScale = 0.6f),
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = TARGET_LIFT),
        ) {
            Box(
                Modifier.size(TARGET_SIZE)
                    .graphicsLayer {
                        val g = 1f + TARGET_GROW * magnet.value
                        scaleX = g
                        scaleY = g
                    }
                    .clip(CircleShape)
                    .background(Color(0xFF3C3C3C).copy(alpha = 0.85f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Default.Close, stringResource(R.string.mini_close), tint = Color.White, modifier = Modifier.size(24.dp))
            }
        }
    }
}

private fun insetsHorizontal(insets: PaddingValues, density: androidx.compose.ui.unit.Density): Float = with(density) {
    (insets.calculateLeftPadding(androidx.compose.ui.unit.LayoutDirection.Ltr) + insets.calculateRightPadding(androidx.compose.ui.unit.LayoutDirection.Ltr)).toPx()
}

/** Plain white icon with a generous touch area, no chip behind it (as in the system PiP menu). */
@Composable
private fun PipIcon(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    modifier: Modifier,
    big: Boolean = false,
    onClick: () -> Unit,
) {
    Box(
        modifier.size(if (big) 48.dp else 36.dp).clip(CircleShape).clickable(onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, label, tint = Color.White, modifier = Modifier.size(if (big) 32.dp else 24.dp))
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
private const val SINK_SHRINK = 0.12f
private val TARGET_SIZE = 56.dp
private val TARGET_LIFT = 24.dp
private const val TARGET_GROW = 0.3f
private val DISMISS_GRADIENT = 180.dp

/** Window centre within this many target radii engages the magnet; it lets go a little further out. */
private const val MAGNET_REACH = 2.6f
private const val MAGNET_RELEASE = 3.2f
private const val PRESS_DIP = 0.04f
private const val CONTROLS_TIMEOUT_MS = 3_000L
private const val MIN_SCALE = 0.75f
private const val BIG_SCALE = 1.6f
private const val MAX_WIDTH_FRACTION = 0.9f

/** Seconds of coasting a fling is projected over to pick its landing corner. */
private const val FLING_PROJECTION_S = 0.18f

/** How far past the edge (in window widths) a throw must point to close the window. */
private const val DISMISS_REACH = 0.35f

private val WINDOW_WIDTH = 192.dp

/** Corner radius of the floating window (system PiP look). */
private val CORNER = 14.dp
private val MARGIN = 12.dp

/** The window's top corners stay below the app title and search bar. */
private val TOP_CLEARANCE = 112.dp

/** Height the browsing lists leave free at the bottom while the window is shown (window + margins). */
val MINI_PLAYER_LIST_INSET = WINDOW_WIDTH * 9f / 16f + MARGIN * 2
