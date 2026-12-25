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
