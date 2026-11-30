package com.streamdeck.player.core.player

import androidx.media3.common.MimeTypes
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class StreamHintsTest {
    @Test
    fun m3uPathIsHls() {
        assertEquals(MimeTypes.APPLICATION_M3U8, "https://tv.example/elta/901/tv.m3u?uid=a&token=b".guessMimeType())
        assertEquals(MimeTypes.APPLICATION_M3U8, "https://a.b/live/index.m3u8".guessMimeType())
        assertNull("https://a.b/live/123.ts".guessMimeType())
        assertNull("https://a.b/x?file=list.m3u.bak".guessMimeType())
    }

    @Test
    fun serverMessageFromJson() {
        val body = """{"error":"IP 已滿，請先在平台訂閱解除一筆 IP 綁定"}""".toByteArray()
        assertEquals("IP 已滿，請先在平台訂閱解除一筆 IP 綁定", PlayerController.serverMessage(body))
    }

    @Test
    fun serverMessageIgnoresHtmlAndEmpty() {
        assertNull(PlayerController.serverMessage("<!DOCTYPE html><title>Just a moment...</title>".toByteArray()))
        assertNull(PlayerController.serverMessage(ByteArray(0)))
        assertNull(PlayerController.serverMessage(null))
        assertEquals("Forbidden", PlayerController.serverMessage("Forbidden\nmore".toByteArray()))
    }
}
