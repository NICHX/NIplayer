package com.nichx.niplayer.player.kernel

/**
 * 播放列表项。持有重建播放源所需的最小可序列化信息。
 *
 * [PlayerViewModel] 播放下一首时，通过 [libraryId] 从 [com.nichx.niplayer.database.dao
 * .MediaLibraryDao] 查询 [com.nichx.niplayer.database.entity.MediaLibraryEntity]，
 * 再用 [com.nichx.niplayer.storage.StorageFactory] 重建 Storage，
 * 最后用 [MediaSourceBuilder.createVirtualFile] +
 * [MediaSourceBuilder.buildMediaSource] 构造播放源。
 *
 * @param libraryId 存储源 ID
 * @param filePath 文件在存储源内的路径（Storage.path）
 * @param fileName 文件名（用于标题显示）
 * @param mediaTypeValue 存储源类型 value（如 "smb_server"），用于构造 HistoryDescriptor
 * @param fileSize 文件大小（字节），BUG-26 修复：供 createVirtualFile 传入 StorageFile.length，
 *   使 StorageDataSource.bytesRemaining 返回真实值，media3 可立即显示进度条与总时长。
 *   0 表示未知（向后兼容），media3 会从 Extractor 解析 duration。
 */
data class PlaylistItem(
    val libraryId: Int,
    val filePath: String,
    val fileName: String,
    val mediaTypeValue: String,
    val fileSize: Long = 0L,
)

/**
 * 一次播放列表快照：同目录可连播列表与当前起始索引。
 *
 * 生产者（StorageFileViewModel / HistoryStartProvider）经
 * [com.nichx.niplayer.common.request.ScreenRequestStore] 写入；消费者（PlayerViewModel）
 * 既 [com.nichx.niplayer.common.request.ScreenRequestStore.consume] 同步读取，也通过
 * [com.nichx.niplayer.common.request.ScreenRequestStore.observe] 接收异步迟到的快照
 * （SMB/WebDAV listFiles 耗时 1-3 秒，可能晚于播放页消费）。
 *
 * 与 [PlaybackRequest] 配合：[PlaybackRequest] 携带首个播放项的完整播放源，
 * [PlaylistSnapshot] 携带同目录其余文件列表供 next/prev 连播。
 *
 * 同步路径（文件浏览页）写入后播放页立即 consume；[com.nichx.niplayer.common.request
 * .ScreenRequestStore.consume] 与 clear 均会清空该类型的观察流，保证不会重复消费。
 */
data class PlaylistSnapshot(
    val items: List<PlaylistItem>,
    val startIndex: Int,
)
