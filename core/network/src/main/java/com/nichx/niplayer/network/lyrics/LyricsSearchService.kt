package com.nichx.niplayer.network.lyrics

import com.squareup.moshi.Moshi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 在线歌词搜索服务（LRCLIB / 网易云音乐 / QQ 音乐）。
 *
 * 只负责单个来源的 HTTP 调用与结果归一化：
 * - 搜索失败（网络 / HTTP / 解析）直接抛出，由上层 [OnlineLyricsRepository] 按来源隔离；
 * - 详情（歌词）拉取失败只丢弃该条候选，不影响同来源其余候选；
 * - 每轮搜索内对 5 条详情并发拉取，单个来源总耗时 ≈ 1 次搜索 + 1 次详情。
 */
@Singleton
class LyricsSearchService @Inject constructor(
    okHttpClient: OkHttpClient,
    private val moshi: Moshi,
) {

    /** 派生独立超时配置；连接池 / Dispatcher 与全局 [OkHttpClient] 共享。 */
    private val client: OkHttpClient = okHttpClient.newBuilder()
        .callTimeout(CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()

    suspend fun search(
        provider: LyricProvider,
        keyword: String,
        durationMs: Long? = null,
    ): List<LyricCandidate> {
        val query = keyword.trim()
        if (query.isEmpty()) return emptyList()
        return withContext(Dispatchers.IO) {
            when (provider) {
                LyricProvider.LRCLIB -> searchLrclib(query)
                LyricProvider.NETEASE -> searchNetease(query)
                LyricProvider.QQ_MUSIC -> searchQq(query)
                LyricProvider.KUGOU -> searchKugou(query, durationMs)
            }
        }
    }

    /**
     * 搜索候选封面地址（先网易云、失败再 QQ 音乐）。
     *
     * 只发一次搜索请求，不拉取歌词；用于无本地封面时的在线封面匹配。
     */
    suspend fun searchCover(keyword: String): String? {
        val query = keyword.trim()
        if (query.isEmpty()) return null
        return withContext(Dispatchers.IO) {
            val netease = try {
                searchNeteaseCover(query)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            }
            if (!netease.isNullOrBlank()) return@withContext netease
            try {
                searchQqCover(query)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            }
        }
    }

    /** 封面匹配候选列表（网易云优先、QQ 音乐补充）。 */
    suspend fun searchCoverCandidates(keyword: String): List<CoverCandidate> {
        val query = keyword.trim()
        if (query.isEmpty()) return emptyList()
        return withContext(Dispatchers.IO) {
            coroutineScope {
                val netease = async {
                    try {
                        searchNeteaseCoverCandidates(query)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        emptyList()
                    }
                }
                val qq = async {
                    try {
                        searchQqCoverCandidates(query)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        emptyList()
                    }
                }
                (netease.await() + qq.await()).distinctBy { it.coverUrl }
            }
        }
    }

    private fun searchNeteaseCoverCandidates(keyword: String): List<CoverCandidate> {
        val url = NETEASE_BASE.toHttpUrl().newBuilder()
            .addPathSegments("api/cloudsearch/pc")
            .addQueryParameter("s", keyword)
            .addQueryParameter("type", "1")
            .addQueryParameter("offset", "0")
            .addQueryParameter("limit", "6")
            .build()
            .toString()
        val songs = LyricsPayloadParsers.parseNeteaseSongs(moshi, get(url, NETEASE_HEADERS))
        return songs.mapNotNull { song ->
            val cover = LyricsPayloadParsers.normalizeImageUrl((song.album ?: song.al)?.picUrl)
                ?: return@mapNotNull null
            val artists = (song.artists ?: song.ar).orEmpty()
                .mapNotNull { it.name?.trim()?.takeIf(String::isNotEmpty) }
            CoverCandidate(
                id = "netease_cover:${song.id}:$cover",
                provider = LyricProvider.NETEASE,
                title = song.name.orEmpty().trim(),
                artist = artists.joinToString(" / "),
                album = (song.album ?: song.al)?.name?.trim()?.takeIf { it.isNotEmpty() },
                coverUrl = cover,
            )
        }
    }

    private fun searchQqCoverCandidates(keyword: String): List<CoverCandidate> {
        val url = QQ_BASE.toHttpUrl().newBuilder()
            .addPathSegments("soso/fcgi-bin/client_search_cp")
            .addQueryParameter("p", "1")
            .addQueryParameter("n", "6")
            .addQueryParameter("w", keyword)
            .addQueryParameter("format", "json")
            .build()
            .toString()
        val songs = LyricsPayloadParsers.parseQqSongs(moshi, get(url, QQ_HEADERS))
        return songs.mapNotNull { song ->
            val cover = LyricsPayloadParsers.qqCoverUrl(song.albummid) ?: return@mapNotNull null
            val artists = song.singer.orEmpty()
                .mapNotNull { it.name?.trim()?.takeIf(String::isNotEmpty) }
            CoverCandidate(
                id = "qq_cover:${song.songmid ?: song.songid}:$cover",
                provider = LyricProvider.QQ_MUSIC,
                title = song.songname.orEmpty().trim(),
                artist = artists.joinToString(" / "),
                album = song.albumname?.trim()?.takeIf { it.isNotEmpty() },
                coverUrl = cover,
            )
        }
    }

    private fun searchNeteaseCover(keyword: String): String? {
        val url = NETEASE_BASE.toHttpUrl().newBuilder()
            .addPathSegments("api/cloudsearch/pc")
            .addQueryParameter("s", keyword)
            .addQueryParameter("type", "1")
            .addQueryParameter("offset", "0")
            .addQueryParameter("limit", "3")
            .build()
            .toString()
        val songs = LyricsPayloadParsers.parseNeteaseSongs(moshi, get(url, NETEASE_HEADERS))
        return songs.firstNotNullOfOrNull { song ->
            LyricsPayloadParsers.normalizeImageUrl((song.album ?: song.al)?.picUrl)
        }
    }

    private fun searchQqCover(keyword: String): String? {
        val url = QQ_BASE.toHttpUrl().newBuilder()
            .addPathSegments("soso/fcgi-bin/client_search_cp")
            .addQueryParameter("p", "1")
            .addQueryParameter("n", "3")
            .addQueryParameter("w", keyword)
            .addQueryParameter("format", "json")
            .build()
            .toString()
        val songs = LyricsPayloadParsers.parseQqSongs(moshi, get(url, QQ_HEADERS))
        return songs.firstNotNullOfOrNull { song -> LyricsPayloadParsers.qqCoverUrl(song.albummid) }
    }

    // -----------------------------------------------------------------------
    // 酷狗音乐
    // -----------------------------------------------------------------------

    private suspend fun searchKugou(keyword: String, durationMs: Long?): List<LyricCandidate> {
        val builder = KUGOU_LYRIC_SEARCH.toHttpUrl().newBuilder()
            .addQueryParameter("ver", "1")
            .addQueryParameter("man", "yes")
            .addQueryParameter("client", "mobi")
            .addQueryParameter("keyword", keyword)
        if (durationMs != null && durationMs > 0L) {
            builder.addQueryParameter("duration", durationMs.toString())
        }
        val response = moshi.adapter(KugouLyricSearchResponseDto::class.java)
            .fromJson(get(builder.build().toString(), KUGOU_HEADERS))
        val candidates = response?.candidates.orEmpty()
            .filter { it.id != null && it.accesskey != null }
            .filter { it.content_format == null || it.content_format == 1 }
            .take(MAX_RESULTS_PER_PROVIDER)
        if (candidates.isEmpty()) return emptyList()
        return coroutineScope {
            candidates.map { candidate ->
                async {
                    try {
                        fetchKugouLyric(candidate)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        null
                    }
                }
            }.awaitAll().filterNotNull()
        }
    }

    private fun fetchKugouLyric(candidate: KugouLyricCandidateDto): LyricCandidate? {
        val id = candidate.id ?: return null
        val accessKey = candidate.accesskey ?: return null
        val url = KUGOU_LYRIC_DOWNLOAD.toHttpUrl().newBuilder()
            .addQueryParameter("ver", "1")
            .addQueryParameter("client", "pc")
            .addQueryParameter("id", id)
            .addQueryParameter("accesskey", accessKey)
            .addQueryParameter("fmt", "lrc")
            .addQueryParameter("charset", "utf8")
            .build()
            .toString()
        val dto = moshi.adapter(KugouLyricDownloadResponseDto::class.java)
            .fromJson(get(url, KUGOU_HEADERS)) ?: return null
        val lyrics = LyricsPayloadParsers.decodeKugouText(dto.content).trim()
        if (lyrics.isBlank() || !lyrics.contains("[")) return null
        val title = candidate.song?.trim().orEmpty()
        if (title.isBlank()) return null
        return LyricCandidate(
            id = "kugou:$id",
            provider = LyricProvider.KUGOU,
            title = title,
            artist = candidate.singer?.trim().orEmpty(),
            album = null,
            durationMs = candidate.duration?.takeIf { it > 0L },
            lyrics = lyrics,
        )
    }

    // -----------------------------------------------------------------------
    // LRCLIB
    // -----------------------------------------------------------------------

    private fun searchLrclib(keyword: String): List<LyricCandidate> {
        val url = LRCLIB_BASE.toHttpUrl().newBuilder()
            .addQueryParameter("q", keyword)
            .build()
            .toString()
        return LyricsPayloadParsers.parseLrclib(moshi, get(url)).take(4)
    }

    // -----------------------------------------------------------------------
    // 网易云音乐
    // -----------------------------------------------------------------------

    private suspend fun searchNetease(keyword: String): List<LyricCandidate> = coroutineScope {
        val url = NETEASE_BASE.toHttpUrl().newBuilder()
            .addPathSegments("api/cloudsearch/pc")
            .addQueryParameter("s", keyword)
            .addQueryParameter("type", "1")
            .addQueryParameter("offset", "0")
            .addQueryParameter("limit", MAX_RESULTS_PER_PROVIDER.toString())
            .build()
            .toString()
        val songs = LyricsPayloadParsers.parseNeteaseSongs(moshi, get(url, NETEASE_HEADERS))
            .filter { it.id > 0L }
            .distinctBy { it.id }
            .take(MAX_RESULTS_PER_PROVIDER)
        if (songs.isEmpty()) return@coroutineScope emptyList()
        songs.map { song ->
            async { fetchNeteaseLyric(song) }
        }.awaitAll().filterNotNull()
    }

    private suspend fun fetchNeteaseLyric(song: NeteaseSongDto): LyricCandidate? = try {
        val url = NETEASE_BASE.toHttpUrl().newBuilder()
            .addPathSegments("api/song/lyric")
            .addQueryParameter("os", "pc")
            .addQueryParameter("id", song.id.toString())
            .addQueryParameter("lv", "-1")
            .addQueryParameter("kv", "-1")
            .addQueryParameter("tv", "-1")
            .addQueryParameter("yv", "-1")
            .build()
            .toString()
        LyricsPayloadParsers.parseNeteaseLyric(moshi, song, get(url, NETEASE_HEADERS))
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        null
    }

    // -----------------------------------------------------------------------
    // QQ 音乐
    // -----------------------------------------------------------------------

    private suspend fun searchQq(keyword: String): List<LyricCandidate> = coroutineScope {
        val url = QQ_BASE.toHttpUrl().newBuilder()
            .addPathSegments("soso/fcgi-bin/client_search_cp")
            .addQueryParameter("p", "1")
            .addQueryParameter("n", MAX_RESULTS_PER_PROVIDER.toString())
            .addQueryParameter("w", keyword)
            .addQueryParameter("format", "json")
            .build()
            .toString()
        val songs = LyricsPayloadParsers.parseQqSongs(moshi, get(url, QQ_HEADERS))
            .filter { !it.songmid.isNullOrBlank() || (it.songid ?: 0L) > 0L }
            .distinctBy { it.songmid?.trim().takeUnless { mid -> mid.isNullOrEmpty() } ?: it.songid }
            .take(MAX_RESULTS_PER_PROVIDER)
        if (songs.isEmpty()) return@coroutineScope emptyList()
        songs.map { song ->
            async { fetchQqLyric(song) }
        }.awaitAll().filterNotNull()
    }

    private suspend fun fetchQqLyric(song: QqSongDto): LyricCandidate? = try {
        val builder = QQ_BASE.toHttpUrl().newBuilder()
            .addPathSegments("lyric/fcgi-bin/fcg_query_lyric_new.fcg")
            .addQueryParameter("format", "json")
            .addQueryParameter("nobase64", "1")
        val mid = song.songmid?.trim().orEmpty()
        if (mid.isNotEmpty()) {
            builder.addQueryParameter("songmid", mid)
        } else {
            builder.addQueryParameter("musicid", song.songid.toString())
        }
        LyricsPayloadParsers.parseQqLyric(moshi, song, get(builder.build().toString(), QQ_HEADERS))
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        null
    }

    // -----------------------------------------------------------------------
    // HTTP
    // -----------------------------------------------------------------------

    private fun get(url: String, headers: Map<String, String> = emptyMap()): String {
        val request = Request.Builder()
            .url(url)
            .apply { headers.forEach { (name, value) -> header(name, value) } }
            .get()
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("HTTP ${response.code}")
            return response.body?.string() ?: error("empty response body")
        }
    }

    private companion object {
        const val CALL_TIMEOUT_SECONDS = 8L
        const val MAX_RESULTS_PER_PROVIDER = 3

        const val LRCLIB_BASE = "https://lrclib.net"
        const val NETEASE_BASE = "https://music.163.com"
        const val QQ_BASE = "https://c.y.qq.com"
        const val KUGOU_LYRIC_SEARCH = "https://krcs.kugou.com/search"
        const val KUGOU_LYRIC_DOWNLOAD = "https://lyrics.kugou.com/download"

        const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/120.0.0.0 Mobile Safari/537.36"

        val NETEASE_HEADERS = mapOf(
            "Referer" to "https://music.163.com/",
            "User-Agent" to USER_AGENT,
        )

        val KUGOU_HEADERS = mapOf(
            "User-Agent" to USER_AGENT,
            "Accept" to "application/json",
            "Referer" to "https://www.kugou.com/",
        )

        val QQ_HEADERS = mapOf(
            "Referer" to "https://y.qq.com/",
            "User-Agent" to USER_AGENT,
        )
    }
}
