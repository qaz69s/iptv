package com.streamdeck.player.core.player

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Startup time of the last channel (request until it is actually playing, i.e. the spinner is gone), the median of
 * recent starts, and how many times the current channel has stalled (rebuffered) since it started.
 */
data class StartupStats(
    val lastMs: Long?,
    val medianMs: Long?,
    val count: Int,
    val stalls: Int = 0,
    /** Where the last start's time went, e.g. "解析 0.05 · 列表 0.21 · 首片 0.35 · 首帧 0.12 · 起播 0.09"; "预载" when it was preloaded. */
    val phases: String? = null,
)

/** Steps of a channel start, in the order they normally happen. */
enum class StartupPhase(val label: String) {
    /** The app resolved the channel's URL and handed it to the player. */
    OPENED("解析"),

    /** The (first) HLS / DASH playlist arrived. */
    PLAYLIST("列表"),

    /** The first media data was parsed (the format of the first segment / of the TS stream is known). */
    MEDIA("首片"),

    /** The first video frame was on screen. */
    FRAME("首帧"),
}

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

    /** When each phase of the current start was reached (elapsedRealtime); cleared by [reset]. */
    private val marks = java.util.EnumMap<StartupPhase, Long>(StartupPhase::class.java)
    private var originMs = 0L
    private var preloaded = false

    /** True from a new channel's start until its first frame: the old channel's last frame is dimmed meanwhile. */
    val awaitingFrame: StateFlow<Boolean> = _awaitingFrame.asStateFlow()

    internal fun setAwaitingFrame(waiting: Boolean) {
        _awaitingFrame.value = waiting
    }

    /** A new channel is starting: hide the last figure until this one is measured. */
    internal fun reset(originMs: Long = android.os.SystemClock.elapsedRealtime()) {
        _stats.value = _stats.value?.copy(lastMs = null, stalls = 0, phases = null)
        synchronized(marks) {
            marks.clear()
            this.originMs = originMs
            preloaded = false
        }
    }

    /** Records the first time [phase] is reached in the current start; later calls are ignored. */
    internal fun mark(phase: StartupPhase, atMs: Long = android.os.SystemClock.elapsedRealtime()) {
        synchronized(marks) { if (originMs != 0L && phase !in marks) marks[phase] = atMs }
    }

    /** The current start plays a source that was prepared in advance. */
    internal fun markPreloaded() {
        synchronized(marks) { preloaded = true }
    }

    /** "解析 0.05 · 列表 0.21 · …": time from the previous reached phase to each phase, then to playback ("播"). */
    private fun phaseText(endMs: Long): String? = synchronized(marks) {
        if (originMs == 0L) return null
        val parts = mutableListOf<String>()
        if (preloaded) parts += "预载"
        var prev = originMs
        for ((phase, at) in marks.entries.sortedBy { it.value }) {
            parts += String.format(java.util.Locale.US, "%s %.2f", phase.label, (at - prev).coerceAtLeast(0) / 1000.0)
            prev = at
        }
        parts += String.format(java.util.Locale.US, "起播 %.2f", (endMs - prev).coerceAtLeast(0) / 1000.0)
        parts.joinToString(" · ")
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
        val phases = phaseText(android.os.SystemClock.elapsedRealtime())
        _stats.value = StartupStats(ms, median, recent.size, _stats.value?.stalls ?: 0, phases)
        Log.i(TAG, "playing after ${ms}ms (median ${median}ms over ${recent.size}) [$phases]")
    }
}
