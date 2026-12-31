@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.streamdeck.player.feature.playerui

import com.streamdeck.player.core.designsystem.GeminiKeyDialog
import com.streamdeck.player.core.network.gemini.GeminiKeys
import android.Manifest
import android.app.Activity
import android.app.PictureInPictureParams
import android.content.ComponentName
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.media.AudioManager
import android.os.Build
import android.util.Rational
import android.view.OrientationEventListener
import android.view.Surface
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.geometry.Offset
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.streamdeck.player.core.datastore.AspectMode
import com.streamdeck.player.core.designsystem.findActivity
import com.streamdeck.player.core.designsystem.isTv
import com.streamdeck.player.core.player.PlaybackService
import com.streamdeck.player.core.player.PlaybackState
import kotlinx.coroutines.delay

private const val OVERLAY_TIMEOUT_MS = 4_000L
private const val TV_OVERLAY_TIMEOUT_MS = 5_000L

// TV: how long the passive info bar stays up after a zap lands (no buttons, ▲▼ keep zapping).
private const val ZAP_INFO_MS = 3_000L
private const val SEEK_STEP_MS = 10_000L
private const val TIMESHIFT_STEP_MS = 60_000L

/** First ◀ on live: far enough behind the live edge (15 s) to actually enter time-shift. */
private const val LIVE_BACK_STEP_MS = 25_000L
private const val TV_HOLD_SPEED = 2f

/** Held ▲▼ in the zap list: one page jump per this many key repeats. */
private const val PAGE_REPEAT_EVERY = 3

/** Fraction of the page height a drag needs to reach the smallest preview size. */
private const val MINIMIZE_FULL_DRAG = 0.6f
private const val MINIMIZE_MAX_SHRINK = 0.55f

/** How far a minimise drag has gone, 0..1. */
internal fun minimizeProgress(drag: Float, pageHeight: Float): Float =
    (drag / (pageHeight * MINIMIZE_FULL_DRAG).coerceAtLeast(1f)).coerceIn(0f, 1f)

/** Scale of the video while it is dragged down: it follows the finger and shrinks towards the right edge (YouTube). */
internal fun minimizeScale(drag: Float, pageHeight: Float): Float = 1f - minimizeProgress(drag, pageHeight) * MINIMIZE_MAX_SHRINK

/** Portrait video position in window pixels (unscaled), written by the portrait layout. */
internal class VideoGeometry {
    var left = 0f
    var top = 0f
    var width = 0f
    var pageHeight = 0f
}

/** Remote colour keys (no named constant in Compose's Key). */
private val KEY_RED = Key(android.view.KeyEvent.KEYCODE_PROG_RED)
private val KEY_GREEN = Key(android.view.KeyEvent.KEYCODE_PROG_GREEN)
private val KEY_YELLOW = Key(android.view.KeyEvent.KEYCODE_PROG_YELLOW)
private val KEY_BLUE = Key(android.view.KeyEvent.KEYCODE_PROG_BLUE)
private val KEY_LAST_CHANNEL = Key(android.view.KeyEvent.KEYCODE_LAST_CHANNEL)

/** Second BACK within this window leaves the TV player. */
private const val EXIT_CONFIRM_MS = 2_000L
private val OK_KEYS = setOf(Key.DirectionCenter, Key.Enter, Key.NumPadEnter)

/**
 * Full-screen player. Phone: YouTube-style gestures (see [playerGestures]) + overlay buttons. TV: remote keys (spec §4.3).
 * [castButton] and [overlayExtras] are slots filled by the app module so this feature does not depend on other features.
 */
