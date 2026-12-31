package com.streamdeck.player.feature.playerui

import com.streamdeck.player.core.designsystem.SdMotion
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Velocity
import kotlinx.coroutines.launch
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.Translate
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.unit.sp
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.FormatSize
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import com.streamdeck.player.core.datastore.AiCaptionPosition
import com.streamdeck.player.core.datastore.AiLiveSettings
import com.streamdeck.player.core.datastore.AiSyncMode
import com.streamdeck.player.core.datastore.AiTargetLanguage
import com.streamdeck.player.core.datastore.AspectMode
import com.streamdeck.player.core.datastore.SubtitleStyle
import com.streamdeck.player.core.designsystem.SdSwitch
import com.streamdeck.player.core.designsystem.SdTheme
import com.streamdeck.player.core.player.ai.AiLiveStatus
import com.streamdeck.player.core.designsystem.iconPlateShape
import com.streamdeck.player.core.player.TrackKind
import com.streamdeck.player.core.player.TrackMenu
import com.streamdeck.player.core.player.TrackOptions
import kotlinx.coroutines.delay

/** Pages of the phone settings sheet; sub-pages slide in over the main list. */
enum class SheetPage(val parent: SheetPage?) {
    MAIN(null),
    QUALITY(MAIN),
    AUDIO(MAIN),
    SUBTITLES(MAIN),
    MORE(MAIN),
    SUB_STYLE(SUBTITLES),
    ASPECT(MORE),
    SLEEP(MORE),
    AI_LIVE(MAIN),
}

private val SHEET_SUB_SCALES = listOf(0.75f, 1f, 1.25f, 1.5f, 2f)
private val SHEET_SUB_COLORS = listOf(0xFFFFFFFF.toInt(), 0xFFFFEB3B.toInt(), 0xFF8BC34A.toInt(), 0xFF4FC3F7.toInt())
private val SHEET_SUB_BACKGROUNDS = listOf(0x00000000, 0x99000000.toInt(), 0xFF000000.toInt())
private val SHEET_COLOR_NAMES = listOf(R.string.color_white, R.string.color_yellow, R.string.color_green, R.string.color_blue)
private val SHEET_BG_NAMES = listOf(R.string.bg_none, R.string.bg_semi, R.string.bg_solid)
private val SHEET_SLEEP_PRESETS = listOf(15, 30, 60, 90)
private val SHEET_WIDTH_LANDSCAPE = 420.dp

/**
 * YouTube-style settings sheet for phones and tablets: a short list (画质 / 音轨 / 字幕 / 更多) whose sub-lists slide in
 * inside the sheet; picking an option applies it at once. Colours follow the app theme (light or dark), unlike the
 * controls drawn on the picture. Bottom sheet in portrait, a 420dp card on the right in landscape.
 */
