package com.nichx.niplayer.feature.player

/**
 * 当前强调词在整句文本中的字符范围。
 *
 * @property start 起始字符下标（含）
 * @property end 结束字符下标（不含）
 * @property wordIndex 词序号（有逐字时间轴时为词下标；估算模式为字符下标）
 * @property progress 当前句已唱比例（0..1）
 */
internal data class WordEmphasisRange(
    val start: Int,
    val end: Int,
    val wordIndex: Int,
    val progress: Float,
)

/**
 * 计算当前应强调的词/字符范围（纯逻辑，便于单测）。
 *
 * - 有逐字时间轴：把词文本逐个对齐回原句（忽略空格差异），按播放位置取已开始的最新词；
 * - 普通 LRC（无逐字时间轴）：按 [sungFraction] 估算当前字符位置，回退到单字强调，不崩溃。
 */
internal fun locateWordEmphasis(
    text: String,
    wordTimes: List<Pair<String, Long>>,
    lineStartMs: Long,
    nextLineStartMs: Long?,
    positionMs: Long,
): WordEmphasisRange? {
    if (text.isEmpty()) return null
    val fraction = sungFraction(
        text = text,
        wordTimes = wordTimes,
        lineStartMs = lineStartMs,
        nextLineStartMs = nextLineStartMs,
        positionMs = positionMs,
    )
    if (wordTimes.isNotEmpty()) {
        val ranges = alignWordRanges(text, wordTimes)
        if (ranges.isNotEmpty()) {
            var current = 0
            for (index in wordTimes.indices) {
                if (wordTimes[index].second <= positionMs) current = index else break
            }
            val range = ranges[current.coerceIn(ranges.indices)]
            return WordEmphasisRange(
                start = range.first,
                end = range.second,
                wordIndex = current,
                progress = fraction,
            )
        }
    }
    // 普通 LRC / 对齐失败兜底：按行时间估算当前字（有下一行时间时用行时长，否则退回句内比例）
    val fallbackFraction = if (nextLineStartMs != null && nextLineStartMs > lineStartMs) {
        ((positionMs - lineStartMs).toFloat() / (nextLineStartMs - lineStartMs)).coerceIn(0f, 1f)
    } else {
        fraction
    }
    val charIndex = (fallbackFraction * text.length).toInt().coerceIn(0, text.length - 1)
    var target = charIndex
    if (text[target].isWhitespace()) {
        var next = target
        while (next < text.length && text[next].isWhitespace()) next++
        target = if (next < text.length) next else charIndex.coerceAtLeast(0)
    }
    val end = (target + 1).coerceAtMost(text.length)
    return WordEmphasisRange(
        start = target,
        end = end,
        wordIndex = target,
        progress = fraction,
    )
}

/**
 * 把逐字时间轴的词文本对齐回整句 [text]，返回每个词的字符范围。
 *
 * 容错：词与原文之间的空白差异会被跳过；遇到无法匹配的词时退化为按词长度向前推进。
 */
internal fun alignWordRanges(
    text: String,
    wordTimes: List<Pair<String, Long>>,
): List<Pair<Int, Int>> {
    if (text.isEmpty() || wordTimes.isEmpty()) return emptyList()
    val result = ArrayList<Pair<Int, Int>>(wordTimes.size)
    var cursor = 0
    for ((word, _) in wordTimes) {
        while (cursor < text.length && text[cursor].isWhitespace()) cursor++
        if (cursor >= text.length) {
            result += text.length to text.length
            continue
        }
        val start = cursor
        var matched = 0
        var scan = cursor
        while (scan < text.length && matched < word.length) {
            if (text[scan].isWhitespace() && word[matched].isWhitespace()) {
                scan++
                matched++
                continue
            }
            if (text[scan] == word[matched]) {
                scan++
                matched++
            } else {
                // 文本与词存在空格/标点差异：跳过原文中的空白继续尝试
                if (text[scan].isWhitespace()) {
                    scan++
                } else {
                    break
                }
            }
        }
        val end = if (matched == word.length) {
            cursor = scan
            scan
        } else {
            // 匹配失败：按词长向前推进，避免整句退化为单字模式
            val endPos = (start + word.length.coerceAtLeast(1)).coerceAtMost(text.length)
            cursor = endPos
            endPos
        }
        result += start to end.coerceAtLeast(start)
    }
    return result
}
