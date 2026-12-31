package com.streamdeck.player.core.common

/**
 * Turns interleaved 16-bit PCM of any rate / channel count into mono 16-bit PCM at [outRate] (16 kHz for speech APIs).
 *
 * Channels are averaged (downmix), then the signal is resampled by area averaging: every output sample is the mean of
 * the input it covers, which doubles as a cheap low-pass filter when decimating (48 kHz → 16 kHz averages 3 samples)
 * and degrades to sample-and-hold when the input rate is lower than [outRate]. Good enough for speech recognition,
 * allocation-free per call apart from the returned array, and state carries across calls so chunk boundaries are seamless.
 *
 * Pure Kotlin so it can be unit-tested without Android. Not thread-safe: one instance per audio stream.
 */
class PcmDownsampler(inRate: Int, private val channels: Int, outRate: Int = 16_000) {
    init {
        require(inRate > 0) { "inRate must be > 0" }
        require(channels > 0) { "channels must be > 0" }
        require(outRate > 0) { "outRate must be > 0" }
    }

    /** Input frames per output sample. */
    private val step: Double = inRate.toDouble() / outRate

    /** Input still needed to complete the output sample being built, in input frames. */
    private var need = step
    private var acc = 0.0
    private var out = ShortArray(INITIAL_CAPACITY)

    /**
     * Converts [frameCount] interleaved frames read by [sampleAt] (index into the interleaved samples) and returns
     * the mono output produced so far; may be empty when the input is shorter than one output sample.
     */
    inline fun process(frameCount: Int, sampleAt: (Int) -> Short): ShortArray {
        begin(frameCount)
        for (f in 0 until frameCount) {
            var sum = 0
            val base = f * channelCount
            for (c in 0 until channelCount) sum += sampleAt(base + c)
            push(sum.toDouble() / channelCount)
        }
        return finish()
    }

    /** Convenience overload for a whole interleaved array. */
    fun process(interleaved: ShortArray, length: Int = interleaved.size): ShortArray =
        process(length / channels) { interleaved[it] }

    /** Number of interleaved channels, exposed for [process]. */
    val channelCount: Int get() = channels

    private var written = 0

    @PublishedApi
    internal fun begin(frameCount: Int) {
        written = 0
        val expected = (frameCount / step).toInt() + 2
        if (out.size < expected) out = ShortArray(expected)
    }

    @PublishedApi
    internal fun push(sample: Double) {
        var avail = 1.0
        while (avail > EPSILON) {
            val take = if (avail < need) avail else need
            acc += sample * take
            need -= take
            avail -= take
            if (need <= EPSILON) {
                val v = (acc / step).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                if (written == out.size) out = out.copyOf(out.size * 2)
                out[written++] = v.toShort()
                acc = 0.0
                need = step
            }
        }
    }

    @PublishedApi
    internal fun finish(): ShortArray = if (written == 0) EMPTY else out.copyOf(written)

    /** Drops the partial output sample (after a seek / flush). */
    fun reset() {
        need = step
        acc = 0.0
    }

    private companion object {
        const val INITIAL_CAPACITY = 2_048
        const val EPSILON = 1e-9
        val EMPTY = ShortArray(0)
    }
}
