@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.streamdeck.player.feature.playerui

import android.view.SurfaceView
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import com.streamdeck.player.core.datastore.AspectMode
import com.streamdeck.player.core.datastore.SubtitleStyle
import com.streamdeck.player.core.designsystem.SdMotion
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * YouTube style: the phone app has exactly one video view, a SurfaceView that is created once while a player exists and
 * never changes parent. It lives in the [VideoStage] layer of the app shell; the player page (portrait), full screen
 * and the floating mini window only place a transparent [VideoSlot] where the picture should be, and the stage lays
 * the view out at that slot's bounds (in root px), every frame the slot moves. Their controls stay where they are and
 * draw on top of it.
 *
 * Z-order (a SurfaceView punches a hole: whatever draws after it in the window is on top, whatever draws before it
 * under its area is cleared): while a player page shows the video the stage sits *under* the pages, so all of the
 * player's controls, panels and posters draw over the picture and the page leaves a hole in its background
 * ([backgroundAroundVideo]); otherwise it sits above the pages and the tab bar, under the mini window's controls.
 */
@Stable
class VideoStageState {
    /** True while a player page is the current screen: its slot shows the video, otherwise the mini window does. */
    var pageShown by mutableStateOf(false)

    internal val page = SlotHolder()
    internal val mini = SlotHolder()

    /** The slot the video follows right now. */
    internal val active: VideoSlotState? get() = if (pageShown) page.slot else mini.slot

    /** Where the video was last shown; kept while the next slot has not reported its bounds yet (no jump, no gap). */
    private var lastRect: Rect? = null

    /** The video's rectangle in root px (rounded), or null when it is shown nowhere. Reads state: call it in layout / draw. */
    internal fun videoRect(): Rect? {
        val s = active
        val b = s?.bounds
        if (b != null) {
            val r = Rect(b.left.roundToInt().toFloat(), b.top.roundToInt().toFloat(), b.right.roundToInt().toFloat(), b.bottom.roundToInt().toFloat())
            lastRect = r
            return r
        }
        // A slot is on its way (the page just popped and the mini window is being placed, or the reverse): stay put.
        if (s != null || page.slot != null || mini.slot != null) return lastRect
        lastRect = null
        return null
    }

    internal fun reset() { lastRect = null }
}

internal class SlotHolder {
    var slot by mutableStateOf<VideoSlotState?>(null)
}

@Stable
internal class VideoSlotState {
    /** Bounds in root px including every graphicsLayer transform above the slot; null until placed. */
    var bounds by mutableStateOf<Rect?>(null)

    /** Laid-out width / height (without transforms), for the fill zoom. */
    var ratio by mutableFloatStateOf(0f)
    var aspect by mutableStateOf(AspectMode.FIT)
    var style by mutableStateOf(SubtitleStyle())
    var alpha: () -> Float = { 1f }
    var elevation: () -> Float = { 0f }

    /** Corner radius of the picture in root px (the floating mini window); 0 = square. */
    var corner: () -> Float = { 0f }
}

/** Provided by the phone shell; null (TV) = each screen keeps its own [VideoSurface]. */
val LocalVideoStage = staticCompositionLocalOf<VideoStageState?> { null }

/**
 * Where the app's video should be: a transparent box. [page] = the player page (portrait or full screen), otherwise
 * the mini window. Only reports its bounds while [enabled]. Without a stage (TV) it is an ordinary [VideoSurface].
 */
