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

    /** The PiP window entered from the mini window was expanded (not closed): open the full player. */
    val expandFromPip = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
}
