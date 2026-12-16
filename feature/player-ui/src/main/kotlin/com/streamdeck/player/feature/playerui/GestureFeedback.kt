package com.streamdeck.player.feature.playerui

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * What a phone gesture just did, emitted by [playerGestures] and drawn by [GestureFeedbackOverlay]
 * (YouTube-style ripples, pills and icons instead of plain text).
 */
sealed interface GestureFeedback {
    /** Stacked double-tap seek; [side] is -1 (back) or 1 (forward), [totalMs] the signed amount so far (changes on every tap). */
    data class Seek(val side: Int, val totalMs: Long) : GestureFeedback

    /** Long press: 2× while held. */
    data object Speed : GestureFeedback

    data class Brightness(val percent: Int) : GestureFeedback

    data class Volume(val percent: Int) : GestureFeedback

    /** Horizontal drag seek: signed [deltaMs]; [positionMs] / [durationMs] are known for seekable VOD only. */
    data class Scrub(val deltaMs: Long, val positionMs: Long?, val durationMs: Long?) : GestureFeedback

    /** Pinch: true = zoom to fill (crop), false = fit. */
    data class Zoom(val fill: Boolean) : GestureFeedback

    /** Double tap toggled playback; [playing] is the new state, [at] makes repeated toggles distinct. */
    data class PlayPause(val playing: Boolean, val at: Long) : GestureFeedback
}

/** How long a transient feedback stays up after its last update before it fades out. */
fun GestureFeedback.lingerMs(): Long = when (this) {
    is GestureFeedback.Seek -> 650L
    is GestureFeedback.PlayPause -> 700L
    is GestureFeedback.Zoom -> 900L
    else -> 600L
}

/**
 * Holds the feedback the overlay draws, outside the player screen's composition.
 *
 * A drag reports a new level / scrub value on every pointer event (60–120 times a second). Kept in the screen's own
 * state, each report recomposed the whole player screen and the portrait page under it. Here only the overlay reads
 * [current], so a drag recomposes the pill and nothing else.
 */
@Stable
class GestureFeedbackHost(private val scope: CoroutineScope) {
    private var transient by mutableStateOf<GestureFeedback?>(null)
    private var held by mutableStateOf<GestureFeedback?>(null)
    private var linger: Job? = null

    /** What the overlay shows: a held feedback (2× press, an ongoing drag) wins over the one fading out. */
    val current: GestureFeedback? get() = held ?: transient

    /** Shows [f] and clears it after its [lingerMs] (restarted by every new report). */
    fun show(f: GestureFeedback?) {
        linger?.cancel()
        transient = f
        if (f != null) {
            linger = scope.launch {
                delay(f.lingerMs())
                transient = null
            }
        }
    }

    /** Keeps [f] up until it is replaced or cleared with null. */
    fun hold(f: GestureFeedback?) {
        held = f
    }
}

