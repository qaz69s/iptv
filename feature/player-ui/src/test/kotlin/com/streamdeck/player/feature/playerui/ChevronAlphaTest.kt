package com.streamdeck.player.feature.playerui

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ChevronAlphaTest {
    @Test fun `the sweep lights the chevrons one after another`() {
        // At phase 0 the first chevron is brightest, a third later the second one.
        assertEquals(1f, chevronAlpha(0f, 0, 3), 1e-4f)
        assertTrue(chevronAlpha(0f, 1, 3) < chevronAlpha(0f, 0, 3))
        assertEquals(1f, chevronAlpha(1f / 3f, 1, 3), 1e-4f)
    }

    @Test fun `alpha stays within the dim and bright bounds`() {
        for (i in 0..100) {
            val a = chevronAlpha(i / 100f, i % 3, 3)
            assertTrue(a in 0.25f..1f)
        }
    }

    @Test fun `linger is short for taps`() {
        assertTrue(GestureFeedback.Seek(1, 10_000).lingerMs() in 600L..700L)
        assertEquals(600L, GestureFeedback.Volume(40).lingerMs())
    }
}
