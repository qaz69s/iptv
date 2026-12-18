package com.streamdeck.player.core.data

import android.content.Context
import com.streamdeck.player.core.database.ChannelEntity
import com.streamdeck.player.core.database.PlaylistDao
import com.streamdeck.player.core.database.PlaylistType
import com.streamdeck.player.core.network.HttpDefaults
import com.streamdeck.player.core.network.XtreamUrls
import com.streamdeck.player.parser.M3uParser
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import com.streamdeck.player.feature.catchup.CatchupRequest
import com.streamdeck.player.feature.catchup.CatchupType
import com.streamdeck.player.feature.catchup.CatchupUrlBuilder
import com.streamdeck.player.feature.catchup.XtreamCatchup
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** Everything the player needs to open a stream; independent of Media3 so the data layer stays player-agnostic. */
data class ResolvedStream(
    val url: String,
    val userAgent: String?,
    val referrer: String?,
    val headers: Map<String, String>,
    val allowCleartext: Boolean,
    /** CDN mirrors tried in order when [url] fails. */
    val backupUrls: List<String> = emptyList(),
)

class StreamUnavailableException(message: String) : IllegalStateException(message)

@Singleton
class StreamResolver @Inject constructor(
    @ApplicationContext private val context: Context,
    private val playlistDao: PlaylistDao,
    private val accounts: XtreamAccounts,
    http: OkHttpClient,
) {
    private val quickHttp: OkHttpClient by lazy { http.newBuilder().callTimeout(SOURCES_TIMEOUT_MS, TimeUnit.MILLISECONDS).build() }
    private val mirrorCache = ConcurrentHashMap<String, List<String>>()

    /** Last good remote sources list per list URL, so a cold start does not wait on the network for it. */
    private val diskMirrors by lazy { context.getSharedPreferences("remote_mirrors", Context.MODE_PRIVATE) }
    private val refreshScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Alternative sources listed in the channel's remote sources playlist (`gooodies-sources`), without [primary].
     * The provider's plain URL plays its first listed source, so that entry is dropped when [primary] is not listed.
     * Empty when the channel has no such list or it cannot be read within a few seconds.
     */
    suspend fun remoteMirrors(c: ChannelEntity, primary: String): List<String> {
        val src = c.sourcesUrl ?: return emptyList()
        val listed = mirrorCache[src]
            ?: withContext(Dispatchers.IO) { cachedOnDisk(src) }?.also { cached ->
                // Use the saved list now and refresh it in the background for next time.
                mirrorCache[src] = cached
                refreshScope.launch { store(src, fetchSources(c, src)) }
            }
            ?: withContext(Dispatchers.IO) { fetchSources(c, src) }.also { store(src, it) }
        if (listed.isEmpty()) return emptyList()
        return if (primary in listed) listed - primary else listed.drop(1)
    }

    private fun cachedOnDisk(src: String): List<String>? =
        diskMirrors.getString(src, null)?.lines()?.filter { it.isNotBlank() }?.takeIf { it.isNotEmpty() }

    private fun store(src: String, urls: List<String>) {
        if (urls.isEmpty()) return
        mirrorCache[src] = urls
        diskMirrors.edit().putString(src, urls.joinToString("\n")).apply()
    }

    private suspend fun fetchSources(c: ChannelEntity, src: String): List<String> = runCatching {
        val p = playlistDao.get(c.playlistId)
        val req = Request.Builder().url(src).header("User-Agent", c.userAgent ?: p?.userAgent ?: HttpDefaults.USER_AGENT)
            .cleartextTag(p?.allowCleartext ?: false).build()
        quickHttp.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use emptyList<String>()
            val urls = mutableListOf<String>()
            resp.body?.charStream()?.use { r -> M3uParser().parse(r) { e -> urls += e.url; urls += e.backupUrls } }
            urls.distinct()
        }
    }.getOrDefault(emptyList())

    /** True when the channel declares catch-up via `catchup`/`catchup-days` (M3U) or `tv_archive` (Xtream). */
    fun supportsCatchup(c: ChannelEntity): Boolean = !c.catchupType.isNullOrBlank() || (c.catchupDays ?: 0) > 0

    /** Oldest start time (real UTC ms) still inside the archive window. */
    fun archiveStart(c: ChannelEntity, now: Long = System.currentTimeMillis()): Long =
        now - (c.catchupDays ?: DEFAULT_ARCHIVE_DAYS).coerceAtLeast(1) * 86_400_000L

    /** Live URL. Xtream URLs are assembled here with the decrypted credentials so they are never stored. */
    suspend fun resolve(c: ChannelEntity): ResolvedStream {
        val p = playlistDao.get(c.playlistId)
        val url = if (c.streamUrl.startsWith(XtreamAccounts.LIVE_PREFIX)) {
            val a = p?.let(accounts::of) ?: throw StreamUnavailableException("missing Xtream credentials")
            XtreamUrls.live(a, c.streamUrl.removePrefix(XtreamAccounts.LIVE_PREFIX).toLong(), XtreamAccounts.LIVE_EXT)
        } else {
            c.streamUrl
        }
        return ResolvedStream(
            url = url,
            userAgent = c.userAgent ?: p?.userAgent,
            referrer = c.referrer,
            headers = parseHeaders(p?.headersJson),
            allowCleartext = p?.allowCleartext ?: false,
            backupUrls = c.backupUrls?.lines()?.map { it.trim() }?.filter { it.isNotEmpty() && it != url }.orEmpty(),
        )
    }

    /**
     * Catch-up / time-shift URL for [startMs, endMs] in **real** UTC time (EPG offset already applied).
     * @throws com.streamdeck.player.feature.catchup.CatchupException when the configuration cannot produce a URL.
     */
    suspend fun resolveCatchup(c: ChannelEntity, startMs: Long, endMs: Long): ResolvedStream {
        val base = resolve(c)
        val p = playlistDao.get(c.playlistId)
        val xc = if (p?.type == PlaylistType.XTREAM) {
            accounts.of(p)?.let { a -> XtreamCatchup(a.base, a.username, a.password, c.streamUrl.removePrefix(XtreamAccounts.LIVE_PREFIX)) }
        } else {
            null
        }
        val serverZone = p?.serverTimezone?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: ZoneOffset.UTC
        val req = CatchupRequest(
            streamUrl = base.url,
            type = CatchupType.from(c.catchupType),
            source = c.catchupSource,
            start = Instant.ofEpochMilli(startMs),
            end = Instant.ofEpochMilli(maxOf(endMs, startMs)),
            now = Instant.now(),
            xtream = xc,
            xcZone = serverZone,
        )
        return base.copy(url = CatchupUrlBuilder.build(req), backupUrls = emptyList())
    }

    private fun parseHeaders(json: String?): Map<String, String> = if (json.isNullOrBlank()) {
        emptyMap()
    } else {
        runCatching {
            Json.parseToJsonElement(json).jsonObject.mapValues { it.value.jsonPrimitive.content }
        }.getOrDefault(emptyMap())
    }

    private companion object {
        const val DEFAULT_ARCHIVE_DAYS = 1
        const val SOURCES_TIMEOUT_MS = 6_000L
    }
}
