package com.nichx.niplayer.feature.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class LyricsWordHighlightTest {

    @Test
    fun `有逐字时间轴时定位当前词`() {
        val text = "Hello world again"
        val words = listOf("Hello " to 0L, "world " to 500L, "again" to 1000L)
        val first = locateWordEmphasis(text, words, 0L, 3000L, 100L)
        assertNotNull(first)
        assertEquals(0, first!!.start)
        assertEquals(6, first.end)
        val second = locateWordEmphasis(text, words, 0L, 3000L, 700L)!!
        assertEquals(6, second.start)
        assertEquals(12, second.end)
        val third = locateWordEmphasis(text, words, 0L, 3000L, 1500L)!!
        assertEquals(12, third.start)
        assertEquals(17, third.end)
    }

    @Test
    fun `普通 LRC 无逐字时间轴时按行进度估算字符`() {
        val result = locateWordEmphasis("abcdefghij", emptyList(), 0L, 10_000L, 5_000L)
        assertNotNull(result)
        assertEquals(5, result!!.start)
        assertEquals(6, result.end)
    }

    @Test
    fun `空文本返回 null 不崩溃`() {
        assertNull(locateWordEmphasis("", emptyList(), 0L, 1000L, 0L))
    }

    @Test
    fun `词与原句空格不一致时仍可对齐`() {
        val ranges = alignWordRanges("Hello world", listOf("Hello" to 0L, "world" to 500L))
        assertEquals(listOf(0 to 5, 6 to 11), ranges)
    }
}
