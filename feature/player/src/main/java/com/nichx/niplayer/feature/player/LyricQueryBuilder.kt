package com.nichx.niplayer.feature.player

/**
 * 一次在线歌词搜索的查询条件。
 *
 * @property keyword 预填到搜索框、并用于检索的关键词
 * @property durationMs 当前曲目时长（毫秒），未知为 null
 */
internal data class LyricSearchQuery(
    val keyword: String,
    val durationMs: Long?,
)

/**
 * 从当前曲目信息生成在线歌词搜索查询词（纯函数，便于单测）。
 *
 * 规则：
 * 1. 优先取存储路径的文件名（无路径时用展示标题），去掉扩展名；
 * 2. 去掉开头音轨号（`01.` / `05 - ` 等）；
 * 3. 形如 `歌手 - 歌名` 时拆成两段，查询词拼为 `歌名 歌手`；否则整段作为查询词；
 * 4. 压缩空白；时长只保留正值。
 */
internal fun buildLyricSearchQuery(
    title: String,
    path: String?,
    durationMs: Long?,
): LyricSearchQuery {
    val fileName = path?.substringAfterLast('/')?.trim()?.takeIf { it.isNotEmpty() }
    val raw = fileName ?: title.trim()
    val withoutExtension = stripAudioExtension(raw)
    val withoutTrackNumber = withoutExtension.replace(TRACK_NUMBER_PREFIX, "").trim()
    val cleaned = (withoutTrackNumber.ifEmpty { withoutExtension }).replace(WHITESPACE, " ").trim()

    val parts = cleaned.split(ARTIST_TITLE_SEPARATOR, limit = 2)
    val keyword = if (parts.size == 2 && parts[0].isNotBlank() && parts[1].isNotBlank()) {
        "${parts[1].trim()} ${parts[0].trim()}"
    } else {
        cleaned
    }

    return LyricSearchQuery(
        keyword = keyword.replace(WHITESPACE, " ").trim(),
        durationMs = durationMs?.takeIf { it > 0L },
    )
}

/** 去掉末尾扩展名（仅当扩展名像 1~5 位字母数字时；避免把 `1.5` 这类标题误截断）。 */
private fun stripAudioExtension(name: String): String {
    val dot = name.lastIndexOf('.')
    if (dot <= 0 || dot == name.lastIndex) return name
    val ext = name.substring(dot + 1)
    return if (ext.length in 1..5 && ext.all { it.isLetterOrDigit() }) name.substring(0, dot) else name
}

private val TRACK_NUMBER_PREFIX = Regex("^\\s*\\d{1,3}[\\s._-]+")
private val ARTIST_TITLE_SEPARATOR = Regex("\\s*[-–—－]\\s*")
private val WHITESPACE = Regex("\\s+")
