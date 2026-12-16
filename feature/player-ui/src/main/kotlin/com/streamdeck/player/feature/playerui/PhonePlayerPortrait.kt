@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.streamdeck.player.feature.playerui

import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import com.streamdeck.player.core.data.Program
import com.streamdeck.player.core.database.ChannelEntity
import com.streamdeck.player.core.database.ChannelListItem
import com.streamdeck.player.core.datastore.AspectMode
import com.streamdeck.player.core.datastore.SubtitleStyle
import com.streamdeck.player.core.designsystem.ChannelLogo
import com.streamdeck.player.core.designsystem.LogoSize
import com.streamdeck.player.core.designsystem.FocusSurface
import com.streamdeck.player.core.designsystem.OutlineTag
import com.streamdeck.player.core.designsystem.ProgramTime
import com.streamdeck.player.core.designsystem.SdProgress
import com.streamdeck.player.core.designsystem.SdTheme
import com.streamdeck.player.core.designsystem.formatClock
import com.streamdeck.player.core.designsystem.rememberNow
import com.streamdeck.player.core.player.PlaybackState
import com.streamdeck.player.core.designsystem.R as DR

/**
 * Portrait phone player (design 6): 16:9 video with its own controls, then channel info, the “正在播出” card,
 * round quick actions and a segmented list (today's programmes / same-group channels). Rotating or the
 * full-screen button switches to the immersive landscape player.
 */