@Composable
fun PlayerScreen(
    onBack: () -> Unit,
    castButton: @Composable () -> Unit = {},
    vm: PlayerViewModel = hiltViewModel(),
) {
    val ctx = LocalContext.current
    val activity = remember(ctx) { ctx.findActivity() }
    val tv = remember(ctx) { ctx.isTv() }
    val state by vm.controller.state.collectAsStateWithLifecycle()
    val player by vm.controller.playerFlow.collectAsStateWithLifecycle()
    val channel by vm.channel.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val aspectOverride by vm.aspect.collectAsStateWithLifecycle()
    val inPip by vm.pip.inPip.collectAsStateWithLifecycle()
    val numberBuffer by vm.numberInput.collectAsStateWithLifecycle()
    val numberMatch by vm.numberMatch.collectAsStateWithLifecycle()
    val zapPreview by vm.zapPreview.collectAsStateWithLifecycle()
    val sleepLeft by vm.sleep.remainingMs.collectAsStateWithLifecycle()
    val favorite by vm.isFavorite.collectAsStateWithLifecycle()
    val program by vm.program.collectAsStateWithLifecycle()
    val catchup by vm.catchup.collectAsStateWithLifecycle()
    val vodTitle by vm.vodTitle.collectAsStateWithLifecycle()
    val groupItems by vm.groupItems.collectAsStateWithLifecycle()
    val schedule by vm.schedule.collectAsStateWithLifecycle()
    val groups by vm.groups.collectAsStateWithLifecycle()
    val browseGroup by vm.browseGroup.collectAsStateWithLifecycle()
    val browseItems by vm.browseItems.collectAsStateWithLifecycle()
    val source by vm.controller.source.collectAsStateWithLifecycle()
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    // VOD keeps the full-screen layout; live channels on a portrait phone get the detail layout of design 6.
    val fullscreen = tv || inPip || landscape || vodTitle != null
    // The video sits under the status bar, so its icons stay light while the player is open (even in light mode).
    val view = androidx.compose.ui.platform.LocalView.current
    androidx.compose.runtime.DisposableEffect(activity) {
        val c = activity?.window?.let { androidx.core.view.WindowCompat.getInsetsController(it, view) }
        val prev = c?.isAppearanceLightStatusBars
        c?.isAppearanceLightStatusBars = false
        onDispose { if (prev != null) c.isAppearanceLightStatusBars = prev }
    }

    // Grown out of the mini window: no controls popping up over the picture as it lands.
    var overlayVisible by remember { mutableStateOf(!vm.openedFromMini) }
    var overlayTick by remember { mutableIntStateOf(0) }
    // TV: the top zap banner, kept up for a moment after the switch (the bottom info bar only comes with OK).
    // TV: info-only bar after a zap: shows the channel, programme and stream tags but takes no focus, so ▲▼ keep zapping.
    var zapInfo by remember { mutableStateOf(false) }
    // TV: channel drawer inside the overlay (◀ / red key) and the 节目单 drawer (▶ / green key).
    var tvChannels by remember { mutableStateOf(false) }
    var tvSchedule by remember { mutableStateOf(false) }
    // TV: OK held = 2× while held (seekable only).
    var okSpeedRestore by remember { mutableStateOf<Float?>(null) }
    var okConsumedByHold by remember { mutableStateOf(false) }
    // TV: first BACK on the bare player arms the exit, a second one within EXIT_CONFIRM_MS leaves.
    var exitArmed by remember { mutableStateOf(false) }
    // TV zap list: ▲▼ held pages through the list (sign = direction, value changes on every page).
    var zapPage by remember { mutableIntStateOf(0) }
    val focusManager = LocalFocusManager.current
    // Gesture feedback lives in its own holder: drags report many times a second and only the overlay redraws.
    val feedbackScope = rememberCoroutineScope()
    val feedback = remember { GestureFeedbackHost(feedbackScope) }
    var forcedLandscape by rememberSaveable { mutableStateOf(false) }
    var channelPanel by remember { mutableStateOf(false) }
    // After leaving full screen the screen is held in portrait until the phone is upright, then released to the sensor.
    var portraitLock by rememberSaveable { mutableStateOf(false) }
    val transitionScope = rememberCoroutineScope()
    val transition = remember { FullscreenTransition(transitionScope) }
    val focus = remember { FocusRequester() }
    val showOverlay: () -> Unit = { zapInfo = false; overlayVisible = true; overlayTick++ }
    // YouTube-style settings sheet (phone: bottom sheet; landscape and TV: a column on the right).
    var sheet by remember { mutableStateOf<SheetPage?>(null) }
    val openPanel: (Set<PanelSection>) -> Unit = { sections ->
        sheet = when (sections) {
            setOf(PanelSection.TEXT) -> SheetPage.SUBTITLES
            setOf(PanelSection.ASPECT) -> SheetPage.ASPECT
            else -> SheetPage.MAIN
        }
    }

    KeepScreenOn(activity, state is PlaybackState.Playing)
    Immersive(activity, fullscreen || transition.hideBars)
    OrientationReset(activity)
    RotationWindowStyle(activity, active = !tv)
    PortraitLockRelease(activity, portraitLock && !landscape && !tv) {
        portraitLock = false
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }
    LaunchedEffect(landscape) { transition.onOrientation(landscape) }
    MediaSessionBinding(ctx)
    RequestNotificationPermission(ctx)
    PlaybackLifecycle(vm, settings.backgroundPlayback)

    DisposableEffect(Unit) {
        vm.pip.playerScreenVisible.value = true
        onDispose { vm.pip.playerScreenVisible.value = false }
    }
    LaunchedEffect(overlayVisible, overlayTick, sheet) {
        if (overlayVisible && sheet == null) {
            delay(if (tv) TV_OVERLAY_TIMEOUT_MS else OVERLAY_TIMEOUT_MS)
            overlayVisible = false
        }
    }
    LaunchedEffect(state) { if (state is PlaybackState.Ended) vm.onEnded() }
    LaunchedEffect(sheet, overlayVisible, tvSchedule) {
        if (sheet == null && !tvSchedule && !(tv && overlayVisible)) runCatching { focus.requestFocus() }
    }
    LaunchedEffect(overlayVisible) { if (!overlayVisible) tvChannels = false }
    LaunchedEffect(exitArmed) {
        if (exitArmed) {
            delay(EXIT_CONFIRM_MS)
            exitArmed = false
        }
    }
    // A zap run just committed: show the info bar of the channel it landed on, without buttons or focus.
    var wasZapping by remember { mutableStateOf(false) }
    LaunchedEffect(zapPreview != null) {
        if (zapPreview != null) {
            wasZapping = true
            zapInfo = false
        } else if (wasZapping) {
            wasZapping = false
            if (tv && !overlayVisible) zapInfo = true
        }
    }
    LaunchedEffect(zapInfo) {
        if (zapInfo) {
            delay(ZAP_INFO_MS)
            zapInfo = false
        }
    }
    // Drag down: the in-app small window (styled like the system PiP window) takes over at the shrunk video's
    // position and glides to its corner; going to the home screen turns it (or the full player) into system PiP.
    // BACK / the back arrow leave the player and stop playback.
    var minimizeDrag by remember { mutableFloatStateOf(0f) }
    val canMinimize = !tv && !fullscreen && !inPip && vodTitle == null && catchup == null
    val leave: () -> Unit = { onBack() }
    // Where the portrait video sits (window px), so the mini window can start exactly where the shrunk video is.
    val videoGeometry = remember { VideoGeometry() }
    val minimizeAt: (Offset) -> Unit = { _ ->
        val g = videoGeometry
        val s = minimizeScale(minimizeDrag, g.pageHeight)
        val fromX = g.left + g.width * (1f - s)
        val fromY = g.top + minimizeDrag
        val fromW = g.width * s
        vm.minimize(fromX = fromX, fromY = fromY, fromWidth = fromW)
        onBack()
    }
    BackHandler {
        when {
            numberBuffer.isNotEmpty() -> vm.commitNumber()
            // TV: a stray BACK on the remote should not drop the channel; ask for a second press.
            tv && !exitArmed -> exitArmed = true
            else -> leave()
        }
    }
    // Registered later → wins while enabled: BACK first closes the TV overlay / leaves forced full screen.
    BackHandler(enabled = tv && overlayVisible && numberBuffer.isEmpty()) { overlayVisible = false }
    // Registered later → wins: BACK closes the TV drawers one layer at a time.
    BackHandler(enabled = tv && overlayVisible && tvChannels) { tvChannels = false }
    BackHandler(enabled = tvSchedule) { tvSchedule = false }

    LaunchedEffect(fullscreen, vodTitle) { if (!fullscreen || vodTitle != null) channelPanel = false }
    // The channel list always reopens on the playing channel's group.
    LaunchedEffect(overlayVisible, channelPanel) { if (!channelPanel && !(tv && overlayVisible)) vm.browse(null) }

    val keyHandler = rememberUpdatedState { e: KeyEvent ->
        when {
            // The 节目单 drawer owns ▲▼ / OK while open; BACK closes it (BackHandler).
            tv && tvSchedule -> false
            tv && overlayVisible -> {
                // Overlay open: D-pad moves focus between the buttons (and the drawer); keys keep it alive.
                if (e.type == KeyEventType.KeyDown) showOverlay()
                when {
                    // Channel drawer open: ◀▶ switch the group, ▲▼ held page through the list.
                    tvChannels && e.type == KeyEventType.KeyDown && (e.key == Key.DirectionLeft || e.key == Key.DirectionRight) -> {
                        val tabs = listOf(PlayerViewModel.FAVORITES_GROUP) + groups.map { it.id }
                        val current = browseGroup ?: channel?.groupId ?: PlayerViewModel.FAVORITES_GROUP
                        val i = tabs.indexOf(current).coerceAtLeast(0)
                        val next = (i + if (e.key == Key.DirectionRight) 1 else -1).coerceIn(0, tabs.lastIndex)
                        if (next != i) vm.browse(tabs[next])
                        true
                    }
                    tvChannels &&
                        e.type == KeyEventType.KeyDown &&
                        e.nativeKeyEvent.repeatCount > 0 &&
                        (e.key == Key.DirectionUp || e.key == Key.DirectionDown) -> {
                        // Every third repeat jumps a page, so a held key runs through a long list quickly.
                        if (e.nativeKeyEvent.repeatCount % PAGE_REPEAT_EVERY == 0) {
                            zapPage = if (e.key == Key.DirectionDown) (if (zapPage > 0) zapPage + 1 else 1) else (if (zapPage < 0) zapPage - 1 else -1)
                        }
                        true
                    }
                    e.type == KeyEventType.KeyDown && (e.key == Key.DirectionLeft || e.key == Key.DirectionRight) -> {
                        val left = e.key == Key.DirectionLeft
                        // At the edge of the control bar ◀ opens the channel drawer and ▶ the 节目单.
                        if (!focusManager.moveFocus(if (left) FocusDirection.Left else FocusDirection.Right) && vodTitle == null) {
                            if (left) tvChannels = true else { overlayVisible = false; tvSchedule = true }
                        }
                        true
                    }
                    e.type == KeyEventType.KeyDown && e.key == KEY_RED && vodTitle == null -> { tvChannels = true; true }
                    e.type == KeyEventType.KeyDown && e.key == KEY_GREEN && vodTitle == null -> { overlayVisible = false; tvSchedule = true; true }
                    e.type == KeyEventType.KeyDown && e.key == KEY_YELLOW && vodTitle == null -> { vm.toggleFavorite(); true }
                    e.type == KeyEventType.KeyDown && e.key == KEY_BLUE -> { openPanel(setOf(PanelSection.ASPECT)); true }
                    e.type == KeyEventType.KeyDown && e.key == KEY_LAST_CHANNEL && vodTitle == null -> { vm.recall(); true }
                    else -> handleOverlayKey(e, vm, settings.invertZapKeys) { openPanel(PanelSection.entries.toSet()) }
                }
            }
            tv && e.key in OK_KEYS && vm.numberInput.value.isEmpty() -> {
                // OK: short press shows the control bar, long press plays at 2× while held (seekable streams).
                when (e.type) {
                    KeyEventType.KeyDown -> if (e.nativeKeyEvent.repeatCount > 0 && !okConsumedByHold) {
                        okConsumedByHold = true
                        val seekable = player?.let { it.isCurrentMediaItemSeekable && !it.isCurrentMediaItemLive } == true
                        if (seekable) {
                            okSpeedRestore = vm.controller.setSpeed(TV_HOLD_SPEED) ?: 1f
                            feedback.hold(GestureFeedback.Speed)
                        } else if (vodTitle == null) {
                            // Live: OK held jumps back to the channel watched before (the remote's “last channel”).
                            vm.recall()
                        }
                    }
                    KeyEventType.KeyUp -> {
                        if (okConsumedByHold) {
                            okSpeedRestore?.let { vm.controller.setSpeed(it) }
                            okSpeedRestore = null
                            feedback.hold(null)
                        } else {
                            showOverlay()
                        }
                        okConsumedByHold = false
                    }
                    else -> Unit
                }
                true
            }
            tv && e.type == KeyEventType.KeyDown && e.key == KEY_RED && vodTitle == null -> { showOverlay(); tvChannels = true; true }
            tv && e.type == KeyEventType.KeyDown && e.key == KEY_GREEN && vodTitle == null -> { tvSchedule = true; true }
            tv && e.type == KeyEventType.KeyDown && e.key == KEY_YELLOW && vodTitle == null -> { vm.toggleFavorite(); showOverlay(); true }
            tv && e.type == KeyEventType.KeyDown && e.key == KEY_BLUE -> { openPanel(setOf(PanelSection.ASPECT)); true }
            e.type == KeyEventType.KeyDown && e.key == KEY_LAST_CHANNEL && vodTitle == null -> { vm.recall(); true }
            else -> handleKey(
                e, vm, ctx, player, showOverlay,
                toggleOverlay = { if (overlayVisible) overlayVisible = false else showOverlay() },
                invertZap = settings.invertZapKeys,
                // TV, live without an archive: ◀ opens the channel drawer and ▶ the 节目单 (the remote has volume keys).
                onChannels = if (tv && vodTitle == null) ({ showOverlay(); tvChannels = true }) else null,
                onSchedule = if (tv && vodTitle == null) ({ overlayVisible = false; tvSchedule = true }) else null,
            ) {
                openPanel(PanelSection.entries.toSet())
            }
        }
    }
    val onPip: (() -> Unit)? = if (canPip(ctx, tv)) ({ activity?.enterPip(player) }) else null
    // Swipes, the full-screen button and BACK all take the same sequenced path (see FullscreenTransition).
    val enterFullscreen: () -> Unit = {
        if (!landscape && !tv) {
            overlayVisible = false
            channelPanel = false
            transition.enter(videoOnly = fullscreen) {
                forcedLandscape = true
                portraitLock = false
                activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            }
        }
    }
    val exitFullscreen: () -> Unit = {
        if (landscape && !tv) {
            overlayVisible = false
            channelPanel = false
            transition.exit {
                forcedLandscape = false
                portraitLock = true
                activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT
            }
        }
    }
    val toggleFullscreen: () -> Unit = { if (landscape) exitFullscreen() else enterFullscreen() }
    // BACK leaves forced full screen (registered after the screen-level handlers, so it wins over them).
    BackHandler(enabled = !tv && forcedLandscape && landscape) { exitFullscreen() }
    // Registered last → wins: BACK first closes the tablet channel panel.
    BackHandler(enabled = channelPanel) { channelPanel = false }

    // The gesture loop is keyed on a few flags and keeps the callbacks it started with; route them through the
    // latest composition so a callback never acts on stale state.
    val tapLatest by rememberUpdatedState<() -> Unit>({ if (overlayVisible) overlayVisible = false else showOverlay() })
    val enterLatest by rememberUpdatedState(enterFullscreen)
    val exitLatest by rememberUpdatedState(exitFullscreen)
    val minimizeLatest by rememberUpdatedState(minimizeAt)
    val gestures: Modifier = if (tv || inPip) {
        Modifier
    } else {
        Modifier.playerGestures(
            activity = activity,
            controller = vm.controller,
            onTap = { tapLatest() },
            onFeedback = feedback::show,
            onLiveSeek = if (vm.supportsCatchup) vm::timeshift else null,
            expanded = fullscreen,
            landscape = landscape,
            onEnterFullscreen = { enterLatest() },
            onExitFullscreen = { exitLatest() },
            onFullscreenDrag = transition::onDrag,
            onFullscreenDragEnd = { commit -> if (!commit) transition.springBack() },
            onZoom = if (fullscreen) ({ fill -> vm.setAspect(if (fill) AspectMode.FILL else AspectMode.FIT) }) else null,
            onHeldFeedback = feedback::hold,
            // Drag down in portrait no longer shrinks the player (user choice); only up ⇄ full screen.
            onMinimize = null,
            onMinimizeDrag = { minimizeDrag = it },
        )
    }

    Box(Modifier.fillMaxSize()) {
        if (!fullscreen) {
            PhonePlayerPortrait(
                vm = vm, player = player, state = state, channel = channel, program = program, catchup = catchup,
                favorite = favorite, schedule = schedule, groupItems = groupItems,
                aspect = aspectOverride ?: settings.aspect, subtitleStyle = settings.subtitle,
                controlsVisible = overlayVisible, hint = numberBuffer, feedback = feedback,
                gestures = gestures, onBack = leave, castButton = castButton,
                onOpenPanel = openPanel, onFullscreen = enterFullscreen, onPip = onPip, source = source, transition = transition,
                minimizeDrag = { minimizeDrag }, geometry = videoGeometry, fadeInPage = vm.openedFromMini,
                modifier = Modifier.focusRequester(focus).focusable().onPreviewKeyEvent { keyHandler.value(it) },
            )
        } else {
            Box(
                Modifier
                    .fillMaxSize()
                    // Black around the picture only: on the phone the shared video view sits under this page.
                    .backgroundAroundVideo { drawRect(Color.Black) }
                    .focusRequester(focus)
                    .focusable()
                    .onPreviewKeyEvent { keyHandler.value(it) }
                    .then(gestures),
            ) {
                VideoSlot(
                    page = true, player, aspectOverride ?: settings.aspect, settings.subtitle,
                    Modifier.graphicsLayer { transition.applyVideo(this, landscape, centreOffset = 0f) },
                )
                // AI bilingual subtitles sit on the picture, under the controls.
                AiLiveCaptions(vm, compact = inPip)
                if (!inPip) {
                    // The controls fade out while the video is dragged down to leave full screen.
                    Box(Modifier.fillMaxSize().graphicsLayer { alpha = transition.chromeAlpha(size.height) }) {
                        if (tv) {
                            TvPlayerOverlay(
                                visible = overlayVisible || zapInfo,
                                passive = zapInfo && !overlayVisible,
                                channel = channel,
                                titleOverride = vodTitle,
                                groupItems = browseItems,
                                groups = groups,
                                browseGroup = browseGroup,
                                onSelectGroup = vm::browse,
                                program = if (catchup == null) program else null,
                                player = player,
                                isFavorite = favorite,
                                catchup = catchup,
                                sleepLeftMs = sleepLeft,
                                canStartOver = vm.canStartOver && catchup == null,
                                onPlayChannel = vm::playChannel,
                                onTogglePause = vm.controller::togglePause,
                                onStartOver = vm::startOver,
                                onGoLive = vm::goLive,
                                onOpenPanel = openPanel,
                                onToggleFavorite = if (vodTitle == null) vm::toggleFavorite else null,
                                showChannels = tvChannels,
                                pageJump = zapPage,
                                source = if (vodTitle == null) source else null,
                                onSwitchSource = vm.controller::nextSource,
                            )
                        } else {
                            PlayerOverlay(
                                visible = overlayVisible,
                                tv = false,
                                channel = channel,
                                player = player,
                                sleepLeftMs = sleepLeft,
                                onBack = { if (forcedLandscape) toggleFullscreen() else onBack() },
                                onOpenSettings = { openPanel(PanelSection.entries.toSet()) },
                                onInteraction = showOverlay,
                                castButton = castButton,
                                isFavorite = favorite,
                                program = if (catchup == null) program else null,
                                catchup = catchup,
                                titleOverride = vodTitle,
                                onGoLive = vm::goLive,
                                onToggleFavorite = if (vodTitle == null) vm::toggleFavorite else null,
                                onChannelList = if (vodTitle == null) ({ channelPanel = true }) else null,
                                onPip = onPip,
                                source = source,
                                onSwitchSource = vm.controller::nextSource,
                                onCaptions = { openPanel(setOf(PanelSection.TEXT)) },
                                canStartOver = program != null && catchup == null && vm.supportsCatchup && vodTitle == null,
                                onStartOver = vm::startOver,
                            )
                        }
                    }
                    val connecting = rememberConnecting(player)
                    ConnectingPoster(channel, visible = connecting)
                    StatusLayer(state, onRetry = vm.controller::retry, connecting = connecting)
                    if (numberBuffer.isEmpty()) GestureFeedbackOverlay(feedback)
                    NumberHint(numberBuffer, numberMatch)
                    ZapBanner(zapPreview)
                    if (tv) ExitHint(exitArmed && !overlayVisible)
                    if (tv) {
                        TvSchedulePanel(
                            visible = tvSchedule,
                            channelName = channel?.name,
                            schedule = schedule,
                            canCatchup = vm::canCatchup,
                            playingCatchupStart = catchup?.start,
                            onPlay = { prog -> vm.playProgram(prog); tvSchedule = false },
                        )
                    }
                    if (!tv) {
                        ChannelSidePanel(
                            visible = channelPanel,
                            current = channel,
                            groups = groups,
                            browseGroup = browseGroup,
                            items = browseItems,
                            onSelectGroup = vm::browse,
                            onPlay = vm::playChannel,
                            onClose = { channelPanel = false },
                        )
                    }
                }
            }
        }
        val keyMask by vm.geminiKeyMask.collectAsStateWithLifecycle()
        var keyDialog by remember { mutableStateOf(false) }
        sheet?.let { start ->
            val aiStatus by vm.aiStatus.collectAsStateWithLifecycle()
            PlayerSettingsSheet(
                start = start,
                player = player,
                landscape = landscape || tv,
                aspect = aspectOverride ?: settings.aspect,
                subtitleStyle = settings.subtitle,
                sleepLeftMs = sleepLeft,
                onAspect = vm::setAspect,
                onSubtitleStyle = vm::setSubtitleStyle,
                onAddSubtitle = vm::addSubtitle,
                onSleep = { minutes -> if (minutes == null) vm.sleep.cancel() else vm.sleep.start(minutes) },
                onDismiss = { sheet = null },
                requestFocus = tv,
                ai = settings.aiLive,
                aiHasKey = keyMask != null,
                aiStatus = aiStatus,
                onAi = vm::updateAi,
                onAiKey = { keyDialog = true },
            )
        }
        if (keyDialog) {
            GeminiKeyDialog(
                savedMask = keyMask,
                isValid = GeminiKeys::looksValid,
                onSave = { vm.saveGeminiKey(it); keyDialog = false },
                onClear = { vm.saveGeminiKey(null); keyDialog = false },
                onDismiss = { keyDialog = false },
            )
        }
    }
}

