package com.streamdeck.player.feature.playerui

import android.app.Activity
import android.media.AudioManager
import android.view.HapticFeedbackConstants
import android.view.WindowManager
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.drag
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.unit.dp
import com.streamdeck.player.core.player.PlayerController
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class DragMode { NONE, SEEK, BRIGHTNESS, VOLUME, FULLSCREEN }

/** What the first finger did before it was clearly a tap, a drag, a pinch or a long press. */
private enum class Phase { TAP, DRAG, PINCH, CANCEL }

private const val DOUBLE_TAP_SEEK_MS = 10_000L
private const val FULL_SWIPE_SEEK_MS = 120_000L
private const val SLOP_PX = 24f

/** A tap on the same side within this window after the previous one adds another [DOUBLE_TAP_SEEK_MS] (YouTube style). */
private const val SEEK_STACK_WINDOW_MS = 700L
private const val LONG_PRESS_SPEED = 2f
private const val PINCH_ZOOM_IN = 1.15f
private const val PINCH_ZOOM_OUT = 1f / PINCH_ZOOM_IN
private val FULLSCREEN_SWIPE_DISTANCE = 56.dp

/** A flick this fast (towards the transition) commits a full-screen swipe even when it is short. */
private val FULLSCREEN_FLING_VELOCITY = 800.dp

/**
 * Phone gestures (spec §4.3, YouTube / ReVanced style), all handled by one pointer loop so they never fight each other:
 * - single tap = toggle overlay (delayed by the double-tap timeout so a double tap does not flash the overlay);
 * - double tap left/right = ∓10 s; further taps on the same side within [SEEK_STACK_WINDOW_MS] stack another 10 s each
 *   (“+30s”). VOD seeks right away; live channels with catch-up only go back, applied once when the taps stop.
 *   Double tap centre (or on an unseekable stream) = play/pause;
 * - long press = 2× speed while held (seekable VOD only), restored on release;
 * - horizontal drag = seek (VOD and catch-up);
 * - vertical drag, detail (portrait) layout [expanded] = false: up = enter full screen, down = leave full screen;
 * - vertical drag, full-screen layout: left third = brightness, right third = volume, centre down = leave full screen
 *   (centre up enters landscape when the full-screen layout is shown in portrait, e.g. VOD);
 * - pinch, full-screen layout = fit ↔ fill (crop) via [onZoom].
 *
 * Full-screen swipes are interactive: [onFullscreenDrag] reports the offset (px, clamped to the allowed direction) while
 * the finger moves, [onFullscreenDragEnd] whether it committed (distance past [FULLSCREEN_SWIPE_DISTANCE] or a fling),
 * followed by [onEnterFullscreen] / [onExitFullscreen] on a commit.
 */
