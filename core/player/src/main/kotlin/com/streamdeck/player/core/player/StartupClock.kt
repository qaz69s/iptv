package com.streamdeck.player.core.player

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Startup time of the last channel (request to first rendered frame) and the median of recent starts. */
data class StartupStats(val lastMs: Long?, val medianMs: Long?, val count: Int)

/**
 * Measures how long a channel takes to show its first frame, from the moment it was asked for. Logged under the
 * `SDStartup` tag (`adb logcat -s SDStartup`) and shown as a tag in the player's info bar.
 */
object StartupClock {
    private const val TAG = "SDStartup"
    private const val WINDOW = 20

    private val recent = ArrayDeque<Long>()
    private val _stats = MutableStateFlow<StartupStats?>(null)
    val stats: StateFlow<StartupStats?> = _stats.asStateFlow()

    /** A new channel is starting: hide the last figure until this one is measured. */
    internal fun reset() {
        _stats.value = _stats.value?.copy(lastMs = null)
    }

    internal fun record(ms: Long) {
        recent.addLast(ms)
        while (recent.size > WINDOW) recent.removeFirst()
        val sorted = recent.sorted()
        val median = sorted[sorted.size / 2]
        _stats.value = StartupStats(ms, median, recent.size)
        Log.i(TAG, "first frame ${ms}ms (median ${median}ms over ${recent.size})")
    }
}
