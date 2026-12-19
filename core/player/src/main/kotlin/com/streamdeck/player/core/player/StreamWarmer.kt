package com.streamdeck.player.core.player

import android.os.SystemClock
import android.util.Log
import com.streamdeck.player.core.network.HttpDefaults
import com.streamdeck.player.core.network.allowingCleartext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** A stream to warm up, with the request headers the player would send. */
data class WarmTarget(
    val url: String,
    val userAgent: String? = null,
    val headers: Map<String, String> = emptyMap(),
    val allowCleartext: Boolean = false,
    /** Channel name and logo, shown by the player / media session when a preloaded target starts playing. */
    val title: String? = null,
    val artworkUrl: String? = null,
)

/**
 * Line pre-warming. Many IPTV relays only start pulling a channel from their origin when someone asks for it, so a
 * channel's first start waits on that cold fetch while a second start is instant. This asks for a channel the user is
 * likely to open next (the one a zap is heading to, the neighbours of the one playing) in the background: its
 * playlist, the rung the player will start on, and the segment playback starts from, so the relay is warm by the time
 * the player asks.
 *
 * One channel at a time, sequential requests with a short gap (relays rate-limit bursts), a channel warmed in the last
 * [RECENT_MS] is skipped, and a new [warm] call cancels whatever is still running.
 */
@Singleton
class StreamWarmer @Inject constructor(okHttp: OkHttpClient) {
    private val client: OkHttpClient by lazy {
        okHttp.newBuilder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.SECONDS)
            .build()
    }
    private val cleartextClient: OkHttpClient by lazy { client.allowingCleartext() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val recent = HashMap<String, Long>()
    private var job: Job? = null

    @Volatile private var call: Call? = null

    /** Warms [targets] one after another, dropping any warm-up still in progress. */
    fun warm(targets: List<WarmTarget>) {
        cancel()
        if (targets.isEmpty()) return
        job = scope.launch {
            for (t in targets) {
                val key = streamKey(t.url)
                val now = SystemClock.elapsedRealtime()
                val fresh = synchronized(recent) {
                    recent.entries.removeAll { now - it.value > RECENT_MS }
                    (!recent.containsKey(key)).also { if (it) recent[key] = now }
                }
                // The provider may count a warm-up as a channel change: stay within its budget.
                if (!fresh || !ZapGuard.allowExtra()) continue
                ZapGuard.opened()
                runCatching { warmOne(t) }.onFailure { if (it !is kotlinx.coroutines.CancellationException) Log.d(TAG, "warm failed: ${it.javaClass.simpleName}") }
                ensureActive()
            }
        }
    }

    /** Stops the running warm-up (the user picked a channel: its own start gets the bandwidth). */
    fun cancel() {
        job?.cancel()
        call?.cancel()
        job = null
    }

    private suspend fun warmOne(t: WarmTarget) {
        val started = SystemClock.elapsedRealtime()
        val (top, topUrl) = fetchText(t, t.url) ?: return
        if (!top.trimStart().startsWith("#EXTM3U")) return // a plain TS/progressive stream: opening it was the warm-up
        var media = top
        var mediaUrl = topUrl
        if ("#EXT-X-STREAM-INF" in top) {
            val variant = pickVariant(top) ?: return
            pause()
            val (body, url) = fetchText(t, resolve(topUrl, variant)) ?: return
            media = body
            mediaUrl = url
            AUDIO_URI.find(top)?.groupValues?.get(1)?.let { audio ->
                pause()
                fetchText(t, resolve(topUrl, audio))?.let { (a, aUrl) -> startSegment(a)?.let { pause(); drain(t, resolve(aUrl, it)) } }
            }
        }
        KEY_URI.find(media)?.groupValues?.get(1)?.let { pause(); drain(t, resolve(mediaUrl, it)) }
        startSegment(media)?.let { pause(); drain(t, resolve(mediaUrl, it)) }
        Log.d(TAG, "warmed in ${SystemClock.elapsedRealtime() - started}ms")
    }

    private suspend fun pause() = delay(GAP_MS)

    /** The rung the player opens on: the best one under its first bandwidth guess, else the lowest. */
    private fun pickVariant(master: String): String? {
        val lines = master.lines()
        val variants = lines.mapIndexedNotNull { i, l ->
            if (!l.startsWith("#EXT-X-STREAM-INF")) return@mapIndexedNotNull null
            val bw = BANDWIDTH.find(l)?.groupValues?.get(1)?.toLongOrNull() ?: return@mapIndexedNotNull null
            val uri = lines.drop(i + 1).firstOrNull { it.isNotBlank() && !it.startsWith("#") } ?: return@mapIndexedNotNull null
            bw to uri.trim()
        }
        return (variants.filter { it.first <= START_RUNG_BPS }.maxByOrNull { it.first } ?: variants.minByOrNull { it.first })?.second
    }

    /** The segment a live start plays first: about three segments back from the live edge. */
    private fun startSegment(media: String): String? {
        val segs = media.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
        return segs.getOrNull((segs.size - 3).coerceAtLeast(0))
    }

    private fun resolve(base: String, ref: String): String =
        base.toHttpUrlOrNull()?.resolve(ref)?.toString() ?: ref

    private fun request(t: WarmTarget, url: String): Request = Request.Builder().url(url)
        .header("User-Agent", t.userAgent ?: HttpDefaults.USER_AGENT)
        .apply { t.headers.forEach { (k, v) -> header(k, v) } }
        .build()

    private fun execute(t: WarmTarget, url: String) =
        (if (t.allowCleartext) cleartextClient else client).newCall(request(t, url)).also { call = it }.execute()

    /** Playlist text and its final URL (after redirects); null on any failure. Stops early on a binary stream. */
    private fun fetchText(t: WarmTarget, url: String): Pair<String, String>? = execute(t, url).use { r ->
        if (!r.isSuccessful) {
            if (r.code == HTTP_TOO_MANY || r.code == HTTP_FORBIDDEN) ZapGuard.refused(r.code)
            return null
        }
        val source = r.body?.source() ?: return null
        source.request(PLAYLIST_MAX_BYTES)
        val bytes = source.buffer.readByteArray(minOf(source.buffer.size, PLAYLIST_MAX_BYTES))
        String(bytes, Charsets.UTF_8) to r.request.url.toString()
    }

    /** Downloads and discards a segment or key (capped), which is what makes the relay fetch and cache it. */
    private fun drain(t: WarmTarget, url: String) {
        execute(t, url).use { r ->
            val source = r.body?.source() ?: return
            var total = 0L
            while (total < SEGMENT_MAX_BYTES) {
                val n = source.read(source.buffer, 64 * 1024L)
                if (n < 0) break
                total += n
                source.buffer.clear()
            }
        }
    }

    private companion object {
        const val HTTP_TOO_MANY = 429
        const val HTTP_FORBIDDEN = 403

        const val TAG = "SDWarm"
        const val RECENT_MS = 90_000L
        const val GAP_MS = 300L
        const val START_RUNG_BPS = 2_800_000L
        const val PLAYLIST_MAX_BYTES = 512 * 1024L
        const val SEGMENT_MAX_BYTES = 6L * 1024 * 1024
        val BANDWIDTH = Regex("""[,:]BANDWIDTH=(\d+)""")
        val AUDIO_URI = Regex("""#EXT-X-MEDIA:[^\n]*TYPE=AUDIO[^\n]*URI="([^"]+)"""")
        val KEY_URI = Regex("""#EXT-X-KEY:[^\n]*URI="([^"]+)"""")
    }
}