@Suppress("LongParameterList", "LongMethod", "CyclomaticComplexMethod")
@Composable
fun PlayerSettingsSheet(
    start: SheetPage,
    player: Player?,
    landscape: Boolean,
    aspect: AspectMode,
    subtitleStyle: SubtitleStyle,
    sleepLeftMs: Long?,
    onAspect: (AspectMode) -> Unit,
    onSubtitleStyle: (SubtitleStyle) -> Unit,
    onAddSubtitle: (uri: String, name: String) -> Unit,
    onSleep: (minutes: Int?) -> Unit,
    onDismiss: () -> Unit,
    /** TV: move D-pad focus into the sheet (first row of each page). */
    requestFocus: Boolean = false,
    ai: AiLiveSettings = AiLiveSettings(),
    aiHasKey: Boolean = false,
    aiStatus: AiLiveStatus = AiLiveStatus.Off,
    onAi: ((AiLiveSettings) -> AiLiveSettings) -> Unit = {},
    /** Opens the Gemini key dialog (the AI page's only row while no key is saved). */
    onAiKey: () -> Unit = {},
) {
    val p = SdTheme.palette
    val ctx = LocalContext.current
    var page by remember(start) { mutableStateOf(start) }
    // Pages are entered forward (slide from the right) or left via the back row / BACK (slide from the left).
    var forward by remember { mutableStateOf(true) }
    val shown = remember { MutableTransitionState(false).apply { targetState = true } }
    val close: () -> Unit = { shown.targetState = false }
    // Removed only after the slide-out finishes.
    LaunchedEffect(shown.isIdle, shown.currentState) { if (shown.isIdle && !shown.currentState) onDismiss() }
    BackHandler {
        val parent = page.parent
        if (parent != null && page != start) { forward = false; page = parent } else close()
    }

    var tracksVersion by remember { mutableIntStateOf(0) }
    DisposableEffect(player) {
        val l = object : Player.Listener {
            override fun onTracksChanged(tracks: Tracks) { tracksVersion++ }
            override fun onTrackSelectionParametersChanged(parameters: TrackSelectionParameters) { tracksVersion++ }
        }
        player?.addListener(l)
        onDispose { player?.removeListener(l) }
    }
    val menus = remember(player, tracksVersion) { player?.let { pl -> TrackKind.entries.associateWith { TrackOptions.menu(pl, it) } }.orEmpty() }
    val videoLabel = rememberVideoLabel(player)
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) onAddSubtitle(uri.toString(), sheetDisplayName(ctx, uri))
    }
    val go: (SheetPage) -> Unit = { forward = true; page = it }
    val back: () -> Unit = { page.parent?.let { forward = false; page = it } ?: close() }

    Box(Modifier.fillMaxSize()) {
        AnimatedVisibility(shown, enter = fadeIn(SdMotion.enter(SdMotion.MEDIUM_MS)), exit = fadeOut(SdMotion.exit(SdMotion.SHORT_MS + 40))) {
            Box(
                Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f))
                    .pointerInput(Unit) { detectTapGestures { close() } },
            )
        }
        AnimatedVisibility(
            shown,
            enter = if (landscape) slideInHorizontally(SdMotion.enter(SdMotion.MEDIUM_MS)) { it } + fadeIn(SdMotion.enter(SdMotion.MEDIUM_MS)) else slideInVertically(SdMotion.enter(SdMotion.MEDIUM_MS)) { it },
            exit = if (landscape) slideOutHorizontally(SdMotion.exit(SdMotion.SHORT_MS + 40)) { it } + fadeOut(SdMotion.exit(SdMotion.SHORT_MS + 40)) else slideOutVertically(SdMotion.exit(SdMotion.SHORT_MS + 40)) { it },
            modifier = Modifier.align(if (landscape) Alignment.CenterEnd else Alignment.BottomCenter),
        ) {
            val shape = if (landscape) RoundedCornerShape(20.dp) else RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
            // Pull down to close (portrait): the sheet follows the finger; the list inside scrolls first and hands the
            // rest of a downward drag to the sheet once it is at its top. Let go past a third of its height, or flick
            // down, and it closes; otherwise it springs back.
            val dragScope = rememberCoroutineScope()
            val pull = remember { Animatable(0f) }
            var sheetHeight by remember { mutableIntStateOf(0) }
            val pullToClose = remember(landscape) {
                object : NestedScrollConnection {
                    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                        if (landscape || pull.value <= 0f || available.y >= 0f) return Offset.Zero
                        val take = maxOf(available.y, -pull.value)
                        dragScope.launch { pull.snapTo(pull.value + take) }
                        return Offset(0f, take)
                    }

                    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                        if (landscape || source != NestedScrollSource.UserInput || available.y <= 0f) return Offset.Zero
                        dragScope.launch { pull.snapTo(pull.value + available.y) }
                        return Offset(0f, available.y)
                    }

                    override suspend fun onPreFling(available: Velocity): Velocity {
                        if (landscape || pull.value <= 0f) return Velocity.Zero
                        if (available.y > CLOSE_FLING_VELOCITY || pull.value > sheetHeight / 3f) {
                            close()
                        } else {
                            pull.animateTo(0f, SdMotion.spatial(), available.y)
                        }
                        return available
                    }
                }
            }
            BoxWithConstraints {
                val outer = if (landscape) {
                    Modifier.windowInsetsPadding(WindowInsets.safeDrawing).padding(12.dp).width(SHEET_WIDTH_LANDSCAPE)
                } else {
                    Modifier.fillMaxWidth()
                }
                Column(
                    outer.heightIn(max = maxHeight * (if (landscape) 1f else 0.75f))
                        .onSizeChanged { sheetHeight = it.height }
                        .graphicsLayer { translationY = pull.value }
                        .nestedScroll(pullToClose)
                        .then(if (landscape) {
                            Modifier
                        } else {
                            Modifier.draggable(
                                rememberDraggableState { d -> dragScope.launch { pull.snapTo((pull.value + d).coerceAtLeast(0f)) } },
                                Orientation.Vertical,
                                onDragStopped = { v ->
                                    if (v > CLOSE_FLING_VELOCITY || pull.value > sheetHeight / 3f) {
                                        close()
                                    } else {
                                        pull.animateTo(0f, SdMotion.spatial(), v)
                                    }
                                },
                            )
                        })
                        .clip(shape).background(p.card, shape)
                        .border(1.dp, p.stroke, shape)
                        // Swallow taps so they do not reach the scrim.
                        .pointerInput(Unit) { detectTapGestures { } }
                        .then(if (landscape) Modifier else Modifier.windowInsetsPadding(WindowInsets.navigationBars))
                        .padding(top = 8.dp, bottom = 20.dp),
                ) {
                    if (!landscape) {
                        Box(Modifier.align(Alignment.CenterHorizontally).padding(top = 2.dp, bottom = 4.dp).size(width = 36.dp, height = 4.dp).background(p.textTertiary.copy(alpha = 0.35f), CircleShape))
                    }
                    AnimatedContent(
                        targetState = page,
                        transitionSpec = {
                            if (forward) {
                                (slideInHorizontally(SdMotion.spec()) { it / 3 } + fadeIn(SdMotion.enter())) togetherWith (slideOutHorizontally(SdMotion.spec()) { -it / 3 } + fadeOut(SdMotion.exit()))
                            } else {
                                (slideInHorizontally(SdMotion.spec()) { -it / 3 } + fadeIn(SdMotion.enter())) togetherWith (slideOutHorizontally(SdMotion.spec()) { it / 3 } + fadeOut(SdMotion.exit()))
                            }
                        },
                        label = "sheetPage",
                    ) { current ->
                        val first = remember { FocusRequester() }
                        if (requestFocus) {
                            LaunchedEffect(Unit) {
                                delay(PAGE_FOCUS_DELAY_MS)
                                runCatching { first.requestFocus() }
                            }
                        }
                        CompositionLocalProvider(LocalFirstFocus provides first) {
                            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                                when (current) {
                                    SheetPage.MAIN -> {
                                        PageHeader(stringResource(R.string.player_settings), null)
                                        Group { MainPage(menus, videoLabel, aspect, sleepLeftMs, ai, go) }
                                    }
                                    SheetPage.QUALITY -> TrackPage(menus[TrackKind.VIDEO], player, stringResource(R.string.quality_short), videoLabel, back)
                                    SheetPage.AUDIO -> TrackPage(menus[TrackKind.AUDIO], player, stringResource(R.string.audio_track), null, back)
                                    SheetPage.SUBTITLES -> {
                                        TrackPage(menus[TrackKind.TEXT], player, stringResource(R.string.subtitles), null, back)
                                        Group {
                                            SheetRow(Icons.Default.FileOpen, stringResource(R.string.load_subtitle), null, chevron = false) {
                                                picker.launch(arrayOf("application/x-subrip", "text/vtt", "text/plain", "*/*"))
                                            }
                                            SheetRow(Icons.Default.FormatSize, stringResource(R.string.subtitle_style), null, chevron = true) { go(SheetPage.SUB_STYLE) }
                                        }
                                    }
                                    SheetPage.MORE -> {
                                        PageHeader(stringResource(R.string.sheet_more), back)
                                        Group {
                                            SheetRow(Icons.Default.AspectRatio, stringResource(R.string.aspect), stringResource(aspect.labelRes()), chevron = true) { go(SheetPage.ASPECT) }
                                            SheetRow(Icons.Default.Bedtime, stringResource(R.string.sleep_timer), sleepValue(sleepLeftMs), chevron = true) { go(SheetPage.SLEEP) }
                                        }
                                    }
                                    SheetPage.ASPECT -> {
                                        PageHeader(stringResource(R.string.aspect), back)
                                        Group { AspectMode.entries.forEach { mode -> Choice(stringResource(mode.labelRes()), mode == aspect) { onAspect(mode) } } }
                                    }
                                    SheetPage.SLEEP -> SleepPage(sleepLeftMs, back, onSleep = { onSleep(it); if (it != null) close() })
                                    SheetPage.SUB_STYLE -> SubStylePage(subtitleStyle, onSubtitleStyle, back)
                                    SheetPage.AI_LIVE -> AiLivePage(ai, aiHasKey, aiStatus, onAi, onAiKey, back)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MainPage(
    menus: Map<TrackKind, TrackMenu>,
    videoLabel: String?,
    aspect: AspectMode,
    sleepLeftMs: Long?,
    ai: AiLiveSettings,
    go: (SheetPage) -> Unit,
) {
    val auto = stringResource(R.string.track_auto)
    val video = menus[TrackKind.VIDEO]
    val quality = when {
        video == null || video.isAuto -> videoLabel?.let { stringResource(R.string.quality_auto_value, it) } ?: auto
        else -> video.options.firstOrNull { it.selected }?.format?.height?.takeIf { it > 0 }?.let { "${it}p" } ?: videoLabel ?: auto
    }
    val audio = menus[TrackKind.AUDIO]?.let { m ->
        if (m.isAuto) auto else m.options.firstOrNull { it.selected }?.let { TrackOptions.label(it.format) }?.ifBlank { null } ?: auto
    } ?: auto
    val text = menus[TrackKind.TEXT]
    val subs = text?.options?.firstOrNull { it.selected }?.takeIf { !text.isDisabled }?.let { TrackOptions.label(it.format).ifBlank { null } }
        ?: stringResource(R.string.subtitles_off)
    SheetRow(Icons.Default.Tune, stringResource(R.string.quality_short), quality, chevron = true, first = true) { go(SheetPage.QUALITY) }
    SheetRow(Icons.Default.GraphicEq, stringResource(R.string.audio_track), audio, chevron = true) { go(SheetPage.AUDIO) }
    SheetRow(Icons.Default.ClosedCaption, stringResource(R.string.subtitles), subs, chevron = true) { go(SheetPage.SUBTITLES) }
    SheetRow(Icons.Default.Translate, stringResource(R.string.ai_live), aiSummary(ai), chevron = true) { go(SheetPage.AI_LIVE) }
    val more = listOf(stringResource(aspect.labelRes()), sleepLeftMs?.let { formatDuration(it) }).filterNotNull().joinToString(" · ")
    SheetRow(Icons.Default.MoreHoriz, stringResource(R.string.sheet_more), more, chevron = true) { go(SheetPage.MORE) }
}

@Composable
private fun TrackPage(menu: TrackMenu?, player: Player?, title: String, autoDetail: String?, back: () -> Unit) {
    PageHeader(title, back)
    val pl = player
    if (menu == null || pl == null) {
        EmptyNote()
        return
    }

    val isText = menu.kind == TrackKind.TEXT
    val autoLabel = if (isText) {
        stringResource(R.string.subtitles_off)
    } else {
        autoDetail?.let { stringResource(R.string.quality_auto_value, it) } ?: stringResource(R.string.track_auto)
    }
    val autoSelected = if (isText) menu.isDisabled || menu.options.none { it.selected } else menu.isAuto
    Group {
        Choice(autoLabel, autoSelected) { if (isText) TrackOptions.disable(pl, menu.kind) else TrackOptions.auto(pl, menu.kind) }
        val options = if (menu.kind == TrackKind.VIDEO) menu.options.sortedByDescending { it.format.height } else menu.options
        options.forEachIndexed { i, opt ->
            val label = TrackOptions.label(opt.format).ifBlank { stringResource(R.string.track_n, i + 1) }
            Choice(label, opt.selected && !autoSelected) { TrackOptions.select(pl, opt) }
        }
    }
    if (menu.options.isEmpty()) EmptyNote()
}

@Composable
private fun SleepPage(sleepLeftMs: Long?, back: () -> Unit, onSleep: (Int?) -> Unit) {
    val p = SdTheme.palette
    PageHeader(sleepLeftMs?.let { stringResource(R.string.sleep_remaining, formatDuration(it)) } ?: stringResource(R.string.sleep_timer), back)
    Group {
        Choice(stringResource(R.string.sleep_off), sleepLeftMs == null) { onSleep(null) }
        SHEET_SLEEP_PRESETS.forEach { m -> Choice(stringResource(R.string.minutes, m), false) { onSleep(m) } }
    }
    var custom by remember { mutableStateOf("") }
    val ready = (custom.toIntOrNull() ?: 0) > 0
    Row(
        Modifier.fillMaxWidth().padding(horizontal = GROUP_MARGIN, vertical = 10.dp).height(CONTROL_HEIGHT)
            .clip(GROUP_SHAPE).background(p.cardHigh.copy(alpha = GROUP_ALPHA)).padding(start = 16.dp, end = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Default.Timer, null, tint = p.textTertiary, modifier = Modifier.size(20.dp))
        Box(Modifier.weight(1f).padding(horizontal = 12.dp), contentAlignment = Alignment.CenterStart) {
            if (custom.isEmpty()) Text(stringResource(R.string.sleep_custom), color = p.textTertiary, style = MaterialTheme.typography.bodyMedium)
            BasicTextField(
                custom, { v -> custom = v.filter(Char::isDigit).take(3) }, singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = p.textPrimary), cursorBrush = SolidColor(p.accent),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth(),
            )
        }
        Box(
            Modifier.height(CONTROL_HEIGHT - 10.dp).clip(RoundedCornerShape(12.dp))
                .background(if (ready) p.accent else p.textTertiary.copy(alpha = 0.18f))
                .clickable(enabled = ready) { custom.toIntOrNull()?.takeIf { it > 0 }?.let(onSleep) }
                .padding(horizontal = 18.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                stringResource(R.string.sleep_start), color = if (ready) p.onAccent else p.textTertiary,
                style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun aiSummary(ai: AiLiveSettings): String = when {
    ai.subtitles && ai.dubbing -> stringResource(R.string.ai_both)
    ai.subtitles -> stringResource(R.string.ai_subtitles)
    ai.dubbing -> stringResource(R.string.ai_dubbing)
    else -> stringResource(R.string.subtitles_off)
}

/**
 * AI real-time subtitles / dubbing: the two switches, then only the options that apply (dubbing voice / volume while
 * dubbing is on, subtitle look while subtitles are on). Without a key the page is one row that opens the key dialog.
 */
@Composable
private fun AiLivePage(
    ai: AiLiveSettings,
    hasKey: Boolean,
    status: AiLiveStatus,
    onAi: ((AiLiveSettings) -> AiLiveSettings) -> Unit,
    onSetKey: () -> Unit,
    back: () -> Unit,
) {
    val p = SdTheme.palette
    PageHeader(stringResource(R.string.ai_live), back)
    if (!hasKey) {
        Group { SheetRow(Icons.Default.Key, stringResource(R.string.ai_need_key), null, chevron = true, onClick = onSetKey) }
        return
    }
    Group {
        ToggleRow(Icons.Default.Subtitles, stringResource(R.string.ai_subtitles), ai.subtitles) { onAi { it.copy(subtitles = !it.subtitles) } }
        ToggleRow(Icons.Default.RecordVoiceOver, stringResource(R.string.ai_dubbing), ai.dubbing) { onAi { it.copy(dubbing = !it.dubbing) } }
    }
    if (!ai.active) return
    statusText(status)?.let { note ->
        Text(
            note, color = if (status is AiLiveStatus.Error) p.hueRed else p.textTertiary, style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.fillMaxWidth().padding(horizontal = GROUP_MARGIN + 6.dp, vertical = 4.dp),
        )
    }
    SectionLabel(stringResource(R.string.ai_target))
    val targets = AiTargetLanguage.entries
    Segmented(targets.map { stringResource(it.labelRes()) }, targets.indexOf(ai.target)) { i -> onAi { it.copy(target = targets[i]) } }
    SectionLabel(stringResource(R.string.ai_sync))
    val syncs = AiSyncMode.entries
    Segmented(syncs.map { stringResource(it.labelRes()) }, syncs.indexOf(ai.sync)) { i -> onAi { it.copy(sync = syncs[i]) } }
    if (ai.dubbing) {
        SectionLabel(stringResource(R.string.ai_voice))
        val voices = AiLiveSettings.VOICES
        Segmented(
            voices.map { if (it == AiLiveSettings.VOICE_ORIGINAL) stringResource(R.string.ai_voice_original) else it },
            voices.indexOf(ai.voice),
        ) { i -> onAi { it.copy(voice = voices[i]) } }
        SectionLabel(stringResource(R.string.ai_duck))
        val ducks = AiLiveSettings.DUCK_LEVELS
        Segmented(ducks.map { "$it%" }, ducks.indexOf(ai.duckPercent)) { i -> onAi { it.copy(duckPercent = ducks[i]) } }
    }
    if (ai.subtitles) {
        SectionLabel(stringResource(R.string.ai_position))
        val positions = AiCaptionPosition.entries
        Segmented(
            positions.map { stringResource(if (it == AiCaptionPosition.TOP) R.string.ai_pos_top else R.string.ai_pos_bottom) },
            positions.indexOf(ai.position),
        ) { i -> onAi { it.copy(position = positions[i]) } }
        SectionLabel(stringResource(R.string.ai_text_size))
        val scales = AiLiveSettings.TEXT_SCALES
        Segmented(scales.map { "${(it * 100).toInt()}%" }, scales.indexOf(ai.textScale)) { i -> onAi { it.copy(textScale = scales[i]) } }
        Group {
            ToggleRow(null, stringResource(R.string.ai_show_original), ai.showOriginal) { onAi { it.copy(showOriginal = !it.showOriginal) } }
        }
    }
}

internal fun AiSyncMode.labelRes(): Int = when (this) {
    AiSyncMode.OFF -> R.string.ai_sync_off
    AiSyncMode.AUTO -> R.string.ai_sync_auto
    AiSyncMode.LEAD_2S -> R.string.ai_sync_2s
    AiSyncMode.LEAD_3S -> R.string.ai_sync_3s
}

internal fun AiTargetLanguage.labelRes(): Int = when (this) {
    AiTargetLanguage.MANDARIN -> R.string.ai_target_mandarin
    AiTargetLanguage.CANTONESE -> R.string.ai_target_cantonese
}

/** Row with a switch on the right; the whole row toggles. */
@Composable
private fun ToggleRow(icon: ImageVector?, title: String, checked: Boolean, onClick: () -> Unit) {
    val p = SdTheme.palette
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp).clip(RoundedCornerShape(14.dp))
            .sheetClickable(onClick).heightIn(min = ROW_HEIGHT).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Box(
                Modifier.size(34.dp).background(p.accent.copy(alpha = 0.14f), iconPlateShape(34.dp)),
                contentAlignment = Alignment.Center,
            ) { Icon(icon, null, tint = p.accent, modifier = Modifier.size(19.dp)) }
            Spacer(Modifier.width(14.dp))
        }
        Text(
            title, color = p.textPrimary, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
        SdSwitch(checked)
    }
}

@Composable
private fun SubStylePage(style: SubtitleStyle, onStyle: (SubtitleStyle) -> Unit, back: () -> Unit) {
    PageHeader(stringResource(R.string.subtitle_style), back)
    SubPreview(style)
    SectionLabel(stringResource(R.string.sub_size))
    Segmented(SHEET_SUB_SCALES.map { "${(it * 100).toInt()}%" }, SHEET_SUB_SCALES.indexOf(style.scale)) { onStyle(style.copy(scale = SHEET_SUB_SCALES[it])) }
    SectionLabel(stringResource(R.string.sub_color))
    Segmented(
        SHEET_COLOR_NAMES.map { stringResource(it) }, SHEET_SUB_COLORS.indexOf(style.textColor),
        dots = SHEET_SUB_COLORS.map { Color(it) },
    ) { onStyle(style.copy(textColor = SHEET_SUB_COLORS[it])) }
    SectionLabel(stringResource(R.string.sub_background))
    Segmented(SHEET_BG_NAMES.map { stringResource(it) }, SHEET_SUB_BACKGROUNDS.indexOf(style.backgroundColor)) {
        onStyle(style.copy(backgroundColor = SHEET_SUB_BACKGROUNDS[it]))
    }
}

/** A sample line drawn the way subtitles will look, over a dark frame. */
@Composable
private fun SubPreview(style: SubtitleStyle) {
    Box(
        Modifier.fillMaxWidth().padding(horizontal = GROUP_MARGIN, vertical = 6.dp).height(72.dp).clip(GROUP_SHAPE)
            .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color(0xFF3A3F4B), Color(0xFF15171C)))),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            stringResource(R.string.sub_preview), color = Color(style.textColor),
            fontSize = (15f * style.scale.coerceAtMost(1.6f)).sp, maxLines = 1,
            modifier = Modifier.background(Color(style.backgroundColor), RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text, color = SdTheme.palette.textTertiary, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Medium,
        modifier = Modifier.padding(start = GROUP_MARGIN + 6.dp, end = GROUP_MARGIN, top = 14.dp, bottom = 6.dp),
    )
}

/** iOS-style segmented control: one rounded track, the selected segment a raised accent pill that slides between options. */
@Composable
private fun Segmented(labels: List<String>, selected: Int, dots: List<Color>? = null, onPick: (Int) -> Unit) {
    val p = SdTheme.palette
    BoxWithConstraints(
        Modifier.fillMaxWidth().padding(horizontal = GROUP_MARGIN).height(CONTROL_HEIGHT)
            .clip(GROUP_SHAPE).background(p.cardHigh.copy(alpha = GROUP_ALPHA)).padding(4.dp),
    ) {
        val segW = maxWidth / labels.size
        val x by androidx.compose.animation.core.animateDpAsState(segW * selected.coerceAtLeast(0), SdMotion.spatial(), label = "seg")
        if (selected >= 0) {
            Box(
                Modifier.offset(x = x).width(segW).fillMaxHeight().shadow(2.dp, RoundedCornerShape(12.dp))
                    .background(p.accent, RoundedCornerShape(12.dp)),
            )
        }
        Row(Modifier.fillMaxSize()) {
            labels.forEachIndexed { i, label ->
                val on = i == selected
                Row(
                    Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(12.dp)).sheetClickable { onPick(i) },
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    dots?.getOrNull(i)?.let { c ->
                        Box(
                            Modifier.padding(end = 6.dp).size(10.dp).clip(CircleShape).background(c)
                                .border(1.dp, if (on) p.onAccent.copy(alpha = 0.6f) else p.stroke, CircleShape),
                        )
                    }
                    Text(
                        label, color = if (on) p.onAccent else p.textSecondary, maxLines = 1,
                        style = MaterialTheme.typography.labelLarge, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium,
                    )
                }
            }
        }
    }
}

/** Page title, centred, with a round back button on the left (none on the first page). */
@Composable
private fun PageHeader(title: String, back: (() -> Unit)?) {
    val p = SdTheme.palette
    Box(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 12.dp)) {
        if (back != null) {
            Box(
                Modifier.align(Alignment.CenterStart).size(36.dp).focusRequester(LocalFirstFocus.current).clip(CircleShape)
                    .background(p.cardHigh.copy(alpha = GROUP_ALPHA)).sheetClickable(back),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack, stringResource(com.streamdeck.player.core.designsystem.R.string.ds_back),
                    tint = p.textPrimary, modifier = Modifier.size(20.dp),
                )
            }
        }
        Text(
            title, color = p.textPrimary, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.Center).padding(horizontal = 52.dp),
        )
    }
}