@Suppress("LongParameterList")
@Composable
internal fun PhonePlayerPortrait(
    vm: PlayerViewModel,
    player: Player?,
    state: PlaybackState,
    channel: ChannelEntity?,
    program: OverlayProgram?,
    catchup: CatchupWindow?,
    favorite: Boolean,
    schedule: List<Program>,
    groupItems: List<ChannelListItem>,
    aspect: AspectMode,
    subtitleStyle: SubtitleStyle,
    controlsVisible: Boolean,
    hint: String?,
    gestures: Modifier,
    onBack: () -> Unit,
    castButton: @Composable () -> Unit,
    onOpenPanel: (Set<PanelSection>) -> Unit,
    onFullscreen: () -> Unit,
    modifier: Modifier = Modifier,
    onPip: (() -> Unit)? = null,
    source: com.streamdeck.player.core.player.SourceInfo? = null,
    feedback: GestureFeedback? = null,
    /** Drives the swipe / button transition into and out of full screen; null = static layout. */
    transition: FullscreenTransition? = null,
    /** Current drag-down distance (px): only the video follows the finger and shrinks; the page fades away. */
    minimizeDrag: () -> Float = { 0f },
    /** Receives the video's position so the mini window can take over exactly where it is. */
    geometry: VideoGeometry? = null,
    /** Opened from the mini window: the page fades in around the video. */
    fadeInPage: Boolean = false,
) {
    val p = SdTheme.palette
    val pageIntro = remember { androidx.compose.animation.core.Animatable(if (fadeInPage) 0f else 1f) }
    LaunchedEffect(Unit) { pageIntro.animateTo(1f, com.streamdeck.player.core.designsystem.SdMotion.spec()) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    // Each tab keeps its own scroll position, and only the list under the pinned header scrolls,
    // so peeking at the schedule never pushes the channel info / tabs off screen.
    val groupState = rememberLazyListState()
    val scheduleState = rememberLazyListState()
    val now by rememberNow()
    val liveIndex = schedule.indexOfFirst { it.isLive(now) }
    val currentIndex = groupItems.indexOfFirst { it.channel.id == channel?.id }
    LaunchedEffect(liveIndex >= 0) {
        if (liveIndex >= 0) runCatching { scheduleState.scrollToItem((liveIndex - 1).coerceAtLeast(0)) }
    }
    LaunchedEffect(currentIndex >= 0) {
        if (currentIndex >= 0) runCatching { groupState.scrollToItem((currentIndex - 1).coerceAtLeast(0)) }
    }

    // Measured for the full-screen transition: the video moves to the screen centre before the device rotates (and
    // settles back from it after leaving full screen), while the page around it fades to / from black.
    var rootHeight by remember { mutableFloatStateOf(0f) }
    var videoCentre by remember { mutableFloatStateOf(0f) }
    var videoHeight by remember { mutableFloatStateOf(0f) }
    val contentSlide = with(LocalDensity.current) { CONTENT_INTRO_SLIDE.toPx() }
    val pageBackground = p.background
    Column(
        modifier.fillMaxSize().onSizeChanged { rootHeight = it.height.toFloat(); geometry?.pageHeight = rootHeight }.drawBehind {
            val visible = transition?.portraitContentAlpha(videoHeight) ?: 1f
            drawRect(lerp(Color.Black, pageBackground, visible))
        },
    ) {
        // The black band behind the status bar always reserves its height (even while the bars are briefly hidden),
        // so the video never slides up under the clock and icons.
        Box(
            Modifier.fillMaxWidth()
                .drawBehind { drawRect(Color.Black.copy(alpha = 1f - minimizeProgress(minimizeDrag(), rootHeight))) }
                .windowInsetsPadding(WindowInsets.statusBarsIgnoringVisibility),
        ) {
            Box(
                Modifier.fillMaxWidth().aspectRatio(16f / 9f).then(gestures)
                    .onGloballyPositioned {
                        videoHeight = it.size.height.toFloat()
                        val at = it.positionInRoot()
                        videoCentre = at.y + videoHeight / 2f
                        geometry?.let { g -> g.left = at.x; g.top = at.y; g.width = it.size.width.toFloat() }
                    }
                    .graphicsLayer {
                        // Drag down: the video follows the finger and shrinks towards the right edge (YouTube).
                        // Read here (draw phase only), so dragging never recomposes or re-lays out the page.
                        val d = minimizeDrag()
                        if (d > 0f) {
                            transformOrigin = androidx.compose.ui.graphics.TransformOrigin(1f, 0f)
                            translationY = d
                            scaleX = minimizeScale(d, rootHeight)
                            scaleY = scaleX
                        }
                    }
                    .graphicsLayer { transition?.applyVideo(this, landscape = false, centreOffset = rootHeight / 2f - videoCentre) },
            ) {
                VideoSurface(player, aspect, subtitleStyle)
                val connecting = rememberConnecting(player)
                if (connecting) ConnectingPoster(channel, compact = true)
                VideoControls(
                    controlsVisible, catchup, onBack, castButton, { onOpenPanel(PanelSection.entries.toSet()) }, onFullscreen, vm::goLive, onPip,
                    source = source, onSwitchSource = vm.controller::nextSource,
                    onCaptions = { onOpenPanel(setOf(PanelSection.TEXT)) },
                    playing = rememberIsPlaying(player),
                    onTogglePause = vm.controller::togglePause,
                    canStartOver = program != null && catchup == null && vm.supportsCatchup,
                    onStartOver = vm::startOver,
                )
                StatusLayer(state, onRetry = vm.controller::retry, connecting = connecting)
                if (hint.isNullOrEmpty()) GestureFeedbackOverlay(feedback, compact = true) else CenterHint(hint)
            }
        }
        Column(
            Modifier.fillMaxWidth().weight(1f).graphicsLayer {
                val base = if (transition != null) transition.portraitContentAlpha(videoHeight) else 1f
                // Fades away while the video is dragged down, and in when the mini window grows back into the player.
                alpha = base * (1f - minimizeProgress(minimizeDrag(), rootHeight)) * pageIntro.value
                if (transition != null) translationY = (1f - transition.portraitContentIntro()) * contentSlide
            },
        ) {
            PortraitPage(vm, player, channel, program, catchup, favorite, schedule, groupItems, now, tab, { tab = it }, groupState, scheduleState, onOpenPanel)
        }
    }
}

/** Everything under the video: channel info, now card, quick actions, tabs and the scrolling list. */
@Suppress("LongParameterList")
@Composable
private fun ColumnScope.PortraitPage(
    vm: PlayerViewModel,
    player: Player?,
    channel: ChannelEntity?,
    program: OverlayProgram?,
    catchup: CatchupWindow?,
    favorite: Boolean,
    schedule: List<Program>,
    groupItems: List<ChannelListItem>,
    now: Long,
    tab: Int,
    onTab: (Int) -> Unit,
    groupState: LazyListState,
    scheduleState: LazyListState,
    onOpenPanel: (Set<PanelSection>) -> Unit,
) {
    InfoRow(channel, player, favorite, vm::toggleFavorite)
    program?.let { NowCard(it, now) }
    Segmented(tab, onTab)
    if (tab == TAB_GROUP) {
        LazyColumn(state = groupState, contentPadding = PaddingValues(bottom = 32.dp), modifier = Modifier.fillMaxWidth().weight(1f)) {
            if (groupItems.isEmpty()) item(key = "empty") { EmptyLine(stringResource(R.string.no_group_channels)) }
            items(groupItems, key = { "c_${it.channel.id}" }) { item ->
                GroupChannelRow(item, item.channel.id == channel?.id, now) { vm.playChannel(item.channel.id) }
            }
        }
    } else {
        LazyColumn(state = scheduleState, contentPadding = PaddingValues(bottom = 32.dp), modifier = Modifier.fillMaxWidth().weight(1f)) {
            if (schedule.isEmpty()) item(key = "empty") { EmptyLine(stringResource(R.string.no_schedule)) }
            items(schedule, key = { "p_${it.id}" }) { prog ->
                ScheduleRow(prog, now, vm.canCatchup(prog, now), catchup?.start == prog.start) { vm.playProgram(prog) }
            }
        }
    }
}

/** Same-group channels come first (default tab, index 0); the schedule is the second tab. */
private const val TAB_GROUP = 0

/** The page slides up by this much while it fades back in after leaving full screen. */
private val CONTENT_INTRO_SLIDE = 24.dp

@Composable
private fun VideoControls(
    visible: Boolean,
    catchup: CatchupWindow?,
    onBack: () -> Unit,
    castButton: @Composable () -> Unit,
    onSettings: () -> Unit,
    onFullscreen: () -> Unit,
    onGoLive: () -> Unit,
    onPip: (() -> Unit)?,
    source: com.streamdeck.player.core.player.SourceInfo? = null,
    onSwitchSource: () -> Unit = {},
    onCaptions: () -> Unit = {},
    playing: Boolean = false,
    onTogglePause: () -> Unit = {},
    canStartOver: Boolean = false,
    onStartOver: () -> Unit = {},
) {
    val p = SdTheme.palette
    Box(Modifier.fillMaxSize()) {
        AnimatedVisibility(visible, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(p.scrim, Color.Transparent, p.scrim)))) {
                Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    OverlayIcon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(DR.string.ds_back), onBack)
                    Box(Modifier.weight(1f))
                    SourceChip(source, onSwitchSource)
                    castButton()
                    onPip?.let { OverlayIcon(Icons.Default.PictureInPictureAlt, stringResource(R.string.picture_in_picture), it) }
                    OverlayIcon(Icons.Default.ClosedCaption, stringResource(R.string.subtitles), onCaptions)
                    OverlayIcon(Icons.Default.Settings, stringResource(R.string.player_settings), onSettings, glyph = SETTINGS_GLYPH)
                }
                // Centre: a large play / pause, with 回看 (start the current programme over) on its left.
                Row(
                    Modifier.align(Alignment.Center), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(CENTER_GAP),
                ) {
                    CenterButton(Icons.Default.Replay, stringResource(R.string.catchup_action), CENTER_SIDE, CENTER_SIDE_GLYPH, canStartOver, onStartOver)
                    CenterButton(
                        if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, stringResource(if (playing) R.string.pause else R.string.play),
                        CENTER_MAIN, CENTER_MAIN_GLYPH, true, onTogglePause,
                    )
                    // Keeps play / pause in the middle of the picture.
                    Box(Modifier.size(CENTER_SIDE))
                }
                OverlayIcon(Icons.Default.Fullscreen, stringResource(R.string.fullscreen), onFullscreen, Modifier.align(Alignment.BottomEnd))
            }
        }
        // Live is the normal state, so no LIVE badge; only a catch-up playback gets a badge and a way back to live.
        if (catchup != null) {
            Row(
                Modifier.align(Alignment.BottomStart).padding(12.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    stringResource(R.string.catchup_badge, formatClock(catchup.start)), color = p.onAccent, style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.background(p.accent, RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 2.dp),
                )
                FocusSurface(onClick = onGoLive, shape = RoundedCornerShape(6.dp), container = p.live, contentDescription = stringResource(R.string.go_live)) {
                    Text(stringResource(R.string.go_live), color = p.onLive, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp))
                }
            }
        }
    }
}

