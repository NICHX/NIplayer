package com.nichx.niplayer.network.lyrics

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass

/**
 * 在线歌词来源。
 *
 * 顺序即同分候选的稳定排序顺序（LRCLIB 优先）。
 */
enum class LyricProvider {
    LRCLIB,
    NETEASE,
    QQ_MUSIC,
    KUGOU,
    KUWO,
}

/**
 * 一条在线歌词候选。
 *
 * @property id 稳定唯一 ID（`provider:trackId`），用于列表 key 与去重
 * @property provider 来源
 * @property title 候选歌名
 * @property artist 候选歌手
 * @property album 候选专辑（可空）
 * @property durationMs 候选时长（毫秒），未知为 null
 * @property lyrics 主歌词（标准 LRC 文本）
 * @property translation 译文 LRC（可空，与主歌词按时间戳对齐）
 * @property instrumental 是否为纯音乐（无歌词）
 * @property score 本地匹配得分（0..1000）
 * @property isBestMatch 是否排序后的最佳匹配
 */
data class LyricCandidate(
    val id: String,
    val provider: LyricProvider,
    val title: String,
    val artist: String,
    val album: String?,
    val durationMs: Long?,
    val lyrics: String,
    val translation: String? = null,
    /** 候选封面地址（部分来源返回，可空）。 */
    val coverUrl: String? = null,
    val instrumental: Boolean = false,
    val score: Int = 0,
    val isBestMatch: Boolean = false,
)

/**
 * 一次多源搜索的聚合结果。
 *
 * @property candidates 已排序的候选（最佳匹配在首位且 [LyricCandidate.isBestMatch] 为 true）
 * @property failedProviders 本次请求失败的来源（全部失败时等于全部来源）
 */
data class LyricSearchOutcome(
    val candidates: List<LyricCandidate>,
    val failedProviders: List<LyricProvider> = emptyList(),
)

// ---------------------------------------------------------------------------
// LRCLIB DTO
// ---------------------------------------------------------------------------

@JsonClass(generateAdapter = true)
data class LrclibItemDto(
    val id: Long? = null,
    val trackName: String? = null,
    val artistName: String? = null,
    val albumName: String? = null,
    val duration: Double? = null,
    val instrumental: Boolean = false,
    val plainLyrics: String? = null,
    val syncedLyrics: String? = null,
)

// ---------------------------------------------------------------------------
// 网易云音乐 DTO
// ---------------------------------------------------------------------------

@JsonClass(generateAdapter = true)
data class NeteaseSearchResponseDto(
    val result: NeteaseSearchResultDto? = null,
)

@JsonClass(generateAdapter = true)
data class NeteaseSearchResultDto(
    val songs: List<NeteaseSongDto>? = null,
)

@JsonClass(generateAdapter = true)
data class NeteaseSongDto(
    val id: Long = 0,
    val name: String? = null,
    val artists: List<NeteaseArtistDto>? = null,
    val ar: List<NeteaseArtistDto>? = null,
    val album: NeteaseAlbumDto? = null,
    val al: NeteaseAlbumDto? = null,
    val duration: Long = 0,
    val dt: Long? = null,
)

@JsonClass(generateAdapter = true)
data class NeteaseArtistDto(
    val name: String? = null,
)

@JsonClass(generateAdapter = true)
data class NeteaseAlbumDto(
    val name: String? = null,
    val picUrl: String? = null,
)

@JsonClass(generateAdapter = true)
data class NeteaseLyricResponseDto(
    val lrc: NeteaseLyricBodyDto? = null,
    val klyric: NeteaseLyricBodyDto? = null,
    val yrc: NeteaseLyricBodyDto? = null,
    val tlyric: NeteaseLyricBodyDto? = null,
)

@JsonClass(generateAdapter = true)
data class NeteaseLyricBodyDto(
    val lyric: String? = null,
)

// ---------------------------------------------------------------------------
// QQ 音乐 DTO
// ---------------------------------------------------------------------------

