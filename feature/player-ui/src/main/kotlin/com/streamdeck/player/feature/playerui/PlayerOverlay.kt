package com.streamdeck.player.feature.playerui

import android.text.format.DateFormat
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.SliderDefaults
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import com.streamdeck.player.core.designsystem.ChannelLogo
import com.streamdeck.player.core.designsystem.FocusSurface
import com.streamdeck.player.core.designsystem.LogoSize
import com.streamdeck.player.core.designsystem.SdMotion
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.C
import androidx.media3.common.Player
import com.streamdeck.player.core.database.ChannelEntity
import com.streamdeck.player.core.player.PlaybackError
import com.streamdeck.player.core.player.PlaybackState
import com.streamdeck.player.core.player.SourceInfo
import kotlinx.coroutines.delay
import java.util.Date
import com.streamdeck.player.core.designsystem.R as DR

/** Extra overlay content supplied by later phases (EPG now/next, catch-up controls). */
data class OverlayProgram(
    val title: String,
    val startMs: Long,
    val endMs: Long,
    val nextTitle: String?,
    val nextStartMs: Long? = null,
    val category: String? = null,
)

@Composable
fun BoxScope.PlayerOverlay(
    visible: Boolean,
    tv: Boolean,
    channel: ChannelEntity?,
    player: Player?,
    sleepLeftMs: Long?,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    onInteraction: () -> Unit,
    castButton: @Composable () -> Unit,
    program: OverlayProgram? = null,
    titleOverride: String? = null,
    isFavorite: Boolean = false,
    onToggleFavorite: (() -> Unit)? = null,
    catchup: CatchupWindow? = null,
    onGoLive: () -> Unit = {},
    /** Live channels in full screen (tablet / phone landscape): channel list button and previous/next zapping. */
    onChannelList: (() -> Unit)? = null,
    /** Shrinks the player into a Picture-in-Picture window; null hides the button (TV, unsupported devices). */
    onPip: (() -> Unit)? = null,
    /** Active CDN mirror of the channel; null hides the “线路” chip. */
    source: SourceInfo? = null,
    onSwitchSource: () -> Unit = {},
    /** Opens the settings sheet on its 字幕 page; null hides the CC button. */
    onCaptions: (() -> Unit)? = null,
    /** Start the current programme over (回看); false greys the centre button out. */
    canStartOver: Boolean = false,
    onStartOver: () -> Unit = {},
) {
    // Top bar: back, channel identity, then the actions. Slides down a few dp as it fades in, up as it leaves.
    AnimatedVisibility(visible, enter = chromeEnterTop(), exit = chromeExitTop(), modifier = Modifier.align(Alignment.TopCenter)) {
        Row(
            Modifier.fillMaxWidth()
                .background(TopScrim)
                .padding(start = 8.dp, end = 12.dp, top = 8.dp, bottom = 28.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (!tv) ChromeIconButton(Icons.AutoMirrored.Filled.ArrowBack, stringResource(DR.string.ds_back), onBack)
            channel?.let {
                ChannelLogo(it.logoUrl, it.name, LogoSize.Header, modifier = Modifier.padding(horizontal = 6.dp))
            }
            Column(Modifier.weight(1f).padding(start = 4.dp)) {
                val title = titleOverride ?: channel?.name.orEmpty()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    channel?.number?.takeIf { titleOverride == null }?.let { n ->
                        Text(
                            n.toString(), color = Chrome.OnGlassMuted, style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.padding(end = 8.dp),
                        )
                    }
                    Text(
                        title, color = Chrome.OnGlass, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                val sub = sleepLeftMs?.let { stringResource(R.string.sleep_remaining, formatDuration(it)) }
                    ?: program?.title?.takeIf { catchup == null }
                sub?.let { Text(it, color = Chrome.OnGlassMuted, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            Clock(Modifier.padding(horizontal = 8.dp))
            SourceChip(source) { onSwitchSource(); onInteraction() }
            if (!tv && onToggleFavorite != null) {
                ChromeIconButton(
                    if (isFavorite) Icons.Default.Star else Icons.Default.StarBorder,
                    stringResource(if (isFavorite) R.string.unfavorite else R.string.favorite),
                    onToggleFavorite,
                    modifier = Modifier.popOnChange(isFavorite),
                    tint = if (isFavorite) FavoriteGold else Chrome.OnGlass,
                )
            }
            castButton()
            onPip?.let { ChromeIconButton(Icons.Default.PictureInPictureAlt, stringResource(R.string.picture_in_picture), it) }
            onChannelList?.let { ChromeIconButton(Icons.AutoMirrored.Filled.List, stringResource(R.string.channel_list), it) }
            onCaptions?.let { ChromeIconButton(Icons.Default.ClosedCaption, stringResource(R.string.subtitles), it) }
            if (!tv) ChromeIconButton(Icons.Default.Settings, stringResource(R.string.player_settings), onOpenSettings, glyph = SETTINGS_GLYPH)
        }
    }
    // Centre: the same play / pause cluster as the portrait player, so the two layouts feel like one player.
    if (!tv) {
        AnimatedVisibility(visible, enter = chromeEnterCenter(), exit = chromeExitCenter(), modifier = Modifier.align(Alignment.Center)) {
            CenterPlayControls(
                playing = rememberIsPlaying(player),
                onTogglePause = { player?.let { it.playWhenReady = !it.playWhenReady }; onInteraction() },
                canStartOver = canStartOver,
                onStartOver = { onStartOver(); onInteraction() },
                large = true,
            )
        }
    }
    AnimatedVisibility(visible, enter = chromeEnterBottom(), exit = chromeExitBottom(), modifier = Modifier.align(Alignment.BottomCenter)) {
        Column(
            Modifier.fillMaxWidth()
                .background(BottomScrim)
                .padding(start = 20.dp, end = 20.dp, top = 36.dp, bottom = 16.dp),
        ) {
            program?.let { ProgramBar(it) }
            catchup?.let { w -> CatchupBar(w, onGoLive) }
            player?.let { if (!it.isCurrentMediaItemLive && it.isCurrentMediaItemSeekable) VodControls(it, tv, onInteraction) }
        }
    }
}

/** Favourite star on the picture: warm gold that reads on any frame. */
internal val FavoriteGold = Color(0xFFFFC94A)

@Composable
private fun CatchupBar(w: CatchupWindow, onGoLive: () -> Unit) {
    val ctx = LocalContext.current
    val fmt = remember(ctx) { DateFormat.getTimeFormat(ctx) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(bottom = 8.dp)) {
        Text(
            stringResource(R.string.catchup_badge, fmt.format(Date(w.start))),
            color = Chrome.OnGlass, style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.glass().then(ChipPadding),
        )
        LiveButton(onGoLive)
    }
}

/** “回到直播” as a red pill with a live dot. */
@Composable
internal fun LiveButton(onGoLive: () -> Unit) {
    FocusSurface(
        onClick = onGoLive, shape = Chrome.Pill, container = LiveRed, contentDescription = stringResource(R.string.go_live),
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(6.dp).background(Color.White, CircleShape))
            Text(
                stringResource(R.string.go_live), color = Color.White, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 6.dp),
            )
        }
    }
}

private val LiveRed = Color(0xFFE5323F)

@Composable
private fun Clock(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val fmt = remember(ctx) { DateFormat.getTimeFormat(ctx) }
    // Minute resolution is all a clock shows: wake once a minute, on the minute, instead of every second.
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            value = System.currentTimeMillis()
            delay(MINUTE_MS - value % MINUTE_MS + 50)
        }
    }
    Text(fmt.format(Date(now)), color = Chrome.OnGlass, style = MaterialTheme.typography.titleSmall, modifier = modifier)
}

