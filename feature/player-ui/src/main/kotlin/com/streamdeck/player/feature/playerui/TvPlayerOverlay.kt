package com.streamdeck.player.feature.playerui

import com.streamdeck.player.core.designsystem.SdMotion
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.C
import androidx.media3.common.Player
import com.streamdeck.player.core.database.ChannelEntity
import com.streamdeck.player.core.player.SourceInfo
import com.streamdeck.player.core.database.ChannelGroupEntity
import com.streamdeck.player.core.database.ChannelListItem
import com.streamdeck.player.core.designsystem.ChannelLogo
import com.streamdeck.player.core.designsystem.FocusSurface
import com.streamdeck.player.core.designsystem.LiveBadge
import com.streamdeck.player.core.designsystem.OnVideo
import com.streamdeck.player.core.designsystem.ProgramTime
import com.streamdeck.player.core.designsystem.SdProgress
import com.streamdeck.player.core.designsystem.SdTheme
import com.streamdeck.player.core.designsystem.formatClock
import com.streamdeck.player.core.designsystem.rememberNow
import kotlinx.coroutines.delay
import com.streamdeck.player.core.designsystem.R as DR

/**
 * TV player overlay (design 5): zapping list of the current group on the left and the info bar with actions at
 * the bottom. Focus starts on play/pause; ◀▶▲▼ move between buttons and the list, OK activates, BACK closes.
 */
@Suppress("LongParameterList")
@Composable
fun BoxScope.TvPlayerOverlay(
    visible: Boolean,
    /** Info only (after a zap): no action buttons and no focus taken, so the remote keeps zapping. */
    passive: Boolean = false,
    channel: ChannelEntity?,
    titleOverride: String?,
    groupItems: List<ChannelListItem>,
    groups: List<ChannelGroupEntity>,
    browseGroup: Long?,
    onSelectGroup: (Long) -> Unit,
    program: OverlayProgram?,
    player: Player?,
    isFavorite: Boolean,
    catchup: CatchupWindow?,
    sleepLeftMs: Long?,
    canStartOver: Boolean,
    onPlayChannel: (Long) -> Unit,
    onTogglePause: () -> Unit,
    onStartOver: () -> Unit,
    onGoLive: () -> Unit,
    onOpenPanel: (Set<PanelSection>) -> Unit,
    onToggleFavorite: (() -> Unit)?,
    /** The channel drawer (zapping list) is shown only on ◀ / the red key; OK alone shows just the control bar. */
    showChannels: Boolean = true,
    /** Changes on every page jump requested by a held ▲▼ in the drawer; the sign is the direction. */
    pageJump: Int = 0,
    /** Current line of a channel with mirrors (null = only one line); [onSwitchSource] plays the next one. */
    source: SourceInfo? = null,
    onSwitchSource: () -> Unit = {},
) {
    // While fading out, keep the look it had when it was last visible: the passive (info-only) bar turns non-passive
    // at the moment it hides, and without this the buttons would flash up during the fade.
    val shownPassive = remember { mutableStateOf(passive) }.apply { if (visible) value = passive }.value
    AnimatedVisibility(visible, enter = fadeIn(SdMotion.enter(SdMotion.MEDIUM_MS)), exit = fadeOut(SdMotion.exit(SdMotion.SHORT_MS + 40)), modifier = Modifier.fillMaxSize()) {
        OnVideo {
            val p = SdTheme.palette
            val primaryFocus = remember { FocusRequester() }
            val channelFocus = remember { FocusRequester() }
            LaunchedEffect(showChannels, shownPassive, visible) {
                if (shownPassive || !visible) return@LaunchedEffect
                // Let the drawer compose and scroll to the playing channel before moving focus into it.
                if (showChannels) delay(DRAWER_FOCUS_DELAY_MS)
                runCatching { (if (showChannels) channelFocus else primaryFocus).requestFocus() }
                    .onFailure { runCatching { primaryFocus.requestFocus() } }
            }
            Box(
                Modifier.fillMaxSize()
                    .background(Brush.horizontalGradient(0f to p.scrim, 0.45f to Color.Transparent))
                    .background(Brush.verticalGradient(0.45f to Color.Transparent, 1f to p.scrim)),
            ) {
                if (titleOverride == null && channel != null) {
                    AnimatedVisibility(
                        showChannels, enter = fadeIn(SdMotion.enter(SdMotion.MEDIUM_MS)) + slideInHorizontally(SdMotion.enter(SdMotion.MEDIUM_MS)) { -it / 4 }, exit = fadeOut(SdMotion.exit(SdMotion.SHORT_MS + 40)) + slideOutHorizontally(SdMotion.exit(SdMotion.SHORT_MS + 40)) { -it / 4 },
                        // Full height inside the TV safe area: the info bar moves to the right of the drawer meanwhile.
                        modifier = Modifier.align(Alignment.TopStart).fillMaxHeight().padding(start = TvSafeHorizontal, top = TvSafeVertical, bottom = TvSafeVertical),
                    ) {
                        ZapList(channel, groupItems, groups, browseGroup, onSelectGroup, onPlayChannel, channelFocus, pageJump, Modifier.fillMaxHeight())
                    }
                }
                val drawerOpen = showChannels && titleOverride == null && channel != null
                val barStart by animateDpAsState(if (drawerOpen) TvSafeHorizontal + DRAWER_WIDTH + 24.dp else TvSafeHorizontal, SdMotion.spatialSnappy(), label = "barStart")
                InfoBar(
                    channel, titleOverride, program, player, isFavorite, catchup, sleepLeftMs, canStartOver, primaryFocus,
                    onTogglePause, onStartOver, onGoLive, onOpenPanel, onToggleFavorite, source, onSwitchSource, showActions = !drawerOpen && !shownPassive,
                    modifier = Modifier.align(Alignment.BottomStart).padding(start = barStart, end = TvSafeHorizontal, top = TvSafeVertical, bottom = TvSafeVertical),
                )
            }
        }
    }
}