@Suppress("LongParameterList", "CyclomaticComplexMethod", "LongMethod")
fun Modifier.playerGestures(
    activity: Activity?,
    controller: PlayerController,
    onTap: () -> Unit,
    /** Transient visual feedback (see [GestureFeedbackOverlay]); the screen clears it after [GestureFeedback.lingerMs]. */
    onFeedback: (GestureFeedback?) -> Unit,
    /** Time-shift for live channels with catch-up; null when unsupported. */
    onLiveSeek: ((Long) -> Unit)? = null,
    /** True for the full-screen layout (landscape, VOD), false for the portrait detail layout. */
    expanded: Boolean = true,
    /** True while the device shows the player in landscape. */
    landscape: Boolean = false,
    onEnterFullscreen: () -> Unit = {},
    onExitFullscreen: () -> Unit = {},
    /** Vertical full-screen drag offset in px while the finger moves (negative = up / enter, positive = down / exit). */
    onFullscreenDrag: (Float) -> Unit = {},
    /** The full-screen drag ended; true when it commits (then [onEnterFullscreen] / [onExitFullscreen] follows). */
    onFullscreenDragEnd: (Boolean) -> Unit = {},
    /** Pinch: true = zoom to fill (crop), false = fit. Null disables pinch. */
    onZoom: ((Boolean) -> Unit)? = null,
    /** Feedback that stays up until cleared (2× long press, an ongoing drag); defaults to [onFeedback]. */
    onHeldFeedback: (GestureFeedback?) -> Unit = onFeedback,
    /** Portrait detail layout: dragging the video down shrinks the player into the mini player; gets where the finger lifted. */
    onMinimize: ((Offset) -> Unit)? = null,
    /** Downward drag offset (px, ≥ 0) while a minimise drag is under way; 0 when it springs back. */
    onMinimizeDrag: (Float) -> Unit = {},
): Modifier = this.pointerInput(controller, onLiveSeek != null, expanded, landscape, onZoom != null, onMinimize != null) {
    val audio = activity?.getSystemService(AudioManager::class.java)
    val swipeDistance = FULLSCREEN_SWIPE_DISTANCE.toPx()
    val flingVelocity = FULLSCREEN_FLING_VELOCITY.toPx()
    fun seekable(): Boolean = controller.playerFlow.value?.let { it.isCurrentMediaItemSeekable && !it.isCurrentMediaItemLive } == true
    fun side(x: Float): Int {
        val third = size.width / 3f
        return when {
            x < third -> -1
            x > third * 2 -> 1
            else -> 0
        }
    }

    coroutineScope {
        val scope = this
        var pendingTap: Job? = null
        // Current double-tap sequence: side (-1 / 1, 0 = none), total so far and when its last tap ended.
        var seqSide = 0
        var seqTotal = 0L
        var seqLastUp = 0L
        var liveJob: Job? = null
        var livePending = 0L

        /** One 10 s step towards [dir]; false when this stream cannot seek that way (then a double tap pauses). */
        fun seekStep(dir: Int): Boolean {
            val delta = dir * DOUBLE_TAP_SEEK_MS
            when {
                seekable() -> controller.seekBy(delta)
                dir < 0 && onLiveSeek != null -> {
                    // Every time-shift reopens the stream, so the stacked amount is applied once the taps stop.
                    livePending += delta
                    liveJob?.cancel()
                    liveJob = scope.launch {
                        delay(SEEK_STACK_WINDOW_MS)
                        val d = livePending
                        livePending = 0
                        onLiveSeek(d)
                    }
                }
                else -> return false
            }
            seqTotal += delta
            activity.haptic(HapticFeedbackConstants.KEYBOARD_TAP)
            onFeedback(GestureFeedback.Seek(dir, seqTotal))
            return true
        }

        awaitEachGesture {
            val down = awaitFirstDown()
            val inSequence = seqSide != 0 && down.uptimeMillis - seqLastUp <= SEEK_STACK_WINDOW_MS
            if (!inSequence) seqSide = 0
            // A second finger-down while the first tap is still waiting makes this a double-tap candidate.
            val secondTap = pendingTap?.isActive == true
            pendingTap?.cancel()
            pendingTap = null

            val canSpeedUp = seekable()
            val phase = if (canSpeedUp) {
                withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) { awaitPhase(down) }
            } else {
                awaitPhase(down)
            }

            if (phase == null) {
                // Long press on seekable VOD: 2× while held.
                seqSide = 0
                if (secondTap) onTap()
                val previous = controller.setSpeed(LONG_PRESS_SPEED)
                activity.haptic(HapticFeedbackConstants.LONG_PRESS)
                onHeldFeedback(GestureFeedback.Speed)
                try {
                    do {
                        val e = awaitPointerEvent()
                        e.changes.forEach { it.consume() }
                    } while (e.changes.any { it.pressed })
                } finally {
                    controller.setSpeed(previous ?: 1f)
                    onHeldFeedback(null)
                }
                return@awaitEachGesture
            }

            when (phase) {
                Phase.TAP -> {
                    val upTime = currentEvent.changes.firstOrNull()?.uptimeMillis ?: down.uptimeMillis
                    val s = side(down.position.x)
                    when {
                        inSequence && s == seqSide -> {
                            // YouTube: once a double tap started seeking, single taps on that side keep stacking.
                            seekStep(s)
                            seqLastUp = upTime
                        }
                        secondTap -> {
                            seqTotal = 0
                            if (s != 0 && seekStep(s)) {
                                seqSide = s
                                seqLastUp = upTime
                            } else {
                                seqSide = 0
                                controller.togglePause()
                                activity.haptic(HapticFeedbackConstants.VIRTUAL_KEY)
                                onFeedback(GestureFeedback.PlayPause(controller.playerFlow.value?.playWhenReady == true, upTime))
                            }
                        }
                        else -> {
                            seqSide = 0
                            pendingTap = scope.launch {
                                delay(viewConfiguration.doubleTapTimeoutMillis)
                                onTap()
                            }
                        }
                    }
                }
                Phase.PINCH -> {
                    seqSide = 0
                    if (secondTap) onTap()
                    var zoom = 1f
                    var fired = false
                    do {
                        val e = awaitPointerEvent()
                        if (onZoom != null && expanded) {
                            zoom *= e.calculateZoom()
                            if (!fired && (zoom > PINCH_ZOOM_IN || zoom < PINCH_ZOOM_OUT)) {
                                fired = true
                                val fill = zoom > 1f
                                onZoom(fill)
                                activity.haptic(HapticFeedbackConstants.CONTEXT_CLICK)
                                onFeedback(GestureFeedback.Zoom(fill))
                            }
                            e.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (e.changes.any { it.pressed })
                }
                Phase.DRAG -> {
                    seqSide = 0
                    if (secondTap) onTap()
                    val start = down.position
                    val startBrightness = activity?.window?.attributes?.screenBrightness?.takeIf { it >= 0 } ?: 0.5f
                    val startVolume = audio?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 0
                    var mode: DragMode? = null
                    var total = Offset.Zero
                    var seekDelta = 0L
                    var last: GestureFeedback? = null
                    // A tick when a level hits its end stop, and when a full-screen swipe passes the point of no return.
                    var lastLevel = -1
                    var pastCommit = false
                    val startPlayer = controller.playerFlow.value?.takeIf { seekable() }
                    val startPosition = startPlayer?.currentPosition
                    val duration = startPlayer?.duration?.takeIf { it > 0 }
                    val tracker = VelocityTracker().apply { addPosition(down.uptimeMillis, down.position) }
                    val completed = drag(down.id) { change ->
                        change.consume()
                        total = change.position - start
                        val m = mode ?: when {
                            abs(total.x) > abs(total.y) -> if (seekable() || onLiveSeek != null) DragMode.SEEK else DragMode.NONE
                            !expanded -> DragMode.FULLSCREEN
                            side(start.x) < 0 -> DragMode.BRIGHTNESS
                            side(start.x) > 0 -> DragMode.VOLUME
                            else -> DragMode.FULLSCREEN
                        }.also { mode = it }
                        when (m) {
                            DragMode.SEEK -> {
                                seekDelta = (total.x / size.width * FULL_SWIPE_SEEK_MS).toLong()
                                val target = startPosition?.let { (it + seekDelta).coerceIn(0L, duration ?: Long.MAX_VALUE) }
                                last = GestureFeedback.Scrub(seekDelta, target, duration)
                                onHeldFeedback(last)
                            }
                            DragMode.BRIGHTNESS -> activity?.window?.let { w ->
                                val v = (startBrightness - total.y / size.height).coerceIn(0.01f, 1f)
                                val lp: WindowManager.LayoutParams = w.attributes
                                lp.screenBrightness = v
                                w.attributes = lp
                                val pct = (v * 100).roundToInt()
                                if (pct != lastLevel && (pct <= 1 || pct >= 100) && lastLevel != -1) activity.haptic(HapticFeedbackConstants.CLOCK_TICK)
                                lastLevel = pct
                                last = GestureFeedback.Brightness(pct)
                                onHeldFeedback(last)
                            }
                            DragMode.VOLUME -> audio?.let { a ->
                                val max = a.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                                val v = (startVolume - total.y / size.height * max).roundToInt().coerceIn(0, max)
                                a.setStreamVolume(AudioManager.STREAM_MUSIC, v, 0)
                                val pct = if (max == 0) 0 else v * 100 / max
                                if (pct != lastLevel && (pct == 0 || pct == 100) && lastLevel != -1) activity.haptic(HapticFeedbackConstants.CLOCK_TICK)
                                lastLevel = pct
                                last = GestureFeedback.Volume(pct)
                                onHeldFeedback(last)
                            }
                            DragMode.FULLSCREEN -> {
                                tracker.addPosition(change.uptimeMillis, change.position)
                                // Tick only in a direction that does something: up in portrait, down in landscape.
                                val past = (if (landscape) total.y else -total.y) > swipeDistance ||
                                    (!landscape && !expanded && onMinimize != null && total.y > swipeDistance)
                                if (past != pastCommit) {
                                    pastCommit = past
                                    if (past) activity.haptic(HapticFeedbackConstants.CLOCK_TICK)
                                }
                                // Portrait (detail or VOD) can only go up into landscape; landscape can only come down.
                                onFullscreenDrag(if (landscape) total.y.coerceAtLeast(0f) else total.y.coerceAtMost(0f))
                                // Portrait detail: down shrinks the player into the mini bar.
                                if (!landscape && !expanded && onMinimize != null) onMinimizeDrag(total.y.coerceAtLeast(0f))
                            }
                            DragMode.NONE -> Unit
                        }
                    }
                    if (completed && mode == DragMode.SEEK && seekDelta != 0L) {
                        if (seekable()) controller.seekBy(seekDelta) else onLiveSeek?.invoke(seekDelta)
                    }
                    if (mode == DragMode.FULLSCREEN) {
                        val dir = if (landscape) 1f else -1f
                        val commit = completed && fullscreenSwipeCommits(total.y * dir, tracker.calculateVelocity().y * dir, swipeDistance, flingVelocity)
                        onFullscreenDragEnd(commit)
                        val minimize = !landscape &&
                            !expanded &&
                            onMinimize != null &&
                            completed &&
                            fullscreenSwipeCommits(total.y, tracker.calculateVelocity().y, swipeDistance, flingVelocity)
                        if (minimize || commit) activity.haptic(HapticFeedbackConstants.CONTEXT_CLICK)
                        when {
                            minimize -> onMinimize?.invoke(start + total)
                            !commit -> Unit
                            landscape -> onExitFullscreen()
                            else -> onEnterFullscreen()
                        }
                        if (!minimize && !landscape && !expanded) onMinimizeDrag(0f)
                    }
                    // The pill lingers briefly after the finger lifts, then fades out.
                    if (last != null) {
                        onHeldFeedback(null)
                        onFeedback(last)
                    }
                }
                Phase.CANCEL -> {
                    seqSide = 0
                    if (secondTap) onTap()
                }
            }
        }
    }
}

/** Follows the first finger until it lifts (tap), moves past the slop (drag), a second finger lands (pinch) or another node takes it. */
private suspend fun AwaitPointerEventScope.awaitPhase(down: PointerInputChange): Phase {
    while (true) {
        val e = awaitPointerEvent()
        if (e.changes.any { it.isConsumed }) return Phase.CANCEL
        if (e.changes.count { it.pressed } >= 2) return Phase.PINCH
        val c = e.changes.firstOrNull { it.id == down.id } ?: return Phase.CANCEL
        if (!c.pressed) return Phase.TAP
        if ((c.position - down.position).getDistance() > maxOf(SLOP_PX, viewConfiguration.touchSlop)) return Phase.DRAG
    }
}

/** Haptic tick through the window's view, so it follows the user's system haptics setting. */
private fun Activity?.haptic(kind: Int) {
    this?.window?.decorView?.performHapticFeedback(kind)
}

internal fun formatDuration(ms: Long): String {
    val totalSec = ms / 1000
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
