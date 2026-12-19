@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.streamdeck.player.core.player

import android.content.Context
import android.net.Uri
import android.net.wifi.WifiManager
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.preload.DefaultPreloadManager
import androidx.media3.exoplayer.trackselection.AdaptiveTrackSelection
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.trackselection.TrackSelector
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import com.streamdeck.player.core.common.ReconnectPolicy
import com.streamdeck.player.core.common.ReconnectSession
import com.streamdeck.player.core.datastore.BufferProfile
import com.streamdeck.player.core.datastore.DecoderMode
import com.streamdeck.player.core.datastore.SettingsRepository
import com.streamdeck.player.core.network.HttpDefaults
import com.streamdeck.player.core.network.allowingCleartext
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import javax.inject.Inject
import javax.inject.Singleton

internal data class PlayerConfig(
    val decoder: DecoderMode = DecoderMode.HARDWARE_PREFERRED,
    val buffer: BufferProfile = BufferProfile.BALANCED,
    val preloadNeighbours: Boolean = false,
    val fastFirstFrame: Boolean = true,
)

/**
 * App-scoped player owner (spec §8.8): the ExoPlayer instance survives rotation and Activity recreation and is shared
 * with [PlaybackService] for background audio. Hardware decoders are preferred, with FFmpeg as automatic fallback;
 * “software only” mode restricts MediaCodec to software codecs and prefers the FFmpeg extension.
 */
