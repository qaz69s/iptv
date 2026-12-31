package com.streamdeck.player.core.player.ai

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class LiveSyncTest {
    @Test
    fun `latency is measured from a speech onset after a pause to the first answer`() {
        val t = LatencyTracker(defaultMs = 1_800)
        assertEquals(1_800, t.percentile(50))
        var now = 0L
        repeat(3) { round ->
            repeat(8) { t.onChunk(50.0, now); now += 100 } // quiet
            val onset = now
            t.onChunk(3_000.0, now)
            now += 100
            t.onChunk(3_000.0, now)
            t.onResult(onset + 1_000L + round * 500L)
            t.onResult(onset + 5_000L) // a second answer to the same onset is not a sample
            now = onset + 6_000L
        }
        assertEquals(3, t.sampleCount())
        assertEquals(1_500, t.percentile(50))
        assertEquals(2_000, t.percentile(100))
    }

    @Test
    fun `speech without a pause before it is not an onset`() {
        val t = LatencyTracker()
        var now = 0L
        repeat(20) { t.onChunk(3_000.0, now); now += 100 }
        t.onResult(now)
        assertEquals(0, t.sampleCount())
    }

    @Test
    fun `auto lead is p75 plus margin within 1 to 4 s`() {
        assertEquals(1_000, LatencyTracker.autoLeadMs(100))
        assertEquals(2_200, LatencyTracker.autoLeadMs(1_800))
        assertEquals(4_000, LatencyTracker.autoLeadMs(9_000))
    }

    @Test
    fun `release times never go backwards`() {
        assertEquals(3_000, OutputScheduler.releaseTime(lastRelease = 0, now = 1_000, holdMs = 2_000))
        assertEquals(3_000, OutputScheduler.releaseTime(lastRelease = 3_000, now = 1_200, holdMs = 500))
        assertEquals(1_200, OutputScheduler.releaseTime(lastRelease = 0, now = 1_200, holdMs = -5))
    }

    @Test
    fun `hls positions map by media sequence`() {
        val segs = { n: Int -> List(n) { HlsSeg(it * 6_000_000L, 6_000_000L) } }
        // Main window starts at segment 100, twin's at 102: 15 s into main = segment 102 + 3 s = 3 s into the twin.
        assertEquals(3_000L, HlsPositionMap.map(100, segs(6), 15_000, 102, segs(6), 6_000_000))
        // Segment 100 is no longer in the twin's window: estimated with the target duration.
        assertEquals(-11_000L, HlsPositionMap.map(100, segs(6), 1_000, 102, segs(6), 6_000_000))
        // Beyond the twin's last segment.
        assertEquals(43_000L, HlsPositionMap.map(100, segs(8), 43_000, 100, segs(6), 6_000_000))
        assertNull(HlsPositionMap.map(100, emptyList(), 0, 100, segs(1), 6_000_000))
    }
}
