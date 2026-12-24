package com.nichx.niplayer.feature.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LyricQueryBuilderTest {

    @Test
    fun `歌手 - 歌名 文件名转成 歌名 歌手 查询词`() {
        val query = buildLyricSearchQuery(
            title = "01. 周杰伦 - 晴天.mp3",
            path = "/music/01. 周杰伦 - 晴天.mp3",
            durationMs = 269_000L,
        )
        assertEquals("晴天 周杰伦", query.keyword)
        assertEquals(269_000L, query.durationMs)
    }

    @Test
    fun `无音轨号时同样拆分歌手与歌名`() {
        val query = buildLyricSearchQuery(
            title = "whatever",
            path = "/a/晴天 - 周杰伦.flac",
            durationMs = null,
        )
        assertEquals("周杰伦 晴天", query.keyword)
        assertNull(query.durationMs)
    }

    @Test
    fun `只有音轨号前缀时去掉前缀`() {
        val query = buildLyricSearchQuery(
            title = "05 - Some Song.wav",
            path = "/a/05 - Some Song.wav",
            durationMs = 0L,
        )
        assertEquals("Some Song", query.keyword)
        assertNull(query.durationMs)
    }

    @Test
    fun `无路径时回退标题并去扩展名与空白`() {
        val query = buildLyricSearchQuery(
            title = "  Simple   Title.mp3 ",
            path = null,
            durationMs = 1_000L,
        )
        assertEquals("Simple Title", query.keyword)
    }

    @Test
    fun `无扩展名文件名保持不变`() {
        val query = buildLyricSearchQuery(
            title = "ignored",
            path = "/a/without_ext",
            durationMs = null,
        )
        assertEquals("without_ext", query.keyword)
    }
}
