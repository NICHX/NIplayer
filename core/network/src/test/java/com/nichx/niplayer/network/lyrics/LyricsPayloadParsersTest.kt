package com.nichx.niplayer.network.lyrics

import com.squareup.moshi.Moshi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets
import java.util.Base64

class LyricsPayloadParsersTest {

    private val moshi: Moshi = Moshi.Builder().build()

    @Test
    fun `LRCLIB 优先使用带时间轴的歌词并丢弃无时间轴条目`() {
        val json = """
            [
              {
                "id": 101,
                "trackName": "晴天",
                "artistName": "周杰伦",
                "albumName": "叶惠美",
                "duration": 269.0,
                "instrumental": false,
                "plainLyrics": "晴天 故事的小黄花",
                "syncedLyrics": "[00:00.00]晴天"
              },
              {
                "id": 102,
                "trackName": "Only Plain",
                "artistName": "Someone",
                "duration": 100.0,
                "plainLyrics": "no timeline here",
                "syncedLyrics": null
              },
              {
                "id": 103,
                "trackName": "Blank",
                "artistName": "Nobody",
                "duration": 10.0,
                "plainLyrics": "   ",
                "syncedLyrics": ""
              }
            ]
        """.trimIndent()

        val result = LyricsPayloadParsers.parseLrclib(moshi, json)

        assertEquals(1, result.size)
        val item = result.first()
        assertEquals("lrclib:101", item.id)
        assertEquals(LyricProvider.LRCLIB, item.provider)
        assertEquals("晴天", item.title)
        assertEquals("周杰伦", item.artist)
        assertEquals("叶惠美", item.album)
        assertEquals(269_000L, item.durationMs)
        assertEquals("[00:00.00]晴天", item.lyrics)
    }

    @Test
    fun `网易云搜索与歌词解析保留译文`() {
        val searchJson = """
            {"result":{"songs":[
              {"id":123,"name":"晴天","artists":[{"name":"周杰伦"}],"album":{"name":"叶惠美"},"duration":269000}
            ]}}
        """.trimIndent()
        val songs = LyricsPayloadParsers.parseNeteaseSongs(moshi, searchJson)
        assertEquals(1, songs.size)
        val song = songs.first()
        assertEquals(123L, song.id)

        val lyricJson = """
            {
              "lrc": {"lyric": "[00:00.00]晴天"},
              "tlyric": {"lyric": "[00:00.00]Sunny day"}
            }
        """.trimIndent()
        val candidate = LyricsPayloadParsers.parseNeteaseLyric(moshi, song, lyricJson)
        assertTrue(candidate != null)
        assertEquals("netease:123", candidate!!.id)
        assertEquals(LyricProvider.NETEASE, candidate.provider)
        assertEquals("晴天", candidate.title)
        assertEquals("周杰伦", candidate.artist)
        assertEquals("叶惠美", candidate.album)
        assertEquals(269_000L, candidate.durationMs)
        assertEquals("[00:00.00]晴天", candidate.lyrics)
        assertEquals("[00:00.00]Sunny day", candidate.translation)
    }

    @Test
    fun `网易云 al 与 ar 字段兼容`() {
        val searchJson = """
            {"result":{"songs":[
              {"id":7,"name":"Song","ar":[{"name":"A"}],"al":{"name":"B"},"dt":1000}
            ]}}
        """.trimIndent()
        val song = LyricsPayloadParsers.parseNeteaseSongs(moshi, searchJson).first()
        val candidate = LyricsPayloadParsers.parseNeteaseLyric(
            moshi,
            song,
            """{"lrc":{"lyric":"[00:01.00]x"}}""",
        )
        assertEquals("A", candidate!!.artist)
        assertEquals("B", candidate.album)
        assertEquals(1_000L, candidate.durationMs)
        assertNull(candidate.translation)
    }