/** Keys while the TV overlay is open: digits, menu and media keys; everything else navigates focus. */
private fun handleOverlayKey(e: KeyEvent, vm: PlayerViewModel, invertZap: Boolean, openPanel: () -> Unit): Boolean {
    if (e.type != KeyEventType.KeyDown) return false
    DIGIT_KEYS[e.key]?.let { vm.digit(it); return true }
    when (e.key) {
        Key.Menu, Key.Settings -> openPanel()
        Key.MediaPlayPause -> vm.controller.togglePause()
        Key.ChannelUp -> vm.zap(forward = !invertZap)
        Key.ChannelDown -> vm.zap(forward = invertZap)
        else -> return false
    }
    return true
}

private val DIGIT_KEYS = mapOf(
    Key.Zero to 0, Key.One to 1, Key.Two to 2, Key.Three to 3, Key.Four to 4,
    Key.Five to 5, Key.Six to 6, Key.Seven to 7, Key.Eight to 8, Key.Nine to 9,
    Key.NumPad0 to 0, Key.NumPad1 to 1, Key.NumPad2 to 2, Key.NumPad3 to 3, Key.NumPad4 to 4,
    Key.NumPad5 to 5, Key.NumPad6 to 6, Key.NumPad7 to 7, Key.NumPad8 to 8, Key.NumPad9 to 9,
)

