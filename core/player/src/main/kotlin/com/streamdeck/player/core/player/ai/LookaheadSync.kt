@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.streamdeck.player.core.player.ai

import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsManifest
import kotlin.math.abs

/**
 * 画面同步: a muted, audio-only twin of the stream that plays [leadMs] ahead of what the user sees, so Gemini hears the
 * speech before the picture shows it. Its audio goes to its own [AudioTap]; the caller sends that tap to Gemini while
 * [locked] and holds the answers back by [holdMs].
 *
 * Kept in step every tick (main thread): it never seeks back (that would send speech twice): when too far ahead it
 * pauses for the difference, when behind it seeks forward. Live streams are matched by wall clock (DASH, HLS with
 * PROGRAM-DATE-TIME) or by HLS media sequence; on-demand ones by position. Anything else (RTSP, UDP, an unknown
 * live format, a twin that fails to play) gives up for this session: [failed] is set and translation goes on unsynced.
 */
internal class LookaheadSync(private val create: (AudioTap) -> ExoPlayer?) {
    val tap = AudioTap()

    private var twin: ExoPlayer? = null
    private var twinUri: android.net.Uri? = null
    private var pausedUntil = 0L
    private var goodTicks = 0
    private var troubleSince = -1L

    /** How far ahead the twin should run. */
    var leadMs = 2_000L

    /** True while the twin runs [measuredLeadMs] ahead and its audio should be what Gemini hears. */
    var locked = false
        private set

    /** Actual lead of the twin over the main player while [locked]. */
    @Volatile var measuredLeadMs = 0L
        private set

    @Volatile var failed = false
        private set

    private val errors = object : Player.Listener {
        override fun onPlayerError(error: PlaybackException) { failed = true }
    }

    /** One step; call every [TICK_MS] on the main thread. */
    @Suppress("ReturnCount")
    fun tick(main: Player?) {
        val now = SystemClock.elapsedRealtime()
        val uri = main?.currentMediaItem?.localConfiguration?.uri
        if (failed || main == null || uri == null) return unlock(release = failed)
        if (uri.scheme?.lowercase() !in HTTP_SCHEMES) {
            failed = true
            return unlock(release = true)
        }
        val t = twin?.takeIf { twinUri == uri } ?: run {
            unlock(release = true)
            twin = create(tap)?.also { it.addListener(errors) }
            twinUri = uri
            if (twin == null) failed = true
            return
        }
        val mainRunning = main.playWhenReady && main.playbackState == Player.STATE_READY
        if (!mainRunning) {
            // Paused / buffering picture: the twin waits too (nothing is sent), the lock is kept.
            t.playWhenReady = false
            return
        }
        if (now < pausedUntil) return
        t.playWhenReady = true
        if (t.playbackState != Player.STATE_READY) return trouble(now)
        val mapped = map(main, t)
        if (mapped == null) {
            // A timeline is there but cannot be matched with the main player's: this stream can't be synced.
            if (!t.currentTimeline.isEmpty && !main.currentTimeline.isEmpty) failed = true
            return if (failed) unlock(release = true) else trouble(now)
        }
        var target = mapped + leadMs
        val dur = t.duration
        if (dur != C.TIME_UNSET) target = minOf(target, dur - if (t.isCurrentMediaItemLive) LIVE_EDGE_GUARD_MS else 0L)
        val diff = t.currentPosition - target
        when {
            diff > STEP_MS -> {
                // Too far ahead: wait for the main player instead of seeking back (no speech is sent twice).
                t.playWhenReady = false
                pausedUntil = now + minOf(diff, MAX_PAUSE_MS)
            }
            diff < -STEP_MS -> t.seekTo(target)
        }
        val lead = t.currentPosition - mapped
        if (abs(diff) <= STEP_MS && lead >= MIN_USEFUL_LEAD_MS) {
            measuredLeadMs = lead
            troubleSince = -1L
            // Switch Gemini over only once the twin has held its lead for a moment.
            if (++goodTicks >= LOCK_TICKS) locked = true
        } else {
            trouble(now)
        }
    }

    /**
     * Out of step. Short corrections (a pause, a forward seek, a rebuffer) keep the lock: switching Gemini back to the
     * main player's audio would send it speech it already heard. Only lasting trouble gives the lock up.
     */
    private fun trouble(now: Long) {
        goodTicks = 0
        if (troubleSince < 0) troubleSince = now
        if (now - troubleSince > UNLOCK_AFTER_MS) locked = false
    }

    private fun unlock(release: Boolean = false) {
        locked = false
        goodTicks = 0
        troubleSince = -1L
        if (release) release()
    }

    fun release() {
        twin?.let {
            it.removeListener(errors)
            it.release()
        }
        twin = null
        twinUri = null
        locked = false
        tap.consumer = null
    }

    companion object {
        const val TICK_MS = 250L
        private const val STEP_MS = 350L
        private const val MAX_PAUSE_MS = 4_000L
        private const val LIVE_EDGE_GUARD_MS = 1_500L
        private const val MIN_USEFUL_LEAD_MS = 600L
        private const val LOCK_TICKS = 4
        private const val UNLOCK_AFTER_MS = 5_000L
        private val HTTP_SCHEMES = setOf("http", "https")

        /** The position in [to]'s window that shows the same moment as [from]'s current position; null if unknown. */
        @Suppress("ReturnCount")
        fun map(from: Player, to: Player): Long? {
            if (from.currentTimeline.isEmpty || to.currentTimeline.isEmpty) return null
            val live = from.isCurrentMediaItemLive
            if (live != to.isCurrentMediaItemLive) return null
            if (!live) return from.currentPosition
            val fw = from.currentTimeline.getWindow(from.currentMediaItemIndex, Timeline.Window())
            val tw = to.currentTimeline.getWindow(to.currentMediaItemIndex, Timeline.Window())
            if (fw.windowStartTimeMs != C.TIME_UNSET && tw.windowStartTimeMs != C.TIME_UNSET) {
                return fw.windowStartTimeMs + from.currentPosition - tw.windowStartTimeMs
            }
            val fp = (from.currentManifest as? HlsManifest)?.mediaPlaylist ?: return null
            val tp = (to.currentManifest as? HlsManifest)?.mediaPlaylist ?: return null
            return HlsPositionMap.map(
                fp.mediaSequence, fp.segments.map { HlsSeg(it.relativeStartTimeUs, it.durationUs) }, from.currentPosition,
                tp.mediaSequence, tp.segments.map { HlsSeg(it.relativeStartTimeUs, it.durationUs) }, tp.targetDurationUs,
            )
        }
    }
}
