package com.streamdeck.player.core.player

import android.os.SystemClock
import android.util.Log

/**
 * Keeps the app's own extra requests (relay warm-ups, preloads) under a provider's frequent-zap protection. Many
 * providers allow one stream per account and lock it for a while when channels change too often in a short time; each
 * warm-up or preload looks like one more channel change to them. Counts every stream the app opens in the last minute:
 * once there were [MAX_OPENS], or a provider answered 429 / 403, extras pause and only what the user picks is opened.
 */
object ZapGuard {
    private const val TAG = "SDZapGuard"
    private const val WINDOW_MS = 60_000L
    private const val MAX_OPENS = 6
    private const val BACKOFF_MS = 120_000L

    private val opens = ArrayDeque<Long>()
    private var pausedUntil = 0L

    /** A stream (a channel the user chose, a warm-up or a preload) was opened. */
    @Synchronized
    fun opened(now: Long = SystemClock.elapsedRealtime()) {
        opens.addLast(now)
        trim(now)
    }

    /** The provider refused a request in a way that points at a rate limit: extras pause for a while. */
    @Synchronized
    fun refused(code: Int, now: Long = SystemClock.elapsedRealtime()) {
        if (now >= pausedUntil) Log.i(TAG, "provider answered $code: warm-ups paused for ${BACKOFF_MS / 1000}s")
        pausedUntil = now + BACKOFF_MS
    }

    /** True when one more extra request fits in the provider's budget. */
    @Synchronized
    fun allowExtra(now: Long = SystemClock.elapsedRealtime()): Boolean {
        trim(now)
        return now >= pausedUntil && opens.size < MAX_OPENS
    }

    private fun trim(now: Long) {
        while (opens.isNotEmpty() && now - opens.first() > WINDOW_MS) opens.removeFirst()
    }
}