@JsonClass(generateAdapter = true)
data class QqSearchResponseDto(
    val data: QqSearchDataDto? = null,
)

@JsonClass(generateAdapter = true)
data class QqSearchDataDto(
    val song: QqSongListDto? = null,
)

@JsonClass(generateAdapter = true)
data class QqSongListDto(
    val list: List<QqSongDto>? = null,
)

@JsonClass(generateAdapter = true)
data class QqSongDto(
    val songmid: String? = null,
    val songid: Long? = null,
    val songname: String? = null,
    val singer: List<QqSingerDto>? = null,
    val albumname: String? = null,
    val albummid: String? = null,
    val interval: Int? = null,
)

@JsonClass(generateAdapter = true)
data class QqSingerDto(
    val name: String? = null,
)

@JsonClass(generateAdapter = true)
data class QqLyricResponseDto(
    val lyric: String? = null,
    val trans: String? = null,
)

// ---------------------------------------------------------------------------
// 酷狗音乐 DTO
// ---------------------------------------------------------------------------

@JsonClass(generateAdapter = true)
data class KugouLyricSearchResponseDto(
    val candidates: List<KugouLyricCandidateDto>? = null,
)

@JsonClass(generateAdapter = true)
data class KugouLyricCandidateDto(
    val id: String? = null,
    val accesskey: String? = null,
    val song: String? = null,
    val singer: String? = null,
    val duration: Long? = null,
    val content_format: Int? = null,
    val score: Int? = null,
)

@JsonClass(generateAdapter = true)
data class KugouLyricDownloadResponseDto(
    val status: Int? = null,
    val content: String? = null,
    val fmt: String? = null,
    val charset: String? = null,
)

// ---------------------------------------------------------------------------
// 酷我音乐 DTO
// ---------------------------------------------------------------------------

@JsonClass(generateAdapter = true)
data class KuwoSearchResponseDto(
    @Json(name = "abslist") val abslist: List<KuwoSongDto>? = null,
)

@JsonClass(generateAdapter = true)
data class KuwoSongDto(
    @Json(name = "MUSICRID") val musicrid: String? = null,
    @Json(name = "SONGNAME") val songname: String? = null,
    @Json(name = "ARTIST") val artist: String? = null,
    @Json(name = "DURATION") val duration: String? = null,
    @Json(name = "ALBUM") val album: String? = null,
)

@JsonClass(generateAdapter = true)
data class KuwoLyricResponseDto(
    val data: KuwoLyricDataDto? = null,
)

@JsonClass(generateAdapter = true)
data class KuwoLyricDataDto(
    val lrclist: List<KuwoLyricLineDto>? = null,
)

@JsonClass(generateAdapter = true)
data class KuwoLyricLineDto(
    val lineLyric: String? = null,
    val time: String? = null,
)

// ---------------------------------------------------------------------------
// Apple iTunes Search DTO（静态封面）
// ---------------------------------------------------------------------------

@JsonClass(generateAdapter = true)
data class ItunesSearchResponseDto(
    val results: List<ItunesSongDto>? = null,
)

@JsonClass(generateAdapter = true)
data class ItunesSongDto(
    val trackName: String? = null,
    val artistName: String? = null,
    val collectionName: String? = null,
    val artworkUrl100: String? = null,
    val trackTimeMillis: Long? = null,
)

/** 歌词文本是否包含逐字时间轴（Enhanced LRC 的 `<mm:ss.xx>` 或 `.nilyric` 的 `[[mm:ss.xx]]`）。 */
fun hasWordTimingLyrics(content: String?): Boolean {
    if (content.isNullOrBlank()) return false
    return WORD_TIMING_REGEX.containsMatchIn(content)
}

private val WORD_TIMING_REGEX = Regex(
    """<(\d{1,3}):(\d{2})[\.:](\d{2,3})>|\[\[(\d{1,3}):(\d{2})[\.:]?(\d{2,3})\]\]""",
)
