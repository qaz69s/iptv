@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.streamdeck.player.core.player

import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.upstream.Allocator
import okhttp3.Dns
import java.net.Inet4Address
import java.net.InetAddress

/**
 * A [DefaultLoadControl] whose first start (not a rebuffer) needs only [fastStartMs] of media when [fastStart] says
 * the connection is far faster than the stream, so the rest arrives long before it is needed. On a connection close
 * to the stream's bitrate it keeps the normal start buffer (an early start there just stalls a second later).
 */
internal class AdaptiveStartLoadControl(
    d: BufferDurations,
    private val fastStartMs: Int,
    private val fastStart: () -> Boolean,
) : LoadControl {
    private val inner: DefaultLoadControl = DefaultLoadControl.Builder()
        .setBufferDurationsMs(d.minMs, d.maxMs, d.startMs, d.rebufferMs)
        .build()

    // Every method ExoPlayer calls is forwarded explicitly: LoadControl's deprecated default overloads throw, so
    // relying on implicit delegation of Java default methods is not safe.
    override fun onPrepared(playerId: PlayerId) = inner.onPrepared(playerId)

    override fun onTracksSelected(
        parameters: LoadControl.Parameters,
        trackGroups: TrackGroupArray,
        trackSelections: Array<ExoTrackSelection?>,
    ) = inner.onTracksSelected(parameters, trackGroups, trackSelections)

    override fun onStopped(playerId: PlayerId) = inner.onStopped(playerId)

    override fun onReleased(playerId: PlayerId) = inner.onReleased(playerId)

    override fun getAllocator(playerId: PlayerId): Allocator = inner.getAllocator(playerId)

    override fun getBackBufferDurationUs(playerId: PlayerId): Long = inner.getBackBufferDurationUs(playerId)

    override fun retainBackBufferFromKeyframe(playerId: PlayerId): Boolean = inner.retainBackBufferFromKeyframe(playerId)

    override fun shouldContinueLoading(parameters: LoadControl.Parameters): Boolean = inner.shouldContinueLoading(parameters)

    /**
     * The preload manager stops each neighbour at its own small target. DefaultLoadControl would refuse while the
     * player is loading, which a live stream waiting at its live edge always is, so nothing would ever preload.
     */
    override fun shouldContinuePreloading(
        playerId: PlayerId,
        timeline: Timeline,
        mediaPeriodId: MediaSource.MediaPeriodId,
        bufferedDurationUs: Long,
    ): Boolean = true

    override fun shouldStartPlayback(parameters: LoadControl.Parameters): Boolean {
        if (inner.shouldStartPlayback(parameters)) return true
        if (parameters.rebuffering || !fastStart()) return false
        val buffered = androidx.media3.common.util.Util.getPlayoutDurationForMediaDuration(parameters.bufferedDurationUs, parameters.playbackSpeed)
        return buffered >= fastStartMs * 1_000L
    }
}

/** IPv4 addresses first: on networks with broken IPv6 a v6-first connect would wait for the timeout before falling back. */
internal object Ipv4FirstDns : Dns {
    override fun lookup(hostname: String): List<InetAddress> =
        Dns.SYSTEM.lookup(hostname).sortedBy { if (it is Inet4Address) 0 else 1 }
}
