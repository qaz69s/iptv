package com.streamdeck.player.core.player

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Startup time of the last channel (request until it is actually playing, i.e. the spinner is gone), the median of
 * recent starts, and how many times the current channel has stalled (rebuffered) since it started.
 */
data class StartupStats(val lastMs: Long?, val medianMs: Long?, val count: Int, val stalls: Int = 0)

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

    private val _awaitingFrame = MutableStateFlow(false)

    /** True from a new channel's start until its first frame: the old channel's last frame is dimmed meanwhile. */
    val awaitingFrame: StateFlow<Boolean> = _awaitingFrame.asStateFlow()

    internal fun setAwaitingFrame(waiting: Boolean) {
        _awaitingFrame.value = waiting
    }

    /** A new channel is starting: hide the last figure until this one is measured. */
    internal fun reset() {
        _stats.value = _stats.value?.copy(lastMs = null, stalls = 0)
    }

    /** The playing channel went back to buffering. */
    internal fun stall() {
        val s = _stats.value ?: return
        _stats.value = s.copy(stalls = s.stalls + 1)
        Log.i(TAG, "stall #${s.stalls + 1}")
    }

    internal fun record(ms: Long) {
        recent.addLast(ms)
        while (recent.size > WINDOW) recent.removeFirst()
        val sorted = recent.sorted()
        val median = sorted[sorted.size / 2]
        _stats.value = StartupStats(ms, median, recent.size, _stats.value?.stalls ?: 0)
        Log.i(TAG, "playing after ${ms}ms (median ${median}ms over ${recent.size})")
    }
}