@Composable
private fun OverlayIcon(icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, glyph: Dp = OVERLAY_GLYPH) {
    val p = SdTheme.palette
    FocusSurface(onClick = onClick, modifier = modifier, shape = CircleShape, container = Color.Transparent, contentDescription = label) {
        Icon(icon, null, tint = p.onScrim, modifier = Modifier.padding((OVERLAY_BOX - glyph) / 2).size(glyph))
    }
}

/**
 * Top-bar icons match Material IconButton (48dp box, 24dp glyph) so they line up with CastButton.
 * The gear's artwork fills less of its canvas than the outlined icons, so it is drawn slightly larger.
 */
private val OVERLAY_BOX = 48.dp
private val OVERLAY_GLYPH = 24.dp
internal val SETTINGS_GLYPH = 26.dp

@Composable
private fun InfoRow(channel: ChannelEntity?, player: Player?, favorite: Boolean, onFavorite: () -> Unit) {
    val p = SdTheme.palette
    val c = channel ?: return
    val quality = rememberVideoLabel(player)
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        ChannelLogo(c.logoUrl, c.name, LogoSize.Header)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(
                c.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = p.textPrimary,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(listOfNotNull(c.number?.toString(), c.groupName.ifBlank { null }, quality).joinToString(" · "), color = p.textSecondary, style = MaterialTheme.typography.bodySmall, maxLines = 1)
        }
        FocusSurface(
            onClick = onFavorite, shape = RoundedCornerShape(12.dp), container = p.card,
            contentDescription = stringResource(if (favorite) R.string.unfavorite else R.string.favorite),
        ) {
            Icon(
                if (favorite) Icons.Default.Star else Icons.Outlined.StarOutline, null,
                tint = if (favorite) p.star else p.textSecondary, modifier = Modifier.padding(8.dp).size(20.dp),
            )
        }
    }
}

