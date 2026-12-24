package com.nichx.niplayer.feature.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LyricTextMergerTest {

    @Test
    fun `无译文时原样返回主歌词`() {
        val main = "[00:01.00]Hello"
        assertEquals(main, LyricTextMerger.merge(main, null))
        assertEquals(main, LyricTextMerger.merge(main, "   "))
    }

    @Test
    fun `主歌词为空时返回空串`() {
        assertEquals("", LyricTextMerger.merge("", "[00:01.00]你好"))
        assertEquals("", LyricTextMerger.merge("   ", "[00:01.00]你好"))
    }

    @Test
    fun `同时间戳译文合并后可被 LrcParser 解析为译文行`() {
        val main = """
            [00:01.00]Hello
            [00:02.00]World
        """.trimIndent()
        val translation = """
            [00:01.00]你好
            [00:02.00]世界
        """.trimIndent()

        val merged = LyricTextMerger.merge(main, translation)
        val lines = LrcParser.parse(merged)

        assertEquals(2, lines.size)
        assertEquals("Hello", lines[0].text)
        assertEquals("你好", lines[0].translation)
        assertEquals("World", lines[1].text)
        assertEquals("世界", lines[1].translation)
    }

    @Test
    fun `孤立译文行被过滤`() {
        val main = "[00:01.00]Hello"
        val translation = """
            [00:01.00]你好
            [00:09.00]幽灵译文
        """.trimIndent()

        val merged = LyricTextMerger.merge(main, translation)
        val lines = LrcParser.parse(merged)

        assertEquals(1, lines.size)
        assertEquals("你好", lines[0].translation)
    }

    @Test
    fun `时间精度不同但仍可对齐`() {
        val main = "[00:01.500]Hello"
        val translation = "[00:01.50]你好"

        val merged = LyricTextMerger.merge(main, translation)
        val lines = LrcParser.parse(merged)

        assertEquals(1, lines.size)
        assertEquals("Hello", lines[0].text)
        assertEquals("你好", lines[0].translation)
    }

    @Test
    fun `译文存在但全部对不上时返回原主歌词`() {
        val main = "[00:01.00]Hello"
        val translation = "[00:09.00]幽灵"

        val merged = LyricTextMerger.merge(main, translation)
        val lines = LrcParser.parse(merged)

        assertEquals(1, lines.size)
        assertEquals("Hello", lines[0].text)
        assertNull(lines[0].translation)
    }
}
