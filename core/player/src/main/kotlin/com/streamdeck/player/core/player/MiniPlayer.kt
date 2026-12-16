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
    /** [dropX] / [dropY]: where the finger let go, as fractions of the screen; the mini window appears there. */
    data class Info(
        val channelId: Long,
        val title: String,
        val subtitle: String?,
        val logoUrl: String?,
        val dropX: Float = 1f,
        val dropY: Float = 1f,
    )

    private val _info = MutableStateFlow<Info?>(null)
    val info: StateFlow<Info?> = _info.asStateFlow()

    fun minimize(info: Info) { _info.value = info }

    fun clear() { _info.value = null }

    /** Leaves the mini bar; true when [channelId] is the minimised live channel, so its stream can be kept as is. */
    fun takeOver(channelId: Long): Boolean {
        val i = _info.value
        _info.value = null
        return i?.channelId == channelId
    }
}
