package com.streamdeck.player.core.data

import com.streamdeck.player.core.database.ChannelEntity
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class ChannelSuccessorTest {
    private fun ch(id: Long, key: String, name: String, group: String = "Nature", tvg: String? = null, pid: Long = 1, pending: Boolean = false) =
        ChannelEntity(
            id = id, playlistId = pid, groupId = id * 10, groupName = group, uniqueKey = key, name = name, logoUrl = null,
            streamUrl = "http://x/$id", tvgId = tvg, tvgName = null, number = null, catchupType = null, catchupSource = null,
            catchupDays = null, userAgent = null, referrer = null, pending = pending,
        )

    private val old = ch(1, "url:aaa", "Love Nature 4K")

    @Test fun `same unique key wins`() {
        val same = ch(101, "url:aaa", "Renamed")
        assertEquals(same, ChannelSuccessor.pick(old, listOf(ch(102, "url:bbb", "Love Nature 4K"), same)))
    }

    @Test fun `tokenised url changed the key - falls back to name in the same group`() {
        val other = ch(103, "url:ccc", "Love Nature 4K", group = "Other")
        val sameGroup = ch(104, "url:ddd", "Love Nature 4K")
        assertEquals(sameGroup, ChannelSuccessor.pick(old, listOf(other, sameGroup)))
    }

    @Test fun `tvg id beats name`() {
        val o = ch(1, "id:ln", "Love Nature", tvg = "ln")
        val byTvg = ch(105, "id:ln2", "Love Nature HD", tvg = "ln")
        assertEquals(byTvg, ChannelSuccessor.pick(o, listOf(ch(106, "url:x", "Love Nature"), byTvg)))
    }

    @Test fun `pending rows and other playlists are ignored`() {
        assertNull(ChannelSuccessor.pick(old, listOf(ch(107, "url:aaa", "Love Nature 4K", pending = true), ch(108, "url:aaa", "Love Nature 4K", pid = 2))))
    }
}
