package com.streamdeck.player.core.designsystem

import androidx.compose.ui.graphics.luminance
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LogoPlaceholderTest {
    @Test fun `gradient is stable per channel name`() {
        assertEquals(logoPlaceholderGradient("Sky Sports F1"), logoPlaceholderGradient("Sky Sports F1"))
        assertEquals(logoPlaceholderGradient("湖南卫视"), logoPlaceholderGradient(" 湖南卫视 "))
    }

    @Test fun `white initials stay readable on every placeholder`() {
        listOf("Sky Sports", "Travelxp", "Now Sports", "CCTV1", "湖南卫视", "BBC One", "TVB", "Discovery", "A", "").forEach {
            val (start, end) = logoPlaceholderGradient(it)
            assertTrue(start.luminance() <= 0.21f, "start too light for $it")
            assertTrue(end.luminance() <= start.luminance() + 0.01f, "end lighter than start for $it")
        }
    }

    @Test fun `initials shrink to fit long labels and narrow plates`() {
        val wide = logoInitialsSize("SKY", 64f, 40f)
        val square = logoInitialsSize("SKY", 40f, 40f)
        assertTrue(square < wide)
        assertTrue(logoInitialsSize("CCTV1", 64f, 40f) < logoInitialsSize("TV", 64f, 40f))
        assertTrue(logoInitialsSize("湖南", 40f, 40f) <= 40f * 0.42f)
    }
}
