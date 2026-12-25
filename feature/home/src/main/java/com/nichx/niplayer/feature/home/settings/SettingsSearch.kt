package com.nichx.niplayer.feature.home.settings

/** 设置搜索索引记录（纯数据，便于 JVM 单测）。 */
data class SettingsSearchRecord(
    val id: String,
    val title: String,
    val subtitle: String = "",
    val parentLabel: String = "",
    val aliases: String = "",
) {
    /** 全部可匹配文本（已转小写）。 */
    val haystack: String
        get() = "$title $subtitle $parentLabel $aliases".lowercase()
}

/**
 * 设置搜索匹配：按空白分词，所有词都必须命中（AND）。
 *
 * 空查询或空分词返回空列表；保持输入顺序。
 */
fun filterSettingsSearchRecords(query: String, records: List<SettingsSearchRecord>): List<SettingsSearchRecord> {
    val tokens = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (tokens.isEmpty()) return emptyList()
    return records.filter { record ->
        val haystack = record.haystack
        tokens.all { haystack.contains(it) }
    }
}

/**
 * 搜索相关性评分（越小越靠前）：标题完全一致 < 标题前缀 < 标题包含 < 仅别名/说明命中。
 *
 * 用于搜索结果排序：用户输入「均衡器」时，标题就是「均衡器」的设置项应排在
 * 仅在别名里提到均衡器的页面之前。
 */
fun settingsSearchScore(query: String, record: SettingsSearchRecord): Int {
    val q = query.trim().lowercase()
    val title = record.title.lowercase()
    return when {
        title == q -> 0
        title.startsWith(q) -> 1
        title.contains(q) -> 2
        else -> 3
    }
}
