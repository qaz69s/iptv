package com.streamdeck.player.feature.playerui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.media3.common.Player
import com.streamdeck.player.core.datastore.AspectMode
import com.streamdeck.player.core.datastore.SubtitleStyle

/**
 * YouTube style: one video view for the whole app. The player page (portrait or full screen) and the floating mini
 * window don't each own a view any more; the single view is *moved* to whichever of them is showing, so the player is
 * never handed from one surface to another (which is what left the picture black).
 */
class SharedVideoHost {
    /** True while a player page is the current screen: the page shows the video, otherwise the mini window does. */
    var pageShown by mutableStateOf(false)

    internal val content = movableContentOf { player: Player?, aspect: AspectMode, style: SubtitleStyle, modifier: Modifier ->
        VideoSurface(player, aspect, style, modifier)
    }
}

/** Provided by the phone shell; null (TV) falls back to a view per screen. */
val LocalSharedVideo = staticCompositionLocalOf<SharedVideoHost?> { null }

/** The app's video, shown here when this place ([page] = player page, else mini window) is the one on screen. */
@Composable
fun SharedVideo(page: Boolean, player: Player?, aspect: AspectMode, style: SubtitleStyle, modifier: Modifier = Modifier) {
    val host = LocalSharedVideo.current
    if (host == null) {
        VideoSurface(player, aspect, style, modifier)
        return
    }
    if (host.pageShown == page) {
        host.content(player, aspect, style, modifier)
        // The growing mini window waits for the page to have the video before it lets go.
        if (page) LaunchedEffect(Unit) { withFrameNanos { }; FrameHandoff.fireAttach() }
    } else {
        Box(modifier.fillMaxSize().background(Color.Black))
    }
}