@Singleton
class PlayerController @Inject constructor(
    @ApplicationContext private val context: Context,
    private val okHttp: OkHttpClient,
    settings: SettingsRepository,
    private val network: NetworkMonitor,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _state = MutableStateFlow<PlaybackState>(PlaybackState.Idle)
    val state: StateFlow<PlaybackState> = _state.asStateFlow()

    private val _player = MutableStateFlow<ExoPlayer?>(null)

    /** Current player instance; may change when decoder or buffer settings change. */
    val playerFlow: StateFlow<ExoPlayer?> = _player.asStateFlow()

    private val _current = MutableStateFlow<StreamRequest?>(null)

    /** The stream being played, its [StreamRequest.url] being the source (CDN mirror) currently in use. */
    val current: StateFlow<StreamRequest?> = _current.asStateFlow()

    private val _source = MutableStateFlow<SourceInfo?>(null)

    /** Active source of a channel with CDN mirrors; null for single-source streams. */
    val source: StateFlow<SourceInfo?> = _source.asStateFlow()

    private val _readySource = kotlinx.coroutines.flow.MutableSharedFlow<ReadySource>(extraBufferCapacity = 4)

    /** Emitted each time a source of a multi-line request starts playing (used to remember the working line). */
    val readySource: kotlinx.coroutines.flow.SharedFlow<ReadySource> = _readySource

    /** The request as the caller made it, with every source; [current] carries the one in use. */
    private var request: StreamRequest? = null
    private var sourceIndex = 0

    /** Sources already tried since the last good playback, so a failing channel stops after one round. */
    private var failedSources = 0
    private var stallJob: Job? = null
    private var stutterSwitches = 0
    private val rebuffers = ArrayDeque<Long>()

    /** True once the current source has played, so later buffering counts as a rebuffer. */
    private var startedPlaying = false

    /** When the caller asked for the stream (elapsedRealtime), for [StartupClock]; 0 when not set. */
    private var requestedAtMs = 0L
    private var startClockMs = 0L
    private var firstFrameMeasured = true

    private var config = PlayerConfig()
    private var builtWith: PlayerConfig? = null
    private var allowMetered = true
    private var reconnect = ReconnectSession(ReconnectPolicy())
    private var retryJob: Job? = null

    /**
     * The player's own client: same pool and interceptors, but a short connect timeout so a dead mirror is given up in
     * seconds rather than the 15 s the playlist / EPG downloads allow.
     */
    private val playerHttp: OkHttpClient by lazy {
        okHttp.newBuilder()
            .dns(Ipv4FirstDns)
            .connectTimeout(PLAYER_CONNECT_TIMEOUT_S, java.util.concurrent.TimeUnit.SECONDS)
            // A segment request the server leaves hanging (cold origin; it answers 504 only after 30 s) is dropped
            // and retried after a few seconds of silence. Between-bytes timeout, so slow but flowing downloads are fine.
            .readTimeout(PLAYER_READ_TIMEOUT_S, java.util.concurrent.TimeUnit.SECONDS)
            .build()
    }
    private var httpFactory: OkHttpDataSource.Factory = OkHttpDataSource.Factory(playerHttp).setUserAgent(HttpDefaults.USER_AGENT)
    private var multicastLock: WifiManager.MulticastLock? = null
    private val cleartextClient: OkHttpClient by lazy { playerHttp.allowingCleartext() }

    /** Extensionless stream URLs that turned out to be HLS, so the next start opens them as HLS straight away. */
    private val hlsMemory by lazy { context.getSharedPreferences("hls_streams", Context.MODE_PRIVATE) }

    /** True when the current source was opened as HLS only because [hlsMemory] said so. */
    private var mimeFromMemory = false

    /** True while the current source plays as HLS after the container sniff failed; remembered once it starts. */
    private var learnHls = false

    /** Last measured bandwidth per network kind, and the hosts streams were recently loaded from. */
    private val netPrefs by lazy { context.getSharedPreferences("net_estimate", Context.MODE_PRIVATE) }
    private var meter: androidx.media3.exoplayer.upstream.DefaultBandwidthMeter? = null
    private var lastBandwidthSaveMs = 0L

    /** Bitrate of the stream being started (bits/s), read on the playback thread by the load control; -1 = unknown. */
    @Volatile private var streamBitrate = -1
    private val preconnectedAt = HashMap<String, Long>()

    /** Indices of the current request's other lines that answered a quick probe (failover goes faster when known). */
    private val aliveBackups = java.util.Collections.synchronizedSet(mutableSetOf<Int>())
    private var probeJob: Job? = null

    /** Audio / subtitle choice per channel (keyed by the channel's stream URL), restored when it plays again. */
    private val trackPrefs by lazy { context.getSharedPreferences("track_choices", Context.MODE_PRIVATE) }

    /** Kinds whose saved choice still waits for the current stream's tracks to load. */
    private val pendingRestore = mutableSetOf<TrackKind>()

    private fun trackKey(kind: TrackKind): String? = request?.url?.let { "${kind.name}:$it" }

    init {
        TrackOptions.onUserChoice = { kind, value ->
            if (kind != TrackKind.VIDEO) {
                pendingRestore.remove(kind)
                trackKey(kind)?.let { trackPrefs.edit().putString(it, value).apply() }
            }
        }
        scope.launch {
            settings.settings.map { Triple(PlayerConfig(it.decoder, it.buffer, it.preloadNeighbours, it.fastFirstFrame), it.reconnectMax, it.allowMetered) }
                .distinctUntilChanged()
                .collect { (cfg, max, metered) ->
                    config = cfg
                    allowMetered = metered
                    if (reconnect.policy.maxAttempts != max) reconnect = ReconnectSession(ReconnectPolicy(maxAttempts = max))
                }
        }
        scope.launch {
            network.online.collect { online -> if (online && _state.value is PlaybackState.Reconnecting) retryNow() }
        }
        // While the app is in front, the player keeps its decoders between streams (opening a channel from the list
        // after leaving the player skips the decoder set-up); they are given back as soon as the app goes away.
        // Posted (not immediate): registering replays onStart at once, which must not run before construction ends.
        scope.launch(Dispatchers.Main) {
            androidx.lifecycle.ProcessLifecycleOwner.get().lifecycle.addObserver(
                object : androidx.lifecycle.DefaultLifecycleObserver {
                    override fun onStart(owner: androidx.lifecycle.LifecycleOwner) = setAppInFront(true)
                    override fun onStop(owner: androidx.lifecycle.LifecycleOwner) = setAppInFront(false)
                },
            )
        }
    }

    private var appInFront = false

    private fun setAppInFront(inFront: Boolean) {
        appInFront = inFront
        _player.value?.setForegroundMode(inFront)
        if (!inFront) clearPreloads()
    }

    /** Returns the player, (re)building it if settings that require a new instance have changed. */
    fun obtainPlayer(): ExoPlayer {
        val existing = _player.value
        if (existing != null && builtWith == config) return existing
        val position = existing?.currentPosition
        val item = existing?.currentMediaItem
        preloader.detach()
        existing?.release()
        val created = build(config)
        builtWith = config
        _player.value = created
        if (item != null) created.setMediaItem(item, position ?: C.TIME_UNSET)
        return created
    }

    private fun build(cfg: PlayerConfig): ExoPlayer {
        val renderers = DefaultRenderersFactory(context).setEnableDecoderFallback(true).apply {
            if (cfg.decoder == DecoderMode.SOFTWARE_ONLY) {
                setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
                setMediaCodecSelector(SoftwareOnlyCodecSelector)
            } else {
                setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
            }
        }
        // Low-RAM devices (1 GB boxes) never use the large “stable” buffer (spec §5 降级策略).
        val lowRam = context.getSystemService(android.app.ActivityManager::class.java)?.isLowRamDevice == true
        val b = (if (lowRam && cfg.buffer == BufferProfile.STABLE) BufferProfile.BALANCED else cfg.buffer).durations()
        val load = AdaptiveStartLoadControl(b, FAST_START_MS, fastStart = { fastStartAllowed() })
        val upstream = DataSource.Factory { httpFactory.createDataSource() }
        val dataSource = DefaultDataSource.Factory(context, upstream)
        extractors = DefaultExtractorsFactory().setTsExtractorFlags(
            if (cfg.fastFirstFrame) DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES else 0,
        )
        val audio = AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build()
        // Adaptive (multi-bitrate) HLS: start on a mid rung (~540p) instead of guessing 1080p, so the first 4 s segment is
        // ~1.3 MB rather than ~3 MB; the meter then learns the real speed and steps up after a few seconds of play.
        val saved = netPrefs.getLong(bandwidthKey(), 0L)
        val meter = androidx.media3.exoplayer.upstream.DefaultBandwidthMeter.Builder(context)
            .setInitialBitrateEstimate(if (saved in SAVED_BITRATE_RANGE) saved else INITIAL_BITRATE_ESTIMATE)
            .build()
        this.meter = meter
        // A factory, not an instance: with preloading the preload manager and the player each need their own selector.
        val selectors = TrackSelector.Factory { ctx ->
            DefaultTrackSelector(
                ctx,
                AdaptiveTrackSelection.Factory(QUALITY_UP_AFTER_MS, QUALITY_DOWN_WITHIN_MS, RETAIN_AFTER_DISCARD_MS, BANDWIDTH_FRACTION),
            )
        }
        val sources = DefaultMediaSourceFactory(dataSource, extractors)
        val builder = ExoPlayer.Builder(context, renderers)
            .setAudioAttributes(audio, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
        // Neighbour preloading shares the player's load control, bandwidth meter and playback thread, so a preloaded
        // channel is handed over as is. Not on 1 GB boxes, where the extra buffers would compete with the playing one.
        val player = if (cfg.preloadNeighbours && !lowRam) {
            val pm = DefaultPreloadManager.Builder(context, NeighbourPreloader.statusControl)
                .setMediaSourceFactory(sources)
                .setRenderersFactory(renderers)
                .setTrackSelectorFactory(selectors)
                .setLoadControl(load)
                .setBandwidthMeter(meter)
            pm.buildExoPlayer(builder).also { preloader.attach(pm.build()) }
        } else {
            builder.setBandwidthMeter(meter)
                .setTrackSelector(selectors.createTrackSelector(context))
                .setLoadControl(load)
                .setMediaSourceFactory(sources)
                .build()
        }
        return player.apply {
            addListener(listener)
            addAnalyticsListener(analytics)
            setForegroundMode(appInFront)
        }
    }

    private var extractors = DefaultExtractorsFactory()
    private val preloader = NeighbourPreloader(scope, network::isMetered) { t ->
        DefaultMediaSourceFactory(DefaultDataSource.Factory(context, httpFactoryFor(t)), extractors).createMediaSource(t.toMediaItem())
    }

    /**
     * Prepares the channels either side of the one playing, so zapping to one starts it at once (see
     * [NeighbourPreloader]). False when preloading is off (setting, low-RAM device, metered network): warm them instead.
     */
    fun preloadNeighbours(targets: List<WarmTarget>): Boolean = preloader.preload(targets)

    private fun clearPreloads() = preloader.clear()

    private fun httpFactoryFor(t: WarmTarget): OkHttpDataSource.Factory =
        OkHttpDataSource.Factory(if (t.allowCleartext) cleartextClient else playerHttp)
            .setUserAgent(t.userAgent ?: HttpDefaults.USER_AGENT)
            .setDefaultRequestProperties(t.headers)

    private fun WarmTarget.toMediaItem(): MediaItem {
        val mime = url.guessMimeType() ?: MimeTypes.APPLICATION_M3U8.takeIf { hlsMemory.getBoolean(streamKey(url), false) }
        return MediaItem.Builder()
            .setUri(Uri.parse(url))
            .setMimeType(mime)
            .setMediaMetadata(MediaMetadata.Builder().setTitle(title).setArtworkUri(artworkUrl?.let(Uri::parse)).build())
            .build()
    }

    /** Separate estimates for Wi-Fi / Ethernet and mobile data: one network's speed says little about the other. */
    private fun bandwidthKey(): String = if (network.isMetered()) "bw_metered" else "bw_unmetered"

    /** True when the measured bandwidth is a comfortable multiple of the starting stream's bitrate. */
    private fun fastStartAllowed(): Boolean {
        val br = streamBitrate
        val est = meter?.bitrateEstimate ?: return false
        return br > 0 && est >= br.toLong() * FAST_START_RATIO
    }

    private val analytics = object : androidx.media3.exoplayer.analytics.AnalyticsListener {
        override fun onDownstreamFormatChanged(
            eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
            mediaLoadData: androidx.media3.exoplayer.source.MediaLoadData,
        ) {
            markLine(StartupPhase.MEDIA)
            val f = mediaLoadData.trackFormat ?: return
            if (mediaLoadData.trackType != C.TRACK_TYPE_VIDEO && mediaLoadData.trackType != C.TRACK_TYPE_DEFAULT) return
            val br = if (f.bitrate > 0) f.bitrate else f.averageBitrate
            if (br > 0) streamBitrate = br
        }

        override fun onBandwidthEstimate(
            eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
            totalLoadTimeMs: Int,
            totalBytesLoaded: Long,
            bitrateEstimate: Long,
        ) {
            val now = android.os.SystemClock.elapsedRealtime()
            if (bitrateEstimate !in SAVED_BITRATE_RANGE || now - lastBandwidthSaveMs < BANDWIDTH_SAVE_EVERY_MS) return
            lastBandwidthSaveMs = now
            netPrefs.edit().putLong(bandwidthKey(), bitrateEstimate).apply()
        }

        override fun onLoadCompleted(
            eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
            loadEventInfo: androidx.media3.exoplayer.source.LoadEventInfo,
            mediaLoadData: androidx.media3.exoplayer.source.MediaLoadData,
        ) {
            if (mediaLoadData.dataType == C.DATA_TYPE_MANIFEST) markLine(StartupPhase.PLAYLIST)
        }

        override fun onLoadStarted(
            eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
            loadEventInfo: androidx.media3.exoplayer.source.LoadEventInfo,
            mediaLoadData: androidx.media3.exoplayer.source.MediaLoadData,
        ) {
            if (mediaLoadData.dataType != C.DATA_TYPE_MEDIA) return
            val origin = origin(loadEventInfo.uri.toString()) ?: return
            val hosts = netPrefs.getString(KEY_HOSTS, "").orEmpty().split('\n').filter { it.isNotBlank() }
            if (hosts.firstOrNull() == origin) return
            val updated = (listOf(origin) + hosts.filter { it != origin }).take(MAX_REMEMBERED_HOSTS)
            netPrefs.edit().putString(KEY_HOSTS, updated.joinToString("\n")).apply()
        }
    }

    /**
     * Opens connections (DNS + TCP + TLS) to the hosts segments were recently loaded from, in parallel with the
     * playlist request, so the first segment does not pay for the handshake. At most once a minute per host.
     */
    private fun preconnect(req: StreamRequest) {
        val primary = origin(req.url)
        val now = android.os.SystemClock.elapsedRealtime()
        val hosts = netPrefs.getString(KEY_HOSTS, "").orEmpty().split('\n').filter { it.isNotBlank() && it != primary }
        val client = if (req.allowCleartext) cleartextClient else playerHttp
        for (h in hosts) {
            if (h.startsWith("http://") && !req.allowCleartext) continue
            val last = preconnectedAt[h]
            if (last != null && now - last < PRECONNECT_EVERY_MS) continue
            preconnectedAt[h] = now
            val call = client.newCall(okhttp3.Request.Builder().url("$h/").head().header("User-Agent", req.userAgent ?: HttpDefaults.USER_AGENT).build())
            call.timeout().timeout(PRECONNECT_TIMEOUT_S, java.util.concurrent.TimeUnit.SECONDS)
            call.enqueue(object : okhttp3.Callback {
                override fun onFailure(call: okhttp3.Call, e: java.io.IOException) = Unit
                override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) = response.close()
            })
        }
    }

    /**
     * Asks each other line of a multi-line live channel for its playlist while the first one starts; lines that answer
     * let a stuck start fail over after [FAST_FAILOVER_MS] instead of [SOURCE_STALL_MS].
     */
    private fun probeBackups(req: StreamRequest, sources: List<String>, playing: Int) {
        probeJob?.cancel()
        aliveBackups.clear()
        probeMs.clear()
        if (!req.isLive || sources.size < 2) return
        val headers = buildMap { putAll(req.headers); req.referrer?.let { put("Referer", it) } }
        val client = (if (req.allowCleartext) cleartextClient else playerHttp).newBuilder()
            .callTimeout(PROBE_TIMEOUT_MS, java.util.concurrent.TimeUnit.MILLISECONDS).build()
        probeJob = scope.launch(Dispatchers.IO) {
            sources.withIndex().filter { it.index != playing }.take(MAX_PROBED_LINES).forEach { (i, url) ->
                launch {
                    val started = android.os.SystemClock.elapsedRealtime()
                    val ok = runCatching {
                        val r = okhttp3.Request.Builder().url(url).header("User-Agent", req.userAgent ?: HttpDefaults.USER_AGENT)
                            .apply { headers.forEach { (k, v) -> header(k, v) } }.build()
                        client.newCall(r).execute().use { resp -> resp.isSuccessful && (resp.body?.source()?.request(1) == true) }
                    }.getOrDefault(false)
                    if (ok) {
                        aliveBackups += i
                        probeMs[i] = android.os.SystemClock.elapsedRealtime() - started
                    }
                }
            }
        }
    }

    /** How long each probed backup line took to answer its playlist / first bytes, by source index. */
    private val probeMs = java.util.concurrent.ConcurrentHashMap<Int, Long>()

    /** When the current line was opened, and how long it took to deliver its playlist (or first media); -1 = not yet. */
    private var lineOpenedAtMs = 0L

    @Volatile private var lineFirstMs = -1L

    /** Marks a startup phase and, for the first answer of the line, how fast the line responded. */
    private fun markLine(phase: StartupPhase) {
        StartupClock.mark(phase)
        if (lineFirstMs < 0 && lineOpenedAtMs > 0) lineFirstMs = android.os.SystemClock.elapsedRealtime() - lineOpenedAtMs
    }

    /**
     * Once the line that started has played, compares how fast it answered with the backup lines probed meanwhile;
     * a backup that answered in under half the time (and [FASTER_LINE_MARGIN_MS] sooner) becomes the channel's
     * remembered line, so the next start opens the fastest line. The current playback is left alone.
     */
    private fun learnFasterLine(req: StreamRequest, playing: Int) {
        val own = lineFirstMs.takeIf { it > 0 } ?: return
        val probes = probeJob
        scope.launch {
            probes?.join()
            if (request?.url != req.url) return@launch
            val best = probeMs.entries.filter { it.key != playing }.minByOrNull { it.value } ?: return@launch
            if (best.value * 2 >= own || own - best.value < FASTER_LINE_MARGIN_MS) return@launch
            val url = usableSources(req).getOrNull(best.key) ?: return@launch
            android.util.Log.i("SDStartup", "line ${best.key + 1} answered in ${best.value}ms vs ${own}ms: remembered for next time")
            _readySource.tryEmit(ReadySource(req.url, url, best.key))
        }
    }

    private val listener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY) {
                reconnect.reset()
                failedSources = 0
                stallJob?.cancel()
                if (!startedPlaying) {
                    request?.let { r ->
                        val sources = usableSources(r)
                        if (sources.size > 1) {
                            _readySource.tryEmit(ReadySource(r.url, sources[sourceIndex.mod(sources.size)], sourceIndex))
                            learnFasterLine(r, sourceIndex)
                        }
                    }
                }
                if (learnHls && !startedPlaying) _current.value?.url?.let { hlsMemory.edit().putBoolean(streamKey(it), true).apply() }
                startedPlaying = true
            } else if (playbackState == Player.STATE_BUFFERING && startedPlaying) {
                StartupClock.stall()
                onRebuffer()
            }
            publish()
        }
        override fun onRenderedFirstFrame() {
            StartupClock.mark(StartupPhase.FRAME)
            StartupClock.setAwaitingFrame(false)
        }
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) StartupClock.setAwaitingFrame(false)
            if (isPlaying && !firstFrameMeasured && startClockMs != 0L) {
                firstFrameMeasured = true
                StartupClock.record(android.os.SystemClock.elapsedRealtime() - startClockMs)
            }
            publish()
        }
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) = onPlayPauseChanged(playWhenReady)
        override fun onTracksChanged(tracks: androidx.media3.common.Tracks) = restoreTracks()
        override fun onPlayerError(error: PlaybackException) = handleError(error)
    }

    /** When a live stream was paused (elapsedRealtime), 0 while playing. */
    private var pausedAtMs = 0L

    /**
     * A live stream paused for a while can't simply continue: its old position has left the playlist window, or the
     * server dropped the idle TS connection and the loader waits forever on a dead socket (frozen frame, no buffering).
     * So resuming it reopens the current mirror at the live edge.
     */
    private fun onPlayPauseChanged(playWhenReady: Boolean) {
        val p = _player.value ?: return
        if (!playWhenReady) {
            pausedAtMs = android.os.SystemClock.elapsedRealtime()
            return
        }
        val pausedFor = if (pausedAtMs > 0) android.os.SystemClock.elapsedRealtime() - pausedAtMs else 0L
        pausedAtMs = 0L
        if (pausedFor < LIVE_RESUME_RELOAD_MS || request == null) return
        if (!p.isCurrentMediaItemLive && p.isCurrentMediaItemSeekable) return
        val index = sourceIndex
        scope.launch { if (request != null) openSource(index) }
    }

    /** Re-applies the channel's remembered audio / subtitle choice once its tracks are known. */
    private fun restoreTracks() {
        val p = _player.value ?: return
        if (pendingRestore.isEmpty()) return
        for (kind in pendingRestore.toList()) {
            val saved = trackKey(kind)?.let { trackPrefs.getString(it, null) }
            if (saved == null) { pendingRestore.remove(kind); continue }
            if (TrackOptions.restore(p, kind, saved)) pendingRestore.remove(kind)
        }
    }

    /** A new stream starts from the defaults (another channel's override or "subtitles off" must not leak in). */
    private fun resetTracks(p: ExoPlayer) {
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(TrackKind.AUDIO.type)
            .clearOverridesOfType(TrackKind.TEXT.type)
            .setTrackTypeDisabled(TrackKind.AUDIO.type, false)
            .setTrackTypeDisabled(TrackKind.TEXT.type, false)
            .build()
        pendingRestore.clear()
        pendingRestore += TrackKind.AUDIO
        pendingRestore += TrackKind.TEXT
    }

    private fun publish() {
        val p = _player.value ?: return
        if (_state.value is PlaybackState.Reconnecting && p.playbackState == Player.STATE_IDLE) return
        _state.value = when {
            p.playerError != null -> _state.value
            p.playbackState == Player.STATE_BUFFERING -> PlaybackState.Buffering
            p.playbackState == Player.STATE_ENDED -> PlaybackState.Ended
            p.isPlaying -> PlaybackState.Playing
            p.playbackState == Player.STATE_IDLE -> PlaybackState.Idle
            else -> PlaybackState.Paused
        }
    }

    /** Marks the moment the user picked a channel, before its URL is resolved, so startup time includes that work. */
    fun markRequested() {
        requestedAtMs = android.os.SystemClock.elapsedRealtime()
    }

    fun play(req: StreamRequest) {
        val now = android.os.SystemClock.elapsedRealtime()
        startClockMs = if (requestedAtMs > 0 && now - requestedAtMs < REQUEST_CLOCK_MAX_MS) requestedAtMs else now
        requestedAtMs = 0L
        firstFrameMeasured = false
        StartupClock.reset(startClockMs)
        StartupClock.mark(StartupPhase.OPENED, now)
        ZapGuard.opened(now)
        StartupClock.setAwaitingFrame(true)
        streamBitrate = -1
        preconnect(req)
        retryJob?.cancel()
        stallJob?.cancel()
        reconnect.reset()
        _source.value = null
        request = req
        failedSources = 0
        stutterSwitches = 0
        if (!allowMetered && network.isMetered()) {
            _current.value = req
            _player.value?.stop()
            _state.value = PlaybackState.Error(PlaybackError.MeteredBlocked)
            return
        }
        val sources = usableSources(req)
        if (sources.isEmpty()) {
            _current.value = req
            _player.value?.stop()
            _state.value = PlaybackState.Error(PlaybackError.CleartextBlocked)
            return
        }
        val headers = buildMap {
            putAll(req.headers)
            req.referrer?.let { put("Referer", it) }
        }
        // Per-channel User-Agent / Referer / headers (spec §8.4).
        httpFactory = OkHttpDataSource.Factory(if (req.allowCleartext) cleartextClient else playerHttp)
            .setUserAgent(req.userAgent ?: HttpDefaults.USER_AGENT)
            .setDefaultRequestProperties(headers)
        val first = req.startIndex.coerceIn(0, (sources.size - 1).coerceAtLeast(0))
        openSource(first, req.startPositionMs)
        // The old neighbours are of no use now; the new channel's are preloaded once it plays.
        preloader.onChannelChanged()
        probeBackups(req, sources, first)
    }

    /** Sources the playlist settings allow; plain-HTTP mirrors are skipped unless cleartext is allowed. */
    private fun usableSources(req: StreamRequest): List<String> =
        req.sources.filter { req.allowCleartext || !it.startsWith("http://", ignoreCase = true) }

    /** Opens source [index] of the current request; a stall watchdog moves on to the next mirror if it never starts. */
    private fun openSource(index: Int, startPositionMs: Long = 0) {
        val req = request ?: return
        val sources = usableSources(req)
        if (sources.isEmpty()) return
        sourceIndex = index.mod(sources.size)
        val url = sources[sourceIndex]
        hlsFallbackTried = false
        learnHls = false
        pausedAtMs = 0L
        startedPlaying = false
        rebuffers.clear()
        _current.value = req.copy(url = url)
        _source.value = if (sources.size > 1) SourceInfo(sourceIndex, sources.size) else null
        updateMulticastLock(url)
        val p = obtainPlayer()
        resetTracks(p)
        mimeFromMemory = url.guessMimeType() == null && hlsMemory.getBoolean(streamKey(url), false)
        val mime = if (mimeFromMemory) MimeTypes.APPLICATION_M3U8 else null
        lineOpenedAtMs = android.os.SystemClock.elapsedRealtime()
        lineFirstMs = -1L
        val warm = if (startPositionMs <= 0) preloader.take(req, url) else null
        if (warm != null) {
            StartupClock.markPreloaded()
            p.setMediaSource(warm)
        } else {
            p.setMediaItem(req.toMediaItem(url, mime), if (startPositionMs > 0) startPositionMs else C.TIME_UNSET)
        }
        p.prepare()
        p.playWhenReady = true
        stallJob?.cancel()
        if (sources.size > 1) {
            // Until the source starts, watch whether its buffer still grows: a source whose segment requests hang (the
            // provider fetching from a cold origin) moves on to the next line, a slow but moving one is left alone.
            stallJob = scope.launch {
                var lastBuffered = -1L
                var lastProgressAt = android.os.SystemClock.elapsedRealtime()
                while (true) {
                    delay(STALL_POLL_MS)
                    val now = _player.value ?: return@launch
                    if (now.playbackState == Player.STATE_READY || now.playbackState == Player.STATE_ENDED) return@launch
                    val buffered = now.bufferedPosition
                    val t = android.os.SystemClock.elapsedRealtime()
                    if (buffered != lastBuffered) {
                        lastBuffered = buffered
                        lastProgressAt = t
                    } else if (t - lastProgressAt >= if (synchronized(aliveBackups) { aliveBackups.any { it != sourceIndex } }) FAST_FAILOVER_MS else SOURCE_STALL_MS) {
                        failoverToNextSource()
                        return@launch
                    }
                }
            }
        }
    }

    /** Tries the next CDN mirror; false once every source failed in this round. */
    private fun failoverToNextSource(): Boolean {
        val req = request ?: return false
        val count = usableSources(req).size
        if (count < 2) return false
        failedSources++
        if (failedSources >= count) return false
        retryJob?.cancel()
        openSource(sourceIndex + 1, if (req.isLive) 0L else _player.value?.currentPosition ?: 0L)
        return true
    }

    /**
     * Adds mirrors learned after playback started (a provider's remote sources list) to the request whose primary
     * source is [primary]; the playing source keeps going.
     */
    fun addMirrors(primary: String, mirrors: List<String>) {
        val req = request ?: return
        if (req.url != primary) return
        val merged = (req.backupUrls + mirrors).distinct().filter { it != req.url }
        if (merged == req.backupUrls) return
        val updated = req.copy(backupUrls = merged)
        request = updated
        val count = usableSources(updated).size
        _source.value = if (count > 1) SourceInfo(sourceIndex.coerceAtMost(count - 1), count) else null
    }

    /**
     * Live streams that keep rebuffering (or fall out of the live window) on one source are switched to the next
     * mirror, at most once per other mirror for each channel start, so a channel never cycles forever.
     */
    private fun onRebuffer(): Boolean {
        val req = request ?: return false
        val count = usableSources(req).size
        if (!req.isLive || count < 2 || stutterSwitches >= count - 1) return false
        val now = android.os.SystemClock.elapsedRealtime()
        rebuffers.addLast(now)
        while (rebuffers.isNotEmpty() && now - rebuffers.first() > STUTTER_WINDOW_MS) rebuffers.removeFirst()
        if (rebuffers.size >= STUTTER_LIMIT) {
            rebuffers.clear()
            stutterSwitches++
            retryJob?.cancel()
            openSource(sourceIndex + 1)
            return true
        }
        return false
    }

    /** User-triggered “switch line”: plays the next mirror of the current channel. */
    fun nextSource() {
        val req = request ?: return
        if (usableSources(req).size < 2) return
        retryJob?.cancel()
        reconnect.reset()
        failedSources = 0
        openSource(sourceIndex + 1, if (req.isLive) 0L else _player.value?.currentPosition ?: 0L)
    }

    /** Re-opens the current stream with an extra side-loaded subtitle (SRT/VTT/SSA), keeping the position. */
    fun addExternalSubtitle(sub: ExternalSubtitle) {
        val req = request ?: return
        val p = _player.value ?: return
        val pos = if (req.isLive) 0L else p.currentPosition
        play(req.copy(externalSubtitles = req.externalSubtitles + sub, startPositionMs = pos))
    }

    fun retry() { request?.let(::play) }

    /** Lets callers surface failures that happen before a stream can be opened (e.g. catch-up URL errors). */
    fun reportError(error: PlaybackError) {
        _player.value?.stop()
        _state.value = PlaybackState.Error(error)
    }
    fun togglePause() { _player.value?.let { it.playWhenReady = !it.playWhenReady } }
    fun pause() { _player.value?.pause() }
    fun resume() { _player.value?.play() }

    /**
     * Resumes after the app was backgrounded: a failed/idle stream is reopened and a live stream jumps back to the
     * live edge (its old position has usually left the playlist window while paused).
     */
    fun resumeAfterBackground() {
        val p = _player.value ?: return
        when {
            p.playbackState == Player.STATE_IDLE || _state.value is PlaybackState.Error -> retry()
            p.isCurrentMediaItemLive -> { p.seekToDefaultPosition(); p.play() }
            else -> p.play()
        }
    }

    fun seekBy(deltaMs: Long) {
        val p = _player.value ?: return
        if (!p.isCurrentMediaItemSeekable) return
        val dur = p.duration
        val target = (p.currentPosition + deltaMs).coerceAtLeast(0)
        p.seekTo(if (dur != C.TIME_UNSET) target.coerceAtMost(dur) else target)
    }

    fun seekTo(positionMs: Long) { _player.value?.seekTo(positionMs.coerceAtLeast(0)) }

    /** Sets the playback speed (long-press 2×) and returns the previous one so the caller can restore it; null without a player. */
    fun setSpeed(speed: Float): Float? {
        val p = _player.value ?: return null
        val previous = p.playbackParameters.speed
        p.setPlaybackSpeed(speed)
        return previous
    }

    fun stop() {
        retryJob?.cancel()
        stallJob?.cancel()
        probeJob?.cancel()
        clearPreloads()
        StartupClock.setAwaitingFrame(false)
        request = null
        _source.value = null
        _player.value?.stop()
        _player.value?.clearMediaItems()
        _current.value = null
        _state.value = PlaybackState.Idle
        updateMulticastLock(null)
    }

    /** Set once the current stream has been re-opened as HLS after its container could not be recognised. */
    private var hlsFallbackTried = false

    /**
     * Many IPTV servers serve HLS playlists from URLs without ".m3u8" (Xtream `/live/.../123`, redirects, tokens), which
     * the progressive extractors can't sniff. Re-open such a stream once as HLS before reporting the error.
     */
    private fun tryHlsFallback(e: PlaybackException, p: ExoPlayer): Boolean {
        val req = _current.value ?: return false
        if (hlsFallbackTried || e.errorCode !in CONTAINER_ERRORS || req.url.guessMimeType() != null) return false
        hlsFallbackTried = true
        learnHls = true
        p.setMediaItem(req.toMediaItem(req.url, MimeTypes.APPLICATION_M3U8), if (req.startPositionMs > 0) req.startPositionMs else C.TIME_UNSET)
        p.prepare()
        p.playWhenReady = true
        return true
    }

    /** A stream remembered as HLS that no longer parses as HLS: forget it and open it plainly once. */
    private fun tryForgetHls(e: PlaybackException, p: ExoPlayer): Boolean {
        val req = _current.value ?: return false
        if (!mimeFromMemory || e.errorCode !in CONTAINER_ERRORS + MANIFEST_ERRORS) return false
        mimeFromMemory = false
        learnHls = false
        hlsFallbackTried = true
        hlsMemory.edit().remove(streamKey(req.url)).apply()
        p.setMediaItem(req.toMediaItem(req.url), if (req.startPositionMs > 0) req.startPositionMs else C.TIME_UNSET)
        p.prepare()
        p.playWhenReady = true
        return true
    }

    private fun handleError(e: PlaybackException) {
        val p = _player.value ?: return
        if (tryForgetHls(e, p)) return
        if (tryHlsFallback(e, p)) return
        if (e.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
            // A broken live playlist (media sequence jumping ahead) lands here over and over: count it as a stutter.
            if (startedPlaying && onRebuffer()) return
            p.seekToDefaultPosition()
            p.prepare()
            return
        }
        // A dead or refusing CDN: move straight on to the channel's next mirror before backing off.
        if (failoverToNextSource()) return
        stallJob?.cancel()
        val err = classify(e)
        if (err.isRecoverable()) {
            val wait = reconnect.next()
            if (wait != null) {
                _state.value = PlaybackState.Reconnecting(reconnect.attempts, reconnect.policy.maxAttempts, wait)
                retryJob?.cancel()
                retryJob = scope.launch {
                    delay(wait)
                    retryNow()
                }
                return
            }
        }
        _state.value = PlaybackState.Error(err)
    }

    private fun retryNow() {
        retryJob?.cancel()
        val req = request
        if (req != null && usableSources(req).size > 1) {
            // Start a fresh round from the first mirror (the backed-off reconnect keeps its attempt count).
            failedSources = 0
            openSource(0, if (req.isLive) 0L else _player.value?.currentPosition ?: 0L)
            return
        }
        val p = _player.value ?: return
        p.prepare()
        p.playWhenReady = true
    }

    private fun updateMulticastLock(url: String?) {
        val needs = url != null && (url.startsWith("udp://", true) || url.startsWith("rtp://", true))
        if (needs && multicastLock == null) {
            val wifi = context.applicationContext.getSystemService(WifiManager::class.java)
            multicastLock = wifi?.createMulticastLock("streamdeck-multicast")?.apply { setReferenceCounted(false); acquire() }
        } else if (!needs) {
            multicastLock?.release()
            multicastLock = null
        }
    }

    private fun StreamRequest.toMediaItem(url: String = this.url, forcedMime: String? = null): MediaItem {
        val meta = MediaMetadata.Builder()
            .setTitle(title)
            .setArtist(subtitle)
            .setArtworkUri(artworkUrl?.let(Uri::parse))
            .build()
        val subs = externalSubtitles.map {
            MediaItem.SubtitleConfiguration.Builder(Uri.parse(it.uri))
                .setMimeType(it.mimeType)
                .setLabel(it.label)
                .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                .build()
        }
        return MediaItem.Builder()
            .setUri(Uri.parse(url))
            .setMimeType(forcedMime ?: url.guessMimeType())
            .setMediaMetadata(meta)
            .setSubtitleConfigurations(subs)
            .build()
    }

    companion object {
        internal fun classify(e: PlaybackException): PlaybackError {
            var cause: Throwable? = e.cause
            while (cause != null) {
                if (cause is HttpDataSource.InvalidResponseCodeException) {
                    return PlaybackError.Http(cause.responseCode, serverMessage(cause.responseBody))
                }
                if (cause.message?.contains(CLEARTEXT_MARKER) == true) return PlaybackError.CleartextBlocked
                cause = cause.cause
            }
            return when (e.errorCode) {
                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> PlaybackError.Timeout
                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED -> PlaybackError.Network
                PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED -> PlaybackError.CleartextBlocked
                in DECODER_ERRORS -> PlaybackError.Decoder(e.errorCodeName)
                else -> PlaybackError.Other(e.errorCodeName)
            }
        }

        /**
         * Extracts a short human-readable reason from an HTTP error body: the `error`/`message`/`msg`/`detail` field of a
         * JSON object, or the first line of plain text. HTML pages (Cloudflare, nginx) and binary bodies return null.
         */
        internal fun serverMessage(body: ByteArray?): String? {
            val text = body?.takeIf { it.isNotEmpty() }
                ?.let { String(it.copyOf(minOf(it.size, MAX_ERROR_BODY)), Charsets.UTF_8).trim() }
                .orEmpty()
            val reason = when {
                text.isEmpty() || text.startsWith("<") -> null
                text.startsWith("{") -> JSON_REASON.find(text)?.groupValues?.get(2)?.replace("\\\"", "\"")?.replace("\\n", " ")
                text.any { it.code < 0x09 } -> null
                else -> text.lineSequence().first()
            }
            return reason?.trim()?.take(MAX_ERROR_TEXT)?.ifBlank { null }
        }

        /** A request marked longer ago than this is stale and not used as the startup clock's origin. */
        private const val REQUEST_CLOCK_MAX_MS = 30_000L

        /** A mirror that has not started playing after this long is treated as dead when another one exists. */
        private const val SOURCE_STALL_MS = 6_000L
        private const val STALL_POLL_MS = 1_000L

        /** Start after this much media when the connection is [FAST_START_RATIO]× the stream's bitrate or faster. */
        private const val FAST_START_MS = 1_000
        private const val FAST_START_RATIO = 3L
        private val SAVED_BITRATE_RANGE = 500_000L..200_000_000L
        private const val BANDWIDTH_SAVE_EVERY_MS = 15_000L
        private const val KEY_HOSTS = "segment_hosts"
        private const val MAX_REMEMBERED_HOSTS = 4
        private const val PRECONNECT_EVERY_MS = 60_000L
        private const val PRECONNECT_TIMEOUT_S = 5L
        private const val PROBE_TIMEOUT_MS = 3_000L
        private const val MAX_PROBED_LINES = 2

        /** A backup line must answer at least this much sooner than the playing one to become the remembered line. */
        private const val FASTER_LINE_MARGIN_MS = 400L

        /** Failover after this long without progress when another line is known to answer. */
        private const val FAST_FAILOVER_MS = 3_000L

        /** First-guess bandwidth for adaptive streams before anything was measured (bits/s). */
        private const val INITIAL_BITRATE_ESTIMATE = 4_000_000L
        private const val QUALITY_UP_AFTER_MS = 5_000
        private const val QUALITY_DOWN_WITHIN_MS = 25_000
        private const val RETAIN_AFTER_DISCARD_MS = 25_000
        private const val BANDWIDTH_FRACTION = 0.7f

        /** Connect timeout of the player's HTTP client, in seconds. */
        private const val PLAYER_CONNECT_TIMEOUT_S = 5L

        /** Read (between bytes) timeout of the player's HTTP client, in seconds; OkHttp's shared client uses 30. */
        private const val PLAYER_READ_TIMEOUT_S = 6L

        /** A live stream paused longer than this is reopened at the live edge on resume. */
        private const val LIVE_RESUME_RELOAD_MS = 3_000L

        /** This many rebuffers (or live-window falls) within [STUTTER_WINDOW_MS] move a live channel to its next mirror. */
        private const val STUTTER_LIMIT = 4
        private const val STUTTER_WINDOW_MS = 60_000L
        private const val MAX_ERROR_BODY = 4_096
        private const val MAX_ERROR_TEXT = 160
        private val JSON_REASON = Regex("\"(error|message|msg|detail)\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"")

        /** Message used by the network layer when a cleartext request is refused. */
        const val CLEARTEXT_MARKER = "CLEARTEXT_BLOCKED"

        private val CONTAINER_ERRORS = setOf(
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
        )

        private val MANIFEST_ERRORS = setOf(
            PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED,
            PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED,
        )

        private val DECODER_ERRORS = setOf(
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
            PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
        )
    }
}

