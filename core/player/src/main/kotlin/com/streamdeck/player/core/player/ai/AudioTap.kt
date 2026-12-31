@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.streamdeck.player.core.player.ai

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import com.streamdeck.player.core.common.PcmDownsampler
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Where tapped audio goes. [consumer] is set only while AI live translation runs; while it is null the tap processor
 * does nothing but pass the audio through.
 */
class AudioTap {
    /** Receives 16 kHz mono PCM16 chunks on the playback thread; must return quickly (it only enqueues). */
    @Volatile var consumer: ((ShortArray) -> Unit)? = null

    /** elapsedRealtime of the last chunk delivered to [consumer]; 0 = none yet. */
    @Volatile var lastDeliveredAt: Long = 0L
}

/**
 * Pass-through [AudioProcessor] placed in the player's [DefaultAudioSink] after the conversion to 16-bit PCM. It copies
 * every buffer through unchanged (one bulk copy, as any active processor must), and only while [AudioTap.consumer] is
 * set does it also downmix + resample a copy to 16 kHz mono for the Live API. Encoded passthrough / offload audio
 * (AC-3 to HDMI…) never reaches audio processors, so nothing can be tapped then.
 */
class AudioTapProcessor(private val tap: AudioTap) : BaseAudioProcessor() {
    private var downsampler: PcmDownsampler? = null

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat =
        if (inputAudioFormat.encoding == C.ENCODING_PCM_16BIT && inputAudioFormat.channelCount > 0) inputAudioFormat else AudioProcessor.AudioFormat.NOT_SET

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        val f = inputAudioFormat
        downsampler = if (f.sampleRate > 0 && f.channelCount > 0) PcmDownsampler(f.sampleRate, f.channelCount, TARGET_RATE) else null
    }

    override fun onReset() {
        downsampler = null
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val size = inputBuffer.remaining()
        if (size == 0) return
        val consumer = tap.consumer
        val ds = downsampler
        if (consumer != null && ds != null) {
            val shorts = inputBuffer.duplicate().order(ByteOrder.nativeOrder()).asShortBuffer()
            val frames = shorts.remaining() / ds.channelCount
            val start = shorts.position()
            val mono = ds.process(frames) { shorts.get(start + it) }
            if (mono.isNotEmpty()) {
                tap.lastDeliveredAt = android.os.SystemClock.elapsedRealtime()
                runCatching { consumer(mono) }
            }
        }
        replaceOutputBuffer(size).put(inputBuffer).flip()
    }

    private companion object { const val TARGET_RATE = 16_000 }
}

/** The app's renderers factory plus an [AudioTapProcessor] in the audio sink. */
class TappedRenderersFactory(context: Context, private val tap: AudioTap) : DefaultRenderersFactory(context) {
    override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioOutputPlaybackParams: Boolean): AudioSink =
        DefaultAudioSink.Builder(context)
            .setEnableFloatOutput(enableFloatOutput)
            .setEnableAudioOutputPlaybackParameters(enableAudioOutputPlaybackParams)
            .setAudioProcessors(arrayOf(AudioTapProcessor(tap)))
            .build()
}
