package com.streamdeck.player.parser

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.StringReader

class StreamSourcesTest {
    @Test fun singleUrl() = assertEquals(listOf("http://a/1.m3u8"), StreamSources.split("http://a/1.m3u8"))

    @Test fun hashSeparatedMirrors() =
        assertEquals(listOf("http://a/1.m3u8", "https://b/1.m3u8"), StreamSources.split("http://a/1.m3u8#https://b/1.m3u8"))

    @Test fun fragmentIsKept() = assertEquals(listOf("http://a/1.m3u8#t=10"), StreamSources.split("http://a/1.m3u8#t=10"))

    @Test fun lineNameIsStripped() =
        assertEquals(listOf("http://a/1.m3u8", "http://b/1.m3u8"), StreamSources.split("http://a/1.m3u8\$线路1#http://b/1.m3u8\$CDN2"))

    @Test fun m3uEntryGetsBackups() {
        val list = mutableListOf<M3uEntry>()
        M3uParser().parse(StringReader("#EXTM3U\n#EXTINF:-1,CCTV1\nhttp://a/1.m3u8#http://b/1.m3u8\n")) { list += it }
        assertEquals("http://a/1.m3u8", list.single().url)
        assertEquals(listOf("http://b/1.m3u8"), list.single().backupUrls)
    }

    @Test fun txtFormat() {
        val list = mutableListOf<M3uEntry>()
        M3uParser().parse(StringReader("央视,#genre#\nCCTV1,http://a/1.m3u8#http://b/1.m3u8\nCCTV2,http://a/2.m3u8\n")) { list += it }
        assertEquals(2, list.size)
        assertEquals("央视", list[0].group)
        assertEquals(listOf("http://b/1.m3u8"), list[0].backupUrls)
        assertEquals("CCTV2", list[1].name)
    }

    @Test fun sourcesAttributeAndHeaders() {
        val list = mutableListOf<M3uEntry>()
        val m3u = "#EXTM3U\n#EXTINF:-1 tvg-id=\"A\" gooodies-sources=\"https://h/sources.m3u?x=1\" http-header=\"Referer=https://r/\",A\nhttps://h/tv.m3u\n"
        M3uParser().parse(StringReader(m3u)) { list += it }
        assertEquals("https://h/sources.m3u?x=1", list.single().sourcesUrl)
        assertEquals("https://r/", list.single().referrer)
    }
}