/** Rounded inset card holding a page's rows (iOS / One UI grouped list). */
@Composable
private fun Group(content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = GROUP_MARGIN, vertical = 6.dp).clip(GROUP_SHAPE)
            .background(SdTheme.palette.cardHigh.copy(alpha = GROUP_ALPHA)).padding(vertical = 4.dp),
    ) { content() }
}

@Composable
private fun SheetRow(icon: ImageVector?, title: String, value: String?, chevron: Boolean, first: Boolean = false, onClick: () -> Unit) {
    val p = SdTheme.palette
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp).clip(RoundedCornerShape(14.dp))
            .then(if (first) Modifier.focusRequester(LocalFirstFocus.current) else Modifier)
            .sheetClickable(onClick).heightIn(min = ROW_HEIGHT).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Box(
                Modifier.size(34.dp).background(p.accent.copy(alpha = 0.14f), iconPlateShape(34.dp)),
                contentAlignment = Alignment.Center,
            ) { Icon(icon, null, tint = p.accent, modifier = Modifier.size(19.dp)) }
            Spacer(Modifier.width(14.dp))
        }
        Text(
            title, color = p.textPrimary, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
        if (!value.isNullOrEmpty()) {
            Text(
                value, color = p.textTertiary, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 12.dp).widthIn(max = 170.dp),
            )
        }
        if (chevron) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = p.textTertiary, modifier = Modifier.padding(start = 2.dp).size(20.dp))
    }
}

