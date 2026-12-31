package com.streamdeck.player.core.common

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PcmDownsamplerTest {
    @Test
    fun `48k stereo becomes 16k mono with averaged channels`() {
        val d = PcmDownsampler(48_000, 2)
        // 480 stereo frames = 10 ms → 160 mono samples at 16 kHz.
        val input = ShortArray(960) { if (it % 2 == 0) 1000 else 3000 }
        val out = d.process(input)
        assertEquals(160, out.size)
        assertTrue(out.all { it.toInt() == 2000 })
    }

    @Test
    fun `chunk boundaries do not lose or add samples`() {
        val d = PcmDownsampler(44_100, 1)
        var total = 0
        repeat(100) { total += d.process(ShortArray(441) { 500 }).size }
        // 44 100 frames = 1 s → 16 000 samples (±1 for the partial last one).
        assertTrue(total in 15_999..16_000, "got $total")
    }

    @Test
    fun `upsampling holds samples`() {
        val d = PcmDownsampler(8_000, 1)
        val out = d.process(ShortArray(80) { 1234 })
        assertEquals(160, out.size)
        assertTrue(out.all { it.toInt() == 1234 })
    }

    @Test
    fun `16k mono passes through unchanged`() {
        val d = PcmDownsampler(16_000, 1)
        val input = ShortArray(320) { (it * 7).toShort() }
        val out = d.process(input)
        assertEquals(input.toList(), out.toList())
    }
}
