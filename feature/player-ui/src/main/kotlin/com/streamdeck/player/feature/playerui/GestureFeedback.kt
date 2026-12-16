package com.streamdeck.player.feature.playerui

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
