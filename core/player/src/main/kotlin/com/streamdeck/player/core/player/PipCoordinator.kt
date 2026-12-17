package com.streamdeck.player.core.player

import android.graphics.Rect
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** Shared UI flags so the Activity knows when Picture-in-Picture is allowed and the player UI knows when it is active. */
@Singleton
class PipCoordinator @Inject constructor() {
    val playerScreenVisible = MutableStateFlow(false)
    val inPip = MutableStateFlow(false)

    /** Where the floating mini window sits (window px), so system PiP grows out of it instead of the whole app. */
    val sourceRect = MutableStateFlow<Rect?>(null)

    /**
     * The PiP window entered from the mini window was expanded (not closed): the mini window springs back into the
     * portrait player with its grow animation. Set by the activity, cleared by the mini window once it starts growing.
     */
    val expandFromPip = MutableStateFlow(false)

    /**
     * Set by the activity: takes the app into system Picture-in-Picture right now (drag down on the player). False when
     * the device can't (no PiP support / disabled for the app) — the caller then falls back to the in-app mini window.
     */
    @Volatile
    var enter: (() -> Boolean)? = null

    /** Previous / next pressed in the system PiP window while the player screen is behind it. */
    val actions = MutableSharedFlow<PipAction>(extraBufferCapacity = 4)
}

enum class PipAction { PREVIOUS, NEXT }
