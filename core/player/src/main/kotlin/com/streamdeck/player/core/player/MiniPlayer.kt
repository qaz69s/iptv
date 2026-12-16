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
    )

    /** Set while the mini window grows back into the player, so the player screen opens without its own transition. */
    @Volatile
    var expanding: Boolean = false

    private val _info = MutableStateFlow<Info?>(null)
    val info: StateFlow<Info?> = _info.asStateFlow()

    fun minimize(info: Info) { _info.value = info }

    fun clear() {
        expanding = false
        _info.value = null
    }

    /** Leaves the mini bar; true when [channelId] is the minimised live channel, so its stream can be kept as is. */
    fun takeOver(channelId: Long): Boolean {
        expanding = false
        val i = _info.value
        _info.value = null
        return i?.channelId == channelId
    }
}
