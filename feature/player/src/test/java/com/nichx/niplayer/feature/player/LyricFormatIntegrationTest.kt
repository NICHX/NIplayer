package com.nichx.niplayer.feature.player

import com.nichx.niplayer.network.lyrics.LyricsFormatConverters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricFormatIntegrationTest {

    @Test
    fun `TTML 转换后可被 LrcParser 逐字解析并带译文`() {
        val xml = """
            <tt xmlns="http://www.w3.org/ns/ttml" xmlns:ttm="http://www.w3.org/ns/ttml#metadata">
            <body><div>
            <p begin="00:01.000" end="00:03.000"><span begin="00:01.000" end="00:01.500">Hello </span><span begin="00:01.500" end="00:03.000">world</span></p>
            <p begin="00:03.000" end="00:05.000">Second line</p>
            <p begin="00:01.000" end="00:03.000" ttm:role="x-translation">你好 世界</p>
            </div></body></tt>
        """.trimIndent()

        val converted = LyricsFormatConverters.fromTtml(xml)!!
        val merged = LyricTextMerger.merge(converted.lyrics, converted.translation)
        val lines = LrcParser.parse(merged)

        assertEquals(2, lines.size)
        assertEquals("Hello world", lines[0].text)
        assertTrue(lines[0].wordTimes.isNotEmpty())
        assertEquals("你好 世界", lines[0].translation)
        assertEquals("Second line", lines[1].text)
    }

    @Test
    fun `QRC 转换后逐字时间戳生效`() {
        val qrc = "[1000,2000](1000,500,0)Hello (1500,500,0)world"
        val converted = LyricsFormatConverters.fromWordTimedLyrics(qrc)!!
        val lines = LrcParser.parse(converted.lyrics)

        assertEquals(1, lines.size)
        assertEquals("Hello world", lines[0].text)
        assertEquals(listOf(1_000L, 1_500L), lines[0].wordTimes.map { it.second })
    }
}
