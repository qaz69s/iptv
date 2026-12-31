package com.streamdeck.player.core.network.gemini

import com.streamdeck.player.core.common.redactSecrets
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Why a Live session ended or could not start. The UI maps these to short messages; none carries the key. */
sealed interface LiveFailure {
    /** Key missing, malformed, revoked or not allowed for the Gemini API: retrying will not help. */
    data object InvalidKey : LiveFailure

    /** The model name is wrong or not available to this key / region: retrying will not help. */
    data class ModelUnavailable(val detail: String) : LiveFailure

    /** Rate limit or free-tier quota hit; worth retrying later with a long back-off. */
    data object Quota : LiveFailure

    /** No connection / DNS / TLS / timeout. */
    data object Network : LiveFailure

    /** Server closed the session after 120 s without input (WebSocket 1008). */
    data object Inactivity : LiveFailure
    data class Server(val code: Int, val detail: String) : LiveFailure

    /** True when a reconnect may succeed. */
    val retryable: Boolean get() = this !is InvalidKey && this !is ModelUnavailable

    companion object {
        /** Classifies a WebSocket close frame; null for a normal close (1000). */
        fun fromClose(code: Int, reason: String): LiveFailure? {
            val r = reason.lowercase()
            return when {
                code == NORMAL_CLOSE && reason.isBlank() -> null
                KEY_HINTS.any { it in r } -> InvalidKey
                MODEL_HINTS.any { it in r } -> ModelUnavailable(reason.redactSecrets().take(MAX_DETAIL))
                QUOTA_HINTS.any { it in r } -> Quota
                code == POLICY_VIOLATION && "inactivity" in r -> Inactivity
                code == NORMAL_CLOSE -> null
                else -> Server(code, reason.redactSecrets().take(MAX_DETAIL))
            }
        }

        /** Classifies a failed handshake / broken connection. [body] is the start of the HTTP error body, if any. */
        fun fromHttp(code: Int?, body: String?): LiveFailure {
            val b = body.orEmpty().lowercase()
            return when {
                code == null -> Network
                code == HTTP_UNAUTHORIZED || code == HTTP_FORBIDDEN || KEY_HINTS.any { it in b } -> InvalidKey
                code == HTTP_NOT_FOUND || MODEL_HINTS.any { it in b } -> ModelUnavailable("HTTP $code")
                code == HTTP_TOO_MANY || QUOTA_HINTS.any { it in b } -> Quota
                else -> Server(code, body.orEmpty().redactSecrets().take(MAX_DETAIL))
            }
        }

        const val NORMAL_CLOSE = 1000
        const val POLICY_VIOLATION = 1008
        private const val HTTP_UNAUTHORIZED = 401
        private const val HTTP_FORBIDDEN = 403
        private const val HTTP_NOT_FOUND = 404
        private const val HTTP_TOO_MANY = 429
        private const val MAX_DETAIL = 160
        private val KEY_HINTS = listOf("api key", "api_key", "permission_denied", "permission denied", "unauthenticated", "unregistered callers")
        private val MODEL_HINTS = listOf("is not found", "not found for api", "not supported for", "is not supported", "unknown model", "invalid model")
        private val QUOTA_HINTS = listOf("quota", "resource_exhausted", "rate limit", "resource exhausted")
    }
}

/**
 * One Live API session over an OkHttp WebSocket: sends the setup message on open, reports [Listener.onReady] at
 * `setupComplete`, delivers parsed [ServerEvent]s, and calls [Listener.onClosed] exactly once.
 * Callbacks run on OkHttp's WebSocket reader thread.
 */
