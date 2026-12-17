package com.streamdeck.player.core.player

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The phone player shrunk into the mini bar (drag down / BACK on the portrait player). The shared [PlayerController]
 * keeps playing while the player screen is gone; reopening the same live channel takes the stream over without reloading.
 */
@Singleton
class MiniPlayer @Inject constructor() {
    /**
     * [fromX] / [fromY] / [fromWidth]: where the video was on screen (window pixels) when the player was shrunk, so the
     * mini window starts exactly there and glides to its corner. NaN = no position (BACK), it just appears.
     */
    data class Info(
        val channelId: Long,
        val title: String,
        val subtitle: String?,
        val logoUrl: String?,
        val fromX: Float = Float.NaN,
        val fromY: Float = Float.NaN,
        val fromWidth: Float = Float.NaN,
        /** One per minimise: switching channel from the window keeps it, so the window stays where it is. */
        val session: Long = System.nanoTime(),
    )

    /**
     * What the floating window shows: [info] while minimised; [handoff] for the window that just grew back into the
     * player — it stays drawn on top (with the last picture) until the player screen's own video view has the stream,
     * so there is never a moment with no video view. One flow, so the two never disagree for a frame.
     */
    data class Window(val info: Info? = null, val handoff: Info? = null) {
        val shown: Info? get() = info ?: handoff
    }

    /** Set while the mini window grows back into the player, so the player screen opens without its own transition. */
    @Volatile
    var expanding: Boolean = false

    private val _window = MutableStateFlow(Window())
    val window: StateFlow<Window> = _window.asStateFlow()

    private val _info = MutableStateFlow<Info?>(null)
    val info: StateFlow<Info?> = _info.asStateFlow()

    private fun set(info: Info?, handoff: Info?) {
        _info.value = info
        _window.value = Window(info, handoff)
    }

    fun minimize(info: Info) = set(info, null)

    /** Previous / next from the mini window: same window session, another channel. */
    fun replaceChannel(channelId: Long, title: String, subtitle: String?, logoUrl: String?) {
        val i = _info.value ?: return
        set(i.copy(channelId = channelId, title = title, subtitle = subtitle, logoUrl = logoUrl), _window.value.handoff)
    }

    /** The player screen opens: the window leaves, but if it is growing into the player it lingers as the handoff. */
    fun open() {
        val h = if (expanding) _info.value else null
        expanding = false
        set(null, h)
    }

    fun endHandoff() {
        if (_window.value.handoff != null) set(_info.value, null)
    }

    fun clear() {
        expanding = false
        set(null, null)
    }

    /** Leaves the mini bar; true when [channelId] is the minimised live channel, so its stream can be kept as is. */
    fun takeOver(channelId: Long): Boolean {
        expanding = false
        val i = _info.value
        set(null, null)
        return i?.channelId == channelId
    }
}
