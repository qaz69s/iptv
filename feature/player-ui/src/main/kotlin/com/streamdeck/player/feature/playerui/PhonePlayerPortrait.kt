@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.streamdeck.player.feature.playerui

import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import com.streamdeck.player.core.designsystem.SdMotion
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
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.TextButton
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import com.streamdeck.player.core.data.EpgStatus
import com.streamdeck.player.core.data.Program
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
    feedback: GestureFeedbackHost? = null,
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
    LaunchedEffect(Unit) { pageIntro.animateTo(1f, SdMotion.enter(SdMotion.MEDIUM_MS)) }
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
        // The page background leaves a hole where the video is: the one shared video view sits under the page.
        modifier.fillMaxSize().onSizeChanged { rootHeight = it.height.toFloat(); geometry?.pageHeight = rootHeight }.backgroundAroundVideo {
            val visible = transition?.portraitContentAlpha(videoHeight) ?: 1f
            drawRect(lerp(Color.Black, pageBackground, visible))
        },
    ) {
        // The black band behind the status bar always reserves its height (even while the bars are briefly hidden),
        // so the video never slides up under the clock and icons.
        Box(
            Modifier.fillMaxWidth()
                .backgroundAroundVideo { drawRect(Color.Black.copy(alpha = 1f - minimizeProgress(minimizeDrag(), rootHeight))) }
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
                // Transparent: the shared video view is laid out here (following the drag / transition transforms).
                VideoSlot(page = true, player, aspect, subtitleStyle)
                AiLiveCaptions(vm, compact = true)
                val connecting = rememberConnecting(player)
                ConnectingPoster(channel, compact = true, visible = connecting)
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
                if (hint.isNullOrEmpty() && feedback != null) GestureFeedbackOverlay(feedback, compact = true)
                CenterHint(hint)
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
    // The two lists cross-fade (each keeps its own scroll position) instead of swapping in one frame.
    Crossfade(
        targetState = tab,
        animationSpec = SdMotion.spec(SdMotion.SHORT_MS + 40),
        modifier = Modifier.fillMaxWidth().weight(1f),
        label = "portraitTab",
    ) { shown ->
        if (shown == TAB_GROUP) {
            LazyColumn(state = groupState, contentPadding = PaddingValues(top = 4.dp, bottom = 32.dp), modifier = Modifier.fillMaxSize()) {
                if (groupItems.isEmpty()) item(key = "empty") { EmptyLine(stringResource(R.string.no_group_channels)) }
                items(groupItems, key = { "c_${it.channel.id}" }) { item ->
                    GroupChannelRow(item, item.channel.id == channel?.id, now) { vm.playChannel(item.channel.id) }
                }
            }
        } else {
            LazyColumn(state = scheduleState, contentPadding = PaddingValues(top = 4.dp, bottom = 32.dp), modifier = Modifier.fillMaxSize()) {
                if (schedule.isEmpty()) item(key = "empty") { EmptySchedule(vm) }
                itemsIndexed(schedule, key = { _, p -> "p_${p.id}" }) { i, prog ->
                    ScheduleRow(
                        prog, now, vm.canCatchup(prog, now), catchup?.start == prog.start,
                        first = i == 0, last = i == schedule.lastIndex,
                    ) { vm.playProgram(prog) }
                }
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
    Box(Modifier.fillMaxSize()) {
        // The scrim fades as one layer; the three groups on it each move a little towards their own edge.
        AnimatedVisibility(visible, enter = fadeIn(SdMotion.enter(SdMotion.SHORT_MS + 60)), exit = fadeOut(SdMotion.exit()), modifier = Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().background(PictureScrim))
        }
        AnimatedVisibility(visible, enter = chromeEnterTop(), exit = chromeExitTop(), modifier = Modifier.align(Alignment.TopCenter)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                ChromeIconButton(Icons.AutoMirrored.Filled.ArrowBack, stringResource(DR.string.ds_back), onBack)
                Box(Modifier.weight(1f))
                SourceChip(source, onSwitchSource)
                castButton()
                onPip?.let { ChromeIconButton(Icons.Default.PictureInPictureAlt, stringResource(R.string.picture_in_picture), it) }
                ChromeIconButton(Icons.Default.ClosedCaption, stringResource(R.string.subtitles), onCaptions)
                ChromeIconButton(Icons.Default.Settings, stringResource(R.string.player_settings), onSettings, glyph = SETTINGS_GLYPH)
            }
        }
        AnimatedVisibility(visible, enter = chromeEnterCenter(), exit = chromeExitCenter(), modifier = Modifier.align(Alignment.Center)) {
            CenterPlayControls(playing, onTogglePause, canStartOver, onStartOver)
        }
        AnimatedVisibility(visible, enter = chromeEnterBottom(), exit = chromeExitBottom(), modifier = Modifier.align(Alignment.BottomEnd)) {
            ChromeIconButton(Icons.Default.Fullscreen, stringResource(R.string.fullscreen), onFullscreen)
        }
        // Live is the normal state, so no LIVE badge; only a catch-up playback gets a badge and a way back to live.
        AnimatedVisibility(
            catchup != null, enter = fadeIn(SdMotion.enter()), exit = fadeOut(SdMotion.exit()),
            modifier = Modifier.align(Alignment.BottomStart).padding(12.dp),
        ) {
            val start = remember { arrayOf(0L) }
            catchup?.let { start[0] = it.start }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(R.string.catchup_badge, formatClock(start[0])), color = Chrome.OnGlass, style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.glass().padding(horizontal = 10.dp, vertical = 4.dp),
                )
                LiveButton(onGoLive)
            }
        }
    }
}

