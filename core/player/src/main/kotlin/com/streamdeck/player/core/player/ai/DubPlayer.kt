package com.streamdeck.player.core.player.ai

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.SystemClock
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Plays the translated speech (24 kHz mono PCM16 from the Live API) on its own [AudioTrack], created on the first
 * chunk and released by [release]. Writes happen on one background thread so the socket thread never blocks.
 * [isSpeaking] tells the ducker when the dub is audible.
 */
class DubPlayer(private val sampleRate: Int = 24_000) {
    private var executor: ExecutorService? = null
    private var track: AudioTrack? = null

    /** elapsedRealtime when the audio queued so far will have finished playing. */
    @Volatile private var playsUntil = 0L

    @Volatile private var generation = 0

    /** True while queued dub audio is playing, plus a short hold so the ducking does not pump between words. */
    fun isSpeaking(now: Long = SystemClock.elapsedRealtime()): Boolean = now < playsUntil + HOLD_MS

    /** Queues one chunk; drops everything queued when the dub has fallen more than [MAX_BACKLOG_MS] behind. */
    @Synchronized
    fun write(pcm: ByteArray) {
        if (pcm.isEmpty()) return
        val now = SystemClock.elapsedRealtime()
        if (playsUntil - now > MAX_BACKLOG_MS) flush()
        val durationMs = pcm.size * 1000L / (sampleRate * 2)
        playsUntil = maxOf(playsUntil, now) + durationMs
        val gen = generation
        val ex = executor ?: Executors.newSingleThreadExecutor { r -> Thread(r, "sd-dub").apply { isDaemon = true } }.also { executor = it }
        runCatching {
            ex.execute {
                if (gen != generation) return@execute
                val t = track ?: createTrack()?.also { track = it } ?: return@execute
                if (t.playState != AudioTrack.PLAYSTATE_PLAYING) runCatching { t.play() }
                var off = 0
                while (off < pcm.size && gen == generation) {
                    val n = t.write(pcm, off, pcm.size - off)
                    if (n <= 0) break
                    off += n
                }
            }
        }
    }

    /** Drops queued and buffered dub audio (new session, interruption, backlog). */
    @Synchronized
    fun flush() {
        generation++
        playsUntil = 0L
        val ex = executor ?: return
        runCatching {
            ex.execute { track?.let { t -> runCatching { t.pause(); t.flush() } } }
        }
    }

    /** Stops playback and frees the AudioTrack and thread; the next [write] creates them again. */
    @Synchronized
    fun release() {
        generation++
        playsUntil = 0L
        val ex = executor ?: return
        executor = null
        runCatching {
            ex.execute {
                track?.let { t -> runCatching { t.pause(); t.flush(); t.release() } }
                track = null
            }
        }
        ex.shutdown()
    }

    private fun createTrack(): AudioTrack? = runCatching {
        val min = AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val size = maxOf(min, sampleRate * 2 / 2) // ≥ 500 ms
        AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build(),
            )
            .setAudioFormat(
                AudioFormat.Builder().setSampleRate(sampleRate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build(),
            )
            .setBufferSizeInBytes(size)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setSessionId(AudioManager.AUDIO_SESSION_ID_GENERATE)
            .build()
            .takeIf { it.state == AudioTrack.STATE_INITIALIZED }
    }.getOrNull()

    private companion object {
        const val HOLD_MS = 350L
        const val MAX_BACKLOG_MS = 6_000L
    }
}
