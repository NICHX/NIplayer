package com.nichx.niplayer.network.lyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsRankerTest {

    private fun candidate(
        id: String,
        title: String,
        artist: String = "",
        durationMs: Long? = null,
        provider: LyricProvider = LyricProvider.LRCLIB,
    ) = LyricCandidate(
        id = id,
        provider = provider,
        title = title,
        artist = artist,
        album = null,
        durationMs = durationMs,
        lyrics = "[00:01.00]line",
    )

    @Test
    fun `normalize 全角转半角并只保留字母数字和汉字`() {
        assertEquals("abc 123 hello world", LyricsRanker.normalize("ＡＢＣ １２３！ Hello-world"))
        assertEquals("晴天 周杰伦", LyricsRanker.normalize("  晴天，周杰伦！ "))
        assertEquals("", LyricsRanker.normalize("---"))
    }

    @Test
    fun `标题完全匹配优先于部分匹配`() {
        val partial = candidate("partial", title = "晴天 Live", artist = "周杰伦")
        val exact = candidate("exact", title = "晴天", artist = "周杰伦")

        val ranked = LyricsRanker.rank("晴天", durationMs = null, candidates = listOf(partial, exact))

        assertEquals("exact", ranked.first().id)
        assertTrue(ranked.first().isBestMatch)
        assertFalse(ranked[1].isBestMatch)
    }

    @Test
    fun `时长接近的候选得分更高`() {
        val far = candidate("far", title = "晴天", artist = "周杰伦", durationMs = 300_000L)
        val close = candidate("close", title = "晴天", artist = "周杰伦", durationMs = 270_000L)

        val ranked = LyricsRanker.rank("晴天 周杰伦", durationMs = 269_000L, candidates = listOf(far, close))

        assertEquals("close", ranked.first().id)
        assertTrue(ranked.first().score > ranked[1].score)
    }

    @Test
    fun `无时长时仅按文本覆盖度排序`() {
        val weak = candidate("weak", title = "Another Song", artist = "Someone")
        val strong = candidate("strong", title = "晴天", artist = "周杰伦")

        val ranked = LyricsRanker.rank("晴天 周杰伦", durationMs = null, candidates = listOf(weak, strong))

        assertEquals("strong", ranked.first().id)
        assertTrue(ranked.first().score > ranked[1].score)
    }

    @Test
    fun `仅最佳匹配标记为 true`() {
        val candidates = listOf(
            candidate("a", title = "晴天").copy(isBestMatch = true),
            candidate("b", title = "晴天", artist = "周杰伦"),
        )
        val ranked = LyricsRanker.rank("晴天", durationMs = null, candidates = candidates)
        assertEquals(1, ranked.count { it.isBestMatch })
        assertTrue(ranked.first().isBestMatch)
    }

    @Test
    fun `空候选返回空列表`() {
        assertTrue(LyricsRanker.rank("晴天", durationMs = 1000L, candidates = emptyList()).isEmpty())
    }
}
