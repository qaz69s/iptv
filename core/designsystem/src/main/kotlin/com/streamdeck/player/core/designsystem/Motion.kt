package com.streamdeck.player.core.designsystem

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.tween

/** One duration and curve for screen changes, the player and the mini window, so no two motions fight each other. */
object SdMotion {
    const val DURATION_MS = 240
    val Easing = FastOutSlowInEasing
    fun <T> spec(durationMs: Int = DURATION_MS): FiniteAnimationSpec<T> = tween(durationMs, easing = Easing)
}
