package com.nichx.niplayer.feature.home.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsSearchTest {

    private val records = listOf(
        SettingsSearchRecord(
            id = "audio_crossfade",
            title = "切歌淡入淡出",
            subtitle = "过渡混音",
            parentLabel = "音频播放器设置",
            aliases = "crossfade fade",
        ),
        SettingsSearchRecord(
            id = "audio_aurora",
            title = "极光背景",
            subtitle = "柔和 / 始终深色",
            parentLabel = "音频播放器设置",
            aliases = "aurora soft dark",
        ),
        SettingsSearchRecord(
            id = "audio_usb",
            title = "USB 独占 / Bit-perfect",
            subtitle = "采样率 位深",
            parentLabel = "音频播放器设置",
            aliases = "usb exclusive dac",
        ),
    )

    @Test
    fun `中文标题与父级名称可命中`() {
        val result = filterSettingsSearchRecords("极光", records)
        assertEquals(listOf("audio_aurora"), result.map { it.id })
        val byParent = filterSettingsSearchRecords("音频播放器 切歌", records)
        assertEquals(listOf("audio_crossfade"), byParent.map { it.id })
    }

    @Test
    fun `英文别名与多词 AND 匹配`() {
        assertEquals(
            listOf("audio_usb"),
            filterSettingsSearchRecords("usb dac", records).map { it.id },
        )
        assertTrue(filterSettingsSearchRecords("不存在的关键词", records).isEmpty())
    }

    @Test
    fun `空查询返回空结果`() {
        assertTrue(filterSettingsSearchRecords("   ", records).isEmpty())
    }
}
