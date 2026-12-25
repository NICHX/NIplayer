package com.nichx.niplayer.player.kernel

import com.nichx.niplayer.common.media.MediaFileTypes

/**
 * 一次播放请求的载体。
 *
 * 由文件浏览页（:feature:home 的 StorageFileViewModel）在用户点击视频文件时构造，
 * 经 [com.nichx.niplayer.common.request.ScreenRequestStore] 传递给播放页
 * （:feature:player 的 PlayerViewModel）消费。
 *
 * 持有已构造完成的 [NxMediaSource]——对于 SMB 协议，[NxMediaSource.DataSource]
 * 含不可序列化的 [androidx.media3.datasource.DataSource.Factory]（[com.nichx.niplayer
 * .storage.datasource.StorageDataSource.Factory]），无法通过 Compose Navigation
 * 路由参数传递，故采用跨页请求槽位模式。
 *
 * 改进点：
 * - 经 [com.nichx.niplayer.common.request.ScreenRequestStore] 类型安全存取
 * - 消费者 consume 取出后立即清空，避免跨会话残留
 * - [isAudio] 由生产者按文件扩展名预判，各入口据此直接分流到视频/音频播放页
 *
 * @param source 已就绪的播放源（Http / Local / DataSource）
 * @param title 标题（文件名），用于播放页顶栏与 MediaSession 元数据
 * @param startPositionMs 续播起始位置（ms），0 表示从头播放；由调用方从 PlayHistory 查询后填充
 * @param history 历史记录描述符；非空时 PlayerViewModel 会写入/更新 play_history 表，
 *   为 null 表示本次播放不记录历史（如预览）
 * @param isAudio 是否为音频文件（按文件扩展名预判）。true 时入口路由到
 *   AudioPlayerScreen（无 SurfaceView），false 路由到 PlayerScreen（视频）
 * @param initialAspectRatio 视频显示宽高比（width/height，已含旋转校正）。由文件浏览页
 *   在进入播放器前预读（优先本地缩略图缓存比例，回退 MediaMetadataRetriever），
 *   供"自动方向"模式在播放器首帧渲染前直接锁定横/竖屏，避免进入后再旋转。null 表示
 *   未预读成功，PlayerScreen 回退到等 media3 videoSize
 */
data class PlaybackRequest(
    val source: NxMediaSource,
    val title: String,
    val startPositionMs: Long = 0L,
    val history: HistoryDescriptor? = null,
    val isAudio: Boolean = false,
    val initialAspectRatio: Float? = null,
    /** 展示用歌手（CUE 分轨等）；为空时音频路径回退为标题。 */
    val artist: String? = null,
    /** CUE 分轨裁剪起点（毫秒）。 */
    val clipStartMs: Long = 0L,
    /** CUE 分轨裁剪终点（毫秒，相对原文件）；null 表示到文件结尾。 */
    val clipEndMs: Long? = null,
)

/**
 * 判断文件名/路径是否为音频文件（按扩展名）。
 *
 * BUG-1 修复：原 private AUDIO_EXTENSIONS 与 :feature:home 的 MediaFileTypes 不一致
 * （缺 `amr`，且曾误含 `m4s`）。改为委托到
 * [com.nichx.niplayer.common.media.MediaFileTypes.isAudioFile]，扩展名表统一管理。
 *
 * 各入口据此 [PlaybackRequest.isAudio] 决定路由到
 * [com.nichx.niplayer.feature.player.PlayerScreen]（视频）或
 * [com.nichx.niplayer.feature.player.AudioPlayerScreen]（音频）。
 */
fun isAudioFile(name: String): Boolean = MediaFileTypes.isAudioFile(name)

/**
 * 播放历史记录描述符。
 *
 * 携带写回 `play_history` 表所需的全部元数据。放在 :player:kernel 而非 :core:database，
 * 是为了让 [PlaybackRequest] 能在 :player:kernel 中引用它而不引入对 :core:database 的
 * 编译依赖——[mediaTypeValue] 使用 [com.nichx.niplayer.database.enums.MediaType.value]
 * 字符串（如 `"smb_server"`）而非枚举序数，避免枚举顺序变更导致历史数据错乱。
 *
 * PlayerViewModel 消费时通过 [com.nichx.niplayer.database.enums.MediaType.fromValue]
 * 还原为 [com.nichx.niplayer.database.enums.MediaType] 枚举。
 *
 * @param uniqueKey 去重键（unique_key 列），同 key + storageId 视为同一播放项
 * @param url 原始 URL（HTTP URL / 本地 file:// 或 content:// / 存储库内路径）
 * @param mediaTypeValue [com.nichx.niplayer.database.enums.MediaType.value] 字符串
 * @param storageId 关联存储库 ID（可空，本地/直链无存储库）
 * @param storagePath 存储库内相对路径（可空，仅 SMB/WebDAV/External 有值）
 * @param httpHeader HTTP 请求头 JSON（可空，WebDAV 认证等）
 * @param playlistId 来源歌单 ID（可空）。从歌单播放时记录，恢复播放时据此从歌单还原
 *   播放列表（而非后台列目录）。null 表示非歌单来源（文件夹连播）
 */
data class HistoryDescriptor(
    val uniqueKey: String,
    val url: String,
    val mediaTypeValue: String,
    val storageId: Int? = null,
    val storagePath: String? = null,
    val httpHeader: String? = null,
    val fileSize: Long = 0L,
    val playlistId: Int? = null,
)
