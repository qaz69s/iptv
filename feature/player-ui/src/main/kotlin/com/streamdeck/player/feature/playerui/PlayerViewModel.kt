package com.streamdeck.player.feature.playerui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.streamdeck.player.core.data.ChannelRepository
import com.streamdeck.player.core.data.EpgRepository
import com.streamdeck.player.core.data.EpgStatus
import com.streamdeck.player.core.data.LibraryRepository
import com.streamdeck.player.core.data.ParentalRepository
import com.streamdeck.player.core.data.ResolvedStream
import com.streamdeck.player.core.data.StreamResolver
import com.streamdeck.player.core.data.VodRepository
import com.streamdeck.player.core.data.Program
import com.streamdeck.player.core.database.ChannelEntity
import com.streamdeck.player.core.database.ChannelGroupEntity
import com.streamdeck.player.core.database.ChannelListItem
import com.streamdeck.player.core.datastore.AiLiveSettings
import com.streamdeck.player.core.datastore.AppSettings
import com.streamdeck.player.core.datastore.AspectMode
import com.streamdeck.player.core.datastore.SettingsRepository
import com.streamdeck.player.core.datastore.SubtitleStyle
import com.streamdeck.player.core.player.ExternalSubtitle
import com.streamdeck.player.core.player.PipCoordinator
import com.streamdeck.player.core.player.PlaybackError
import com.streamdeck.player.core.player.PlayerController
import com.streamdeck.player.core.player.SleepTimer
import com.streamdeck.player.core.player.StreamRequest
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject

object PlayerArgs {
    const val CATCHUP_START = "catchupStart"
    const val CATCHUP_END = "catchupEnd"
    const val VOD_KEY = "vodKey"
}

sealed interface EpgRefresh {
    data object Idle : EpgRefresh
    data class Running(val count: Int) : EpgRefresh
    data class Done(val count: Int) : EpgRefresh
    data class Failed(val reason: String) : EpgRefresh
}

/** Channel the remote is zapping to, with its now-playing title when the guide has one. */
data class ZapPreview(val channel: ChannelEntity, val nowTitle: String?)

/** Digits typed on the remote and the channel they point at ([channel] null = no channel on that number). */
data class NumberMatch(val number: Int, val channel: ChannelEntity?)

/** Active catch-up window in real UTC ms; null = live. */
data class CatchupWindow(val start: Long, val end: Long)

