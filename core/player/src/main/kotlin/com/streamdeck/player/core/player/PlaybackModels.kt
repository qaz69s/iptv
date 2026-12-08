package com.streamdeck.player.core.player

data class ExternalSubtitle(val uri: String, val mimeType: String, val label: String)

data class StreamRequest(
    val url: String,
    val title: String,
    val subtitle: String? = null,
    val artworkUrl: String? = null,
    val userAgent: String? = null,
    val referrer: String? = null,
    val headers: Map<String, String> = emptyMap(),
    val isLive: Boolean = true,
    val startPositionMs: Long = 0,
    val externalSubtitles: List<ExternalSubtitle> = emptyList(),
    val allowCleartext: Boolean = true,
    /** CDN mirrors of [url]; the player switches to the next one when the current source fails or stalls. */
    val backupUrls: List<String> = emptyList(),
    /** Index into [sources] to open first (the channel's remembered line). */
    val startIndex: Int = 0,
) {
    val sources: List<String> get() = (listOf(url) + backupUrls).distinct()
}

/** Which of the channel's sources is playing: [index] is 0-based, [count] > 1 only for channels with CDN mirrors. */
data class SourceInfo(val index: Int, val count: Int)

/** A source of a multi-line request reached playback; [primary] is the request's own [StreamRequest.url]. */
data class ReadySource(val primary: String, val url: String, val index: Int)

/** Typed failure reasons; the UI maps them to localized strings (spec §4.3 “明确原因”). */
sealed interface PlaybackError {
    /** [serverMessage] is the short text the server put in its error body (e.g. `{"error":"IP 已滿…"}`), if any. */
    data class Http(val code: Int, val serverMessage: String? = null) : PlaybackError
    data object Timeout : PlaybackError
    data object Network : PlaybackError
    data class Decoder(val detail: String) : PlaybackError
    data object CleartextBlocked : PlaybackError
    data object MeteredBlocked : PlaybackError
    data class Other(val detail: String) : PlaybackError
}

sealed interface PlaybackState {
    data object Idle : PlaybackState
    data object Buffering : PlaybackState
    data object Playing : PlaybackState
    data object Paused : PlaybackState
    data object Ended : PlaybackState
    data class Reconnecting(val attempt: Int, val maxAttempts: Int, val delayMs: Long) : PlaybackState
    data class Error(val error: PlaybackError) : PlaybackState
}