/** Option row: the picked one gets a soft accent fill, accent text and a filled check badge on the right. */
@Composable
private fun Choice(label: String, selected: Boolean, onClick: () -> Unit) {
    val p = SdTheme.palette
    val fill by androidx.compose.animation.animateColorAsState(
        if (selected) p.accent.copy(alpha = 0.12f) else Color.Transparent, SdMotion.spec(), label = "choice",
    )
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp).clip(RoundedCornerShape(14.dp)).background(fill)
            .sheetClickable(onClick).heightIn(min = ROW_HEIGHT - 4.dp).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label, color = if (selected) p.accent else p.textPrimary, style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
        Box(
            Modifier.size(22.dp).clip(CircleShape)
                .then(if (selected) Modifier.background(p.accent) else Modifier.border(1.5.dp, p.textTertiary.copy(alpha = 0.45f), CircleShape)),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) Icon(Icons.Default.Check, null, tint = p.onAccent, modifier = Modifier.size(15.dp))
        }
    }
}

@Composable
private fun EmptyNote() {
    Text(
        stringResource(R.string.no_tracks), color = SdTheme.palette.textTertiary, style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.fillMaxWidth().padding(horizontal = GROUP_MARGIN, vertical = 12.dp),
        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
    )
}

@Composable
private fun sleepValue(leftMs: Long?): String = leftMs?.let { formatDuration(it) } ?: stringResource(R.string.sleep_off)

