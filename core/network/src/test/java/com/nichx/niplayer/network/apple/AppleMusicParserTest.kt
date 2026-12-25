package com.nichx.niplayer.network.apple

import com.squareup.moshi.Moshi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class AppleMusicParserTest {

    private val moshi = Moshi.Builder().build()

    @Test
    fun `只允许 Apple HTTPS 域名`() {
        assertTrue(AppleMusicParser.allowedAppleUrl("https://amp-api.music.apple.com/v1/catalog/us/search"))
        assertTrue(AppleMusicParser.allowedAppleUrl("https://aod.itunes.apple.com/a.m3u8"))
        assertTrue(AppleMusicParser.allowedAppleUrl("https://is1-ssl.mzstatic.com/a.jpg"))
        assertFalse(AppleMusicParser.allowedAppleUrl("http://amp-api.music.apple.com/v1"))
        assertFalse(AppleMusicParser.allowedAppleUrl("https://evil.com/music.apple.com"))
        assertFalse(AppleMusicParser.allowedAppleUrl("https://music.apple.com.evil.com/a"))
    }

    @Test
    fun `动态视频地址必须为 Apple CDN 的 m3u8`() {
        assertTrue(AppleMusicParser.validMotionUrl("https://aod.itunes.apple.com/x/playlist.m3u8"))
        assertTrue(AppleMusicParser.validMotionUrl("https://p.mzstatic.com/x.m3u8"))
        assertFalse(AppleMusicParser.validMotionUrl("https://aod.itunes.apple.com/x.mp4"))
        assertFalse(AppleMusicParser.validMotionUrl("https://evil.com/x.m3u8"))
        assertFalse(AppleMusicParser.validMotionUrl(null))
    }

    @Test
    fun `专辑引用解析校验 ID 与地区`() {
        assertEquals("1440783617" to "us", AppleMusicParser.parseAlbumRef("https://music.apple.com/us/album/nevermind/1440783617"))
        assertEquals("1440783617" to "jp", AppleMusicParser.parseAlbumRef("https://music.apple.com/jp/album/foo/1440783617?l=en-US"))
        assertNull(AppleMusicParser.parseAlbumRef("https://music.apple.com/us/album/nevermind"))
        assertNull(AppleMusicParser.parseAlbumRef("https://evil.com/us/album/x/1440783617"))
    }

    @Test
    fun `从页面发现 index bundle 与 developerToken`() {
        val html = "<html><head><script src=\"/assets/index~abc.js\"></script><script src=\"https://evil.com/assets/index.js\"></script></head></html>"
        assertEquals("https://music.apple.com/assets/index~abc.js", AppleMusicParser.findIndexBundleUrl(html))

        val payload = Base64.getUrlEncoder().withoutPadding()
            .encodeToString("{\"exp\":${(System.currentTimeMillis() / 1000) + 3600}}".toByteArray())
        val jwt = "eyJhbGciOiJFUzI1NiJ9.$payload.sig"
        val bundle = "var x;const developerToken:varName; varName = \"$jwt\";"
        assertEquals(jwt, AppleMusicParser.findDeveloperToken(bundle, System.currentTimeMillis()))
        assertNotNull(AppleMusicParser.jwtExpiryMillis(jwt))
    }

    @Test
    fun `解析专辑搜索与动态封面`() {
        val search = """
            {"results":{"albums":{"data":[{"id":"1440783617","type":"albums","attributes":{
              "name":"Nevermind","artistName":"Nirvana",
              "url":"https://music.apple.com/us/album/nevermind/1440783617",
              "artwork":{"url":"https://is1-ssl.mzstatic.com/image/thumb/a/{w}x{h}bb.jpg"}
            }}]}}}
        """.trimIndent()
        val albums = AppleMusicParser.parseSearchAlbums(moshi, search, "us")
        assertEquals(1, albums.size)
        assertEquals("Nevermind", albums[0].title)
        assertEquals("Nirvana", albums[0].artist)
        assertTrue(albums[0].artworkUrl.contains("600x600bb"))

        val detail = """
            {"data":[{"id":"1440783617","type":"albums","attributes":{
              "name":"Nevermind","artistName":"Nirvana",
              "url":"https://music.apple.com/us/album/nevermind/1440783617",
              "editorialVideo":{"motionDetailSquare":{"video":"https://aod.itunes.apple.com/dynamic.m3u8"}}
            }}]}
        """.trimIndent()
        assertEquals(
            "https://aod.itunes.apple.com/dynamic.m3u8",
            AppleMusicParser.parseAlbumMotion(moshi, detail, "1440783617"),
        )
        assertNull(AppleMusicParser.parseAlbumMotion(moshi, detail, "999"))
    }
}