@Suppress("LongParameterList")
private fun handleKey(
    e: KeyEvent,
    vm: PlayerViewModel,
    ctx: Context,
    player: Player?,
    showOverlay: () -> Unit,
    toggleOverlay: () -> Unit,
    invertZap: Boolean,
    onChannels: (() -> Unit)?,
    onSchedule: (() -> Unit)?,
    openPanel: () -> Unit,
): Boolean {
    if (e.type != KeyEventType.KeyDown) return false
    val seekable = player != null && player.isCurrentMediaItemSeekable && !player.isCurrentMediaItemLive
    DIGIT_KEYS[e.key]?.let { vm.digit(it); return true }
    when (e.key) {
        // ▲ / CH- = previous channel unless the user inverted it; the stream switches once the presses stop.
        Key.DirectionUp, Key.ChannelDown -> vm.zap(forward = invertZap)
        Key.DirectionDown, Key.ChannelUp -> vm.zap(forward = !invertZap)
        Key.DirectionLeft -> when {
            seekable -> { vm.controller.seekBy(-SEEK_STEP_MS); showOverlay() }
            // Live with an archive: step back into time-shift (a step inside the live edge would just reload live).
            vm.supportsCatchup -> { vm.timeshift(if (vm.catchup.value == null) -LIVE_BACK_STEP_MS else -SEEK_STEP_MS); showOverlay() }
            onChannels != null -> onChannels()
            else -> adjustVolume(ctx, AudioManager.ADJUST_LOWER)
        }
        Key.DirectionRight -> when {
            seekable -> { vm.controller.seekBy(SEEK_STEP_MS); showOverlay() }
            vm.supportsCatchup && vm.catchup.value != null -> { vm.timeshift(SEEK_STEP_MS); showOverlay() }
            onSchedule != null -> onSchedule()
            vm.supportsCatchup -> showOverlay()
            else -> adjustVolume(ctx, AudioManager.ADJUST_RAISE)
        }
        Key.MediaRewind -> if (seekable) vm.controller.seekBy(-SEEK_STEP_MS) else { vm.timeshift(-TIMESHIFT_STEP_MS); showOverlay() }
        Key.MediaFastForward -> if (seekable) vm.controller.seekBy(SEEK_STEP_MS) else vm.timeshift(TIMESHIFT_STEP_MS)
        Key.MediaStop, Key.MediaNext -> if (vm.catchup.value != null) vm.goLive() else return false
        Key.DirectionCenter, Key.Enter, Key.NumPadEnter ->
            if (vm.numberInput.value.isNotEmpty()) vm.commitNumber() else toggleOverlay()
        Key.MediaPlayPause, Key.Spacebar -> { vm.controller.togglePause(); showOverlay() }
        Key.MediaPlay -> vm.controller.resume()
        Key.MediaPause -> vm.controller.pause()
        Key.Menu, Key.Settings, Key.Info -> openPanel()
        else -> return false
    }
    return true
}

