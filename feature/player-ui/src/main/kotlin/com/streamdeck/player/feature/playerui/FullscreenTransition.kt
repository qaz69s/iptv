package com.streamdeck.player.feature.playerui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.GraphicsLayerScope
import com.streamdeck.player.core.designsystem.SdMotion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.min

/** Portrait page → video-only on black, before the device rotates. */
private const val BLACKOUT_MS = 180

/** The layout that appears after the rotation settles from the rotated frame to its own size. */
private const val ENTER_INTRO_MS = 360
private const val EXIT_INTRO_MS = 340

/** If the configuration never changes (rotation locked by the system, multi-window…), give the screen back. */
private const val ROTATION_TIMEOUT_MS = 1_500L

private const val ENTER_DRAG_DAMPING = 0.4f
private const val EXIT_DRAG_DAMPING = 0.6f
private const val ENTER_MAX_SCALE_GAIN = 0.08f
private const val EXIT_MAX_SCALE_LOSS = 0.15f

/** Fraction of the screen height a downward drag needs for the full shrink. */
private const val EXIT_DRAG_RANGE = 0.5f

/** How much the portrait page fades while the video is dragged up (the rest happens on commit). */
private const val ENTER_DRAG_CONTENT_FADE = 0.6f

/** The portrait page starts fading in once the video has travelled this far into its slot. */
private const val CONTENT_INTRO_DELAY = 0.35f
private const val MIN_INTRO_SCALE = 0.4f
private const val MAX_INTRO_SCALE = 2.2f
private const val VIDEO_RATIO = 16f / 9f

/**
 * YouTube-style full-screen transition (phones):
 * - while the finger drags, the video follows it ([drag], px; negative = up = enter, positive = down = exit);
 * - entering: the portrait page first fades to "video only on black" ([blackout]), then the device rotates, so the
 *   frame the system rotates never shows the channel list sideways; the landscape layout then grows from the
 *   rotated video's width to fill ([intro]);
 * - exiting: the device rotates back, the video settles from the centre into its slot and the page fades / slides in.
 * Without a commit the drag springs back.
 */
@Stable
internal class FullscreenTransition(private val scope: CoroutineScope) {
    val drag = Animatable(0f)
    val blackout = Animatable(0f)
    val intro = Animatable(1f)

    /** Orientation (true = landscape) whose layout plays [intro]; null when none is pending. */
    var introTarget by mutableStateOf<Boolean?>(null)
        private set

    /** Hide the system bars already in portrait while the page blacks out. */
    var hideBars by mutableStateOf(false)
        private set

    /** From the commit until the new layout has settled. */
    var active by mutableStateOf(false)
        private set

    /** On-screen width of the video in the last frame drawn; the next layout's intro starts from it. */
    var videoWidth = 0f
    private var introFromWidth = 0f
    private var timeout: Job? = null

    fun onDrag(dy: Float) {
        if (active) return
        scope.launch { drag.snapTo(dy) }
    }

    fun springBack() {
        if (active) return
        scope.launch { drag.animateTo(0f, SdMotion.spatial()) }
    }

    /** [videoOnly]: the current layout already shows nothing but the video (VOD in portrait), so skip the blackout. */
    fun enter(videoOnly: Boolean, rotate: () -> Unit) {
        if (active) return
        active = true
        scope.launch {
            hideBars = true
            // Accelerating: the page gets out of the way, and the rotation follows the moment it is gone.
            if (!videoOnly) blackout.animateTo(1f, tween(BLACKOUT_MS, easing = SdMotion.EmphasizedAccelerate))
            rotateTo(landscape = true, rotate)
        }
    }

    fun exit(rotate: () -> Unit) {
        if (active) return
        active = true
        scope.launch { rotateTo(landscape = false, rotate) }
    }

    private suspend fun rotateTo(landscape: Boolean, rotate: () -> Unit) {
        introFromWidth = videoWidth
        intro.snapTo(0f)
        introTarget = landscape
        rotate()
        timeout = scope.launch {
            delay(ROTATION_TIMEOUT_MS)
            reset()
        }
    }

