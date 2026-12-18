@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.streamdeck.player.core.player

import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.LoadControl
import okhttp3.Dns
import java.net.Inet4Address
import java.net.InetAddress

/**
 * A [DefaultLoadControl] whose first start (not a rebuffer) needs only [fastStartMs] of media when [fastStart] says
 * the connection is far faster than the stream, so the rest arrives long before it is needed. On a connection close
 * to the stream's bitrate it keeps the normal start buffer (an early start there just stalls a second later).
 * Delegates everything else, so it does not depend on DefaultLoadControl's constructor across Media3 versions.
 */
internal class AdaptiveStartLoadControl(
    d: BufferDurations,
    private val fastStartMs: Int,
    private val fastStart: () -> Boolean,
    private val inner: DefaultLoadControl = DefaultLoadControl.Builder()
        .setBufferDurationsMs(d.minMs, d.maxMs, d.startMs, d.rebufferMs)
        .build(),
) : LoadControl by inner {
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