private fun adjustVolume(ctx: Context, direction: Int) {
    ctx.getSystemService(AudioManager::class.java)?.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI)
}

/** True when this device can shrink the player into a Picture-in-Picture window (phones/tablets, Android 8+). */
private fun canPip(ctx: Context, tv: Boolean): Boolean =
    !tv && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

private fun Activity.enterPip(player: Player?) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
    val size = player?.videoSize
    val ratio = if (size != null && size.width > 0 && size.height > 0) {
        Rational(size.width, size.height).coerceIn(PIP_MIN_RATIO, PIP_MAX_RATIO)
    } else {
        Rational(16, 9)
    }
    runCatching { enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(ratio).build()) }
}

private val PIP_MIN_RATIO = Rational(100, 239)
private val PIP_MAX_RATIO = Rational(239, 100)

/** FLAG_KEEP_SCREEN_ON only while actually playing; always cleared on exit (spec §8.7). */
@Composable
private fun KeepScreenOn(activity: Activity?, playing: Boolean) {
    DisposableEffect(activity, playing) {
        val w = activity?.window
        if (playing) w?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else w?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { w?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }
}

/** Hides system bars while the player is full screen; restores them in portrait and on exit. */
@Composable
private fun Immersive(activity: Activity?, fullscreen: Boolean) {
    DisposableEffect(activity, fullscreen) {
        val window = activity?.window
        val ctl = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        if (fullscreen) {
            ctl?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            ctl?.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            ctl?.show(WindowInsetsCompat.Type.systemBars())
        }
        onDispose { ctl?.show(WindowInsetsCompat.Type.systemBars()) }
    }
}

/** The full-screen button may force landscape; leaving the player always hands orientation back to the system. */
@Composable
private fun OrientationReset(activity: Activity?) {
    DisposableEffect(activity) {
        onDispose { activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    }
}

/**
 * While a full-screen transition runs the window background is black (so nothing light shows at the edges of the rotating
 * frame) and the system's rotate animation is used: the frame it rotates is already video-only on black.
 */
@Composable
private fun RotationWindowStyle(activity: Activity?, active: Boolean) {
    DisposableEffect(activity, active) {
        val w = activity?.window
        if (w == null || !active) return@DisposableEffect onDispose { }
        val previousBackground = w.decorView.background
        val previousRotation = w.attributes.rotationAnimation
        w.setBackgroundDrawable(ColorDrawable(android.graphics.Color.BLACK))
        // No tilted rotation animation: the picture switches straight to landscape / portrait.
        w.attributes = w.attributes.also {
            // Jump-cut: SEAMLESS silently falls back to the tilted rotate animation whenever the layout changes
            // with the rotation (ours does), which was the skewed frame.
            it.rotationAnimation = WindowManager.LayoutParams.ROTATION_ANIMATION_JUMPCUT
        }
        onDispose {
            w.setBackgroundDrawable(previousBackground)
            w.attributes = w.attributes.also { it.rotationAnimation = previousRotation }
        }
    }
}

/** How close (degrees) to upright the phone must be before the portrait lock taken when leaving full screen is released. */
private const val UPRIGHT_TOLERANCE_DEG = 25

/**
 * Leaving full screen locks portrait (otherwise a phone still held sideways would stay in landscape). Once the phone is
 * held upright the lock is handed back to the sensor, so turning it sideways enters full screen again (YouTube behaviour).
 */
@Composable
private fun PortraitLockRelease(activity: Activity?, locked: Boolean, onRelease: () -> Unit) {
    val release by rememberUpdatedState(onRelease)
    DisposableEffect(activity, locked) {
        if (activity == null || !locked) return@DisposableEffect onDispose { }
        val listener = object : OrientationEventListener(activity) {
            override fun onOrientationChanged(angle: Int) {
                if (angle == OrientationEventListener.ORIENTATION_UNKNOWN) return
                // The sensor angle is relative to the device's natural orientation; the current (portrait) display
                // rotation tells which angles are upright, also on tablets whose natural orientation is landscape.
                val upright = (360 - displayRotationDegrees(activity)) % 360
                if (angleDistance(angle, upright) <= UPRIGHT_TOLERANCE_DEG || angleDistance(angle, (upright + 180) % 360) <= UPRIGHT_TOLERANCE_DEG) {
                    disable()
                    release()
                }
            }
        }
        if (listener.canDetectOrientation()) listener.enable() else release()
        onDispose { listener.disable() }
    }
}

private fun displayRotationDegrees(activity: Activity): Int = when (ContextCompat.getDisplayOrDefault(activity).rotation) {
    Surface.ROTATION_90 -> 90
    Surface.ROTATION_180 -> 180
    Surface.ROTATION_270 -> 270
    else -> 0
}

private fun angleDistance(a: Int, b: Int): Int {
    val d = kotlin.math.abs(a - b) % 360
    return if (d > 180) 360 - d else d
}

/** Connecting a MediaController starts [PlaybackService], which posts the media notification while playing. */
@Composable
private fun MediaSessionBinding(ctx: Context) {
    DisposableEffect(Unit) {
        val token = SessionToken(ctx, ComponentName(ctx, PlaybackService::class.java))
        val future = MediaController.Builder(ctx, token).buildAsync()
        onDispose { MediaController.releaseFuture(future) }
    }
}

@Composable
private fun RequestNotificationPermission(ctx: Context) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}

/**
 * Pause on background unless background playback is enabled; a dismissed PiP window always pauses.
 * Whatever this observer paused is resumed when the app comes back to the foreground (a stream the user paused stays paused).
 */
@Composable
private fun PlaybackLifecycle(vm: PlayerViewModel, backgroundPlayback: Boolean) {
    // The activity's lifecycle, not the nav entry's: leaving the screen (shrinking into the mini window) also stops
    // the entry, and that must not pause playback — the mini window keeps whatever state it had.
    val ctx = LocalContext.current
    val entryOwner = LocalLifecycleOwner.current
    val owner = remember(ctx, entryOwner) { (ctx.findActivity() as? androidx.lifecycle.LifecycleOwner) ?: entryOwner }
    val bg by rememberUpdatedState(backgroundPlayback)
    DisposableEffect(owner) {
        var pausedByLifecycle = false
        val obs = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> if (vm.pip.inPip.value || !bg) {
                    pausedByLifecycle = vm.controller.playerFlow.value?.playWhenReady == true
                    vm.controller.pause()
                }
                Lifecycle.Event.ON_START -> if (pausedByLifecycle) {
                    pausedByLifecycle = false
                    vm.controller.resumeAfterBackground()
                }
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
}
