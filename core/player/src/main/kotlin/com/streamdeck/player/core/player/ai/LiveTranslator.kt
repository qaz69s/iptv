package com.streamdeck.player.core.player.ai

import android.os.SystemClock
import android.util.Log
import androidx.media3.common.Player
import com.streamdeck.player.core.common.ReconnectPolicy
import com.streamdeck.player.core.common.ReconnectSession
import androidx.media3.exoplayer.ExoPlayer
import com.streamdeck.player.core.datastore.AiLiveSettings
import com.streamdeck.player.core.datastore.AiSyncMode
import com.streamdeck.player.core.datastore.AiTargetLanguage
import com.streamdeck.player.core.datastore.SettingsRepository
import com.streamdeck.player.core.network.gemini.GeminiKeys
import com.streamdeck.player.core.network.gemini.GeminiLiveProtocol
import com.streamdeck.player.core.network.gemini.GeminiLiveSocket
import com.streamdeck.player.core.network.gemini.LiveFailure
import com.streamdeck.player.core.network.gemini.ServerEvent
import com.streamdeck.player.core.player.NetworkMonitor
import com.streamdeck.player.core.player.PlaybackState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import javax.inject.Inject
import javax.inject.Singleton

/** Why AI live translation is not running; the UI shows a short message per reason. */
enum class AiLiveError { NO_KEY, INVALID_KEY, MODEL_UNAVAILABLE, QUOTA, OFFLINE, NETWORK, SERVER, NO_AUDIO }

sealed interface AiLiveStatus {
    /** Both switches off, or nothing playing. */
    data object Off : AiLiveStatus
    data object Connecting : AiLiveStatus
    data object Active : AiLiveStatus
    data class Reconnecting(val attempt: Int, val maxAttempts: Int) : AiLiveStatus
    data class Error(val reason: AiLiveError) : AiLiveStatus
}