/** Compact now-playing strip: title + time left, a thin progress bar, then the time slot and what is next. */
@Composable
private fun NowCard(prog: OverlayProgram, now: Long) {
    val p = SdTheme.palette
    Column(
        Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp).fillMaxWidth()
            .background(p.card, RoundedCornerShape(12.dp)).border(1.dp, p.stroke, RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(6.dp).background(p.accent, CircleShape))
            Text(
                stringResource(R.string.on_air), color = p.accent, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(start = 6.dp),
            )
            Text(
                prog.title, color = p.textPrimary, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
            )
            ProgramTime.minutesLeft(prog.endMs, now)?.let {
                Text(stringResource(DR.string.ds_minutes_left, it), color = p.textSecondary, style = MaterialTheme.typography.labelSmall)
            }
        }
        SdProgress(ProgramTime.progress(prog.startMs, prog.endMs, now), Modifier.padding(top = 8.dp), height = 3.dp)
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${formatClock(prog.startMs)}–${formatClock(prog.endMs)}", color = p.textTertiary, style = MaterialTheme.typography.labelSmall)
            prog.nextTitle?.let { next ->
                val at = prog.nextStartMs?.let { stringResource(DR.string.ds_next_at, formatClock(it)) } ?: stringResource(R.string.next_label)
                Text(
                    "$at  $next", color = p.textSecondary, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.End, modifier = Modifier.weight(1f).padding(start = 12.dp),
                )
            }
        }
    }
}

/** Round button on the picture; greyed out (and inert) when [enabled] is false. */
@Composable
private fun CenterButton(icon: ImageVector, label: String, box: Dp, glyph: Dp, enabled: Boolean, onClick: () -> Unit) {
    val p = SdTheme.palette
    FocusSurface(
        onClick = onClick, enabled = enabled, shape = CircleShape, container = Color.Black.copy(alpha = 0.35f),
        modifier = Modifier.size(box), contentDescription = label,
    ) {
        Icon(icon, null, tint = if (enabled) p.onScrim else p.onScrim.copy(alpha = 0.35f), modifier = Modifier.align(Alignment.Center).size(glyph))
    }
}

private val CENTER_MAIN = 64.dp
private val CENTER_MAIN_GLYPH = 40.dp
private val CENTER_SIDE = 48.dp
private val CENTER_SIDE_GLYPH = 28.dp
private val CENTER_GAP = 28.dp