@Composable
fun VideoSlot(
    page: Boolean,
    player: Player?,
    aspect: AspectMode,
    style: SubtitleStyle,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    /** Opacity of the picture (the mini window fading out as it is dismissed). */
    alpha: () -> Float = { 1f },
    /** Shadow under the picture in px (the floating mini window). */
    elevation: () -> Float = { 0f },
    /** Corner radius of the picture in px (the floating mini window). */
    corner: () -> Float = { 0f },
) {
    val stage = LocalVideoStage.current
    if (stage == null) {
        VideoSurface(player, aspect, style, modifier)
        return
    }
    val state = remember { VideoSlotState() }
    state.aspect = aspect
    state.style = style
    state.alpha = alpha
    state.elevation = elevation
    state.corner = corner
    val holder = if (page) stage.page else stage.mini
    DisposableEffect(holder) {
        holder.slot = state
        onDispose { if (holder.slot === state) holder.slot = null }
    }
    val on by rememberUpdatedState(enabled)
    val coords = remember { arrayOfNulls<LayoutCoordinates>(1) }
    LaunchedEffect(enabled) {
        val c = coords[0]
        state.bounds = if (enabled && c != null && c.isAttached) c.boundsInRootUnclipped() else null
    }
    Box(
        modifier.fillMaxSize().onGloballyPositioned { c ->
            coords[0] = c
            if (c.size.height > 0) state.ratio = c.size.width.toFloat() / c.size.height
            if (on) state.bounds = c.boundsInRootUnclipped()
        },
    )
}

/** Bounds in the root, transformed by every layer above, and not clipped to the parents (a window sliding off screen). */
private fun LayoutCoordinates.boundsInRootUnclipped(): Rect {
    var root: LayoutCoordinates = this
    while (true) root = root.parentLayoutCoordinates ?: break
    return root.localBoundingBoxOf(this, clipBounds = false)
}

/**
 * Draws [onDraw] behind this node everywhere except where the app's video is, so a page drawn over the stage never
 * covers the picture. Without a stage (TV) it simply draws.
 */
@Composable
internal fun Modifier.backgroundAroundVideo(onDraw: DrawScope.() -> Unit): Modifier {
    val stage = LocalVideoStage.current ?: return drawBehind(onDraw)
    val coords = remember { arrayOfNulls<LayoutCoordinates>(1) }
    return onPlaced { coords[0] = it }.drawBehind {
        val r = if (stage.pageShown) stage.videoRect() else null
        val c = coords[0]
        if (r == null || c == null || !c.isAttached) {
            onDraw()
        } else {
            var root: LayoutCoordinates = c
            while (true) root = root.parentLayoutCoordinates ?: break
            val tl = c.localPositionOf(root, r.topLeft)
            val br = c.localPositionOf(root, r.bottomRight)
            clipRect(min(tl.x, br.x), min(tl.y, br.y), max(tl.x, br.x), max(tl.y, br.y), ClipOp.Difference) { this@drawBehind.onDraw() }
        }
    }
}

/** Never zoom more than this to cover (an extreme ratio would leave a sliver of picture). */
private const val STAGE_MAX_COVER_SCALE = 2.5f

/**
 * The single video view of the phone app, laid out at the active [VideoSlot]'s bounds. Black behind the picture
 * (letterbox) and the floating window's shadow are drawn here, under the SurfaceView.
 */