/**
 * AI real-time bilingual subtitles + Chinese dubbing (Gemini Live Translate).
 *
 * Runs only while a switch is on, a key is saved and the player is playing; otherwise nothing is tapped, connected or
 * allocated (the [DubPlayer]'s AudioTrack and thread are created on the first translated chunk). One Live session per
 * stream: a new channel, model, language or voice starts a new session; pause / stop / exit closes it cleanly. Sessions
 * are rotated before the server's limit (on `GoAway`, or proactively), with the new one taking over the audio before
 * the old one is closed. Failures back off with [ReconnectPolicy]; a bad key or model stops with an error state.
 *
 * Subtitles and dubbing come from the same session: the translated audio is played only while dubbing is on, so
 * toggling dubbing never costs another request.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class LiveTranslator @Inject constructor(
    private val settings: SettingsRepository,
    okHttp: OkHttpClient,
    private val network: NetworkMonitor,
) {
    /** Shared with every player instance's audio sink (see [TappedRenderersFactory]). */
    val tap = AudioTap()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val socketClient: OkHttpClient by lazy { GeminiLiveSocket.clientFrom(okHttp) }

    private val _status = MutableStateFlow<AiLiveStatus>(AiLiveStatus.Off)
    val status: StateFlow<AiLiveStatus> = _status.asStateFlow()

    private val _captions = MutableStateFlow(LiveCaptions())
    val captions: StateFlow<LiveCaptions> = _captions.asStateFlow()

    /** Latest AI settings, read on the socket thread to decide whether to play the dub. */
    @Volatile private var ai = AiLiveSettings()
    private val assembler = CaptionAssembler()

    @Volatile private var dub: DubPlayer? = null
    private var attached = false

    /** The socket audio is sent to; swapped during a session rotation. */
    @Volatile private var active: Conn? = null

    /** Every socket not yet closed (the old one lingers for a moment during a rotation); all closed when a session ends. */
    private val openConns: MutableSet<Conn> = java.util.Collections.synchronizedSet(mutableSetOf())

    /** What a session needs; any change starts a new one. */
    private data class Spec(
        val model: String,
        val target: AiTargetLanguage,
        val voice: String,
        val stream: String,
        val keyStamp: Int,
        val sync: AiSyncMode,
    )

    /** Builds the muted audio-only twin for 画面同步 (set by [attach]); null = sync unavailable. */
    private var lookaheadFactory: ((AudioTap) -> ExoPlayer?)? = null

    /** 画面同步 state of the running session; all null / 0 while sync is off, so nothing extra runs. */
    @Volatile private var scheduler: OutputScheduler? = null

    /** How long Gemini's answers are held back so they line up with the picture; 0 = shown as they arrive. */
    @Volatile private var holdMs = 0L

    @Volatile private var latency = LatencyTracker()

    @Volatile private var sync: LookaheadSync? = null

    private sealed interface Wanted {
        data object Off : Wanted
        data object Offline : Wanted
        data class Run(val spec: Spec) : Wanted
    }

    /**
     * Starts following the player. Called once by the player controller with its flows: [primaryUrl] identifies the
     * stream (null when stopped); [lookahead] builds the muted audio-only twin used by 画面同步.
     */
    fun attach(
        player: StateFlow<Player?>,
        state: StateFlow<PlaybackState>,
        primaryUrl: StateFlow<String?>,
        lookahead: ((AudioTap) -> ExoPlayer?)? = null,
    ) {
        if (attached) return
        attached = true
        lookaheadFactory = lookahead
        scope.launch {
            settings.settings.map { it.aiLive }.distinctUntilChanged().collect {
                ai = it
                if (!it.dubbing) dub?.flush()
            }
        }
        val playing: Flow<Boolean> = state.map { it is PlaybackState.Playing || it is PlaybackState.Buffering }.distinctUntilChanged()
        combine(
            settings.settings.map { it.aiLive }.distinctUntilChanged(),
            settings.geminiKeyStamp,
            primaryUrl,
            playing,
            network.online,
        ) { s, keyStamp, url, isPlaying, online ->
            when {
                !s.active || url == null || !isPlaying -> Wanted.Off
                !online -> Wanted.Offline
                else -> Wanted.Run(Spec(s.model.trim(), s.target, s.voice.trim(), url, keyStamp, s.sync))
            }
        }.distinctUntilChanged().let { wanted ->
            scope.launch {
                wanted.collectLatest { w ->
                    when (w) {
                        Wanted.Off -> _status.value = AiLiveStatus.Off
                        Wanted.Offline -> _status.value = AiLiveStatus.Error(AiLiveError.OFFLINE)
                        is Wanted.Run -> runSession(w.spec, player)
                    }
                }
            }
        }
    }

    /** One stream's translation, until cancelled by a change of what is wanted. */
    private suspend fun runSession(spec: Spec, player: StateFlow<Player?>) {
        _status.value = AiLiveStatus.Connecting
        val key = settings.geminiKey()
        if (key == null || !GeminiKeys.looksValid(key)) {
            _status.value = AiLiveStatus.Error(if (key == null) AiLiveError.NO_KEY else AiLiveError.INVALID_KEY)
            awaitCancellation()
        }
        val audio = Channel<ShortArray>(capacity = AUDIO_QUEUE, onBufferOverflow = BufferOverflow.DROP_OLDEST)
        val reconnect = ReconnectSession(ReconnectPolicy(maxAttempts = MAX_ATTEMPTS, baseDelayMs = 1_000, maxDelayMs = 30_000))
        val setup = GeminiLiveProtocol.setupMessage(
            model = spec.model,
            targetLanguageCode = spec.target.code,
            voice = spec.voice.ifBlank { null },
            instruction = if (spec.target == AiTargetLanguage.CANTONESE) CANTONESE_INSTRUCTION else null,
        )
        try {
            coroutineScope {
                tap.lastDeliveredAt = 0L
                val send: (ShortArray) -> Unit = { audio.trySend(it) }
                tap.consumer = send
                latency = LatencyTracker()
                val factory = lookaheadFactory
                if (spec.sync != AiSyncMode.OFF && factory != null) {
                    val s = LookaheadSync(factory)
                    sync = s
                    scheduler = OutputScheduler { SystemClock.elapsedRealtime() }
                    launch { followPicture(s, spec.sync, player, send) }
                }
                launch(Dispatchers.IO) { pumpAudio(audio) }
                launch { watchAudio() }
                launch { expireCaptions() }
                launch { ducking(player) }

                var conn = connectWithBackoff(setup, key, reconnect) ?: awaitCancellation()
                while (isActive) {
                    active = conn
                    _status.value = AiLiveStatus.Active
                    val rotateIn = rotationMs(spec.model) - (SystemClock.elapsedRealtime() - conn.openedAt)
                    val end: Long? = select {
                        conn.closed.onAwait { -1L }
                        conn.goAway.onAwait { it ?: 0L }
                        onTimeout(rotateIn.coerceAtLeast(0L)) { 0L }
                    }
                    if (end == -1L) {
                        // The connection dropped: reconnect with back-off (or stop on a permanent failure).
                        active = null
                        val failure = conn.closed.getCompleted()
                        log("session closed: ${failure?.javaClass?.simpleName}")
                        if (failure != null && !failure.retryable) {
                            _status.value = AiLiveStatus.Error(failure.toError())
                            awaitCancellation()
                        }
                        conn = connectWithBackoff(setup, key, reconnect) ?: awaitCancellation()
                    } else {
                        // Planned rotation: open the next session while the current one keeps translating.
                        log("rotating session")
                        val old = conn
                        conn = connectWithBackoff(setup, key, reconnect, quiet = true) ?: awaitCancellation()
                        launch {
                            delay(ROTATION_GRACE_MS)
                            old.socket.close()
                        }
                    }
                }
            }
        } finally {
            tap.consumer = null
            sync?.release()
            sync = null
            holdMs = 0L
            scheduler?.shutdown()
            scheduler = null
            audio.close()
            active = null
            synchronized(openConns) { openConns.toList() }.forEach { it.socket.close() }
            withContext(kotlinx.coroutines.NonCancellable) { stopOutputs(player) }
        }
    }

    /** Opens a session, retrying with back-off; null (after setting an error status) when it gives up. */
    private suspend fun connectWithBackoff(setup: String, key: String, reconnect: ReconnectSession, quiet: Boolean = false): Conn? {
        while (true) {
            if (!quiet) {
                _status.value = if (reconnect.attempts == 0) {
                    AiLiveStatus.Connecting
                } else {
                    AiLiveStatus.Reconnecting(reconnect.attempts, reconnect.policy.maxAttempts)
                }
            }
            val conn = Conn(setup, key)
            val failure = withTimeoutOrNull(CONNECT_TIMEOUT_MS) { conn.ready.await() } ?: if (conn.ready.isCompleted) null else LiveFailure.Network
            if (failure == null) {
                reconnect.reset()
                return conn
            }
            conn.socket.cancel()
            log("connect failed: ${failure.javaClass.simpleName}")
            if (!failure.retryable) {
                _status.value = AiLiveStatus.Error(failure.toError())
                return null
            }
            val wait = reconnect.next()
            if (wait == null) {
                _status.value = AiLiveStatus.Error(failure.toError())
                return null
            }
            _status.value = AiLiveStatus.Reconnecting(reconnect.attempts, reconnect.policy.maxAttempts)
            delay(if (failure is LiveFailure.Quota) wait * QUOTA_BACKOFF_FACTOR else wait)
            if (!network.isOnline()) {
                _status.value = AiLiveStatus.Error(AiLiveError.OFFLINE)
                return null
            }
        }
    }

    /** Sends tapped audio to the active session in 100 ms chunks. Runs on IO. */
    private suspend fun pumpAudio(audio: Channel<ShortArray>) {
        val chunk = ShortArray(GeminiLiveProtocol.CHUNK_SAMPLES)
        var filled = 0
        for (piece in audio) {
            var i = 0
            while (i < piece.size) {
                val n = minOf(piece.size - i, chunk.size - filled)
                piece.copyInto(chunk, filled, i, i + n)
                filled += n
                i += n
                if (filled == chunk.size) {
                    val conn = active
                    // Drop audio while no session is ready, or when the uplink can't keep up (keeps latency bounded).
                    if (conn != null && conn.socket.isReady && conn.socket.queueSize() < MAX_SEND_BACKLOG) {
                        conn.socket.send(GeminiLiveProtocol.audioMessage(chunk))
                        if (sync != null) latency.onChunk(LatencyTracker.rms(chunk), SystemClock.elapsedRealtime())
                    }
                    filled = 0
                }
            }
        }
    }

    /** Flags streams whose audio can't be tapped (encoded passthrough to HDMI, no audio track). */
    private suspend fun watchAudio() {
        delay(NO_AUDIO_AFTER_MS)
        while (true) {
            val last = (sync?.takeIf { it.locked }?.tap ?: tap).lastDeliveredAt
            val silentFor = SystemClock.elapsedRealtime() - last
            if (last == 0L || silentFor > NO_AUDIO_AFTER_MS) {
                if (_status.value == AiLiveStatus.Active) _status.value = AiLiveStatus.Error(AiLiveError.NO_AUDIO)
            } else if (_status.value == AiLiveStatus.Error(AiLiveError.NO_AUDIO)) {
                _status.value = AiLiveStatus.Active
            }
            delay(AUDIO_CHECK_MS)
        }
    }

    /** Clears the subtitles once nothing new was said for a while. */
    private suspend fun expireCaptions() {
        while (true) {
            delay(CAPTION_CHECK_MS)
            val c = _captions.value
            if (!c.isEmpty && SystemClock.elapsedRealtime() - c.updatedAt > CAPTION_TTL_MS) {
                assembler.clear()
                _captions.value = LiveCaptions()
            }
        }
    }

    /** Socket thread. */
    private fun onEvent(from: Conn, e: ServerEvent) {
        if (e is ServerEvent.GoAway) {
            from.goAway.complete(e.timeLeftMs)
            return
        }
        if (e is ServerEvent.OutputText || e is ServerEvent.Audio) latency.onResult(SystemClock.elapsedRealtime())
        // 画面同步: answers wait until the picture reaches the audio they were made from.
        val s = scheduler
        val hold = holdMs
        if (s != null && hold > 0) s.post(hold) { deliver(e) } else deliver(e)
    }

    /** Shows / plays one answer (socket thread, or the [OutputScheduler] thread while 画面同步 holds answers back). */
    private fun deliver(e: ServerEvent) {
        // During a rotation the old session may still deliver its last words for a moment; they are kept, since it no
        // longer receives audio its output ends by itself.
        when (e) {
            is ServerEvent.InputText -> { assembler.appendOriginal(e.text); publishCaptions() }
            is ServerEvent.OutputText -> { assembler.appendTranslated(e.text); publishCaptions() }
            is ServerEvent.Audio -> if (ai.dubbing) dubPlayer().write(e.pcm)
            ServerEvent.TurnComplete -> assembler.endTurn()
            ServerEvent.Interrupted -> dub?.flush()
            is ServerEvent.Error -> log("server error event")
            is ServerEvent.GoAway, ServerEvent.SetupComplete, ServerEvent.Unknown -> Unit
        }
    }

    /**
     * 画面同步 loop (main thread): keeps the look-ahead twin [leadMs][LookaheadSync.leadMs] ahead of the picture, sends
     * Gemini the twin's audio while it holds that lead (the main player's otherwise), and sets how long answers wait.
     * 自动 sets the lead from the measured answer time (p75 + margin, 1–4 s), changing it at most every 30 s.
     */
    private suspend fun followPicture(s: LookaheadSync, mode: AiSyncMode, player: StateFlow<Player?>, send: (ShortArray) -> Unit) {
        s.leadMs = mode.fixedLeadMs ?: LatencyTracker.autoLeadMs(latency.percentile(P_LEAD))
        var leadChangedAt = SystemClock.elapsedRealtime()
        var wasLocked = false
        while (true) {
            delay(LookaheadSync.TICK_MS)
            val now = SystemClock.elapsedRealtime()
            if (mode == AiSyncMode.AUTO && latency.sampleCount() >= LatencyTracker.MIN_SAMPLES && now - leadChangedAt > AUTO_LEAD_EVERY_MS) {
                val next = LatencyTracker.autoLeadMs(latency.percentile(P_LEAD))
                if (kotlin.math.abs(next - s.leadMs) >= AUTO_LEAD_STEP_MS) {
                    s.leadMs = next
                    leadChangedAt = now
                }
            }
            s.tick(player.value)
            val locked = s.locked && !s.failed
            if (locked != wasLocked) {
                log(if (locked) "sync on, lead ${s.measuredLeadMs} ms" else "sync off")
                if (locked) s.tap.lastDeliveredAt = now
                s.tap.consumer = if (locked) send else null
                tap.consumer = if (locked) null else send
                wasLocked = locked
            }
            holdMs = if (locked) (s.measuredLeadMs - latency.percentile(P_HOLD)).coerceAtLeast(0L) else 0L
        }
    }

    private fun publishCaptions() {
        _captions.value = assembler.snapshot(SystemClock.elapsedRealtime())
    }

    @Synchronized private fun dubPlayer(): DubPlayer = dub ?: DubPlayer(GeminiLiveProtocol.OUTPUT_SAMPLE_RATE).also { dub = it }

    /** Main thread: frees the dub, restores the volume, clears the subtitles. */
    private fun stopOutputs(player: StateFlow<Player?>) {
        synchronized(this) {
            dub?.release()
            dub = null
        }
        assembler.clear()
        _captions.value = LiveCaptions()
        duckLevel = 1f
        player.value?.let { if (baseVolume != null) it.volume = baseVolume ?: 1f }
        baseVolume = null
    }

    /** Current ducking multiplier (1 = full volume). Main thread. */
    private var duckLevel = 1f

    /** Player volume before ducking started; restored afterwards. Main thread. */
    private var baseVolume: Float? = null

    /**
     * Lowers the main player to [AiLiveSettings.duckPercent] while dubbed speech plays and brings it back afterwards,
     * with short linear fades. Runs only during a session; touches the volume only while dubbing is on and a dub has
     * been heard.
     */
    private suspend fun ducking(player: StateFlow<Player?>) {
        while (true) {
            delay(DUCK_TICK_MS)
            player.value?.let(::duckStep)
        }
    }

    /** One fade step towards the volume the dub calls for. Main thread. */
    private fun duckStep(p: Player) {
        val d = dub
        val speaking = ai.dubbing && d != null && d.isSpeaking()
        val target = if (speaking) ai.duckPercent.coerceIn(0, 100) / 100f else 1f
        val base = baseVolume ?: if (target >= 1f) return else p.volume.also { baseVolume = it; duckLevel = 1f }
        val step = DUCK_TICK_MS.toFloat() / (if (target < duckLevel) FADE_DOWN_MS else FADE_UP_MS)
        duckLevel = if (target < duckLevel) maxOf(target, duckLevel - step) else minOf(target, duckLevel + step)
        p.volume = base * duckLevel
        if (target >= 1f && duckLevel >= 1f) {
            // Fully back: hand the volume back untouched until the next dub.
            p.volume = base
            baseVolume = null
        }
    }

    /** One Live WebSocket and the signals [runSession] waits on. */
    private inner class Conn(setup: String, key: String) {
        val openedAt = SystemClock.elapsedRealtime()
        val ready = CompletableDeferred<LiveFailure?>()
        val closed = CompletableDeferred<LiveFailure?>()
        val goAway = CompletableDeferred<Long?>()

        init { openConns += this }

        val socket = GeminiLiveSocket(socketClient, key, setup, object : GeminiLiveSocket.Listener {
            override fun onReady() { ready.complete(null) }
            override fun onEvent(event: ServerEvent) = this@LiveTranslator.onEvent(this@Conn, event)
            override fun onClosed(failure: LiveFailure?) {
                openConns -= this@Conn
                ready.complete(failure ?: LiveFailure.Network)
                closed.complete(failure)
            }
        })
    }

    private fun LiveFailure.toError(): AiLiveError = when (this) {
        LiveFailure.InvalidKey -> AiLiveError.INVALID_KEY
        is LiveFailure.ModelUnavailable -> AiLiveError.MODEL_UNAVAILABLE
        LiveFailure.Quota -> AiLiveError.QUOTA
        LiveFailure.Network, LiveFailure.Inactivity -> AiLiveError.NETWORK
        is LiveFailure.Server -> AiLiveError.SERVER
    }

    private fun log(msg: String) {
        if (Log.isLoggable(TAG, Log.DEBUG)) Log.d(TAG, msg)
    }

    private companion object {
        const val TAG = "SDLive"

        const val CANTONESE_INSTRUCTION =
            "Translate into spoken Cantonese (粵語, Hong Kong usage) and write the transcript in Traditional Chinese."
        const val AUDIO_QUEUE = 100
        const val MAX_ATTEMPTS = 6
        const val CONNECT_TIMEOUT_MS = 15_000L
        const val QUOTA_BACKOFF_FACTOR = 4
        const val ROTATION_GRACE_MS = 4_000L
        const val MAX_SEND_BACKLOG = 256 * 1024L
        const val NO_AUDIO_AFTER_MS = 10_000L
        const val AUDIO_CHECK_MS = 2_000L
        const val CAPTION_CHECK_MS = 1_000L
        const val CAPTION_TTL_MS = 7_000L
        const val DUCK_TICK_MS = 40L
        const val FADE_DOWN_MS = 250f
        const val FADE_UP_MS = 700f
        const val P_LEAD = 75
        const val P_HOLD = 50
        const val AUTO_LEAD_EVERY_MS = 30_000L
        const val AUTO_LEAD_STEP_MS = 500L

        /**
         * Open the next session this long after the current one started. `gemini-4-live-translate` allows 60 min (GoAway
         * ~50 s before); other / older models are rotated more often since their limits are not documented as 60 min.
         */
        fun rotationMs(model: String): Long =
            if (model.startsWith("gemini-4-live-translate")) 55 * 60_000L else 14 * 60_000L
    }
}
