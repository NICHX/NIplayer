package com.nichx.niplayer.network.lyrics

import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.StringReader
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

/**
 * 转换结果：主歌词（增强 LRC，逐字用 `<mm:ss.SSS>`）+ 可选译文 LRC。
 */
data class ConvertedLyric(
    val lyrics: String,
    val translation: String? = null,
)

/**
 * 将 TTML / QRC / YRC（网易云逐字）转换为播放器现有的增强 LRC 格式。
 *
 * 现有 `LrcParser` 已支持 Enhanced LRC 的 `<mm:ss.xxx>` 逐字标签与同时间戳译文合并，
 * 因此转换后无需改动词模型与渲染层即可获得逐字效果。
 */
object LyricsFormatConverters {

    private val QRC_LINE = Regex("""^\[(\d+),(\d+)\](.*)$""")
    private val WORD_TOKEN = Regex("""\((\d+),(\d+),-?\d+\)""")
    private val WHITESPACE = Regex("\\s+")

    // -----------------------------------------------------------------------
    // TTML
    // -----------------------------------------------------------------------

    /**
     * 解析 TTML（Apple Music / AMLL 常见格式）。
     *
     * - `<p>` 内的带 `begin` 的 `<span>` 作为逐字时间戳；
     * - `ttm:role` 含 `translation` 的段落收集为译文；
     * - `ttm:role` 含 `bg` / `background` 的背景人声保留为普通行（括号包裹）。
     */
    fun fromTtml(xml: String): ConvertedLyric? {
        if (xml.isBlank()) return null
        val doc = runCatching {
            val factory = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = true
            }
            runCatching { factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { factory.setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            factory.newDocumentBuilder().parse(InputSource(StringReader(xml)))
        }.getOrNull() ?: return null
        val root = doc.documentElement ?: return null

        val mainLines = mutableListOf<TimedLrc>()
        val translationLines = mutableListOf<TimedLrc>()

        for (element in collectElements(root)) {
            if (element.localName() != "p") continue
            val begin = parseTtmlTime(attributeByLocalName(element, "begin")) ?: continue
            val role = attributeByLocalName(element, "role").orEmpty().lowercase(Locale.ROOT)
            val isTranslation = role.contains("translation") || role == "x-trans"
            val isBackground = role.contains("bg") || role.contains("background")

            val spans = mutableListOf<Pair<Long, String>>()
            for (child in collectElements(element)) {
                if (child.localName() != "span") continue
                val spanBegin = parseTtmlTime(attributeByLocalName(child, "begin")) ?: continue
                val text = normalizeWordText(child.textContent.orEmpty())
                if (text.isNotBlank()) spans += spanBegin to text
            }

            if (spans.isEmpty()) {
                val text = normalizeText(element.textContent.orEmpty())
                if (text.isBlank()) continue
                val line = TimedLrc(begin, text, emptyList())
                if (isTranslation) translationLines += line else mainLines += line
            } else {
                val lineStart = minOf(begin, spans.first().first)
                if (isTranslation) {
                    val text = spans.joinToString("") { it.second }.trim()
                    if (text.isNotBlank()) translationLines += TimedLrc(lineStart, text, emptyList())
                } else {
                    val words = spans.toMutableList()
                    if (isBackground) {
                        words[0] = words[0].first to "(${words[0].second}"
                        val last = words.lastIndex
                        words[last] = words[last].first to "${words[last].second})"
                    }
                    mainLines += TimedLrc(lineStart, words.joinToString("") { it.second }, words)
                }
            }
        }

        if (mainLines.isEmpty()) return null
        val lyrics = renderLrc(mainLines.sortedBy { it.startMs })
        val translation = translationLines
            .sortedBy { it.startMs }
            .joinToString("\n") { "${formatLineTag(it.startMs)}${it.text}" }
            .takeIf { it.isNotBlank() }
        return ConvertedLyric(lyrics, translation)
    }

    // -----------------------------------------------------------------------
    // QRC / YRC（网易云逐字）
    // -----------------------------------------------------------------------

    /**
     * 解析 QRC / YRC 逐字歌词。
     *
     * 行格式：`[lineStartMs,lineDurationMs](wordStartMs,wordDurMs,flags)词...`
     * 输出增强 LRC：`[lineStartMs]<wordStartMs>词...`
     */
    fun fromWordTimedLyrics(content: String, translation: String? = null): ConvertedLyric? {
        if (content.isBlank()) return null
        val lines = mutableListOf<TimedLrc>()
        for (rawLine in content.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            val match = QRC_LINE.find(line) ?: continue
            val lineStart = match.groupValues[1].toLongOrNull() ?: continue
            val body = match.groupValues[3]
            val tokens = WORD_TOKEN.findAll(body).toList()
            if (tokens.isEmpty()) {
                val text = body.trim()
                if (text.isNotEmpty()) lines += TimedLrc(lineStart, text, emptyList())
                continue
            }
            val words = mutableListOf<Pair<Long, String>>()
            for (index in tokens.indices) {
                val token = tokens[index]
                val wordStart = token.groupValues[1].toLongOrNull() ?: continue
                val textEnd = tokens.getOrNull(index + 1)?.range?.first ?: body.length
                val wordText = body.substring(token.range.last + 1, textEnd)
                if (wordText.isNotEmpty()) words += wordStart to wordText
            }
            if (words.isEmpty()) continue
            lines += TimedLrc(lineStart, words.joinToString("") { it.second }, words)
        }
        if (lines.isEmpty()) return null
        val sorted = lines.sortedBy { it.startMs }
        return ConvertedLyric(
            lyrics = renderLrc(sorted),
            translation = translation?.trim()?.takeIf { it.isNotEmpty() },
        )
    }

    // -----------------------------------------------------------------------
    // 内部工具
    // -----------------------------------------------------------------------

    private data class TimedLrc(
        val startMs: Long,
        val text: String,
        val words: List<Pair<Long, String>>,
    )

    private fun renderLrc(lines: List<TimedLrc>): String = buildString {
        lines.forEachIndexed { index, line ->
            if (index > 0) append('\n')
            if (line.words.isEmpty()) {
                append(formatLineTag(line.startMs))
                append(line.text)
            } else {
                append(formatLineTag(line.startMs))
                line.words.forEach { (startMs, word) ->
                    append(formatWordTag(startMs))
                    append(word)
                }
            }
        }
    }

    private fun formatLineTag(ms: Long): String = "[${formatTimestamp(ms)}]"

    private fun formatWordTag(ms: Long): String = "<${formatTimestamp(ms)}>"

    private fun formatTimestamp(ms: Long): String {
        val safe = ms.coerceAtLeast(0L)
        val minutes = safe / 60_000L
        val seconds = (safe % 60_000L) / 1_000L
        val millis = safe % 1_000L
        return String.format(Locale.ROOT, "%02d:%02d.%03d", minutes, seconds, millis)
    }

    private fun normalizeText(raw: String): String =
        raw.replace(WHITESPACE, " ").trim()

    /** 逐字文本：折叠空白但保留词间单个空格（拉丁词依赖它分隔，CJK 无空白不受影响）。 */
    private fun normalizeWordText(raw: String): String =
        raw.replace(WHITESPACE, " ")

    private fun Element.localName(): String = (localName ?: nodeName ?: "").substringAfterLast(':')

    private fun attributeByLocalName(element: Element, name: String): String? {
        val attributes = element.attributes ?: return null
        for (i in 0 until attributes.length) {
            val attr = attributes.item(i) ?: continue
            val attrLocal = (attr.localName ?: attr.nodeName ?: "").substringAfterLast(':')
            if (attrLocal == name) return attr.nodeValue
        }
        return null
    }

    private fun collectElements(parent: Node): List<Element> {
        val result = ArrayList<Element>()
        fun walk(node: Node) {
            val children = node.childNodes ?: return
            for (i in 0 until children.length) {
                val child = children.item(i) ?: continue
                if (child.nodeType == Node.ELEMENT_NODE) {
                    val element = child as Element
                    result += element
                    walk(element)
                }
            }
        }
        walk(parent)
        return result
    }

    /** 解析 TTML 时间：`1.5s` / `500ms` / `00:01.500` / `1:02:03.4`。 */
    internal fun parseTtmlTime(raw: String?): Long? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        if (text.endsWith("ms", ignoreCase = true)) {
            return text.dropLast(2).trim().toDoubleOrNull()?.toLong()
        }
        if (text.endsWith("s", ignoreCase = true)) {
            return text.dropLast(1).trim().toDoubleOrNull()?.let { (it * 1000).toLong() }
        }
        if (text.endsWith("m", ignoreCase = true)) {
            return text.dropLast(1).trim().toDoubleOrNull()?.let { (it * 60_000).toLong() }
        }
        if (text.contains(':')) {
            val parts = text.split(':')
            return try {
                when (parts.size) {
                    2 -> {
                        val minutes = parts[0].toDouble()
                        val seconds = parts[1].toDouble()
                        ((minutes * 60 + seconds) * 1000).toLong()
                    }
                    3 -> {
                        val hours = parts[0].toDouble()
                        val minutes = parts[1].toDouble()
                        val seconds = parts[2].toDouble()
                        ((hours * 3600 + minutes * 60 + seconds) * 1000).toLong()
                    }
                    else -> null
                }
            } catch (_: NumberFormatException) {
                null
            }
        }
        return text.toDoubleOrNull()?.let { (it * 1000).toLong() }
    }
}