/**
 * HLS / DASH by URL; null leaves it to the progressive extractors' sniffing. A path ending in `.m3u` is treated as HLS
 * too: IPTV providers commonly serve HLS media playlists as `…/tv.m3u?token=…`, and a stream URL inside an IPTV list
 * is never a plain audio M3U.
 */
internal fun String.guessMimeType(): String? {
    val lower = lowercase()
    val path = lower.substringBefore('#').substringBefore('?')
    return when {
        ".m3u8" in lower || path.endsWith(".m3u") -> MimeTypes.APPLICATION_M3U8
        ".mpd" in lower -> MimeTypes.APPLICATION_MPD
        else -> null
    }
}

internal fun PlaybackError.isRecoverable(): Boolean = when (this) {
    PlaybackError.Network, PlaybackError.Timeout -> true
    is PlaybackError.Http -> code >= 500 || code == 408 || code == 429
    is PlaybackError.Other -> detail.startsWith("ERROR_CODE_IO")
    else -> false
}

/**
 * Key for a stream in [PlayerController]'s HLS memory: a hash of the URL without its query and fragment (tokens change,
 * the stream does not). Hashed so stream URLs, which can carry account credentials, are never written to disk.
 */
/** `scheme://host[:port]` of a URL; null when it is not http(s). */
internal fun origin(url: String): String? = url.toHttpUrlOrNull()?.let { u ->
    if (u.scheme != "http" && u.scheme != "https") {
        null
    } else if (u.port == okhttp3.HttpUrl.defaultPort(u.scheme)) {
        "${u.scheme}://${u.host}"
    } else {
        "${u.scheme}://${u.host}:${u.port}"
    }
}

internal fun streamKey(url: String): String {
    val bytes = url.substringBefore('#').substringBefore('?').toByteArray(Charsets.UTF_8)
    return java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}

internal data class BufferDurations(val minMs: Int, val maxMs: Int, val startMs: Int, val rebufferMs: Int)

internal fun BufferProfile.durations(): BufferDurations = when (this) {
    BufferProfile.LOW_LATENCY -> BufferDurations(2_000, 10_000, 500, 1_000)
    BufferProfile.BALANCED -> BufferDurations(15_000, 50_000, 2_500, 5_000)
    BufferProfile.STABLE -> BufferDurations(30_000, 120_000, 5_000, 10_000)
}

/** Restricts MediaCodec to software implementations for the “仅软件解码” switch. */
internal val SoftwareOnlyCodecSelector = MediaCodecSelector { mimeType, requiresSecureDecoder, requiresTunnelingDecoder ->
    MediaCodecSelector.DEFAULT.getDecoderInfos(mimeType, requiresSecureDecoder, requiresTunnelingDecoder).filter { it.softwareOnly }
}