@OptIn(ExperimentalCoroutinesApi::class, kotlinx.coroutines.DelicateCoroutinesApi::class)
@HiltViewModel
class PlayerViewModel @Inject constructor(
    private val mini: com.streamdeck.player.core.player.MiniPlayer,
    private val savedState: SavedStateHandle,
    private val channels: ChannelRepository,
    private val resolver: StreamResolver,
    private val library: LibraryRepository,
    private val epg: EpgRepository,
    private val vodRepo: VodRepository,
    private val settingsRepo: SettingsRepository,
    private val parental: ParentalRepository,
    val controller: PlayerController,
    val sleep: SleepTimer,
    val pip: PipCoordinator,
    private val warmer: com.streamdeck.player.core.player.StreamWarmer,
) : ViewModel() {
    /** Opened by tapping the mini window: the page fades in around the video instead of a screen transition. */
    val openedFromMini: Boolean = mini.expanding

    private val _channel = MutableStateFlow<ChannelEntity?>(null)
    val channel: StateFlow<ChannelEntity?> = _channel.asStateFlow()

    val settings: StateFlow<AppSettings> = settingsRepo.settings.stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

    /** Per-session aspect override; null = use the default from settings. */
    private val _aspect = MutableStateFlow<AspectMode?>(null)
    val aspect: StateFlow<AspectMode?> = _aspect.asStateFlow()

    private val _catchup = MutableStateFlow<CatchupWindow?>(null)
    val catchup: StateFlow<CatchupWindow?> = _catchup.asStateFlow()

    /**
     * The derived lists only depend on these keys, so a re-import that hands us a new row for the same channel (see
     * [ChannelRepository.track]) re-queries only what actually changed and never flashes an empty list.
     */
    private val channelKey = _channel.distinctUntilChangedBy { it?.let { c -> c.playlistId to c.uniqueKey } }
    private val groupKey = _channel.distinctUntilChangedBy { it?.let { c -> c.playlistId to c.groupId } }

    val isFavorite: StateFlow<Boolean> = channelKey.flatMapLatest { c -> if (c == null) flowOf(false) else library.isFavorite(c) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /** Now/next for the overlay (spec §4.3 覆盖层). */
    val program: StateFlow<OverlayProgram?> = channelKey.flatMapLatest { c ->
        if (c == null) {
            flowOf(null)
        } else {
            epg.nowNext(c.playlistId, c.uniqueKey).map { nn ->
                nn.now?.let { OverlayProgram(it.title, it.start, it.end, nn.next?.title, nn.next?.start, it.category) }
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Today's programmes of the channel (phone “节目单” tab), real time, from local midnight to next morning. */
    val schedule: StateFlow<List<Program>> = channelKey.flatMapLatest { c ->
        if (c == null) {
            flowOf(emptyList())
        } else {
            val zone = ZoneId.systemDefault()
            val from = LocalDate.now(zone).atStartOfDay(zone).toInstant().toEpochMilli()
            epg.programs(c.playlistId, c.uniqueKey, from, from + SCHEDULE_SPAN_MS)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _epgRefresh = MutableStateFlow<EpgRefresh>(EpgRefresh.Idle)

    /** Progress / result of a guide refresh started from the empty schedule. */
    val epgRefresh: StateFlow<EpgRefresh> = _epgRefresh.asStateFlow()

    /** Why the schedule is empty (null while it has programmes); re-checked after every refresh. */
    val epgStatus: StateFlow<EpgStatus?> = combine(channelKey, schedule, _epgRefresh) { c, s, r -> Triple(c, s.isEmpty(), r) }
        .mapLatest { (c, empty, r) ->
            if (c == null || !empty || r is EpgRefresh.Running) null else runCatching { epg.status(c.playlistId, c.uniqueKey) }.getOrNull()
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Downloads the guide of the playing channel's own playlist (not the “active” one the EPG tab uses). */
    fun refreshEpg() {
        val c = _channel.value ?: return
        if (_epgRefresh.value is EpgRefresh.Running) return
        viewModelScope.launch {
            _epgRefresh.value = EpgRefresh.Running(0)
            _epgRefresh.value = runCatching { epg.refresh(c.playlistId) { n -> _epgRefresh.value = EpgRefresh.Running(n) } }
                .fold({ EpgRefresh.Done(it) }, { EpgRefresh.Failed(it.message ?: it.javaClass.simpleName) })
        }
    }

    /** Channels of the current group with now/next (TV zapping list, phone “同组频道”). Hidden while locked. */
    val groupItems: StateFlow<List<ChannelListItem>> = groupKey.flatMapLatest { c ->
        if (c == null) {
            flowOf(emptyList())
        } else {
            channels.groupItems(c.playlistId, c.groupId).map { list ->
                if (parental.isUnlocked()) list else list.filter { !it.channel.locked && !it.groupLocked }
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Group the channel list (tablet side panel, TV zap list) is browsing; null = the playing channel's group. */
    private val _browseGroup = MutableStateFlow<Long?>(null)
    val browseGroup: StateFlow<Long?> = _browseGroup.asStateFlow()

    /** Visible groups of the playing playlist for the channel-list tabs. Locked groups are hidden while locked. */
    val groups: StateFlow<List<ChannelGroupEntity>> = _channel.map { it?.playlistId }.distinctUntilChanged().flatMapLatest { pid ->
        if (pid == null) {
            flowOf(emptyList())
        } else {
            channels.groups(pid).map { list -> if (parental.isUnlocked()) list else list.filter { !it.locked } }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Channels of the browsed group (or favourites) with now/next. */
    val browseItems: StateFlow<List<ChannelListItem>> = combine(groupKey, _browseGroup, ::Pair).flatMapLatest { (c, g) ->
        if (c == null) {
            flowOf(emptyList())
        } else {
            val source = if (g == FAVORITES_GROUP) channels.favorites(c.playlistId, BROWSE_LIMIT) else channels.groupItems(c.playlistId, g ?: c.groupId)
            source.map { list -> if (parental.isUnlocked()) list else list.filter { !it.channel.locked && !it.groupLocked } }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Switches the channel list to [groupId] ([FAVORITES_GROUP] for favourites, null for the playing group). */
    fun browse(groupId: Long?) {
        _browseGroup.value = groupId
    }

    /** Catch-up is possible for this finished programme (archive window of the channel). */
    fun canCatchup(p: Program, now: Long = System.currentTimeMillis()): Boolean {
        val c = _channel.value ?: return false
        return resolver.supportsCatchup(c) && p.isPast(now) && p.start >= resolver.archiveStart(c, now)
    }

    fun playProgram(p: Program) {
        val c = _channel.value ?: return
        val now = System.currentTimeMillis()
        viewModelScope.launch {
            when {
                p.isLive(now) -> if (_catchup.value != null) playLive(c)
                canCatchup(p, now) -> playCatchup(c, p.start, p.end)
                else -> Unit
            }
        }
    }

    /** “从头看”: restarts the airing programme through catch-up when the channel supports it. */
    fun startOver() {
        val c = _channel.value ?: return
        val prog = program.value ?: return
        if (!resolver.supportsCatchup(c)) return
        viewModelScope.launch { playCatchup(c, prog.startMs, System.currentTimeMillis()) }
    }

    val canStartOver: Boolean get() = supportsCatchup && program.value != null

    fun playChannel(id: Long) {
        if (id == _channel.value?.id && _catchup.value == null) return
        viewModelScope.launch { channels.get(id)?.let { playLive(it) } }
    }

    private val _numberInput = MutableStateFlow("")
    val numberInput: StateFlow<String> = _numberInput.asStateFlow()
    private var numberJob: Job? = null

    /** Primary URL of the live channel now playing; lines that start playing under it are remembered per channel. */
    private var livePrimary: String? = null
    private var liveChannel: ChannelEntity? = null

    init {
        // Keep the playing channel's row current: a background playlist refresh replaces every row (new id / groupId,
        // sometimes a new uniqueKey), and the group list / schedule queried with the stale ids came back empty.
        viewModelScope.launch {
            _channel.filterNotNull().distinctUntilChangedBy { it.id }.collectLatest { c ->
                channels.track(c).collect { updated -> if (_channel.value?.id == c.id) onRowReplaced(c, updated) }
            }
        }
        // Previous / next buttons of the system PiP window (live channels only).
        viewModelScope.launch {
            pip.actions.collect { a ->
                if (_vodTitle.value != null || _catchup.value != null) return@collect
                when (a) {
                    com.streamdeck.player.core.player.PipAction.PREVIOUS -> previous()
                    com.streamdeck.player.core.player.PipAction.NEXT -> next()
                }
            }
        }
        viewModelScope.launch {
            controller.readySource.collect { r ->
                val c = liveChannel ?: return@collect
                if (r.primary != livePrimary) return@collect
                settingsRepo.setPreferredLine(c.playlistId, c.uniqueKey, SourceLines.encode(r.index, r.url))
            }
        }
    }

    private fun onRowReplaced(old: ChannelEntity, updated: ChannelEntity) {
        if (liveChannel?.id == old.id) liveChannel = updated
        _channel.value = updated
        rememberChannel(updated)
    }

    /** Persists what is playing so a recreated screen (or a process restored after death) resumes this channel. */
    private fun rememberChannel(c: ChannelEntity) {
        savedState[ARG_CHANNEL_ID] = c.id
        savedState[KEY_PLAYLIST_ID] = c.playlistId
        savedState[KEY_UNIQUE_KEY] = c.uniqueKey
    }

    val supportsCatchup: Boolean get() = _channel.value?.let(resolver::supportsCatchup) ?: false

    /** Plays [c] live; [requestedAt] (elapsedRealtime) is when the user asked for it, e.g. the remote key press. */
    private suspend fun playLive(c: ChannelEntity, requestedAt: Long? = null) {
        if (requestedAt != null) controller.markRequested(requestedAt) else controller.markRequested()
        // The chosen channel gets the bandwidth; neighbours are warmed once it plays.
        warmer.cancel()
        scheduleNeighbourWarmUp(c)
        _channel.value?.takeIf { it.id != c.id && _vodTitle.value == null }?.let { recallChannel = it }
        _channel.value = c
        _catchup.value = null
        rememberChannel(c)
        savedState.remove<Long>(PlayerArgs.CATCHUP_START)
        savedState.remove<Long>(PlayerArgs.CATCHUP_END)
        val stream = resolver.resolve(c)
        val pref = settingsRepo.preferredLine(c.playlistId, c.uniqueKey)
        // A remembered line from the remote list needs that list first (cached after the first fetch).
        val remote = if (c.sourcesUrl != null && pref != null) resolver.remoteMirrors(c, stream.url) else null
        if (_channel.value?.id != c.id) return
        val all = (listOf(stream.url) + stream.backupUrls + remote.orEmpty()).distinct()
        livePrimary = stream.url
        liveChannel = c
        start(
            c.name, c.logoUrl, stream.copy(backupUrls = all.drop(1)), live = true, startPositionMs = 0,
            startIndex = SourceLines.pick(pref, all),
        )
        // Providers listing alternative sources remotely: start on the default line at once, add the rest when known.
        if (c.sourcesUrl != null && remote == null) {
            viewModelScope.launch {
                val mirrors = resolver.remoteMirrors(c, stream.url)
                if (mirrors.isNotEmpty() && _channel.value?.id == c.id) controller.addMirrors(stream.url, mirrors)
            }
        }
        settingsRepo.setLastChannel(c.playlistId, c.uniqueKey)
        library.recordWatch(c)
    }

    /** Takes over the live stream the mini bar kept playing, without opening it again. */
    private suspend fun adoptLive(c: ChannelEntity) {
        _channel.value = c
        _catchup.value = null
        rememberChannel(c)
        livePrimary = resolver.resolve(c).url
        liveChannel = c
    }

    /**
     * Shrinks the player into the mini bar (phone portrait, live only): the screen then closes but [onCleared] leaves
     * playback running. False when there is nothing to keep playing.
     */
    fun minimize(fromX: Float = Float.NaN, fromY: Float = Float.NaN, fromWidth: Float = Float.NaN): Boolean {
        val c = _channel.value ?: return false
        if (_vodTitle.value != null || _catchup.value != null || controller.playerFlow.value == null) return false
        mini.minimize(com.streamdeck.player.core.player.MiniPlayer.Info(c.id, c.name, program.value?.title, c.logoUrl, fromX, fromY, fromWidth))
        return true
    }

    private suspend fun playCatchup(c: ChannelEntity, startMs: Long, endMs: Long) {
        _channel.value = c
        val stream = runCatching { resolver.resolveCatchup(c, startMs, endMs) }.getOrElse {
            controller.reportError(PlaybackError.Other(it.message ?: "catch-up unavailable"))
            return
        }
        _catchup.value = CatchupWindow(startMs, endMs)
        rememberChannel(c)
        savedState[PlayerArgs.CATCHUP_START] = startMs
        savedState[PlayerArgs.CATCHUP_END] = endMs
        livePrimary = null
        start(c.name, c.logoUrl, stream, live = false, startPositionMs = 0)
    }

    private fun start(title: String, logo: String?, s: ResolvedStream, live: Boolean, startPositionMs: Long, startIndex: Int = 0) {
        controller.play(
            StreamRequest(
                url = s.url, title = title, artworkUrl = logo, userAgent = s.userAgent, referrer = s.referrer,
                headers = s.headers, isLive = live, startPositionMs = startPositionMs, allowCleartext = s.allowCleartext,
                backupUrls = s.backupUrls, startIndex = startIndex,
            ),
        )
    }

    /**
     * Time-shift (spec §4.5): moves the playback point by [deltaMs] relative to the current absolute position.
     * Moving past “now” returns to live; the start is clamped to the archive window.
     */
    fun timeshift(deltaMs: Long) {
        val c = _channel.value ?: return
        if (!resolver.supportsCatchup(c)) return
        val now = System.currentTimeMillis()
        val position = _catchup.value?.let { w -> w.start + (controller.playerFlow.value?.currentPosition ?: 0L) } ?: now
        val target = (position + deltaMs).coerceAtLeast(resolver.archiveStart(c, now))
        viewModelScope.launch {
            if (target >= now - LIVE_EDGE_MS) playLive(c) else playCatchup(c, target, now)
        }
    }

    fun goLive() { _channel.value?.let { c -> viewModelScope.launch { playLive(c) } } }

    fun next() { viewModelScope.launch { _channel.value?.let { channels.next(it, parental.isUnlocked()) }?.let { playLive(it) } } }
    fun previous() { viewModelScope.launch { _channel.value?.let { channels.previous(it, parental.isUnlocked()) }?.let { playLive(it) } } }

    private var warmJob: Job? = null

    /** Once [c] has played for a few seconds, warms the channels either side of it (the likely next zap). */
    private fun scheduleNeighbourWarmUp(c: ChannelEntity) {
        warmJob?.cancel()
        warmJob = viewModelScope.launch {
            controller.state.first { it is com.streamdeck.player.core.player.PlaybackState.Playing }
            delay(NEIGHBOUR_WARM_DELAY_MS)
            if (_channel.value?.id != c.id) return@launch
            val unlocked = parental.isUnlocked()
            val targets = listOfNotNull(channels.next(c, unlocked), channels.previous(c, unlocked))
                .filter { it.id != c.id }
                .mapNotNull { warmTarget(it) }
            warmer.warm(targets)
        }
    }

    private suspend fun warmTarget(c: ChannelEntity): com.streamdeck.player.core.player.WarmTarget? =
        runCatching { resolver.resolve(c) }.getOrNull()?.let { s ->
            com.streamdeck.player.core.player.WarmTarget(
                url = s.url,
                userAgent = s.userAgent,
                headers = buildMap { putAll(s.headers); s.referrer?.let { put("Referer", it) } },
                allowCleartext = s.allowCleartext,
            )
        }

    private val _zapPreview = MutableStateFlow<ZapPreview?>(null)

    /** Channel the remote is zapping towards; only committed to the player once the keys go quiet ([ZAP_COMMIT_MS]). */
    val zapPreview: StateFlow<ZapPreview?> = _zapPreview.asStateFlow()
    private var zapJob: Job? = null
    private var zapSeq = 0

    private var lastZapAt = 0L

    /**
     * Remote ▲▼ / CH± zapping, [forward] = next channel. 按下即连: the first press of a run opens its channel at once,
     * timed from the key press. Presses following within [ZAP_RUN_GAP_MS] are a run: each moves the preview and warms
     * the line it points at, and only the channel the run stops on is opened, [ZAP_COMMIT_MS] after the last press, so
     * a quick run never starts a stream per channel.
     */
    fun zap(forward: Boolean) {
        val pressedAt = android.os.SystemClock.elapsedRealtime()
        val firstOfRun = pressedAt - lastZapAt > ZAP_RUN_GAP_MS
        lastZapAt = pressedAt
        val seq = ++zapSeq
        val from = _zapPreview.value?.channel ?: _channel.value ?: return
        zapJob?.cancel()
        zapJob = viewModelScope.launch {
            val unlocked = parental.isUnlocked()
            val target = (if (forward) channels.next(from, unlocked) else channels.previous(from, unlocked)) ?: return@launch
            if (seq != zapSeq) return@launch
            _zapPreview.value = ZapPreview(target, null)
            // Now-playing title for the banner, looked up alongside: the guide must not delay the switch.
            launch {
                val now = runCatching { epg.nowNext(target.playlistId, target.uniqueKey).first().now?.title }.getOrNull()
                if (seq == zapSeq && now != null && _zapPreview.value?.channel?.id == target.id) _zapPreview.value = ZapPreview(target, now)
            }
            val switch = target.id != _channel.value?.id || _catchup.value != null
            if (firstOfRun) {
                if (switch) playLive(target, pressedAt)
                delay(ZAP_COMMIT_MS)
                if (seq == zapSeq) _zapPreview.value = null
                return@launch
            }
            // Start warming the channel the run points at while the banner shows; the next press cancels it.
            warmTarget(target)?.let { warmer.warm(listOf(it)) }
            delay(ZAP_COMMIT_MS)
            if (seq != zapSeq) return@launch
            _zapPreview.value = null
            if (switch) playLive(target, pressedAt)
        }
    }

    /** Channel watched before the current one (remote LAST / OK held on live); null until a second channel played. */
    private var recallChannel: ChannelEntity? = null

    /** Jumps back to the previously watched channel; false when there is none. */
    fun recall(): Boolean {
        val c = recallChannel ?: return false
        zapJob?.cancel()
        _zapPreview.value = null
        viewModelScope.launch { channels.get(c.id)?.takeIf { !it.pending }.let { it ?: channels.byKey(c.playlistId, c.uniqueKey) }?.let { playLive(it) } }
        return true
    }

    val canRecall: Boolean get() = recallChannel != null

    private val _numberMatch = MutableStateFlow<NumberMatch?>(null)

    /** Channel the digits typed so far point at (shown under the number while typing). */
    val numberMatch: StateFlow<NumberMatch?> = _numberMatch.asStateFlow()
    private var numberLookup: Job? = null

    private fun lookupNumber(text: String) {
        numberLookup?.cancel()
        val n = text.toIntOrNull()
        val pid = _channel.value?.playlistId
        if (n == null || pid == null) {
            _numberMatch.value = null
            return
        }
        numberLookup = viewModelScope.launch {
            val c = channels.byNumber(pid, n, parental.isUnlocked())
            if (_numberInput.value == text) _numberMatch.value = NumberMatch(n, c)
        }
    }

    fun toggleFavorite() {
        val c = _channel.value ?: return
        viewModelScope.launch { library.setFavorite(c, !isFavorite.value) }
    }

    /** Remote-control digit entry: commits automatically after [NUMBER_TIMEOUT_MS] of inactivity (spec §4.2). */
    fun digit(d: Int) {
        _numberInput.value = (_numberInput.value + d).takeLast(MAX_DIGITS)
        lookupNumber(_numberInput.value)
        numberJob?.cancel()
        numberJob = viewModelScope.launch {
            delay(NUMBER_TIMEOUT_MS)
            commitNumber()
        }
    }

    fun commitNumber() {
        numberJob?.cancel()
        numberLookup?.cancel()
        val n = _numberInput.value.toIntOrNull()
        _numberInput.value = ""
        _numberMatch.value = null
        val pid = _channel.value?.playlistId ?: return
        if (n != null) {
            viewModelScope.launch {
                val c = channels.byNumber(pid, n, parental.isUnlocked())
                if (c != null) {
                    playLive(c)
                } else {
                    // Nothing on that number: say so for a moment instead of silently doing nothing.
                    _numberMatch.value = NumberMatch(n, null)
                    delay(NUMBER_MISS_SHOW_MS)
                    if (_numberInput.value.isEmpty()) _numberMatch.value = null
                }
            }
        }
    }

    fun setAspect(mode: AspectMode) { _aspect.value = mode }

    fun setSubtitleStyle(style: SubtitleStyle) { viewModelScope.launch { settingsRepo.update { it.copy(subtitle = style) } } }

    /** AI live translation (subtitles / dubbing) state, owned by the app-scoped player. */
    val aiStatus: StateFlow<com.streamdeck.player.core.player.ai.AiLiveStatus> get() = controller.liveTranslator.status
    val aiCaptions: StateFlow<com.streamdeck.player.core.player.ai.LiveCaptions> get() = controller.liveTranslator.captions

    /** Masked saved Gemini key (`AIza…wxyz`), null when none; the key itself never reaches the UI. */
    val geminiKeyMask: StateFlow<String?> = settingsRepo.geminiKeyStamp
        .mapLatest { settingsRepo.geminiKey()?.let(com.streamdeck.player.core.network.gemini.GeminiKeys::mask) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** Saves the key encrypted with the Keystore; null removes it. */
    fun saveGeminiKey(key: String?) { viewModelScope.launch { settingsRepo.setGeminiKey(key) } }

    fun updateAi(transform: (AiLiveSettings) -> AiLiveSettings) {
        viewModelScope.launch { settingsRepo.update { it.copy(aiLive = transform(it.aiLive)) } }
    }

    fun addSubtitle(uri: String, name: String) {
        controller.addExternalSubtitle(ExternalSubtitle(uri, SubtitleMime.forName(name), name))
    }

    private val _vodTitle = MutableStateFlow<String?>(null)

    /** Title shown instead of a channel for movies / episodes. */
    val vodTitle: StateFlow<String?> = _vodTitle.asStateFlow()
    private var vodKey: String? = null
    private var progressJob: Job? = null

    private suspend fun playVod(key: String, resumeAllowed: Boolean = true) {
        val item = vodRepo.resolve(key) ?: return
        vodKey = key
        _vodTitle.value = item.title
        val start = if (resumeAllowed) vodRepo.resumePosition(key) else 0L
        controller.play(
            StreamRequest(
                url = item.stream.url, title = item.title, artworkUrl = item.poster, userAgent = item.stream.userAgent,
                headers = item.stream.headers, isLive = false, startPositionMs = start, allowCleartext = item.stream.allowCleartext,
            ),
        )
        progressJob?.cancel()
        progressJob = viewModelScope.launch {
            while (true) {
                delay(PROGRESS_SAVE_MS)
                saveVodProgress()
            }
        }
    }

    private suspend fun saveVodProgress() {
        val key = vodKey ?: return
        val p = controller.playerFlow.value ?: return
        if (p.duration > 0) vodRepo.saveProgress(key, p.currentPosition, p.duration)
    }

    /** Called when playback ends: marks watched and, if enabled, starts the next episode (spec §4.6). */
    fun onEnded() {
        val key = vodKey ?: return
        viewModelScope.launch {
            vodRepo.markWatched(key)
            if (settings.value.autoplayNext) vodRepo.nextEpisodeKey(key)?.let { playVod(it, resumeAllowed = false) }
        }
    }

    init {
        run {
            // Any player screen takes playback over from the mini bar.
            val miniChannel = mini.info.value?.channelId
            mini.open()
            val vodKey: String? = savedState[PlayerArgs.VOD_KEY]
            if (vodKey != null) {
                viewModelScope.launch { playVod(vodKey) }
                return@run
            }
            val id: Long = checkNotNull(savedState[ARG_CHANNEL_ID])
            val start: Long? = savedState[PlayerArgs.CATCHUP_START]
            val end: Long? = savedState[PlayerArgs.CATCHUP_END]
            // Coming back from the mini bar on the same live channel: keep the running stream (no reload).
            val resumeMini = miniChannel == id && start == null && controller.playerFlow.value != null
            viewModelScope.launch {
                val c = restoreChannel(id) ?: return@launch
                when {
                    start != null && end != null -> playCatchup(c, start, end)
                    resumeMini -> adoptLive(c)
                    else -> playLive(c)
                }
            }
        }
    }

    /** The channel by id, or (after a re-import changed the ids) by the playlist + key saved with it. */
    private suspend fun restoreChannel(id: Long): ChannelEntity? {
        channels.get(id)?.takeIf { !it.pending }?.let { return it }
        val pid: Long = savedState[KEY_PLAYLIST_ID] ?: return null
        val key: String = savedState[KEY_UNIQUE_KEY] ?: return null
        return channels.byKey(pid, key)
    }

    override fun onCleared() {
        progressJob?.cancel()
        val key = vodKey
        val p = controller.playerFlow.value
        if (key != null && p != null && p.duration > 0) {
            val pos = p.currentPosition
            val dur = p.duration
            kotlinx.coroutines.GlobalScope.launch { vodRepo.saveProgress(key, pos, dur) }
        }
        // Minimised: the mini bar owns playback now (its close button stops it).
        if (mini.info.value == null) {
            controller.stop()
            sleep.cancel()
        }
    }

    companion object {
        const val ARG_CHANNEL_ID = "channelId"
        private const val KEY_PLAYLIST_ID = "playingPlaylistId"
        private const val KEY_UNIQUE_KEY = "playingUniqueKey"
        const val NUMBER_TIMEOUT_MS = 1_500L
        private const val NUMBER_MISS_SHOW_MS = 1_500L

        /** Quiet time after the last ▲▼ before the zapped-to channel actually starts. */
        const val ZAP_COMMIT_MS = 300L

        /** A press this soon after the previous one continues a zap run instead of opening its channel at once. */
        const val ZAP_RUN_GAP_MS = 600L

        /** How long a channel plays before its neighbours are warmed. */
        private const val NEIGHBOUR_WARM_DELAY_MS = 4_000L

        /** Pseudo group id of the favourites tab in the channel list. */
        const val FAVORITES_GROUP = -1L
        private const val BROWSE_LIMIT = 500
        private const val MAX_DIGITS = 5
        private const val LIVE_EDGE_MS = 15_000L
        private const val PROGRESS_SAVE_MS = 10_000L
        private const val SCHEDULE_SPAN_MS = 30 * 3_600_000L
    }
}

internal object SubtitleMime {
    fun forName(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "vtt" -> androidx.media3.common.MimeTypes.TEXT_VTT
        "ass", "ssa" -> androidx.media3.common.MimeTypes.TEXT_SSA
        "ttml", "xml", "dfxp" -> androidx.media3.common.MimeTypes.APPLICATION_TTML
        else -> androidx.media3.common.MimeTypes.APPLICATION_SUBRIP
    }
}
