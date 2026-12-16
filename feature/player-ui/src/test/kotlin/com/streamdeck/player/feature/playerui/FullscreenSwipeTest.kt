package com.streamdeck.player.feature.playerui

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class FullscreenSwipeTest {
    private val minDistance = 150f
    private val fling = 2000f

    @Test fun `a long enough slow swipe commits`() {
        assertTrue(fullscreenSwipeCommits(distance = 200f, velocity = 100f, minDistance, fling))
    }

    @Test fun `a short slow swipe springs back`() {
        assertFalse(fullscreenSwipeCommits(distance = 80f, velocity = 300f, minDistance, fling))
    }

    @Test fun `a short fast flick commits`() {
        assertTrue(fullscreenSwipeCommits(distance = 60f, velocity = 3000f, minDistance, fling))
    }

    @Test fun `flinging back cancels even past the distance`() {
        assertFalse(fullscreenSwipeCommits(distance = 300f, velocity = -2500f, minDistance, fling))
    }

    @Test fun `a swipe the wrong way never commits`() {
        assertFalse(fullscreenSwipeCommits(distance = -300f, velocity = 5000f, minDistance, fling))
        assertFalse(fullscreenSwipeCommits(distance = 0f, velocity = 5000f, minDistance, fling))
    }
}
