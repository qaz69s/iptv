@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.streamdeck.player.core.player

import android.os.SystemClock
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.preload.DefaultPreloadManager
import androidx.media3.exoplayer.source.preload.TargetPreloadStatusControl
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Keeps the channels either side of the playing one prepared, with about a second of media each, in a
 * [DefaultPreloadManager] that shares the player's load control, bandwidth meter and playback thread, so zapping to
 * one of them hands the prepared source straight to the player.
 *
 * Live media goes stale, so the neighbours are prepared again every [REFRESH_MS] and a source older than [MAX_AGE_MS]
 * is never used. Channel surfing comes in bursts, so preloading stops [HOT_MS] after the last channel change instead
 * of costing bandwidth all evening. Every call is made on the main thread.
 */
internal class NeighbourPreloader(
    private val scope: CoroutineScope,
    private val isMetered: () -> Boolean,
    private val createSource: (WarmTarget) -> MediaSource,
) {
    private class Preloaded(val target: WarmTarget, val source: MediaSource, val atMs: Long)

    private var manager: DefaultPreloadManager? = null
    private val preloaded = mutableListOf<Preloaded>()

    /** A preloaded source now played by the player; given back to the manager on the next channel change. */
    private var inUse: MediaSource? = null
    private var job: Job? = null

    /** Uses [manager], built together with the current player. */
    fun attach(manager: DefaultPreloadManager) {
        detach()
        this.manager = manager
    }

    /** The player is being rebuilt or released: drops everything and releases the manager. */
    fun detach() {
        clear()
        manager?.release()
        manager = null
    }

    /** Prepares [targets], nearest first; false when preloading is unavailable (off, low-RAM, metered network). */
    fun preload(targets: List<WarmTarget>): Boolean {
        val pm = manager ?: return false
        if (targets.isEmpty() || isMetered() || !ZapGuard.allowExtra()) return false
        job?.cancel()
        val until = SystemClock.elapsedRealtime() + HOT_MS
        job = scope.launch {
            while (true) {
                remove(keepInUse = true)
                // Each preload opens the neighbour's stream: stop when the provider's zap budget is spent.
                if (!ZapGuard.allowExtra()) return@launch
                targets.forEach { _ -> ZapGuard.opened() }
                targets.forEachIndexed { i, t ->
                    val source = createSource(t)
                    pm.add(source, i + 1)
                    preloaded += Preloaded(t, source, SystemClock.elapsedRealtime())
                }
                pm.setCurrentPlayingIndex(0)
                pm.invalidate()
                delay(REFRESH_MS)
                if (SystemClock.elapsedRealtime() >= until) {
                    remove(keepInUse = true)
                    return@launch
                }
            }
        }
        return true
    }

    /** The fresh preloaded source for [url] when it was prepared with the headers [req] asks for; null otherwise. */
    fun take(req: StreamRequest, url: String): MediaSource? {
        // The source played until now is being replaced: hand it back (released once the player lets go of it).
        inUse?.let { manager?.remove(it) }
        inUse = null
        val now = SystemClock.elapsedRealtime()
        val headers = buildMap {
            putAll(req.headers)
            req.referrer?.let { put("Referer", it) }
        }
        val hit = preloaded.firstOrNull {
            it.target.url == url &&
                it.target.userAgent == req.userAgent &&
                it.target.headers == headers &&
                it.target.allowCleartext == req.allowCleartext &&
                now - it.atMs <= MAX_AGE_MS
        } ?: return null
        preloaded.remove(hit)
        inUse = hit.source
        return hit.source
    }

    /** A new channel started: the old neighbours are of no use (the one now playing, if preloaded, is kept). */
    fun onChannelChanged() {
        job?.cancel()
        job = null
        remove(keepInUse = true)
    }

    /** Stops preloading and gives every source back, including the one playing. */
    fun clear() {
        job?.cancel()
        job = null
        remove(keepInUse = false)
    }

    private fun remove(keepInUse: Boolean) {
        val pm = manager
        preloaded.forEach { pm?.remove(it.source) }
        preloaded.clear()
        if (!keepInUse) {
            inUse?.let { pm?.remove(it) }
            inUse = null
        }
    }

    companion object {
        /** Media each preloaded neighbour buffers ahead. */
        private const val BUFFER_MS = 1_500L

        /** Live neighbours are prepared again this often while preloading, so a zap never starts on stale media. */
        private const val REFRESH_MS = 15_000L

        /** A preloaded source older than this is not used (its media may already have left the live window). */
        private const val MAX_AGE_MS = 20_000L

        /** Preloading stops this long after the last channel change. */
        private const val HOT_MS = 90_000L

        /** Every neighbour is prepared up to [BUFFER_MS] of media. */
        val statusControl = TargetPreloadStatusControl<Int, DefaultPreloadManager.PreloadStatus> {
            DefaultPreloadManager.PreloadStatus.specifiedRangeLoaded(BUFFER_MS)
        }
    }
}
