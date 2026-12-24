package com.nichx.niplayer.network.lyrics

import java.util.Locale
import kotlin.math.roundToInt

/**
 * 在线歌词候选的本地匹配排序。
 *
 * 纯 Kotlin、无 Android 依赖，便于 JVM 单测。
 *
 * 打分口径：
 * - 关键词归一化后按空白分词，统计命中「候选歌名 + 歌手」的 token 覆盖率；
 * - 归一化关键词与候选歌名完全一致时直接给满分文本分；
 * - 双方时长均已知时，按差值接近度加权（≤3s 满分，≤8s / ≤15s 递减）；
 * - 综合分量化到 0..1000，降序后第一项标记为最佳匹配。
 */
object LyricsRanker {

    private const val DURATION_WEIGHT = 0.35f
    private const val TEXT_WEIGHT = 0.65f

    /** 归一化：全角转半角、小写、只保留字母/数字/CJK，其余折叠为单个空格。 */
    fun normalize(text: String): String {
        if (text.isEmpty()) return ""
        val halfWidth = buildString(text.length) {
            for (ch in text) {
                when {
                    ch in '\uFF01'..'\uFF5E' -> append((ch.code - 0xFEE0).toChar())
                    ch == '\u3000' -> append(' ')
                    else -> append(ch)
                }
            }
        }
        val filtered = buildString(halfWidth.length) {
            for (ch in halfWidth) {
                if (Character.isLetterOrDigit(ch)) append(ch) else append(' ')
            }
        }
        return filtered.lowercase(Locale.ROOT).trim().replace(WHITESPACE, " ")
    }

    /**
     * 对候选打分并排序。
     *
     * @param keyword 搜索关键词（用户输入或由文件名生成）
     * @param durationMs 当前曲目时长（毫秒），未知传 null
     * @param candidates 各来源返回的未排序候选
     * @return 按得分降序排列的新列表；首项 `isBestMatch = true`，其余为 false
     */
    fun rank(
        keyword: String,
        durationMs: Long?,
        candidates: List<LyricCandidate>,
    ): List<LyricCandidate> {
        if (candidates.isEmpty()) return emptyList()
        val normalizedKeyword = normalize(keyword)
        val tokens = normalizedKeyword.split(' ').filter { it.isNotEmpty() }

        val scored = candidates.map { candidate ->
            val title = normalize(candidate.title)
            val artist = normalize(candidate.artist)
            val combined = "$title $artist".trim()

            val coverage = if (tokens.isEmpty()) {
                0f
            } else {
                tokens.count { combined.contains(it) }.toFloat() / tokens.size
            }
            val textual = when {
                tokens.isEmpty() -> 0f
                title.isNotEmpty() && title == normalizedKeyword -> 1f
                // 非完全匹配按覆盖度 0.85 折算，确保「标题完全一致」始终压过「包含关键词」
                else -> coverage * 0.85f
            }

            val duration = if (durationMs != null && durationMs > 0L &&
                candidate.durationMs != null && candidate.durationMs > 0L
            ) {
                durationScore(durationMs, candidate.durationMs)
            } else {
                null
            }

            val raw = if (duration != null) {
                textual * TEXT_WEIGHT + duration * DURATION_WEIGHT
            } else {
                textual
            }

            candidate.copy(score = (raw * 1000f).roundToInt().coerceIn(0, 1000))
        }

        return scored
            .sortedWith(
                compareByDescending<LyricCandidate> { it.score }
                    .thenBy { it.provider.ordinal },
            )
            .mapIndexed { index, candidate ->
                candidate.copy(isBestMatch = index == 0)
            }
    }

    private fun durationScore(currentMs: Long, candidateMs: Long): Float {
        val diff = kotlin.math.abs(currentMs - candidateMs)
        return when {
            diff <= 3_000L -> 1f
            diff <= 8_000L -> 0.6f
            diff <= 15_000L -> 0.3f
            else -> 0f
        }
    }

    private val WHITESPACE = Regex("\\s+")
}
