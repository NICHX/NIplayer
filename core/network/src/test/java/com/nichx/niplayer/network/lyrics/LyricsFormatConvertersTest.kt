package com.nichx.niplayer.network.lyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsFormatConvertersTest {

    @Test
    fun `TTML 逐字与译文转换`() {
        val xml = """
            <tt xmlns="http://www.w3.org/ns/ttml" xmlns:ttm="http://www.w3.org/ns/ttml#metadata">
            <body><div>
            <p begin="00:01.000" end="00:03.000"><span begin="00:01.000" end="00:01.500">Hello </span><span begin="00:01.500" end="00:03.000">world</span></p>
            <p begin="00:03.000" end="00:05.000">Second line</p>
            <p begin="00:01.000" end="00:03.000" ttm:role="x-translation"><span begin="00:01.000" end="00:01.500">你好 </span><span begin="00:01.500" end="00:03.000">世界</span></p>
            </div></body></tt>
        """.trimIndent()

        val converted = LyricsFormatConverters.fromTtml(xml)
        assertNotNull(converted)
        assertTrue(converted!!.lyrics.contains("[00:01.000]<00:01.000>Hello <00:01.500>world"))
        assertTrue(converted.lyrics.contains("[00:03.000]Second line"))
        assertEquals("[00:01.000]你好 世界", converted.translation)
    }

    @Test
    fun `QRC 逐字转换`() {
        val qrc = """
            [ti:Test]
            [1000,2000](1000,500,0)Hello (1500,500,0)world
            [3000,1000](3000,1000,0)下一句
        """.trimIndent()

        val converted = LyricsFormatConverters.fromWordTimedLyrics(qrc)
        assertNotNull(converted)
        assertEquals(
            "[00:01.000]<00:01.000>Hello <00:01.500>world\n[00:03.000]<00:03.000>下一句",
            converted!!.lyrics,
        )
    }

    @Test
    fun `YRC 转换保留译文`() {
        val yrc = "[1000,1000](1000,500,0)晴 (1500,500,0)天"
        val converted = LyricsFormatConverters.fromWordTimedLyrics(yrc, "[00:01.00]Sunny day")
        assertNotNull(converted)
        assertEquals("[00:01.000]<00:01.000>晴 <00:01.500>天", converted!!.lyrics)
        assertEquals("[00:01.00]Sunny day", converted.translation)
    }

    @Test
    fun `TTML 时间格式解析`() {
        assertEquals(1_500L, LyricsFormatConverters.parseTtmlTime("1.5s"))
        assertEquals(500L, LyricsFormatConverters.parseTtmlTime("500ms"))
        assertEquals(1_500L, LyricsFormatConverters.parseTtmlTime("00:01.500"))
        assertEquals(3_723_400L, LyricsFormatConverters.parseTtmlTime("1:02:03.4"))
        assertEquals(null, LyricsFormatConverters.parseTtmlTime("abc"))
    }
}
