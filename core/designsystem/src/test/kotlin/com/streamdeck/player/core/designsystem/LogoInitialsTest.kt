package com.streamdeck.player.core.designsystem

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class LogoInitialsTest {
    @Test fun `category prefix with full-width bar is dropped and latin word wins`() {
        assertEquals("DISC", logoInitials("知性｜Discovery 頻道"))
    }

    @Test fun `short latin word is used as is`() {
        assertEquals("SKY", logoInitials("Sky Sports F1"))
        assertEquals("BBC", logoInitials("BBC One"))
        assertEquals("HBO", logoInitials("電影｜HBO HD"))
    }

    @Test fun `channel code with digit`() {
        assertEquals("CCTV1", logoInitials("CCTV1 综合"))
        assertEquals("CCTV", logoInitials("CCTV-1"))
    }

    @Test fun `several long latin words give initials`() {
        assertEquals("NG", logoInitials("National Geographic"))
    }

    @Test fun `cjk only names give first two characters`() {
        assertEquals("湖南", logoInitials("湖南卫视"))
        assertEquals("翡翠", logoInitials("港澳丨翡翠台"))
        assertEquals("凤凰", logoInitials("凤凰卫视 HD"))
    }

    @Test fun `empty name`() {
        assertEquals("TV", logoInitials("  "))
    }
}