private fun sheetDisplayName(ctx: android.content.Context, uri: Uri): String =
    ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0) else null
    } ?: uri.lastPathSegment ?: "subtitle.srt"

/** Focus target for the first row of the page being shown (TV opens the sheet with D-pad focus on it). */
private val LocalFirstFocus = staticCompositionLocalOf { FocusRequester() }
private const val PAGE_FOCUS_DELAY_MS = 80L

/** Clickable row that also shows D-pad focus (TV remotes, keyboards) with a tinted background. */
@Composable
private fun Modifier.sheetClickable(onClick: () -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val tint = SdTheme.palette.accent.copy(alpha = 0.18f)
    return this
        .background(if (focused) tint else Color.Transparent)
        .clickable(interactionSource = source, indication = LocalIndication.current, onClick = onClick)
}

/** Comfortable touch rows (Material list item height). */
private val ROW_HEIGHT = 56.dp

/** Shared look of every page: inset rounded groups on a slightly tinted surface. */
private val GROUP_MARGIN = 16.dp
private val GROUP_SHAPE = RoundedCornerShape(18.dp)
private const val GROUP_ALPHA = 0.7f
private val CONTROL_HEIGHT = 48.dp

/** A downward flick faster than this (px/s) closes the sheet. */
private const val CLOSE_FLING_VELOCITY = 1_800f