    @Test
    fun `网易云优先使用 YRC 逐字歌词`() {
        val songJson = """{"id":9,"name":"晴天","artists":[{"name":"周杰伦"}],"duration":1000}"""
        val song = LyricsPayloadParsers.parseNeteaseSongs(
            moshi,
            """{"result":{"songs":[$songJson]}}""",
        ).first()
        val lyricJson = """
            {
              "lrc": {"lyric": "[00:01.00]晴天"},
              "yrc": {"lyric": "[1000,1000](1000,500,0)晴 (1500,500,0)天"},
              "tlyric": {"lyric": "[00:01.00]Sunny"}
            }
        """.trimIndent()
        val candidate = LyricsPayloadParsers.parseNeteaseLyric(moshi, song, lyricJson)
        assertEquals("[00:01.000]<00:01.000>晴 <00:01.500>天", candidate!!.lyrics)
        assertEquals("[00:01.00]Sunny", candidate.translation)
    }

    @Test
    fun `QQ 搜索与歌词解析解码 Base64`() {
        val searchJson = """
            {"code":0,"data":{"song":{"list":[
              {"songmid":"abc","songname":"晴天","singer":[{"name":"周杰伦"}],"albumname":"叶惠美","interval":269}
            ]}}}
        """.trimIndent()
        val songs = LyricsPayloadParsers.parseQqSongs(moshi, searchJson)
        assertEquals(1, songs.size)

        val main = Base64.getEncoder().encodeToString("[00:00.00]晴天".toByteArray(StandardCharsets.UTF_8))
        val trans = Base64.getEncoder().encodeToString("[00:00.00]Sunny".toByteArray(StandardCharsets.UTF_8))
        val lyricJson = """{"lyric":"$main","trans":"$trans"}"""

        val candidate = LyricsPayloadParsers.parseQqLyric(moshi, songs.first(), lyricJson)
        assertTrue(candidate != null)
        assertEquals("qqmusic:abc", candidate!!.id)
        assertEquals(LyricProvider.QQ_MUSIC, candidate.provider)
        assertEquals("晴天", candidate.title)
        assertEquals("周杰伦", candidate.artist)
        assertEquals(269_000L, candidate.durationMs)
        assertEquals("[00:00.00]晴天", candidate.lyrics)
        assertEquals("[00:00.00]Sunny", candidate.translation)
    }

    @Test
    fun `QQ 文本解码支持 HTML 实体与裸文本`() {
        assertEquals(
            "[00:00.00]晴天",
            LyricsPayloadParsers.decodeQqText("&#91;00:00.00&#93;晴天"),
        )
        assertEquals(
            "[00:01.00]A&B",
            LyricsPayloadParsers.decodeQqText("[00:01.00]A&amp;B"),
        )
        assertEquals("", LyricsPayloadParsers.decodeQqText(null))
    }

    @Test
    fun `酷狗 Base64 文本解码`() {
        val raw = "[00:00.00]晴天"
        val encoded = java.util.Base64.getEncoder().encodeToString(raw.toByteArray(Charsets.UTF_8))
        assertEquals(raw, LyricsPayloadParsers.decodeKugouText(encoded))
        assertEquals("", LyricsPayloadParsers.decodeKugouText(null))
        assertEquals(raw, LyricsPayloadParsers.decodeKugouText(raw))
    }

    @Test
    fun `酷我单引号对象转 JSON 与 LRC 拼装`() {
        val raw = "{'abslist':[{'MUSICRID':'MUSIC_228908','SONGNAME':'晴天','ARTIST':'周杰伦','DURATION':'269'}],'ok':true}"
        val json = LyricsPayloadParsers.convertSingleQuotedToJson(raw)
        val parsed = com.squareup.moshi.Moshi.Builder().build()
            .adapter(KuwoSearchResponseDto::class.java)
            .fromJson(json)
        assertEquals("MUSIC_228908", parsed?.abslist?.firstOrNull()?.musicrid)
        assertEquals("晴天", parsed?.abslist?.firstOrNull()?.songname)

        val lrc = LyricsPayloadParsers.buildLrcFromKuwo(
            listOf(
                KuwoLyricLineDto(lineLyric = "第二句&amp;测试", time = "3.5"),
                KuwoLyricLineDto(lineLyric = "第一句", time = "1.25"),
            ),
        )
        assertEquals("[00:01.25]第一句\n[00:03.50]第二句&测试", lrc)
    }

    @Test
    fun `剥离 JSONP 包壳`() {
        assertEquals("{\"a\":1}", LyricsPayloadParsers.stripJsonpOrWrapper("callback({\"a\":1});"))
        assertEquals("{\"a\":1}", LyricsPayloadParsers.stripJsonpOrWrapper("  {\"a\":1}  "))
    }
}