@Composable
private fun Segmented(selected: Int, onSelect: (Int) -> Unit) {
    val p = SdTheme.palette
    Row(Modifier.padding(horizontal = 16.dp).fillMaxWidth().background(p.card, RoundedCornerShape(12.dp)).padding(4.dp)) {
        listOf(R.string.tab_group, R.string.tab_schedule).forEachIndexed { i, res ->
            val label = stringResource(res)
            FocusSurface(
                onClick = { onSelect(i) }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(9.dp),
                container = if (i == selected) p.cardHigh else Color.Transparent, contentDescription = label,
            ) {
                Text(
                    label, color = if (i == selected) p.textPrimary else p.textSecondary,
                    fontWeight = if (i == selected) FontWeight.Bold else FontWeight.Normal,
                    style = MaterialTheme.typography.labelLarge, modifier = Modifier.align(Alignment.Center).padding(vertical = 8.dp),
                )
            }
        }
    }
    Box(Modifier.height(8.dp))
}

@Composable
private fun ScheduleRow(prog: Program, now: Long, catchupOk: Boolean, playingCatchup: Boolean, onClick: () -> Unit) {
    val p = SdTheme.palette
    val live = prog.isLive(now)
    val past = prog.isPast(now)
    val highlight = live || playingCatchup
    FocusSurface(
        onClick = onClick, enabled = live || catchupOk, modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(0.dp), container = Color.Transparent, contentDescription = "${formatClock(prog.start)} ${prog.title}",
    ) {
        Row(
            Modifier.fillMaxWidth()
                .background(if (highlight) Brush.horizontalGradient(listOf(p.accent.copy(alpha = 0.18f), Color.Transparent)) else Brush.horizontalGradient(listOf(Color.Transparent, Color.Transparent)))
                .padding(horizontal = 16.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(formatClock(prog.start), color = if (highlight) p.accent else p.textTertiary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(54.dp))
            Box(
                Modifier.size(12.dp).background(if (highlight) p.accent.copy(alpha = 0.3f) else Color.Transparent, CircleShape).padding(3.dp)
                    .background(if (highlight) p.accent else p.textTertiary, CircleShape),
            )
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(
                    prog.title, color = if (past && !highlight) p.textSecondary else p.textPrimary,
                    fontWeight = if (highlight) FontWeight.Bold else FontWeight.Normal, style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    if (live) stringResource(R.string.live_now) else durationText(prog.end - prog.start),
                    color = p.textTertiary, style = MaterialTheme.typography.bodySmall,
                )
            }
            if (catchupOk && !playingCatchup) OutlineTag(stringResource(R.string.catchup_action))
        }
    }
}

@Composable
private fun durationText(ms: Long): String {
    val minutes = (ms / 60_000L).toInt().coerceAtLeast(1)
    val h = minutes / 60
    val m = minutes % 60
    return when {
        h == 0 -> stringResource(R.string.duration_minutes, m)
        m == 0 -> stringResource(R.string.duration_hours, h)
        else -> stringResource(R.string.duration_h_m, h, m)
    }
}

@Composable
private fun GroupChannelRow(item: ChannelListItem, current: Boolean, now: Long, onClick: () -> Unit) {
    val p = SdTheme.palette
    val c = item.channel
    FocusSurface(
        onClick = onClick, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(0.dp),
        container = if (current) p.accent.copy(alpha = 0.12f) else Color.Transparent, contentDescription = c.name,
    ) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(c.number?.toString().orEmpty(), color = if (current) p.accent else p.textTertiary, style = MaterialTheme.typography.bodySmall, modifier = Modifier.width(36.dp))
            ChannelLogo(c.logoUrl, c.name, LogoSize.ListRow)
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(c.name, color = p.textPrimary, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    if (current) stringResource(R.string.now_watching) else item.nowTitle.orEmpty(),
                    color = if (current) p.accent else p.textSecondary, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                if (item.nowStart != null) SdProgress(ProgramTime.progress(item.nowStart, item.nowEnd, now), Modifier.padding(top = 6.dp, end = 16.dp), height = 2.dp)
            }
        }
    }
}

@Composable
private fun EmptyLine(text: String) {
    Text(text, color = SdTheme.palette.textTertiary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 20.dp, vertical = 24.dp))
}