@Composable
fun VideoStage(stage: VideoStageState, player: Player?, modifier: Modifier = Modifier) {
    if (player == null) return
    DisposableEffect(stage) { onDispose { stage.reset() } }
    var videoSize by remember { mutableStateOf(player.videoSize) }
    DisposableEffect(player) {
        val l = object : Player.Listener {
            override fun onVideoSizeChanged(size: VideoSize) { videoSize = size }
        }
        player.addListener(l)
        videoSize = player.videoSize
        onDispose { player.removeListener(l) }
    }
    // Back in the foreground (also after the PiP window is expanded): re-assert the surface.
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) FrameHandoff.rebind()
        }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }
    val slot = stage.active
    val aspect = slot?.aspect ?: AspectMode.FIT
    val style = slot?.style ?: SubtitleStyle()
    // Fit ↔ fill is a zoom on a spring (pinch or the aspect setting); a new slot, video size or box snaps.
    val boxRatio = slot?.ratio ?: 0f
    val videoRatio = if (videoSize.height > 0) videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height else 0f
    val coverScale = if (boxRatio > 0f && videoRatio > 0f) max(videoRatio / boxRatio, boxRatio / videoRatio).coerceAtMost(STAGE_MAX_COVER_SCALE) else 1f
    val target = if (aspect == AspectMode.FILL) coverScale else 1f
    val zoom = remember { Animatable(target) }
    val last = remember { arrayOf<Any?>(slot, aspect) }
    LaunchedEffect(slot, aspect, target) {
        val animate = slot != null && slot === last[0] && aspect != last[1]
        last[0] = slot
        last[1] = aspect
        if (animate) zoom.animateTo(target, SdMotion.spatial()) else zoom.snapTo(target)
    }
    // The growing mini window lets go once the page's slot has the video (a frame after it reported its bounds).
    val pageReady = stage.pageShown && stage.page.slot?.bounds != null
    LaunchedEffect(pageReady) {
        if (pageReady) {
            withFrameNanos { }
            withFrameNanos { }
            FrameHandoff.fireAttach()
        }
    }
    var origin by remember { mutableStateOf(Offset.Zero) }
    val hiddenSize = remember { intArrayOf(1, 1) }
    // Lays a child out at the video rectangle (root px → this layer), or parks it off screen (keeping its surface).
    val atVideo = Modifier.layout { m, c ->
        val r = stage.videoRect()
        val o = origin
        val w: Int
        val h: Int
        val x: Int
        val y: Int
        if (r != null && r.width >= 1f && r.height >= 1f) {
            w = r.width.roundToInt()
            h = r.height.roundToInt()
            hiddenSize[0] = w
            hiddenSize[1] = h
            x = (r.left - o.x).roundToInt()
            y = (r.top - o.y).roundToInt()
        } else {
            w = hiddenSize[0]
            h = hiddenSize[1]
            x = -w - OFFSCREEN_GAP
            y = 0
        }
        val p = m.measure(Constraints.fixed(w, h))
        layout(c.maxWidth, c.maxHeight) { p.place(x, y) }
    }
    Box(modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot() }) {
        // Under the pages, the whole layer is black: if the page's hole and the video are a frame apart
        // (rotation, fullscreen, drag), the gap shows black instead of the light window background.
        if (stage.pageShown) Box(Modifier.fillMaxSize().background(Color.Black))
        Box(
            atVideo.graphicsLayer {
                val a = stage.active
                shadowElevation = a?.elevation?.invoke() ?: 0f
                alpha = a?.alpha?.invoke() ?: 1f
                shape = RoundedCornerShape(a?.corner?.invoke()?.coerceAtLeast(0f) ?: 0f)
                clip = true
            }.background(Color.Black),
        )
        Box(
            atVideo.graphicsLayer {
                shape = RoundedCornerShape(stage.active?.corner?.invoke()?.coerceAtLeast(0f) ?: 0f)
                clip = true
            },
        ) {
            AndroidView(
                factory = { c ->
                    (android.view.LayoutInflater.from(c).inflate(R.layout.sd_player_view, null, false) as PlayerView).apply {
                        useController = false
                        setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                        // Keep the last frame while the next channel / mirror loads instead of flashing to black.
                        setKeepContentOnPlayerReset(true)
                        isFocusable = false
                        isClickable = false
                        importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                    }
                },
                update = { v ->
                    if (v.player !== player) v.player = player
                    FrameHandoff.attached(v)
                    // A fixed buffer: resizing the view every frame (drag, grow, rotate) is then just compositor scaling.
                    val sv = v.videoSurfaceView as? SurfaceView
                    val vs = videoSize
                    if (sv != null) {
                        val key = if (vs.width > 0 && vs.height > 0) vs.width to vs.height else null
                        if (sv.getTag(R.id.sd_fixed_size) != key) {
                            sv.setTag(R.id.sd_fixed_size, key)
                            if (key != null) sv.holder.setFixedSize(key.first, key.second) else sv.holder.setSizeFromLayout()
                        }
                    }
                    v.resizeMode = when (aspect) {
                        AspectMode.FIT, AspectMode.FILL -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                        else -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                    }
                    v.subtitleView?.apply {
                        setStyle(
                            CaptionStyleCompat(
                                style.textColor, style.backgroundColor, android.graphics.Color.TRANSPARENT,
                                CaptionStyleCompat.EDGE_TYPE_OUTLINE, android.graphics.Color.BLACK, null,
                            ),
                        )
                        setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * style.scale)
                    }
                },
                onRelease = { FrameHandoff.detached(it); it.player = null },
                modifier = Modifier.videoFit(aspect, { videoSize }, { zoom.value }),
            )

            LiberikaVideoLayer(Modifier.matchParentSize())

            // A new channel is loading: dim the previous channel's last frame so it does not look like a frozen picture.
            val awaiting by com.streamdeck.player.core.player.StartupClock.awaitingFrame.collectAsState()
            val dim by androidx.compose.animation.core.animateFloatAsState(if (awaiting) 0.7f else 0f, label = "zapDim")
            if (dim > 0f) {
                androidx.compose.foundation.layout.Box(
                    Modifier.matchParentSize().background(androidx.compose.ui.graphics.Color.Black.copy(alpha = dim)),
                )
            }
        }
    }
    // Rounded corners of the mini window: a SurfaceView ignores Compose clipping (it is its own layer), but since
    // Android 12 it follows its own rounded outline, so the corner radius is pushed onto the view as an outline.
    LaunchedEffect(stage) {
        snapshotFlow { stage.active?.corner?.invoke()?.coerceAtLeast(0f) ?: 0f }.collect { r -> FrameHandoff.currentSurface()?.let { roundSurface(it, r) } }
    }
    // The picture fades with the mini window as it is dismissed (SurfaceView alpha needs Android 10+).
    LaunchedEffect(stage) {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            snapshotFlow { stage.active?.alpha?.invoke() ?: 1f }.collect { a -> FrameHandoff.currentSurface()?.alpha = a.coerceIn(0f, 1f) }
        }
    }
}

