package com.nichx.niplayer.feature.player

import com.nichx.niplayer.network.apple.AppleMotionCandidate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class MotionCoverAutoMatchTest {

    private fun candidate(
        id: String,
        title: String,
        artist: String,
    ) = AppleMotionCandidate(
        id = id,
        albumId = id,
        storefront = "cn",
        title = title,
        artist = artist,
        artworkUrl = "https://example.com/$id.jpg",
        motionUrl = "https://example.com/$id.m3u8",
    )

    @Test
    fun `歌手 - 歌名 文件名拆出歌名歌手与反向备选`() {
        val identity = motionSearchIdentity(
            title = "ignored",
            path = "/music/01. 周杰伦 - 晴天.mp3",
        )
        assertEquals("晴天", identity.title)
        assertEquals("周杰伦", identity.artist)
        assertEquals("周杰伦", identity.alternateTitle)
        assertEquals("晴天", identity.alternateArtist)
    }

    @Test
    fun `无分隔符时只保留歌名`() {
        val identity = motionSearchIdentity(title = "Simple Song.flac", path = null)
        assertEquals("Simple Song", identity.title)
        assertEquals("", identity.artist)
        assertNull(identity.alternateTitle)
    }

    @Test
    fun `专辑名与曲名不同但艺人匹配时接受首个候选`() {
        val candidates = listOf(
            candidate("other", "范特西", "其他歌手"),
            candidate("yehuimei", "叶惠美", "周杰伦"),
        )
        val picked = pickAutoMotionCandidate(candidates, "晴天", "周杰伦")
        assertNotNull(picked)
        assertEquals("yehuimei", picked?.id)
    }

    @Test
    fun `标题精确匹配优先于只有艺人匹配的同歌手候选项`() {
        val candidates = listOf(
            candidate("album", "最伟大的作品", "周杰伦"),
            candidate("single", "晴天", "周杰伦"),
        )
        val picked = pickAutoMotionCandidate(candidates, "晴天", "周杰伦")
        assertEquals("single", picked?.id)
    }

    @Test
    fun `艺人与标题都不匹配时宁缺毋滥`() {
        val candidates = listOf(
            candidate("a", "完全无关的专辑", "另一个歌手"),
            candidate("b", "Moonlight", "Someone Else"),
        )
        assertNull(pickAutoMotionCandidate(candidates, "晴天", "周杰伦"))
    }

    @Test
    fun `无歌手信息时只接受标题相近的候选`() {
        val candidates = listOf(
            candidate("a", "Other Album", "Nobody"),
            candidate("b", "晴天", "周杰伦"),
        )
        assertEquals("b", pickAutoMotionCandidate(candidates, "晴天", "")?.id)
    }
}