    /** Call whenever the configuration's orientation changes; plays the intro of the layout that just appeared. */
    suspend fun onOrientation(landscape: Boolean) {
        if (introTarget != landscape) return
        timeout?.cancel()
        drag.snapTo(0f)
        blackout.snapTo(0f)
        hideBars = false
        try {
            // Decelerating: the video arrives fast and lands softly in its new size, as a continuation of the rotation.
            intro.animateTo(1f, tween(if (landscape) ENTER_INTRO_MS else EXIT_INTRO_MS, easing = SdMotion.EmphasizedDecelerate))
        } finally {
            introTarget = null
            active = false
            scope.launch { intro.snapTo(1f) }
        }
    }

    private suspend fun reset() {
        drag.snapTo(0f)
        blackout.snapTo(0f)
        intro.snapTo(1f)
        introTarget = null
        hideBars = false
        active = false
    }

    /**
     * Moves / scales the video. [landscape] is the layout's orientation; [centreOffset] is how far (px) the video's slot
     * is from the screen centre, 0 for the full-screen layout.
     */
    fun applyVideo(layer: GraphicsLayerScope, landscape: Boolean, centreOffset: Float) = with(layer) {
        val d = drag.value
        var ty: Float
        var s: Float
        if (d < 0f) {
            val p = (-d / size.height.coerceAtLeast(1f)).coerceIn(0f, 1f)
            ty = d * ENTER_DRAG_DAMPING
            s = 1f + ENTER_MAX_SCALE_GAIN * p
        } else {
            val p = (d / (size.height * EXIT_DRAG_RANGE).coerceAtLeast(1f)).coerceIn(0f, 1f)
            ty = d * EXIT_DRAG_DAMPING
            s = 1f - EXIT_MAX_SCALE_LOSS * p
        }
        val b = blackout.value
        ty = lerp(ty, centreOffset, b)
        s = lerp(s, 1f, b)
        val fit = min(size.width, size.height * VIDEO_RATIO)
        if (introTarget == landscape) {
            val from = if (introFromWidth > 0f && fit > 0f) (introFromWidth / fit).coerceIn(MIN_INTRO_SCALE, MAX_INTRO_SCALE) else 1f
            val i = intro.value
            ty = lerp(centreOffset, 0f, i)
            s = lerp(from, 1f, i)
        }
        translationY = ty
        scaleX = s
        scaleY = s
        videoWidth = fit * s
    }

    /** Visibility (0..1) of the portrait page around the video; [range] is the video height in px. */
    fun portraitContentAlpha(range: Float): Float {
        val d = drag.value
        val dragFade = if (d < 0f) 1f - ENTER_DRAG_CONTENT_FADE * (-d / range.coerceAtLeast(1f)).coerceIn(0f, 1f) else 1f
        return dragFade * (1f - blackout.value) * portraitContentIntro()
    }

    /** 0..1 progress of the page fading back in after leaving full screen (1 when no intro runs). */
    fun portraitContentIntro(): Float =
        if (introTarget == false) ((intro.value - CONTENT_INTRO_DELAY) / (1f - CONTENT_INTRO_DELAY)).coerceIn(0f, 1f) else 1f

    /** Alpha for the full-screen controls while the video is dragged. */
    fun chromeAlpha(height: Float): Float = 1f - (abs(drag.value) / (height * EXIT_DRAG_RANGE).coerceAtLeast(1f)).coerceIn(0f, 1f)
}

private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

/**
 * Whether a vertical full-screen swipe commits. [distance] and [velocity] are measured in the swipe's own direction
 * (positive = towards the transition). A fast fling commits even when short; flinging back cancels even when far.
 */
internal fun fullscreenSwipeCommits(distance: Float, velocity: Float, minDistance: Float, flingVelocity: Float): Boolean = when {
    distance <= 0f || velocity < -flingVelocity -> false
    distance > minDistance -> true
    else -> velocity > flingVelocity
}
