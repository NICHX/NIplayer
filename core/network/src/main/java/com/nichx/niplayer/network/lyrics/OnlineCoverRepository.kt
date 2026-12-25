package com.nichx.niplayer.network.lyrics

import javax.inject.Inject
import javax.inject.Singleton

/** 在线封面来源。 */
enum class CoverProvider {
    NETEASE,
    QQ_MUSIC,
    APPLE_MUSIC,
}

/**
 * 在线封面候选。
 *
 * @property id 稳定唯一 ID（`provider:trackId`）
 * @property provider 来源
 * @property title 歌名
 * @property artist 歌手
 * @property album 专辑（可空）
 * @property coverUrl 封面图片地址
 */
data class CoverCandidate(
    val id: String,
    val provider: CoverProvider,
    val title: String,
    val artist: String,
    val album: String?,
    val coverUrl: String,
)

/**
 * 在线封面搜索仓库：并发查询网易云（cloudsearch，含 `al.picUrl`）与 QQ 音乐封面候选。
 */
@Singleton
class OnlineCoverRepository @Inject constructor(
    private val service: LyricsSearchService,
) {
    suspend fun search(keyword: String): List<CoverCandidate> = service.searchCoverCandidates(keyword)
}
