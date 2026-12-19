package com.streamdeck.player.core.player

import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
import android.util.Log
import android.view.Choreographer
import android.view.Surface
import dev.aimesoft.erika_flutter.ErikaNative
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The liberika playback engine (Rust; FFmpeg demuxing, MediaCodec decoding, wgpu rendering, AAudio output), used for
 * live HTTP(S) channels when the user picks it in settings. [PlayerController] drives it; the player screen gives it a
 * SurfaceView through [attachSurface] while [active].
 *
 * liberika ties a presenter to the thread that created it, so creation, every command, surface changes, render ticks
 * and event polling all run on one owner thread here. Only interrupting a blocking HTTP open happens from the caller.
 */
object LiberikaEngine {
    sealed interface Event {
        /** The open finished and playback was asked to start. */
        data object Opened : Event

        /** The first video frame was presented. */
        data object FirstFrame : Event
        data object Playing : Event
        data class Buffering(val buffering: Boolean) : Event
        data object Ended : Event
        data class Error(val message: String) : Event
    }

    private const val TAG = "SDLiberika"
    private const val NO_EVENT_LIMIT = 64
    private const val DETACH_WAIT_MS = 1_000L
    private const val STATE_PLAYING = 3
    private const val STATE_ERROR = 7
    private const val KIND_STATE = 1
    private const val KIND_BUFFERING = 5
    private const val KIND_VIDEO_PARAMS = 6
    private const val KIND_ERROR = 9
    private const val KIND_ENDED = 14

    /** True when the runtime can be used: Android 8+ and a device ABI the packaged library was built for. */
    val available: Boolean by lazy {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            runCatching { System.loadLibrary("erika_capi") }
                .onFailure { Log.w(TAG, "liberika unavailable: ${it.message}") }
                .isSuccess
    }

    private val _active = MutableStateFlow(false)

    /** True while liberika owns playback (the screen then shows its surface instead of ExoPlayer's). */
    val active: StateFlow<Boolean> = _active.asStateFlow()

    private val _videoSize = MutableStateFlow(0 to 0)

    /** Width and height of the current video; 0 until known. */
    val videoSize: StateFlow<Pair<Int, Int>> = _videoSize.asStateFlow()

    /** Receives engine events on the main thread. */
    @Volatile var listener: ((Event) -> Unit)? = null

    private val main = Handler(Looper.getMainLooper())
    private val owner: Handler by lazy {
        val t = HandlerThread("erika-presenter", Process.THREAD_PRIORITY_DISPLAY).apply { start() }
        Handler(t.looper)
    }

    // Owner-thread state.
    private var handle = 0L
    private var attachedSurface: Surface? = null
    private var ticking = false
    private var frameShown = false
    private var choreographer: Choreographer? = null

    /** Bumped by every open and stop; an open whose generation is no longer current was superseded. */
    @Volatile private var generation = 0L

