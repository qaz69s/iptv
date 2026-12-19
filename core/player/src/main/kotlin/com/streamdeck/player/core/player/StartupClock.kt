package com.streamdeck.player.core.player

import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Steps of a channel start, in the order they normally happen, each measured from the moment it was asked for. */
enum class StartupStage(val short: String) {
    /** Response headers of the first media request (playlist or stream). */
    HEADERS("头"),

    /** First byte of that response's body. */
    FIRST_BYTE("字"),

    /** The engine opened the stream (liberika: probe done, decoders chosen). */
    OPENED("开"),

    /** Video decoder created. */
    DECODER("解"),

    /** First video frame on screen. */
    FIRST_FRAME("帧"),
}

/**
 * Startup time of the last channel (request until it is actually playing, i.e. the spinner is gone), the median of
 * recent starts, how many times the current channel has stalled (rebuffered) since it started, the time of each
 * [StartupStage] of the last start, and the engine that played it.
 */
data class StartupStats(
    val lastMs: Long?,
    val medianMs: Long?,
    val count: Int,
    val stalls: Int = 0,
    val stages: Map<StartupStage, Long> = emptyMap(),
    val engine: String? = null,
)

/**
 * Measures how long a channel takes to show its first frame, from the moment it was asked for (the remote key press
 * when zapping), and how that time splits into [StartupStage]s. Logged under the `SDStartup` tag
 * (`adb logcat -s SDStartup`) and shown as a tag in the player's info bar.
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

    private val lock = Any()
    private var originMs = 0L
    private val stages = LinkedHashMap<StartupStage, Long>()
    private var engine: String? = null

    internal fun setAwaitingFrame(waiting: Boolean) {
        _awaitingFrame.value = waiting
    }

    /** A new channel is starting at [originMs] (elapsedRealtime): hide the last figure until this one is measured. */
    internal fun reset(originMs: Long = SystemClock.elapsedRealtime()) {
        synchronized(lock) {
            this.originMs = originMs
            stages.clear()
            engine = null
        }
        _stats.value = _stats.value?.copy(lastMs = null, stalls = 0, stages = emptyMap(), engine = null)
    }

    /** Records [stage] of the current start; only its first occurrence counts. Any thread. */
    internal fun mark(stage: StartupStage) {
        synchronized(lock) {
            if (originMs == 0L || stage in stages) return
            stages[stage] = SystemClock.elapsedRealtime() - originMs
        }
    }

    /** Names the engine playing the current start ("Exo", "liberika"). */
    internal fun engine(name: String) {
        synchronized(lock) { engine = name }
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
        val (steps, eng) = synchronized(lock) {
            originMs = 0L
            stages.toMap() to engine
        }
        _stats.value = StartupStats(ms, median, recent.size, _stats.value?.stalls ?: 0, steps, eng)
        val split = steps.entries.sortedBy { it.value }.joinToString(" ") { "${it.key.name.lowercase()}=${it.value}" }
        Log.i(TAG, "playing after ${ms}ms (median ${median}ms over ${recent.size}) engine=$eng $split")
    }
}
