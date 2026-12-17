package com.streamdeck.player.feature.playerui

import com.streamdeck.player.core.data.ChannelRepository
import com.streamdeck.player.core.data.LibraryRepository
import com.streamdeck.player.core.data.ParentalRepository
import com.streamdeck.player.core.data.StreamResolver
import com.streamdeck.player.core.datastore.SettingsRepository
import com.streamdeck.player.core.player.MiniPlayer
import com.streamdeck.player.core.player.PlayerController
import com.streamdeck.player.core.player.StreamRequest
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Previous / next channel from the floating mini window (system PiP style bottom row), while the player screen is
 * gone. Plays the neighbour on the shared [PlayerController] with the channel's remembered line, and keeps the mini
 * window's session (position, size) so only the picture changes.
 */
@Singleton
class MiniZapper @Inject constructor(
    private val mini: MiniPlayer,
    private val channels: ChannelRepository,
    private val resolver: StreamResolver,
    private val library: LibraryRepository,
    private val settingsRepo: SettingsRepository,
    private val parental: ParentalRepository,
    private val controller: PlayerController,
) {
    /** [forward] = next channel, otherwise the previous one. False when there is nothing to switch to. */
    suspend fun zap(forward: Boolean): Boolean {
        val info = mini.info.value ?: return false
        val current = channels.get(info.channelId) ?: return false
        val unlocked = parental.isUnlocked()
        val target = (if (forward) channels.next(current, unlocked) else channels.previous(current, unlocked)) ?: return false
        val stream = runCatching { resolver.resolve(target) }.getOrNull() ?: return false
        val pref = settingsRepo.preferredLine(target.playlistId, target.uniqueKey)
        val all = (listOf(stream.url) + stream.backupUrls).distinct()
        // Still the same mini session (not closed or expanded while resolving).
        if (mini.info.value?.session != info.session) return false
        mini.replaceChannel(target.id, target.name, null, target.logoUrl)
        controller.play(
            StreamRequest(
                url = stream.url, title = target.name, artworkUrl = target.logoUrl, userAgent = stream.userAgent,
                referrer = stream.referrer, headers = stream.headers, isLive = true, startPositionMs = 0,
                allowCleartext = stream.allowCleartext, backupUrls = all.drop(1), startIndex = SourceLines.pick(pref, all),
            ),
        )
        settingsRepo.setLastChannel(target.playlistId, target.uniqueKey)
        library.recordWatch(target)
        return true
    }
}