/** The gear's artwork fills less of its canvas than the outlined icons, so it is drawn slightly larger. */
internal val SETTINGS_GLYPH = 26.dp

@Composable
private fun InfoRow(channel: ChannelEntity?, player: Player?, favorite: Boolean, onFavorite: () -> Unit) {
    val p = SdTheme.palette
    val c = channel ?: return
    val tags = rememberStreamTags(player)
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 14.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        ChannelLogo(c.logoUrl, c.name, LogoSize.Header)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(
                c.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = p.textPrimary,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            val meta = listOfNotNull(c.number?.toString(), c.groupName.ifBlank { null }).joinToString(" · ")
            if (meta.isNotEmpty()) {
                Text(meta, color = p.textSecondary, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
            }
            // What the stream really is, from the playing tracks: HDR / Dolby first (highlighted), then resolution,
            // frame rate, codec, audio, the measured bitrate and the start time. The row's height is reserved from the
            // start, so tags fading in a moment after the picture never push anything below them.
            var detail by rememberSaveable { mutableStateOf(false) }
            StreamTagRow(
                tags, Modifier.padding(top = 6.dp).height(PHONE_TAG_ROW_HEIGHT).horizontalScroll(rememberScrollState()),
                onStartup = { detail = !detail },
            )
            AnimatedVisibility(detail && tags.startupDetail != null, enter = fadeIn(SdMotion.enter()) + expandVertically(SdMotion.spatialSnappy()), exit = fadeOut(SdMotion.exit()) + shrinkVertically(SdMotion.exit())) {
                Text(
                    tags.startupDetail.orEmpty(), color = p.textTertiary, style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    maxLines = 2, modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
        FocusSurface(
            onClick = onFavorite, shape = CircleShape, container = if (favorite) p.star.copy(alpha = 0.14f) else p.card,
            border = if (favorite) null else p.stroke, modifier = Modifier.size(40.dp).popOnChange(favorite),
            contentDescription = stringResource(if (favorite) R.string.unfavorite else R.string.favorite),
        ) {
            Icon(
                if (favorite) Icons.Default.Star else Icons.Outlined.StarOutline, null,
                tint = if (favorite) p.star else p.textSecondary, modifier = Modifier.align(Alignment.Center).size(22.dp),
            )
        }
    }
}

internal val PHONE_TAG_ROW_HEIGHT = 22.dp

/**
 * The stream's tags in one line: HDR / Dolby first, then the plain facts, then the start time. The line fades in as a
 * whole once anything is known, and each tag's figures use tabular digits so a changing bitrate never jiggles its row.
 */
@Composable
internal fun StreamTagRow(tags: StreamTags, modifier: Modifier = Modifier, large: Boolean = false, onStartup: (() -> Unit)? = null) {
    val alpha by animateFloatAsState(if (tags.isEmpty) 0f else 1f, SdMotion.spec(SdMotion.LONG_MS), label = "tagsAlpha")
    Row(
        modifier.graphicsLayer { this.alpha = alpha },
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        tags.highlighted.forEach { StreamTag(it, highlighted = true, large = large) }
        tags.plain.forEach { StreamTag(it, highlighted = false, large = large) }
        tags.startup?.let { StartupTag(it, tags.startupLevel, large, onStartup) }
    }
}

/** The start time as a quiet chip: a dot (green fast, amber fair, red slow) and the seconds. Tap for the breakdown. */
@Composable
private fun StartupTag(text: String, level: Int, large: Boolean, onClick: (() -> Unit)?) {
    val p = SdTheme.palette
    val dot = when (level) {
        0 -> Color(0xFF3DBE7A)
        1 -> Color(0xFFE0A33A)
        else -> Color(0xFFE0574F)
    }
    val shape = RoundedCornerShape(if (large) 6.dp else 5.dp)
    Row(
        Modifier.clip(shape).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .border(1.dp, p.stroke, shape).padding(horizontal = if (large) 8.dp else 6.dp, vertical = if (large) 3.dp else 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(if (large) 7.dp else 6.dp).background(dot, CircleShape))
        Text(
            text, color = p.textSecondary, fontWeight = FontWeight.SemiBold, maxLines = 1,
            style = (if (large) MaterialTheme.typography.labelLarge else MaterialTheme.typography.labelSmall).copy(fontFeatureSettings = "tnum"),
            modifier = Modifier.padding(start = 5.dp),
        )
    }
}

/** One stream fact as a small tag; HDR / Dolby get a gold fill so they read as the premium bits they are. */
@Composable
internal fun StreamTag(text: String, highlighted: Boolean, large: Boolean = false) {
    val p = SdTheme.palette
    val shape = RoundedCornerShape(if (large) 6.dp else 5.dp)
    Text(
        text,
        color = if (highlighted) Color(0xFF1A1300) else p.textSecondary,
        style = (if (large) MaterialTheme.typography.labelLarge else MaterialTheme.typography.labelSmall).copy(fontFeatureSettings = "tnum"),
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        modifier = Modifier
            .then(if (highlighted) Modifier.background(Color(0xFFE8C46A), shape) else Modifier.border(1.dp, p.stroke, shape))
            .padding(horizontal = if (large) 8.dp else 6.dp, vertical = if (large) 3.dp else 2.dp),
    )
}

/** Compact now-playing card: a breathing live dot, title and time left, an accent progress bar, then the slot and what is next. */
@Composable
private fun NowCard(prog: OverlayProgram, now: Long) {
    val p = SdTheme.palette
    val shape = RoundedCornerShape(16.dp)
    Column(
        Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp).fillMaxWidth()
            .background(Brush.horizontalGradient(listOf(p.accent.copy(alpha = if (p.isDark) 0.10f else 0.07f), p.card)), shape)
            .border(1.dp, p.stroke, shape).padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            LiveDot(p.accent)
            Text(
                stringResource(R.string.on_air), color = p.accent, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(start = 8.dp),
            )
            Text(
                prog.title, color = p.textPrimary, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
            )
            ProgramTime.minutesLeft(prog.endMs, now)?.let {
                Text(stringResource(DR.string.ds_minutes_left, it), color = p.textSecondary, style = MaterialTheme.typography.labelSmall)
            }
        }
        // The bar eases to each new minute instead of jumping.
        val progress by animateFloatAsState(ProgramTime.progress(prog.startMs, prog.endMs, now), SdMotion.spec(SdMotion.LONG_MS), label = "nowProgress")
        SdProgress(progress, Modifier.padding(top = 10.dp), height = 3.dp)
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${formatClock(prog.startMs)} – ${formatClock(prog.endMs)}", color = p.textTertiary, style = MaterialTheme.typography.labelSmall)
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

/** A dot with a soft halo that slowly breathes: “live” without a word. Drawn on the GPU only. */
@Composable
private fun LiveDot(color: Color) {
    val t = rememberInfiniteTransition(label = "liveDot")
    val halo by t.animateFloat(0f, 1f, infiniteRepeatable(tween(1_600, easing = LinearEasing)), label = "halo")
    Box(
        Modifier.size(14.dp).drawBehind {
            val r = size.minDimension / 2f
            drawCircle(color.copy(alpha = 0.35f * (1f - halo)), radius = r * (0.45f + 0.55f * halo))
            drawCircle(color, radius = r * 0.42f)
        },
    )
}

/** Two-segment switch with a pill that slides (spring) under the selected label. */
@Composable
private fun Segmented(selected: Int, onSelect: (Int) -> Unit) {
    val p = SdTheme.palette
    val labels = listOf(stringResource(R.string.tab_group), stringResource(R.string.tab_schedule))
    val indicator by animateFloatAsState(selected.toFloat(), SdMotion.spatialSnappy(), label = "segment")
    val outer = RoundedCornerShape(14.dp)
    val inner = RoundedCornerShape(10.dp)
    Box(
        Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 6.dp).fillMaxWidth()
            .background(p.card, outer).border(1.dp, p.stroke, outer).padding(4.dp),
    ) {
        // The pill: one layer, moved in the draw phase while the spring runs (no recomposition per frame).
        Box(
            Modifier.matchParentSize().drawBehind {
                val w = size.width / labels.size
                drawRoundRect(
                    color = p.cardHigh,
                    topLeft = Offset(w * indicator, 0f),
                    size = Size(w, size.height),
                    cornerRadius = CornerRadius(10.dp.toPx()),
                )
            },
        )
        Row(Modifier.fillMaxWidth()) {
            labels.forEachIndexed { i, label ->
                val on = i == selected
                val color by animateColorAsState(if (on) p.textPrimary else p.textSecondary, SdMotion.effects(), label = "segmentText")
                FocusSurface(
                    onClick = { onSelect(i) }, modifier = Modifier.weight(1f), shape = inner,
                    container = Color.Transparent, contentDescription = label,
                ) {
                    Text(
                        label, color = color, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                        style = MaterialTheme.typography.labelLarge, modifier = Modifier.align(Alignment.Center).padding(vertical = 9.dp),
                    )
                }
            }
        }
    }
}

/**
 * One programme on a timeline: time, a node on a vertical rail (filled and haloed for what is on now), title and
 * length. Past programmes are quieter; ones that can be replayed carry a 回看 tag.
 */
@Composable
private fun ScheduleRow(
    prog: Program,
    now: Long,
    catchupOk: Boolean,
    playingCatchup: Boolean,
    first: Boolean,
    last: Boolean,
    onClick: () -> Unit,
) {
    val p = SdTheme.palette
    val live = prog.isLive(now)
    val past = prog.isPast(now)
    val highlight = live || playingCatchup
    val rail = p.stroke
    val node = if (highlight) {
        p.accent
    } else if (past) {
        p.textTertiary
    } else {
        p.textSecondary
    }
    FocusSurface(
        onClick = onClick, enabled = live || catchupOk, modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(0.dp), container = if (highlight) p.accent.copy(alpha = 0.08f) else Color.Transparent,
        contentDescription = "${formatClock(prog.start)} ${prog.title}",
    ) {
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                formatClock(prog.start), color = if (highlight) p.accent else p.textTertiary,
                style = MaterialTheme.typography.bodyMedium, fontWeight = if (highlight) FontWeight.SemiBold else FontWeight.Normal,
                modifier = Modifier.width(50.dp),
            )
            // Rail + node, drawn in one pass.
            Box(
                Modifier.width(16.dp).fillMaxHeight().drawBehind {
                    val cx = size.width / 2f
                    val cy = size.height / 2f
                    val stroke = 1.5.dp.toPx()
                    if (!first) drawLine(rail, Offset(cx, 0f), Offset(cx, cy), stroke)
                    if (!last) drawLine(rail, Offset(cx, cy), Offset(cx, size.height), stroke)
                    if (highlight) drawCircle(node.copy(alpha = 0.25f), 7.dp.toPx(), Offset(cx, cy))
                    drawCircle(if (highlight) node else p.background, 4.dp.toPx(), Offset(cx, cy))
                    if (!highlight) drawCircle(node, 4.dp.toPx(), Offset(cx, cy), style = androidx.compose.ui.graphics.drawscope.Stroke(stroke))
                },
            )
            Column(Modifier.weight(1f).padding(start = 12.dp, top = 10.dp, bottom = 10.dp)) {
                Text(
                    prog.title, color = if (past && !highlight) p.textSecondary else p.textPrimary,
                    fontWeight = if (highlight) FontWeight.Bold else FontWeight.Normal, style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    if (live) stringResource(R.string.live_now) else durationText(prog.end - prog.start),
                    color = if (live) p.accent else p.textTertiary, style = MaterialTheme.typography.bodySmall,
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
        onClick = onClick, modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp), shape = RoundedCornerShape(12.dp),
        container = if (current) p.accent.copy(alpha = 0.10f) else Color.Transparent, contentDescription = c.name,
    ) {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                c.number?.toString().orEmpty(), color = if (current) p.accent else p.textTertiary, style = MaterialTheme.typography.labelMedium,
                textAlign = TextAlign.Center, modifier = Modifier.width(32.dp),
            )
            ChannelLogo(c.logoUrl, c.name, LogoSize.ListRow)
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(
                    c.name, color = p.textPrimary, style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (current) FontWeight.Bold else FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (current) EqualizerBars(p.accent, Modifier.padding(end = 6.dp))
                    Text(
                        if (current) stringResource(R.string.now_watching) else item.nowTitle.orEmpty(),
                        color = if (current) p.accent else p.textSecondary, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                if (item.nowStart != null) SdProgress(ProgramTime.progress(item.nowStart, item.nowEnd, now), Modifier.padding(top = 6.dp, end = 12.dp), height = 2.dp)
            }
        }
    }
}

/** Three little bars bouncing out of phase: marks the channel that is playing. Draw phase only. */
@Composable
private fun EqualizerBars(color: Color, modifier: Modifier = Modifier) {
    val t = rememberInfiniteTransition(label = "eq")
    val phase by t.animateFloat(0f, 1f, infiniteRepeatable(tween(900, easing = LinearEasing)), label = "eqPhase")
    Box(
        modifier.size(width = 11.dp, height = 10.dp).drawBehind {
            val bw = size.width / 5f
            for (i in 0 until 3) {
                val wave = 0.5f + 0.5f * kotlin.math.sin((phase + i * 0.33f) * 2f * Math.PI.toFloat())
                val h = size.height * (0.3f + 0.7f * wave)
                drawRoundRect(color, Offset(i * bw * 2f, size.height - h), Size(bw, h), CornerRadius(bw / 2f))
            }
        },
    )
}

/** Empty schedule: says why (no guide URL, guide not downloaded, channel not in the guide…) and offers a refresh. */
@Composable
private fun EmptySchedule(vm: PlayerViewModel) {
    val status by vm.epgStatus.collectAsStateWithLifecycle()
    val refresh by vm.epgRefresh.collectAsStateWithLifecycle()
    val p = SdTheme.palette
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 20.dp)) {
        when (val r = refresh) {
            is EpgRefresh.Running -> {
                LinearProgressIndicator(Modifier.fillMaxWidth(), color = p.accent, trackColor = p.track)
                Text(
                    stringResource(R.string.epg_fix_running, r.count), color = p.textSecondary,
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp),
                )
                return@Column
            }
            is EpgRefresh.Failed -> Text(stringResource(
                R.string.epg_fix_failed,
                when (r.reason) {
                    com.streamdeck.player.core.data.EpgRepository.EPG_IS_PLAYLIST -> stringResource(R.string.epg_err_playlist)
                    com.streamdeck.player.core.data.EpgRepository.EPG_IS_HTML -> stringResource(R.string.epg_err_html)
                    else -> r.reason
                },
            ), color = p.live, style = MaterialTheme.typography.bodyMedium)
            is EpgRefresh.Done -> Text(stringResource(R.string.epg_fix_done, r.count), color = p.textSecondary, style = MaterialTheme.typography.bodyMedium)
            EpgRefresh.Idle -> Unit
        }
        val reason = when (status) {
            EpgStatus.NO_SOURCE -> R.string.epg_status_no_source
            EpgStatus.NOT_LOADED -> R.string.epg_status_not_loaded
            EpgStatus.NOT_MATCHED -> R.string.epg_status_not_matched
            EpgStatus.NO_PROGRAMMES -> R.string.epg_status_no_programmes
            EpgStatus.NONE_TODAY, null -> R.string.no_schedule
        }
        Text(stringResource(reason), color = p.textTertiary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))
        if (status != EpgStatus.NO_SOURCE) {
            TextButton(onClick = vm::refreshEpg, contentPadding = PaddingValues(horizontal = 0.dp)) {
                Text(stringResource(R.string.epg_fix_action), color = p.accent)
            }
        }
    }
}

@Composable
private fun EmptyLine(text: String) {
    Text(text, color = SdTheme.palette.textTertiary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 20.dp, vertical = 24.dp))
}