private const val MINUTE_MS = 60_000L

@Composable
private fun ProgramBar(p: OverlayProgram) {
    val ctx = LocalContext.current
    val fmt = remember(ctx) { DateFormat.getTimeFormat(ctx) }
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            value = System.currentTimeMillis()
            delay(15_000)
        }
    }
    val progress = if (p.endMs > p.startMs) ((now - p.startMs).toFloat() / (p.endMs - p.startMs)).coerceIn(0f, 1f) else 0f
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            p.title, color = Chrome.OnGlass, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
        Text(
            "${fmt.format(Date(p.startMs))} – ${fmt.format(Date(p.endMs))}", color = Chrome.OnGlassMuted,
            style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(start = 12.dp),
        )
    }
    ThinTrack({ progress }, Modifier.fillMaxWidth().padding(vertical = 8.dp))
    p.nextTitle?.let {
        Text(stringResource(R.string.next_program, it), color = Chrome.OnGlassMuted, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** 3 dp white-on-glass track for programme progress on the picture. */
@Composable
private fun ThinTrack(progress: () -> Float, modifier: Modifier) {
    Box(
        modifier.height(3.dp).clip(Chrome.Pill).background(Color.White.copy(alpha = 0.24f))
            .drawBehind { drawRect(Color.White, size = size.copy(width = size.width * progress().coerceIn(0f, 1f))) },
    )
}

@Composable
private fun VodControls(player: Player, tv: Boolean, onInteraction: () -> Unit) {
    // 4 updates a second: the thumb glides instead of hopping every half second.
    val pos by produceState(player.currentPosition, player) {
        while (true) {
            value = player.currentPosition
            delay(250)
        }
    }
    val duration = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: return
    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableFloatStateOf(0f) }
    val playing = rememberIsPlaying(player)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        // Phones have the big play / pause in the centre; TV keeps it here next to the time.
        if (tv) {
            IconButton(onClick = { player.playWhenReady = !player.playWhenReady; onInteraction() }) {
                Icon(
                    if (playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                    stringResource(if (playing) R.string.pause else R.string.play),
                    tint = Color.White,
                )
            }
        }
        Text(formatDuration(if (dragging) (dragValue * duration).toLong() else pos), color = Chrome.OnGlass, style = MaterialTheme.typography.labelLarge)
        Slider(
            value = if (dragging) dragValue else (pos.toFloat() / duration).coerceIn(0f, 1f),
            onValueChange = { dragging = true; dragValue = it; onInteraction() },
            onValueChangeFinished = { player.seekTo((dragValue * duration).toLong()); dragging = false },
            colors = SliderDefaults.colors(
                thumbColor = Color.White,
                activeTrackColor = Color.White,
                inactiveTrackColor = Color.White.copy(alpha = 0.24f),
            ),
            modifier = Modifier.weight(1f),
        )
        Text(formatDuration(duration), color = Chrome.OnGlassMuted, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
fun BoxScope.StatusLayer(state: PlaybackState, onRetry: () -> Unit, connecting: Boolean = false) {
    // A spinner only for a real stall: short rebuffers (switching views, zapping, a slow segment) stay quiet.
    var stalled by remember { mutableStateOf(false) }
    LaunchedEffect(state is PlaybackState.Buffering) {
        stalled = false
        if (state is PlaybackState.Buffering) { delay(SPINNER_DELAY_MS); stalled = true }
    }
    // Each status fades / scales in and out instead of popping, and the last one is kept while it leaves.
    val shown: PlaybackState? = when (state) {
        PlaybackState.Buffering -> state.takeIf { !connecting && stalled }
        is PlaybackState.Reconnecting, is PlaybackState.Error -> state
        else -> null
    }
    FadeSwap(shown, Modifier.align(Alignment.Center)) { s ->
        when (s) {
            PlaybackState.Buffering -> CircularProgressIndicator(color = Color.White, strokeWidth = 3.dp)
            is PlaybackState.Reconnecting -> Column(
                Modifier.glass(Chrome.Card).padding(horizontal = 20.dp, vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                CircularProgressIndicator(Modifier.size(28.dp), color = Color.White, strokeWidth = 2.5.dp)
                Text(
                    stringResource(R.string.reconnecting, s.attempt, s.maxAttempts),
                    color = Chrome.OnGlass, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 12.dp),
                )
            }
            is PlaybackState.Error -> Column(
                Modifier.padding(24.dp).glass(Chrome.Card, strong = true).padding(horizontal = 24.dp, vertical = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    stringResource(R.string.playback_error, s.error.message()), color = Chrome.OnGlass,
                    style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
                )
                FocusSurface(
                    onClick = onRetry, shape = Chrome.Pill, container = Color.White, modifier = Modifier.padding(top = 16.dp),
                    contentDescription = stringResource(DR.string.ds_retry),
                ) {
                    Text(
                        stringResource(DR.string.ds_retry), color = Color.Black, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                    )
                }
            }
            else -> Unit
        }
    }
}

/** Channel number being typed (remote / keypad), large and centred; fades in and out. */
@Composable
fun BoxScope.CenterHint(text: String?) {
    FadeSwap(text?.takeIf { it.isNotEmpty() }, Modifier.align(Alignment.Center)) { t ->
        Text(
            t, color = Chrome.OnGlass, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.glass(Chrome.Card, strong = true).padding(horizontal = 28.dp, vertical = 14.dp),
        )
    }
}

@Composable
fun PlaybackError.message(): String = when (this) {
    is PlaybackError.Http -> serverMessage?.let { stringResource(R.string.err_http_with_reason, code, it) }
        ?: stringResource(R.string.err_http, code)
    PlaybackError.Timeout -> stringResource(R.string.err_timeout)
    PlaybackError.Network -> stringResource(R.string.err_network)
    is PlaybackError.Decoder -> if (detail == "ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES") {
        stringResource(R.string.err_decoder_capability)
    } else {
        stringResource(R.string.err_decoder, detail.removePrefix("ERROR_CODE_"))
    }
    PlaybackError.CleartextBlocked -> stringResource(R.string.err_cleartext)
    PlaybackError.MeteredBlocked -> stringResource(R.string.err_metered)
    is PlaybackError.Other -> otherErrorRes(detail)?.let { stringResource(it) } ?: stringResource(R.string.err_other, detail.removePrefix("ERROR_CODE_"))
}

/** Localised text for Media3 error code names; null for free-text messages. */
private fun otherErrorRes(detail: String): Int? = when {
    detail == "ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED" || detail == "ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED" -> R.string.err_format_unsupported
    detail.startsWith("ERROR_CODE_PARSING_") -> R.string.err_format_malformed
    detail == "ERROR_CODE_IO_FILE_NOT_FOUND" -> R.string.err_not_found
    detail == "ERROR_CODE_IO_NO_PERMISSION" -> R.string.err_no_permission
    detail == "ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE" -> R.string.err_content_type
    detail.startsWith("ERROR_CODE_IO_") -> R.string.err_io
    detail.startsWith("ERROR_CODE_DRM_") -> R.string.err_drm
    detail.startsWith("ERROR_CODE_AUDIO_TRACK_") -> R.string.err_audio
    detail == "ERROR_CODE_TIMEOUT" -> R.string.err_timeout
    detail == "ERROR_CODE_BEHIND_LIVE_WINDOW" -> R.string.err_behind_live
    detail.startsWith("ERROR_CODE_") -> R.string.err_unknown
    else -> null
}

/** “线路 2/3” chip for channels with CDN mirrors; a tap switches to the next mirror. */
@Composable
internal fun SourceChip(source: SourceInfo?, onClick: () -> Unit) {
    if (source == null) return
    Text(
        stringResource(R.string.source_line, source.index + 1, source.count),
        color = Chrome.OnGlass, style = MaterialTheme.typography.labelMedium, maxLines = 1,
        modifier = Modifier
            .clip(Chrome.Pill)
            .glass()
            .clickable(onClickLabel = stringResource(R.string.switch_source), onClick = onClick)
            .then(ChipPadding),
    )
}

/**
 * True until this player has drawn its first picture (opening a channel), so the black wait shows the channel's logo
 * and "正在连接" instead. Zapping keeps the last frame, so only the very first picture counts.
 */
@Composable
fun rememberConnecting(player: androidx.media3.common.Player?): Boolean {
    var connecting by androidx.compose.runtime.remember(player) {
        androidx.compose.runtime.mutableStateOf(
            player != null && player.videoSize == androidx.media3.common.VideoSize.UNKNOWN &&
                player.playbackState != androidx.media3.common.Player.STATE_READY,
        )
    }
    androidx.compose.runtime.DisposableEffect(player) {
        val l = object : androidx.media3.common.Player.Listener {
            override fun onRenderedFirstFrame() { connecting = false }
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == androidx.media3.common.Player.STATE_READY) connecting = false
            }
        }
        player?.addListener(l)
        onDispose { player?.removeListener(l) }
    }
    return connecting
}

/** Logo, spinner and "正在连接…" over the black video while a channel opens; dissolves as the first picture lands. */
@Composable
fun BoxScope.ConnectingPoster(channel: ChannelEntity?, compact: Boolean = false, visible: Boolean = true) {
    AnimatedVisibility(
        visible,
        enter = fadeIn(SdMotion.enter()),
        // Slower than a usual exit: the first frame appears underneath and the poster dissolves into it.
        exit = fadeOut(SdMotion.exit(SdMotion.MEDIUM_MS)),
        modifier = Modifier.align(Alignment.Center),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            channel?.let { ChannelLogo(it.logoUrl, it.name, if (compact) LogoSize.Header else LogoSize.Hero) }
            Row(Modifier.padding(top = 12.dp).glass().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(14.dp), color = Color.White, strokeWidth = 2.dp)
                Text(
                    stringResource(R.string.connecting), color = Chrome.OnGlassMuted, style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }
    }
}

private const val SPINNER_DELAY_MS = 450L
