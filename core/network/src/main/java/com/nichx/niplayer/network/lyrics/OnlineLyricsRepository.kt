package com.nichx.niplayer.network.lyrics

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 在线歌词多源聚合仓库。
 *
 * 同时向 [LyricProvider] 的全部来源发起搜索：
 * - 任一来源失败只记录到 [LyricSearchOutcome.failedProviders]，不影响其余来源；
 * - 聚合后经 [LyricsRanker] 结合当前曲目时长做本地匹配排序；
 * - 仅当调用方协程被取消时向上抛 [CancellationException]。
 */
@Singleton
class OnlineLyricsRepository @Inject constructor(
    private val service: LyricsSearchService,
) {

    private data class CachedOutcome(
        val outcome: LyricSearchOutcome,
        val timestampMs: Long,
    )

    /** 搜索结果内存缓存：同一查询 10 分钟内直接命中，减少重复请求（LRU 上限 24 条）。 */
    private val cache = object : LinkedHashMap<String, CachedOutcome>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedOutcome>?): Boolean =
            size > MAX_CACHE_ENTRIES
    }

    private fun cacheKey(keyword: String, durationMs: Long?, enabled: Set<LyricProvider>): String {
        val bucket = ((durationMs ?: -1L).coerceAtLeast(0L) / 5_000L)
        val providerKey = enabled.sortedBy { it.ordinal }.joinToString(",") { it.name }
        return "${keyword.trim().lowercase()}|$bucket|$providerKey"
    }

    private fun getCached(key: String): LyricSearchOutcome? = synchronized(cache) {
        val entry = cache[key] ?: return null
        if (System.currentTimeMillis() - entry.timestampMs > CACHE_TTL_MS) {
            cache.remove(key)
            return null
        }
        entry.outcome
    }

    private fun putCached(key: String, outcome: LyricSearchOutcome) = synchronized(cache) {
        if (outcome.candidates.isNotEmpty()) {
            cache[key] = CachedOutcome(outcome, System.currentTimeMillis())
        }
    }

    fun clearSearchCache() {
        synchronized(cache) { cache.clear() }
    }

    /**
     * 搜索在线歌词。
     *
     * @param keyword 搜索关键词（歌名 / 歌手，或用户手动输入）
     * @param durationMs 当前曲目时长（毫秒），用于排序加权；未知传 null
     */
    suspend fun search(
        keyword: String,
        durationMs: Long? = null,
        enabledProviders: Set<LyricProvider> = LyricProvider.entries.toSet(),
    ): LyricSearchOutcome {
        var last = LyricSearchOutcome(emptyList())
        searchStream(keyword, durationMs, enabledProviders).collect { last = it }
        return last
    }

    /**
     * 流式搜索：每个来源完成后立即产出一份**当前已到达结果的排序快照**。
     *
     * 三个来源并发执行，谁先返回就先展示谁的结果（通常 LRCLIB 最快），
     * 不必等最慢的来源（QQ / 网易云详情）拖住整次搜索。
     */
    fun searchStream(
        keyword: String,
        durationMs: Long? = null,
        enabledProviders: Set<LyricProvider> = LyricProvider.entries.toSet(),
    ): Flow<LyricSearchOutcome> = channelFlow {
        val trimmed = keyword.trim()
        val providers = LyricProvider.entries.filter { it in enabledProviders }
        if (trimmed.isEmpty() || providers.isEmpty()) {
            send(LyricSearchOutcome(emptyList()))
            return@channelFlow
        }
        val key = cacheKey(trimmed, durationMs, enabledProviders)
        getCached(key)?.let { cached ->
            send(cached)
            return@channelFlow
        }
        val resultsChannel = Channel<Pair<LyricProvider, Result<List<LyricCandidate>>>>(Channel.UNLIMITED)
        val collected = LinkedHashMap<LyricProvider, List<LyricCandidate>>()
        val failed = mutableListOf<LyricProvider>()

        coroutineScope {
            providers.forEach { provider ->
                launch {
                    val result = try {
                        Result.success(service.search(provider, trimmed, durationMs))
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        Result.failure(e)
                    }
                    resultsChannel.send(provider to result)
                }
            }
            repeat(providers.size) {
                val (provider, result) = resultsChannel.receive()
                if (result.isSuccess) {
                    collected[provider] = result.getOrNull().orEmpty()
                } else {
                    failed += provider
                }
                // 按稳定 ID 去重，避免列表 key 冲突
                val merged = collected.values.flatten().distinctBy { it.id }
                send(
                    LyricSearchOutcome(
                        candidates = LyricsRanker.rank(trimmed, durationMs, merged),
                        failedProviders = failed.toList(),
                    ),
                )
                if (collected.size + failed.size == providers.size && collected.isNotEmpty()) {
                    val finalOutcome = LyricSearchOutcome(
                        candidates = LyricsRanker.rank(trimmed, durationMs, merged),
                        failedProviders = failed.toList(),
                    )
                    putCached(key, finalOutcome)
                }
            }
        }
    }

    private companion object {
        const val CACHE_TTL_MS = 10 * 60 * 1000L
        const val MAX_CACHE_ENTRIES = 24
    }
}