@Suppress("LongParameterList")
@Composable
private fun ZapList(
    current: ChannelEntity?,
    items: List<ChannelListItem>,
    groups: List<ChannelGroupEntity>,
    browseGroup: Long?,
    onSelectGroup: (Long) -> Unit,
    onPlay: (Long) -> Unit,
    playingFocus: FocusRequester,
    pageJump: Int,
    modifier: Modifier,
) {
    val p = SdTheme.palette
    val tabs = rememberGroupTabs(groups)
    val selected = browseGroup ?: current?.groupId ?: PlayerViewModel.FAVORITES_GROUP
    val selectedName = tabs.firstOrNull { it.id == selected }?.name ?: current?.groupName.orEmpty()
    val state = rememberLazyListState()
    val index = items.indexOfFirst { it.channel.id == current?.id }
    LaunchedEffect(index) { state.reveal(index) }
    // Focus anchor: the playing channel when this group has it, else the first row (after ◀▶ switched the group).
    val anchor = if (index >= 0) index else 0
    var focusedIndex by remember { mutableIntStateOf(anchor) }
    var jumpTarget by remember { mutableIntStateOf(-1) }
    val jumpFocus = remember { FocusRequester() }
    val firstId = items.firstOrNull()?.channel?.id
    LaunchedEffect(selected, firstId) {
        // Another group's rows replaced the focused one: put focus on the new group's anchor row.
        if (firstId == null) return@LaunchedEffect
        state.scrollToItem((anchor - 1).coerceAtLeast(0))
        delay(DRAWER_FOCUS_DELAY_MS)
        runCatching { playingFocus.requestFocus() }
    }
    LaunchedEffect(pageJump) {
        if (pageJump == 0 || items.isEmpty()) return@LaunchedEffect
        val target = (focusedIndex + if (pageJump > 0) ZAP_PAGE else -ZAP_PAGE).coerceIn(0, items.lastIndex)
        jumpTarget = target
        state.scrollToItem((target - 1).coerceAtLeast(0))
        delay(PAGE_FOCUS_DELAY_MS)
        runCatching { jumpFocus.requestFocus() }
    }
    Column(modifier.width(DRAWER_WIDTH)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(selectedName, color = p.textPrimary, style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.group_info, items.size), color = p.textSecondary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 10.dp, bottom = 2.dp))
        }
        GroupTabsRow(tabs, selected, onSelectGroup, Modifier.padding(top = 8.dp))
        LazyColumn(state = state, modifier = Modifier.padding(top = 10.dp).weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            itemsIndexed(items, key = { _, it -> it.channel.id }) { i, item ->
                val c = item.channel
                val playing = c.id == current?.id
                FocusSurface(
                    onClick = { onPlay(c.id) },
                    modifier = Modifier.fillMaxWidth()
                        .then(if (i == anchor) Modifier.focusRequester(playingFocus) else Modifier)
                        .then(if (i == jumpTarget) Modifier.focusRequester(jumpFocus) else Modifier)
                        .onFocusChanged { if (it.isFocused || it.hasFocus) focusedIndex = i },
                    shape = RoundedCornerShape(10.dp),
                    container = if (playing) p.accent.copy(alpha = 0.22f) else Color.Transparent, focusFill = true,
                    contentDescription = listOfNotNull(c.number?.toString(), c.name, item.nowTitle).joinToString(", "),
                ) { focused ->
                    val secondary = if (focused) p.onFocusFill.copy(alpha = 0.65f) else p.textSecondary
                    val bar = p.accent
                    Row(
                        Modifier
                            .then(if (playing && !focused) Modifier.drawBehind { drawRect(bar, size = Size(3.dp.toPx(), size.height)) } else Modifier)
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(c.number?.toString().orEmpty(), color = secondary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(40.dp))
                        ChannelLogo(c.logoUrl, c.name, 34.dp)
                        Column(Modifier.padding(start = 12.dp)) {
                            Text(c.name, color = LocalContentColor.current, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                if (playing) stringResource(R.string.now_watching) else item.nowTitle.orEmpty(),
                                color = secondary, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Suppress("LongParameterList")
@Composable
private fun InfoBar(
    channel: ChannelEntity?,
    titleOverride: String?,
    program: OverlayProgram?,
    player: Player?,
    isFavorite: Boolean,
    catchup: CatchupWindow?,
    sleepLeftMs: Long?,
    canStartOver: Boolean,
    primaryFocus: FocusRequester,
    onTogglePause: () -> Unit,
    onStartOver: () -> Unit,
    onGoLive: () -> Unit,
    onOpenPanel: (Set<PanelSection>) -> Unit,
    onToggleFavorite: (() -> Unit)?,
    source: SourceInfo?,
    onSwitchSource: () -> Unit,
    /** False while the channel drawer is open: the bar is narrower then and only gives context. */
    showActions: Boolean,
    modifier: Modifier,
) {
    val p = SdTheme.palette
    val now by rememberNow(15_000L)
    val tags = rememberStreamTags(player)
    val playing = rememberIsPlaying(player)
    Column(modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            channel?.let { ChannelLogo(it.logoUrl, it.name, 56.dp) }
            Column(Modifier.weight(1f).padding(start = 16.dp)) {
                Text(
                    titleOverride ?: program?.title ?: channel?.name.orEmpty(), color = p.textPrimary, fontSize = 30.sp, fontWeight = FontWeight.ExtraBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                if (titleOverride == null && channel != null) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                        Text(listOfNotNull(channel.number?.toString(), channel.name).joinToString(" "), color = p.textSecondary, style = MaterialTheme.typography.bodyLarge)
                        if (catchup == null) {
                            LiveBadge(Modifier.padding(horizontal = 8.dp), small = true)
                        } else {
                            Text(stringResource(R.string.catchup_badge, formatClock(catchup.start)), color = p.accent, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 8.dp))
                        }
                        program?.category?.let { Text(it, color = p.textSecondary, style = MaterialTheme.typography.bodyLarge, maxLines = 1, modifier = Modifier.padding(end = 10.dp)) }
                        // What the stream really is: HDR / Dolby Vision / Dolby audio highlighted, then resolution,
                        // frame rate, codec, audio and the measured bitrate. Last on the line and in a slot of fixed
                        // height, so tags arriving a moment after the picture never move or resize anything else.
                        Row(Modifier.height(TAG_ROW_HEIGHT), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            tags.highlighted.forEach { StreamTag(it, highlighted = true, large = true) }
                            tags.plain.forEach { StreamTag(it, highlighted = false, large = true) }
                        }
                    }
                }
            }
            val nextProg = program
            nextProg?.nextTitle?.let { next ->
                Column(horizontalAlignment = Alignment.End, modifier = Modifier.padding(start = 16.dp)) {
                    Text(nextProg?.nextStartMs?.let { stringResource(R.string.next_at, formatClock(it)) } ?: stringResource(R.string.next_label), color = p.textSecondary, style = MaterialTheme.typography.bodyMedium)
                    Text(next, color = p.textPrimary, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        ProgressSection(program, player, now)
        sleepLeftMs?.let { Text(stringResource(R.string.sleep_remaining, formatDuration(it)), color = p.textSecondary, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 4.dp)) }
        if (showActions) {
            Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TvAction(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, stringResource(if (playing) R.string.pause else R.string.play), Modifier.focusRequester(primaryFocus), onTogglePause)
                when {
                    catchup != null -> TvAction(Icons.Default.LiveTv, stringResource(R.string.go_live), onClick = onGoLive)
                    canStartOver -> TvAction(Icons.AutoMirrored.Filled.Undo, stringResource(R.string.start_over), onClick = onStartOver)
                }
                // Channels with mirror URLs: the button shows the line playing (线路 1/3) and moves to the next one.
                source?.let { s -> TvAction(Icons.Default.SwapHoriz, stringResource(R.string.source_line, s.index + 1, s.count), onClick = onSwitchSource) }
                TvAction(Icons.Default.Subtitles, stringResource(R.string.subtitles)) { onOpenPanel(setOf(PanelSection.TEXT)) }
                TvAction(Icons.Default.GraphicEq, stringResource(R.string.audio_track)) { onOpenPanel(setOf(PanelSection.AUDIO, PanelSection.VIDEO)) }
                TvAction(Icons.Default.AspectRatio, stringResource(R.string.aspect)) { onOpenPanel(setOf(PanelSection.ASPECT)) }
                onToggleFavorite?.let { toggle ->
                    TvAction(if (isFavorite) Icons.Default.Star else Icons.Outlined.StarOutline, stringResource(if (isFavorite) R.string.unfavorite else R.string.favorite), onClick = toggle)
                }
            }
        }
    }
}

@Composable
private fun ProgressSection(program: OverlayProgram?, player: Player?, now: Long) {
    val p = SdTheme.palette
    val vod = player != null && !player.isCurrentMediaItemLive && player.isCurrentMediaItemSeekable && program == null
    if (vod && player != null) {
        val pos by produceState(player.currentPosition, player) {
            while (true) {
                value = player.currentPosition
                delay(1_000)
            }
        }
        val duration = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: return
        SdProgress(pos.toFloat() / duration, Modifier.padding(top = 18.dp), height = 4.dp)
        Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
            Text(formatDuration(pos), color = p.textSecondary, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            Text(formatDuration(duration), color = p.textSecondary, style = MaterialTheme.typography.bodySmall)
        }
        return
    }
    val prog = program ?: return
    SdProgress(ProgramTime.progress(prog.startMs, prog.endMs, now), Modifier.padding(top = 18.dp), height = 4.dp)
    Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        Text(formatClock(prog.startMs), color = p.textSecondary, style = MaterialTheme.typography.bodySmall)
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            ProgramTime.minutesLeft(prog.endMs, now)?.let { Text(stringResource(DR.string.ds_minutes_left, it), color = p.textSecondary, style = MaterialTheme.typography.bodySmall) }
        }
        Text(formatClock(prog.endMs), color = p.textSecondary, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun TvAction(icon: ImageVector, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    FocusSurface(onClick = onClick, modifier = modifier, shape = RoundedCornerShape(10.dp), container = SdTheme.palette.cardHigh, focusFill = true, contentDescription = label) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = LocalContentColor.current, modifier = Modifier.padding(end = 6.dp))
            Text(label, color = LocalContentColor.current, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
        }
    }
}

private const val DRAWER_FOCUS_DELAY_MS = 120L
private const val PAGE_FOCUS_DELAY_MS = 32L

/** Rows a held ▲▼ jumps in the zap list. */
private const val ZAP_PAGE = 8
private val DRAWER_WIDTH = 380.dp

/** Height of the stream-tag slot in the info bar: reserved even before the first tag is known. */
private val TAG_ROW_HEIGHT = 30.dp
