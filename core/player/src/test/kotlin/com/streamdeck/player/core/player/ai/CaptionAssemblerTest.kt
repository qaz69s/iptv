package com.streamdeck.player.core.player.ai

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CaptionAssemblerTest {
    @Test
    fun `fragments join and a finished sentence starts a new line`() {
        val a = CaptionAssembler()
        a.appendOriginal("Good ")
        a.appendOriginal("evening.")
        a.appendTranslated("晚上好。")
        assertEquals("Good evening.", a.snapshot(1).original)
        a.appendOriginal(" Tonight's news")
        assertEquals("Tonight's news", a.snapshot(2).original)
        assertEquals("晚上好。", a.snapshot(2).translated)
    }

    @Test
    fun `long lines keep their tail`() {
        val a = CaptionAssembler(maxChars = 20)
        a.appendOriginal("one two three four five six seven eight nine")
        val s = a.snapshot(0).original
        assertTrue(s.startsWith("…") && s.endsWith("nine") && s.length <= 21, s)
    }

    @Test
    fun `turn end closes both lines`() {
        val a = CaptionAssembler()
        a.appendOriginal("a")
        a.appendTranslated("甲")
        a.endTurn()
        a.appendTranslated("乙")
        assertEquals("乙", a.snapshot(0).translated)
        assertEquals("a", a.snapshot(0).original)
    }
}
