package com.nichx.niplayer.feature.player

import com.nichx.niplayer.network.apple.AppleMotionCandidate
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/**
 * 自动匹配动态封面时从曲目信息拆出的检索身份。
 *
 * @property title 歌名
 * @property artist 歌手（文件名里没有「歌手 - 歌名」结构时为空串）
 * @property alternateTitle / alternateArtist 文件名方向相反的另一种拆法（`歌名 - 歌手`）
 */
internal data class MotionSearchIdentity(
    val title: String,
    val artist: String,
    val alternateTitle: String? = null,
    val alternateArtist: String? = null,
)

/**
 * 从展示标题 / 文件路径解析检索身份。
 *
 * 规则与 [buildLyricSearchQuery] 保持一致：优先取存储路径文件名，去扩展名与开头音轨号；
 * 形如 `歌手 - 歌名` 时拆成两段，同时保留 `歌名 - 歌手` 的备选拆法。
 */
internal fun motionSearchIdentity(title: String, path: String?): MotionSearchIdentity {
    val fileName = path?.substringAfterLast('/')?.trim()?.takeIf { it.isNotEmpty() }
    val raw = fileName ?: title.trim()
    val withoutExtension = raw.stripMotionAudioExtension()
    val withoutTrackNumber = withoutExtension.replace(TRACK_NUMBER_PREFIX, "").trim()
    val cleaned = (withoutTrackNumber.ifEmpty { withoutExtension }).replace(WHITESPACE, " ").trim()
    val parts = cleaned.split(ARTIST_TITLE_SEPARATOR, limit = 2)
    return if (parts.size == 2 && parts[0].isNotBlank() && parts[1].isNotBlank()) {
        val first = parts[0].trim()
        val second = parts[1].trim()
        MotionSearchIdentity(
            title = second,
            artist = first,
            alternateTitle = first,
            alternateArtist = second,
        )
    } else {
        MotionSearchIdentity(title = cleaned, artist = "")
    }
}

/**
 * 从候选里挑出最可能匹配当前曲目的动态封面；没有足够可信的候选时返回 null（宁缺毋滥）。
 *
 * 专辑名常与曲名不同（单曲收录在专辑里），因此有艺人信息时「艺人强匹配」也可接受，
 * 同一艺人的多个候选之间再按标题相似度与搜索结果顺序（相关性）排序。
 */
internal fun pickAutoMotionCandidate(
    candidates: List<AppleMotionCandidate>,
    trackTitle: String,
    trackArtist: String,
): AppleMotionCandidate? {
    if (candidates.isEmpty()) return null
    val titleKey = normalizeMatchText(trackTitle)
    val artistKey = normalizeMatchText(trackArtist)
    if (titleKey.isEmpty()) return null
    var best: AppleMotionCandidate? = null
    var bestScore = 0f
    candidates.forEachIndexed { index, candidate ->
        val titleScore = matchScore(titleKey, normalizeMatchText(candidate.title))
        val artistScore = if (artistKey.isNotEmpty()) {
            matchScore(artistKey, normalizeMatchText(candidate.artist))
        } else {
            0f
        }
        val accepted = if (artistKey.isNotEmpty()) {
            artistScore >= 0.8f || titleScore >= 0.86f ||
                (titleScore >= 0.7f && artistScore >= 0.4f)
        } else {
            titleScore >= 0.72f
        }
        if (!accepted) return@forEachIndexed
        val relevance = 1f / (1f + index * 0.4f)
        val score = titleScore * 0.5f + artistScore * 0.35f + relevance * 0.15f
        if (score > bestScore) {
            bestScore = score
            best = candidate
        }
    }
    return best
}

/** 小写并只保留字母/数字（含 CJK），消掉空格与标点对匹配的干扰。 */
internal fun normalizeMatchText(raw: String): String = buildString(raw.length) {
    raw.lowercase(Locale.ROOT).forEach { ch ->
        if (ch.isLetterOrDigit()) append(ch)
    }
}

/** 两个已归一化文本的相似度（0..1）：相等 / 包含 / 二元组 Jaccard。 */
internal fun matchScore(a: String, b: String): Float {
    if (a.isEmpty() || b.isEmpty()) return 0f
    if (a == b) return 1f
    if (a.contains(b) || b.contains(a)) {
        val shorter = min(a.length, b.length).toFloat()
        val longer = max(a.length, b.length).toFloat()
        return 0.68f + 0.27f * (shorter / longer)
    }
    if (a.length < 2 || b.length < 2) return 0f
    val bigramsA = HashSet<String>()
    for (i in 0 until a.length - 1) bigramsA.add(a.substring(i, i + 2))
    val bigramsB = HashSet<String>()
    for (i in 0 until b.length - 1) bigramsB.add(b.substring(i, i + 2))
    var common = 0
    for (bigram in bigramsA) {
        if (bigram in bigramsB) common++
    }
    val union = bigramsA.size + bigramsB.size - common
    return if (union <= 0) 0f else common.toFloat() / union
}

private fun String.stripMotionAudioExtension(): String {
    val dot = lastIndexOf('.')
    if (dot <= 0 || dot == lastIndex) return this
    val ext = substring(dot + 1)
    return if (ext.length in 1..5 && ext.all { it.isLetterOrDigit() }) substring(0, dot) else this
}

private val TRACK_NUMBER_PREFIX = Regex("^\\s*\\d{1,3}[\\s._-]+")
private val ARTIST_TITLE_SEPARATOR = Regex("\\s*[-–—－]\\s*")
private val WHITESPACE = Regex("\\s+")