/** Sizes the video view inside the slot box for the aspect mode (16:9 / 4:3 boxes, original pixels, fit ↔ fill zoom). */
private fun Modifier.videoFit(aspect: AspectMode, videoSize: () -> VideoSize, zoom: () -> Float) = layout { m, c ->
    val bw = c.maxWidth
    val bh = c.maxHeight
    fun fit(ratio: Float): Pair<Float, Float> =
        if (bw.toFloat() / bh.coerceAtLeast(1) > ratio) bh * ratio to bh.toFloat() else bw.toFloat() to bw / ratio
    val vs = videoSize()
    val (w0, h0) = when (aspect) {
        AspectMode.RATIO_16_9 -> fit(16f / 9f)
        AspectMode.RATIO_4_3 -> fit(4f / 3f)
        AspectMode.ORIGINAL -> if (vs.width > 0 && vs.height > 0) vs.width.toFloat() to vs.height.toFloat() else bw.toFloat() to bh.toFloat()
        else -> bw.toFloat() to bh.toFloat()
    }
    val z = zoom()
    val w = (w0 * z).roundToInt().coerceAtLeast(1)
    val h = (h0 * z).roundToInt().coerceAtLeast(1)
    val p = m.measure(Constraints.fixed(w, h))
    layout(bw, bh) { p.place((bw - w) / 2, (bh - h) / 2) }
}

private const val OFFSCREEN_GAP = 64

/** Clips [v] (the SurfaceView) to a rounded rectangle of radius [r] px; 0 removes the clip. */
private fun roundSurface(v: android.view.View, r: Float) {
    val current = v.getTag(R.id.sd_corner_radius) as? Float ?: 0f
    if (current == r) return
    v.setTag(R.id.sd_corner_radius, r)
    if (r <= 0f) {
        v.clipToOutline = false
        v.outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
        return
    }
    v.outlineProvider = object : android.view.ViewOutlineProvider() {
        override fun getOutline(view: android.view.View, outline: android.graphics.Outline) {
            outline.setRoundRect(0, 0, view.width, view.height, r)
        }
    }
    v.clipToOutline = true
    v.invalidateOutline()
}
