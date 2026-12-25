package com.nichx.niplayer.network.lyrics

import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import java.nio.charset.StandardCharsets
import java.util.Base64

/**
 * 各来源响应 JSON / 文本的纯解析函数。
 *
 * 与网络 IO 分离，便于用固定 JSON 夹具做 JVM 单测。
 */
internal object LyricsPayloadParsers {

    // -----------------------------------------------------------------------
    // 通用
    // -----------------------------------------------------------------------

    /** 剥掉 JSONP 包壳（`callback({...})`），返回纯 JSON 文本。 */
    fun stripJsonpOrWrapper(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.startsWith("{") || trimmed.startsWith("[")) return trimmed
        val start = trimmed.indexOf('{')
        val end = trimmed.lastIndexOf('}')
        return if (start >= 0 && end > start) trimmed.substring(start, end + 1) else trimmed
    }

    /**
     * 酷我搜索接口返回的是单引号 JS 对象（非严格 JSON），统一转换为严格 JSON 供 Moshi 解析。
     */
    fun convertSingleQuotedToJson(raw: String): String {
        val text = stripJsonpOrWrapper(raw)
        return SingleQuotedRegex.replace(text) { match ->
            val content = match.groupValues[1]
                .replace("\\'", "'")
                .replace("\"", "\\\"")
            "\"$content\""
        }
    }

    private val SingleQuotedRegex = Regex("'((?:\\\\.|[^'\\\\])*)'")

    /** 将酷我 lrclist（秒字符串 + 行文本）拼装为标准 LRC 文本。 */
    fun buildLrcFromKuwo(lines: List<KuwoLyricLineDto>): String {
        val entries = lines.mapNotNull { line ->
            val seconds = line.time?.trim()?.toDoubleOrNull() ?: return@mapNotNull null
            val text = unescapeHtml(line.lineLyric.orEmpty()).replace("\r", "").replace("\n", " ")
            if (text.isBlank()) return@mapNotNull null
            val centis = (seconds * 100).toInt().coerceAtLeast(0)
            val mm = centis / 6000
            val ss = (centis % 6000) / 100
            val cc = centis % 100
            val stamp = String.format(java.util.Locale.US, "[%02d:%02d.%02d]", mm, ss, cc)
            seconds to (stamp + text)
        }.sortedBy { it.first }
        return entries.joinToString("\n") { it.second }
    }

    /** 解码酷狗音乐下载接口返回的 Base64 文本（UTF-8）。 */
    fun decodeKugouText(raw: String?): String {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return ""
        // 已是明文 LRC（含时间轴方括号）时不尝试 Base64，避免 MIME 解码器忽略非法字符产生乱码
        if (text.contains('[') && text.contains(']')) return text
        return try {
            val decoded = String(Base64.getMimeDecoder().decode(text), StandardCharsets.UTF_8)
            if (decoded.contains('\uFFFD')) text else decoded
        } catch (_: IllegalArgumentException) {
            text
        }
    }

    /** 解码 QQ 音乐歌词文本：可能是 Base64，也可能含 HTML 实体。 */
    fun decodeQqText(raw: String?): String {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return ""
        val base64Decoded = if (text.startsWith("[") || text.startsWith("&#")) {
            null
        } else {
            runCatching {
                String(Base64.getMimeDecoder().decode(text), StandardCharsets.UTF_8)
            }.getOrNull()?.takeIf { it.contains("[") }
        }
        return unescapeHtml(base64Decoded ?: text).replace("\r\n", "\n").trim()
    }

    /** 反转义 QQ 歌词里常见的 HTML 实体（数字实体 + 少量命名实体）。 */
    fun unescapeHtml(text: String): String {
        if (!text.contains('&')) return text
        val numeric = Regex("&#(\\d+);").replace(text) { match ->
            val code = match.groupValues[1].toIntOrNull()
            if (code != null) String(Character.toChars(code)) else match.value
        }
        val hex = Regex("&#[xX]([0-9a-fA-F]+);").replace(numeric) { match ->
            val code = match.groupValues[1].toIntOrNull(16)
            if (code != null) String(Character.toChars(code)) else match.value
        }
        return hex
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
    }

    // -----------------------------------------------------------------------
    // LRCLIB
    // -----------------------------------------------------------------------

    /**
     * 解析 LRCLIB `/api/search` 响应。
     *
     * 只保留带时间轴的 `syncedLyrics`：当前播放器只能渲染带时间戳的 LRC，
     * 纯文本 `plainLyrics` 选中后会显示为空白，因此丢弃。
     */
    fun parseLrclib(moshi: Moshi, json: String): List<LyricCandidate> {
        val type = Types.newParameterizedType(List::class.java, LrclibItemDto::class.java)
        val items = runCatching { moshi.adapter<List<LrclibItemDto>>(type).fromJson(json) }.getOrNull()
            ?: return emptyList()
        return items.mapNotNull { item ->
            val lyrics = item.syncedLyrics?.trim().orEmpty()
            if (lyrics.isBlank()) return@mapNotNull null
            val rawId = item.id?.toString()
                ?: "${item.trackName.orEmpty()}|${item.artistName.orEmpty()}|${item.duration ?: 0.0}"
            LyricCandidate(
                id = "lrclib:$rawId",
                provider = LyricProvider.LRCLIB,
                title = item.trackName.orEmpty().trim(),
                artist = item.artistName.orEmpty().trim(),
                album = item.albumName?.trim()?.takeIf { it.isNotEmpty() },
                durationMs = item.duration?.takeIf { it > 0.0 }?.let { (it * 1000.0).toLong() },
                lyrics = lyrics,
                instrumental = item.instrumental,
            )
        }
    }

    // -----------------------------------------------------------------------
    // 网易云音乐
    // -----------------------------------------------------------------------

    fun parseNeteaseSongs(moshi: Moshi, json: String): List<NeteaseSongDto> {
        val dto = runCatching {
            moshi.adapter(NeteaseSearchResponseDto::class.java).fromJson(stripJsonpOrWrapper(json))
        }.getOrNull() ?: return emptyList()
        return dto.result?.songs.orEmpty()
    }

    fun parseNeteaseLyric(moshi: Moshi, song: NeteaseSongDto, json: String): LyricCandidate? {
        if (song.id <= 0L) return null
        val dto = runCatching {
            moshi.adapter(NeteaseLyricResponseDto::class.java).fromJson(json)
        }.getOrNull() ?: return null
        val translation = dto.tlyric?.lyric?.trim()?.takeIf { it.isNotBlank() }
        // 优先逐字歌词（YRC）：转换为增强 LRC 后由现有引擎逐字渲染；缺失时回退行级 LRC
        val wordLyric = dto.yrc?.lyric?.takeIf { it.isNotBlank() }?.let { raw ->
            LyricsFormatConverters.fromWordTimedLyrics(raw, translation)?.lyrics
        }
        val main = wordLyric
            ?: listOf(dto.lrc?.lyric, dto.klyric?.lyric)
                .firstOrNull { !it.isNullOrBlank() }
                ?.trim()
            ?: return null
        if (main.isBlank()) return null
        val artists = (song.artists ?: song.ar).orEmpty()
            .mapNotNull { it.name?.trim()?.takeIf(String::isNotEmpty) }
        val durationMs = (song.dt?.takeIf { it > 0L } ?: song.duration.takeIf { it > 0L })
        return LyricCandidate(
            id = "netease:${song.id}",
            provider = LyricProvider.NETEASE,
            title = song.name.orEmpty().trim(),
            artist = artists.joinToString(" / "),
            album = (song.album ?: song.al)?.name?.trim()?.takeIf { it.isNotEmpty() },
            durationMs = durationMs,
            lyrics = main,
            translation = translation,
            coverUrl = normalizeImageUrl((song.album ?: song.al)?.picUrl),
        )
    }

    // -----------------------------------------------------------------------
    // QQ 音乐
    // -----------------------------------------------------------------------

    fun parseQqSongs(moshi: Moshi, json: String): List<QqSongDto> {
        val dto = runCatching {
            moshi.adapter(QqSearchResponseDto::class.java).fromJson(stripJsonpOrWrapper(json))
        }.getOrNull() ?: return emptyList()
        return dto.data?.song?.list.orEmpty()
    }

    fun parseQqLyric(moshi: Moshi, song: QqSongDto, json: String): LyricCandidate? {
        val mid = song.songmid?.trim().orEmpty()
        val songId = song.songid
        if (mid.isEmpty() && (songId == null || songId <= 0L)) return null
        val dto = runCatching {
            moshi.adapter(QqLyricResponseDto::class.java).fromJson(stripJsonpOrWrapper(json))
        }.getOrNull() ?: return null
        val main = decodeQqText(dto.lyric)
        if (main.isBlank()) return null
        val translation = decodeQqText(dto.trans).takeIf { it.isNotBlank() }
        val artists = song.singer.orEmpty()
            .mapNotNull { it.name?.trim()?.takeIf(String::isNotEmpty) }
        return LyricCandidate(
            id = "qqmusic:${mid.ifEmpty { songId.toString() }}",
            provider = LyricProvider.QQ_MUSIC,
            title = song.songname.orEmpty().trim(),
            artist = artists.joinToString(" / "),
            album = song.albumname?.trim()?.takeIf { it.isNotEmpty() },
            durationMs = song.interval?.takeIf { it > 0 }?.let { it * 1000L },
            lyrics = main,
            translation = translation,
            coverUrl = qqCoverUrl(song.albummid),
        )
    }

    /** 网易云/QQ 封面地址统一：http 升级为 https，过滤空串。 */
    fun normalizeImageUrl(raw: String?): String? {
        val url = raw?.trim().orEmpty().takeIf { it.isNotEmpty() } ?: return null
        return if (url.startsWith("http://")) "https://" + url.removePrefix("http://") else url
    }

    /** QQ 音乐专辑封面地址（albummid 主题图）。 */
    fun qqCoverUrl(albumMid: String?): String? {
        val mid = albumMid?.trim().orEmpty()
        if (!mid.matches(Regex("^[A-Za-z0-9_-]{4,128}$"))) return null
        return "https://y.gtimg.cn/music/photo_new/T002R500x500M000$mid.jpg"
    }
}
