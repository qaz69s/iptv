@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.streamdeck.player.core.player

import androidx.media3.common.C
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.upstream.DefaultAllocator
import okhttp3.Dns
import java.net.Inet4Address
import java.net.InetAddress

/**
 * [DefaultLoadControl] whose first start (not a rebuffer) needs only [fastStartMs] of media when [fastStart] says the
 * connection is far faster than the stream, so the rest arrives long before it is needed. On a connection close to the
 * stream's bitrate it keeps the normal start buffer (an early start there just stalls a second later).
 */
internal class AdaptiveStartLoadControl(
    d: BufferDurations,
    private val fastStartMs: Int,
    private val fastStart: () -> Boolean,
) : DefaultLoadControl(
    DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE),
    d.minMs,
    d.maxMs,
    d.startMs,
    d.rebufferMs,
    C.LENGTH_UNSET,
    false,
    0,
    false,
) {
    override fun shouldStartPlayback(parameters: LoadControl.Parameters): Boolean {
        if (super.shouldStartPlayback(parameters)) return true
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