    private val frame = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!ticking || handle == 0L) return
            val response = runCatching {
                if (attachedSurface != null) {
                    ErikaNative.nativeRenderTick(handle, frameTimeNanos / 1_000_000_000.0)
                } else {
                    ErikaNative.nativeAudioOnlyTick(handle)
                }
            }.getOrNull()
            if (!frameShown && response != null) {
                val stats = runCatching { JSONObject(response).optJSONObject("value") }.getOrNull()
                if (stats != null && stats.optLong("renderedVideoFrames") > 0) {
                    frameShown = true
                    emit(Event.FirstFrame)
                }
            }
            drainEvents()
            choreographer?.postFrameCallback(this)
        }
    }

    /** Opens [url] (http/https) with [headers] and plays it; an open still running is interrupted. Main thread. */
    fun open(url: String, headers: Map<String, String>) {
        _active.value = true
        _videoSize.value = 0 to 0
        val gen = interruptOpen()
        val args = JSONObject()
            .put("uri", url)
            .put("httpHeaders", JSONObject(headers))
            .toString()
        owner.post {
            if (gen != generation) return@post
            if (!ensureCreated()) {
                emit(Event.Error("liberika: ${runCatching { ErikaNative.nativeLastError() }.getOrDefault("create failed")}"))
                return@post
            }
            stopTicking()
            command("stop")
            frameShown = false
            val response = runCatching { ErikaNative.nativeOpenHttp(handle, args, gen) }
                .getOrElse { ErikaNative.nativeInvoke(handle, "open", args, -1) }
            if (gen != generation) return@post
            val error = errorOf(response)
            if (error != null) {
                emit(Event.Error(error))
                return@post
            }
            emit(Event.Opened)
            command("play")
            startTicking()
            drainEvents()
        }
    }

    /** Stops playback and hands the screen back to ExoPlayer. Main thread. */
    fun stop() {
        if (!_active.value && handle == 0L) return
        _active.value = false
        interruptOpen()
        owner.post {
            stopTicking()
            command("stop")
        }
    }

    fun pause() {
        owner.post { command("pause") }
    }

    fun resume() {
        owner.post { command("play") }
    }

    /** Gives liberika the SurfaceView's surface (called from surfaceCreated / surfaceChanged). */
    fun attachSurface(surface: Surface, width: Int, height: Int) {
        owner.post {
            if (!ensureCreated()) return@post
            if (attachedSurface === surface) {
                nativeCall { ErikaNative.nativeResizeSurface(handle, width, height, 1.0) }
                return@post
            }
            val response = nativeCall {
                ErikaNative.nativeAttachSurface(handle, surface, width, height, 1.0, false, true, 1f, 0)
            }
            if (response != null && errorOf(response) == null) attachedSurface = surface
        }
    }

    /**
     * Takes the surface away before Android destroys it (surfaceDestroyed). Blocks briefly so the native window is
     * released before the SurfaceView's buffer queue goes away.
     */
    fun detachSurface(surface: Surface) {
        val done = CountDownLatch(1)
        val posted = owner.post {
            try {
                if (attachedSurface === surface && handle != 0L) {
                    nativeCall { ErikaNative.nativeDetachSurface(handle) }
                    attachedSurface = null
                }
            } finally {
                done.countDown()
            }
        }
        if (posted) done.await(DETACH_WAIT_MS, TimeUnit.MILLISECONDS)
    }

    /** Invalidates queued opens and wakes the one running on the owner thread; returns the new generation. */
    private fun interruptOpen(): Long {
        val gen = ++generation
        val h = handle
        if (h != 0L) runCatching { ErikaNative.nativeInterruptHttpOpen(h, gen) }
        return gen
    }

    private fun ensureCreated(): Boolean {
        if (handle != 0L) return true
        if (!available) return false
        handle = runCatching { ErikaNative.nativeCreate(0, 1f, 0, 0) }.getOrDefault(0L)
        if (handle != 0L) choreographer = Choreographer.getInstance()
        return handle != 0L
    }

    private fun startTicking() {
        if (ticking) return
        ticking = true
        choreographer?.postFrameCallback(frame)
    }

    private fun stopTicking() {
        ticking = false
        choreographer?.removeFrameCallback(frame)
    }

    private fun command(method: String): String? = nativeCall { ErikaNative.nativeInvoke(handle, method, "{}", -1) }

    private inline fun nativeCall(block: () -> String): String? {
        if (handle == 0L) return null
        return runCatching(block).onFailure { Log.w(TAG, "native call failed", it) }.getOrNull()
    }

    /** Polls every queued engine event and forwards what the controller needs. */
    private fun drainEvents() {
        if (handle == 0L) return
        repeat(NO_EVENT_LIMIT) {
            val raw = runCatching { ErikaNative.nativePollEvent(handle) }.getOrNull() ?: return
            val root = runCatching { JSONObject(raw) }.getOrNull() ?: return
            if (!root.optBoolean("ok", false)) return
            val ev = root.optJSONObject("value") ?: return
            when (ev.optInt("kind")) {
                KIND_STATE -> when (ev.optInt("state")) {
                    STATE_PLAYING -> emit(Event.Playing)
                    STATE_ERROR -> emit(Event.Error(ev.optString("message", ev.optString("error", "liberika error"))))
                }
                KIND_BUFFERING -> emit(Event.Buffering(ev.optBoolean("buffering")))
                KIND_VIDEO_PARAMS -> ev.optJSONObject("video")?.let { v ->
                    val w = v.optInt("width")
                    val h = v.optInt("height")
                    if (w > 0 && h > 0) _videoSize.value = w to h
                }
                KIND_ERROR -> emit(Event.Error(ev.optString("message", ev.optString("error", "liberika error"))))
                KIND_ENDED -> emit(Event.Ended)
            }
        }
    }

    private fun errorOf(response: String): String? {
        val root = runCatching { JSONObject(response) }.getOrNull() ?: return "liberika: invalid response"
        return if (root.optBoolean("ok", false)) null else root.optString("error", "liberika open failed")
    }

    private fun emit(event: Event) {
        val gen = generation
        main.post { if (gen == generation) listener?.invoke(event) }
    }
}
