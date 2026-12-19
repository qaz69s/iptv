package com.streamdeck.player.feature.playerui

import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import com.streamdeck.player.core.player.StartupClock
import java.util.Locale

/**
 * What the stream actually is, read from the playing tracks: resolution, frame rate, HDR flavour, video codec, audio
 * format, and the bitrate. Each is a short tag (“4K”, “60fps”, “Dolby Vision”, “HEVC”, “Dolby Atmos”, “18.2 Mbps”).
 */
data class StreamTags(
    val resolution: String? = null,
    val frameRate: String? = null,
    val hdr: String? = null,
    val videoCodec: String? = null,
    val audio: String? = null,
    val bitrate: String? = null,
    /** Diagnostic: this channel's time to first frame and the median of recent starts. */
    val startup: String? = null,
) {
    /** Highlighted tags first (HDR / Dolby), then the plain ones. */
    val highlighted: List<String> get() = listOfNotNull(hdr, audio?.takeIf { it.startsWith("Dolby") || it.startsWith("DTS") })
    val plain: List<String>
        get() = listOfNotNull(resolution, frameRate, videoCodec, audio?.takeUnless { it in highlighted }, bitrate, startup)
    val isEmpty: Boolean get() = highlighted.isEmpty() && plain.isEmpty()
}

@OptIn(UnstableApi::class)
@Composable
fun rememberStreamTags(player: Player?): StreamTags {
    var tracksVersion by remember(player) { mutableIntStateOf(0) }
    var height by remember(player) { mutableIntStateOf(player?.videoSize?.height ?: 0) }
    // Measured media bitrate (bits/s), smoothed, from the bytes and duration of each loaded media chunk.
    var measured by remember(player) { mutableStateOf<Long?>(null) }
    DisposableEffect(player) {
        val l = object : Player.Listener {
            override fun onTracksChanged(tracks: Tracks) { tracksVersion++ }
            override fun onVideoSizeChanged(videoSize: VideoSize) { height = videoSize.height }

            // A new channel on the same player: drop the last stream's size and bitrate instead of showing them.
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                height = 0
                measured = null
            }
        }
        player?.addListener(l)
        val exo = player as? ExoPlayer
        val a = object : AnalyticsListener {
            override fun onLoadCompleted(eventTime: AnalyticsListener.EventTime, info: LoadEventInfo, data: MediaLoadData) {
                if (data.dataType != C.DATA_TYPE_MEDIA) return
                val durMs = data.mediaEndTimeMs - data.mediaStartTimeMs
                if (data.mediaStartTimeMs == C.TIME_UNSET || data.mediaEndTimeMs == C.TIME_UNSET || durMs <= 0 || info.bytesLoaded <= 0) return
                val bps = info.bytesLoaded * 8_000L / durMs
                measured = measured?.let { (it * 0.7 + bps * 0.3).toLong() } ?: bps
            }
        }
        exo?.addAnalyticsListener(a)
        onDispose {
            player?.removeListener(l)
            exo?.removeAnalyticsListener(a)
        }
    }
    val video = remember(player, tracksVersion) { player?.selectedFormat(C.TRACK_TYPE_VIDEO) }
    val audio = remember(player, tracksVersion) { player?.selectedFormat(C.TRACK_TYPE_AUDIO) }
    val startup by StartupClock.stats.collectAsState()
    val h = height.takeIf { it > 0 } ?: video?.height?.takeIf { it > 0 } ?: 0
    val declared = listOfNotNull(video?.bitrate, audio?.bitrate).filter { it != Format.NO_VALUE && it > 0 }.sum().toLong()
    return StreamTags(
        resolution = when {
            h <= 0 -> null
            h >= 2000 -> "4K"
            h >= 1400 -> "2K"
            else -> "${h}p"
        },
        frameRate = video?.frameRate?.takeIf { it >= 48f }?.let { "${Math.round(it)}fps" },
        hdr = video?.let(::hdrLabel),
        videoCodec = video?.let(::videoCodecLabel),
        audio = audio?.let(::audioLabel),
        bitrate = (measured ?: declared.takeIf { it > 0 })?.let(::formatBitrate),
        startup = startup?.takeIf { it.lastMs != null }?.let {
            // Where the time went: each stage of the last start (头 headers, 字 first byte, 开 opened, 解 decoder, 帧 first frame).
            val split = it.stages.entries.sortedBy { e -> e.value }
                .joinToString(" ") { e -> String.format(Locale.US, "%s%.2f", e.key.short, e.value / 1000.0) }
            String.format(Locale.US, "⏱ %.2fs · med %.2fs (%d) · 卡%d", it.lastMs!! / 1000.0, (it.medianMs ?: 0L) / 1000.0, it.count, it.stalls) +
                (if (split.isNotEmpty()) " · $split" else "") +
                (it.engine?.let { e -> " · $e" } ?: "")
        },
    )
}

private fun Player.selectedFormat(type: Int): Format? =
    currentTracks.groups.firstOrNull { it.type == type && it.isSelected }?.let { g ->
        (0 until g.length).firstOrNull { g.isTrackSelected(it) }?.let { g.getTrackFormat(it) }
    }

private fun hdrLabel(f: Format): String? {
    val codecs = f.codecs.orEmpty().lowercase(Locale.ROOT)
    if (f.sampleMimeType == MimeTypes.VIDEO_DOLBY_VISION || codecs.startsWith("dvh") || codecs.startsWith("dva") || codecs.startsWith("dav1")) {
        return "Dolby Vision"
    }
    return when (f.colorInfo?.colorTransfer) {
        C.COLOR_TRANSFER_ST2084 -> "HDR10"
        C.COLOR_TRANSFER_HLG -> "HLG"
        else -> null
    }
}

private fun videoCodecLabel(f: Format): String? = when (f.sampleMimeType) {
    MimeTypes.VIDEO_H265 -> "HEVC"
    MimeTypes.VIDEO_H264 -> "H.264"
    MimeTypes.VIDEO_AV1 -> "AV1"
    MimeTypes.VIDEO_VP9 -> "VP9"
    MimeTypes.VIDEO_MPEG2 -> "MPEG-2"
    else -> null
}

private fun audioLabel(f: Format): String? {
    val channels = when (f.channelCount) {
        8 -> " 7.1"
        6 -> " 5.1"
        else -> ""
    }
    return when (f.sampleMimeType) {
        MimeTypes.AUDIO_E_AC3_JOC, MimeTypes.AUDIO_TRUEHD -> if (f.sampleMimeType == MimeTypes.AUDIO_TRUEHD) "Dolby TrueHD" else "Dolby Atmos"
        MimeTypes.AUDIO_AC4 -> "Dolby AC-4"
        MimeTypes.AUDIO_E_AC3 -> "Dolby Digital+$channels"
        MimeTypes.AUDIO_AC3 -> "Dolby Digital$channels"
        MimeTypes.AUDIO_DTS, MimeTypes.AUDIO_DTS_HD, MimeTypes.AUDIO_DTS_EXPRESS -> "DTS$channels"
        MimeTypes.AUDIO_AAC -> if (channels.isNotEmpty()) "AAC$channels" else "AAC"
        else -> channels.trim().ifEmpty { null }
    }
}

private fun formatBitrate(bps: Long): String =
    if (bps >= 1_000_000) String.format(Locale.US, "%.1f Mbps", bps / 1_000_000.0) else "${bps / 1000} kbps"
