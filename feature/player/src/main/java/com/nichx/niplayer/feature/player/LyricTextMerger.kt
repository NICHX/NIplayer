package com.nichx.niplayer.feature.player

/**
 * 将译文 LRC 合并进主歌词 LRC。
 *
 * 依赖现有 [LrcParser] 的规则：时间戳相同的连续多行会合并为「原文 + 译文」。
 * 因此这里只需把与主歌词时间戳对齐的译文行追加到主歌词后面，交给 [LrcParser] 稳定排序并合并；
 * 译文里与主歌词完全对不上的孤立行会被过滤，避免刷出多余歌词。
 */
internal object LyricTextMerger {

    private val LINE_TAG_REGEX = Regex("""\[(\d{1,3}):(\d{2})[\.:](\d{2,3})\]""")

    /**
     * @param main 主歌词（LRC）
     * @param translation 译文（LRC，可空）
     * @return 合并后的 LRC 文本；主歌词为空时返回空串
     */
    fun merge(main: String, translation: String?): String {
        val base = main.trim()
        if (base.isEmpty()) return ""
        val extra = translation?.trim().orEmpty()
        if (extra.isEmpty()) return base

        val mainTimes = parseTimes(base)
        if (mainTimes.isEmpty()) return base

        val kept = extra.lineSequence()
            .filter { line -> parseTimes(line).any { it in mainTimes } }
            .toList()
        if (kept.isEmpty()) return base

        return buildString(base.length + extra.length + 1) {
            append(base)
            append('\n')
            append(kept.joinToString("\n"))
        }
    }

    private fun parseTimes(content: String): Set<Long> = buildSet {
        for (line in content.lineSequence()) {
            LINE_TAG_REGEX.findAll(line).forEach { match ->
                parseTime(match)?.let(::add)
            }
        }
    }

    private fun parseTime(match: MatchResult): Long? {
        val minutes = match.groupValues[1].toIntOrNull() ?: return null
        val seconds = match.groupValues[2].toIntOrNull() ?: return null
        val millis = match.groupValues[3].padEnd(3, '0').take(3).toIntOrNull() ?: return null
        return minutes * 60_000L + seconds * 1_000L + millis
    }
}