class GeminiLiveSocket(
    client: OkHttpClient,
    apiKey: String,
    private val setupJson: String,
    private val listener: Listener,
) {
    interface Listener {
        fun onReady()
        fun onEvent(event: ServerEvent)

        /** [failure] null = closed normally (by us or the server). */
        fun onClosed(failure: LiveFailure?)
    }

    private val closed = AtomicBoolean(false)

    @Volatile var isReady: Boolean = false
        private set

    private val ws: WebSocket = client.newWebSocket(
        Request.Builder().url(GeminiLiveProtocol.url(apiKey)).build(),
        object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send(setupJson)
            }

            override fun onMessage(webSocket: WebSocket, text: String) = handle(text)

            override fun onMessage(webSocket: WebSocket, bytes: okio.ByteString) = handle(bytes.utf8())

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(LiveFailure.NORMAL_CLOSE, null)
                finish(LiveFailure.fromClose(code, reason))
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = finish(LiveFailure.fromClose(code, reason))

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val body = response?.let { r -> runCatching { r.peekBody(MAX_ERROR_BODY).string() }.getOrNull() }
                finish(if (response == null) LiveFailure.Network else LiveFailure.fromHttp(response.code, body))
            }
        },
    )

    private fun handle(text: String) {
        if (closed.get()) return
        for (e in GeminiLiveProtocol.parse(text)) {
            if (e is ServerEvent.SetupComplete) {
                isReady = true
                listener.onReady()
            } else {
                listener.onEvent(e)
            }
        }
    }

    private fun finish(failure: LiveFailure?) {
        if (closed.compareAndSet(false, true)) listener.onClosed(failure)
    }

    /** Queues a text frame; false when the socket is closed or its send buffer (16 MiB in OkHttp) is full. */
    fun send(text: String): Boolean = !closed.get() && ws.send(text)

    /** Bytes waiting in OkHttp's send queue; a growing backlog means the uplink can't keep up. */
    fun queueSize(): Long = ws.queueSize()

    /** Closes politely (flushes the utterance, then 1000). Safe to call more than once. */
    fun close() {
        if (closed.get()) return
        runCatching { ws.send(GeminiLiveProtocol.audioStreamEnd()) }
        ws.close(LiveFailure.NORMAL_CLOSE, "bye")
        finish(null)
    }

    /** Drops the connection at once. */
    fun cancel() {
        ws.cancel()
        finish(null)
    }

    companion object {
        private const val MAX_ERROR_BODY = 2_048L
        private const val PING_INTERVAL_S = 20L

        /**
         * A client for Live sockets derived from the app's shared one (same pool, interceptors and TLS): no read or
         * call timeout (the socket is long-lived), WebSocket pings keep NATs open (they do not count as activity for
         * the server's 120 s inactivity timer — audio does).
         */
        fun clientFrom(base: OkHttpClient): OkHttpClient = base.newBuilder()
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .callTimeout(0, TimeUnit.MILLISECONDS)
            .pingInterval(PING_INTERVAL_S, TimeUnit.SECONDS)
            .build()
    }
}

/** Result of the settings screen's “测试连接”. */
sealed interface LiveTestResult {
    data class Ok(val millis: Long) : LiveTestResult
    data class Failed(val failure: LiveFailure) : LiveTestResult
}

/**
 * Opens a session with the real translation setup, waits for `setupComplete`, then closes it. Costs no audio tokens.
 */
suspend fun testGeminiLive(
    client: OkHttpClient,
    apiKey: String,
    model: String,
    targetLanguageCode: String,
    timeoutMs: Long = 15_000,
): LiveTestResult {
    if (!GeminiKeys.looksValid(apiKey)) return LiveTestResult.Failed(LiveFailure.InvalidKey)
    val started = System.nanoTime()
    val outcome = CompletableDeferred<LiveFailure?>()
    val socket = GeminiLiveSocket(
        GeminiLiveSocket.clientFrom(client), apiKey,
        GeminiLiveProtocol.setupMessage(model, targetLanguageCode, voice = null),
        object : GeminiLiveSocket.Listener {
            override fun onReady() { outcome.complete(null) }
            override fun onEvent(event: ServerEvent) {
                if (event is ServerEvent.Error) outcome.complete(LiveFailure.Server(0, event.message.take(160)))
            }
            override fun onClosed(failure: LiveFailure?) {
                outcome.complete(failure ?: LiveFailure.Server(LiveFailure.NORMAL_CLOSE, "closed before setup"))
            }
        },
    )
    return try {
        when (val f = withTimeoutOrNull(timeoutMs) { outcome.await() }) {
            null -> if (outcome.isCompleted) LiveTestResult.Ok((System.nanoTime() - started) / 1_000_000) else LiveTestResult.Failed(LiveFailure.Network)
            else -> LiveTestResult.Failed(f)
        }
    } finally {
        socket.close()
    }
}
