package com.streamdeck.player.core.designsystem

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing as AnimEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween

/**
 * Motion tokens for the whole app, so every transition speaks the same language.
 *
 * Two families, chosen by what drives the value:
 * - **Springs** ([spatial], [spatialSnappy], [effects]) for anything a finger can grab or interrupt: drag settles,
 *   flings, values that are retargeted many times a second (gesture levels, scrub position, focus scale). A spring
 *   keeps its velocity when retargeted, so there is never a stall or a kink; a tween restarts from zero speed each
 *   time and stutters.
 * - **Tweens** with Material 3 emphasized curves ([enter], [exit], [spec]) for one-shot, non-interactive changes:
 *   elements appearing, leaving, screens changing. Entering decelerates (arrives softly), leaving accelerates and is
 *   shorter (gets out of the way).
 */
object SdMotion {
    /** Default duration of a screen / element change. */
    const val DURATION_MS = 260

    /** Small elements: icons, chips, pills, a fade of a control. */
    const val SHORT_MS = 160

    /** Medium surfaces: bars, sheets, the player page. */
    const val MEDIUM_MS = 260

    /** Large movements across the screen (full-screen intro, mini window growing back). */
    const val LONG_MS = 360

    /** Material 3 emphasized decelerate: things arriving. */
    val EmphasizedDecelerate: AnimEasing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)

    /** Material 3 emphasized accelerate: things leaving. */
    val EmphasizedAccelerate: AnimEasing = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)

    /** Material 3 standard: things moving / changing in place. */
    val Standard: AnimEasing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

    /** Kept for callers of the old single token. */
    val Easing: AnimEasing = FastOutSlowInEasing

    /** In-place change (move, resize, cross-fade). */
    fun <T> spec(durationMs: Int = DURATION_MS): FiniteAnimationSpec<T> = tween(durationMs, easing = Standard)

    /** Something appearing. */
    fun <T> enter(durationMs: Int = MEDIUM_MS, delayMs: Int = 0): FiniteAnimationSpec<T> =
        tween(durationMs, delayMillis = delayMs, easing = EmphasizedDecelerate)

    /** Something leaving: shorter than its entrance. */
    fun <T> exit(durationMs: Int = SHORT_MS): FiniteAnimationSpec<T> = tween(durationMs, easing = EmphasizedAccelerate)

    /** Position / size that a finger can interrupt: settles without overshoot you can see, keeps fling velocity. */
    fun <T> spatial(): SpringSpec<T> = spring(dampingRatio = 0.86f, stiffness = 420f)

    /** Faster spatial spring for small things (pills, indicators, a focus ring) with a hint of life. */
    fun <T> spatialSnappy(): SpringSpec<T> = spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMedium)

    /** Non-spatial values (alpha, colour, progress) retargeted continuously: critically damped, quick. */
    fun <T> effects(): SpringSpec<T> = spring(dampingRatio = 1f, stiffness = 1_400f)
}
