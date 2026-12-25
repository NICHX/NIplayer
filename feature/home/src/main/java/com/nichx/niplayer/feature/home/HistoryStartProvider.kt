package com.nichx.niplayer.feature.home

import com.nichx.niplayer.feature.home.library.storageFileComparator
import android.content.Context
import com.nichx.niplayer.common.media.MediaFileTypes
import com.nichx.niplayer.common.coroutine.AppCoroutineScope
import com.nichx.niplayer.common.request.ScreenRequestStore
import com.nichx.niplayer.common.request.put
import com.nichx.niplayer.datastore.FileBrowserSettings
import com.nichx.niplayer.datastore.PlayerSettings
import com.nichx.niplayer.database.dao.MediaLibraryDao
import com.nichx.niplayer.database.entity.PlayHistoryEntity
import com.nichx.niplayer.database.entity.resumeStartPositionMs
import com.nichx.niplayer.database.entity.QuickAccessEntity
import com.nichx.niplayer.database.enums.MediaType
import com.nichx.niplayer.player.kernel.HistoryDescriptor
import com.nichx.niplayer.player.kernel.MediaSourceBuilder
import com.nichx.niplayer.player.kernel.PlaybackRequest
import com.nichx.niplayer.player.kernel.PlaylistItem
import com.nichx.niplayer.player.kernel.PlaylistSnapshot
import com.nichx.niplayer.player.kernel.isAudioFile
import com.nichx.niplayer.storage.AbstractStorageFile
import com.nichx.niplayer.storage.Storage
import com.nichx.niplayer.storage.StorageFactory
import com.nichx.niplayer.thumbnail.ThumbnailManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 历史 / 快速访问启动链 Provider。
 *
 * 承载从 [PlayHistoryEntity] 恢复播放与从 [QuickAccessEntity] 快捷启动两条路径，
 * 复用「library → Storage → NxMediaSource → PlaybackRequest」链路。同目录自动连播列表
 * 在后台异步构造（[buildAndSetPlaylist]）。
 *
 * 与歌单启动链解耦，[PlayStarter] 按来源场景分发到本 Provider。
 */
@Singleton
class HistoryStartProvider @Inject constructor(
    private val storageFactory: StorageFactory,
    private val mediaLibraryDao: MediaLibraryDao,
    private val requestStore: ScreenRequestStore,
    private val appScope: AppCoroutineScope,
    private val thumbnailManager: ThumbnailManager,
    @ApplicationContext private val context: Context,
) {

    /**
     * 从播放历史恢复播放。
     *
     * @return [PlayStartResult.Success] 表示 PlaybackRequest 已写入请求槽位，ViewModel 应 emit 导航事件；
     *   [PlayStartResult.Error] 表示恢复失败，ViewModel 应 emit 错误提示
     */
    suspend fun startFromHistory(history: PlayHistoryEntity): PlayStartResult {
        val storageId = history.storageId
            ?: return PlayStartResult.Error(context.getString(R.string.play_error_history_no_storage))

        val library = withContext(Dispatchers.IO) { mediaLibraryDao.getById(storageId) }
            ?: return PlayStartResult.Error(context.getString(R.string.play_error_library_deleted))

        val storage = withContext(Dispatchers.IO) { storageFactory.createOrNull(library) }
            ?: return PlayStartResult.Error(
                context.getString(
                    R.string.play_error_unsupported_storage,
                    context.getString(library.mediaType.storageNameRes),
                )
            )

        if (!isStorageReachable(library.mediaType, storage)) {
            return PlayStartResult.Error(context.getString(R.string.play_error_storage_unreachable))
        }

        return try {
            // CUE 分轨历史：uniqueKey 形如 "{storageId}:{cuePath}#cue={trackNo}"，
            // 还原时重新读取 CUE 获取该轨的裁剪区间与演出者，并以真实音频文件为源。
            val cueInfo = if (history.uniqueKey.contains("#cue=")) {
                resolveCueHistoryInfo(storage, storageId, history.uniqueKey)
            } else null
            val audioPath = history.storagePath ?: history.url
            val audioName = if (cueInfo != null) {
                audioPath.substringAfterLast('/')
            } else {
                history.videoName
            }
            val file = MediaSourceBuilder.createVirtualFile(
                path = audioPath,
                name = audioName,
            )
            // W-N7 修复：传入 uniqueKey 作为 mediaId
            val source = MediaSourceBuilder.buildMediaSource(storage, file, mediaId = history.uniqueKey)

            val isAudio = cueInfo != null || isAudioFile(history.videoName) || isAudioFile(audioName)
            // 自动方向模式：视频 + 自动方向时预读视频显示宽高比，让首页续播/快速访问也能在
            // 进入播放器前锁定横/竖屏，避免"先横屏后旋转"（与文件浏览 playFile 一致）。
            val initialAspectRatio = if (!isAudio && PlayerSettings.orientationMode == 2) {
                PrePlayAspectReader.read(context, thumbnailManager, storage, storageId, file)
            } else null

            // BUG-22 修复：先写入请求槽位再 build playlist。
            // 原实现先 buildAndSetPlaylist（可能耗时 1-3 秒列 SMB 大目录）再写入请求，
            // 期间 UI 不导航到播放页，用户看到长时间转圈。改为先写入请求让 UI 立即导航，
            // playlist 在后台异步构造（失败不影响播放，仅丢失连播能力）。
            requestStore.put(
                PlaybackRequest(
                    source = source,
                    title = history.videoName,
                    startPositionMs = history.resumeStartPositionMs(
                        isAudio = isAudio,
                        rememberAudioProgress = PlayerSettings.rememberAudioProgress,
                        audioMinDurationMs = PlayerSettings.audioProgressMinDurationMs,
                    ),
                    history = HistoryDescriptor(
                        uniqueKey = history.uniqueKey,
                        url = if (cueInfo != null) audioPath else history.url,
                        mediaTypeValue = history.mediaType.value,
                        storageId = storageId,
                        storagePath = if (cueInfo != null) audioPath else history.storagePath,
                        httpHeader = history.httpHeader,
                        playlistId = history.playlistId,
                    ),
                    isAudio = isAudio,
                    initialAspectRatio = initialAspectRatio,
                    artist = cueInfo?.artist,
                    clipStartMs = cueInfo?.clipStartMs ?: 0L,
                    clipEndMs = cueInfo?.clipEndMs,
                )
            )

            // BUG-21+22：后台构造同目录播放列表，不阻塞返回。
            // BUG-21 修复：按 history.videoName 扩展名判断音/视频类型，相应过滤。
            // 原实现固定 isVideoFile 过滤，从历史恢复音频时 playlist 为空，连播按钮禁用。
            // playlist 在后台异步构造（不阻塞返回），大目录 SMB/WebDAV listFiles 可能耗时 1-3 秒。
            // buildAndSetPlaylist 内部写入播放列表槽位，player 开始播放时不依赖 playlist 立即可用
            // （失败不影响播放，仅丢失连播能力）。
            // O-13：使用注入的 AppCoroutineScope 替代游离 CoroutineScope(Dispatchers.IO)
            if (cueInfo == null) {
                appScope.launch {
                    buildAndSetPlaylist(storage, library, file, isAudio)
                }
            }

            PlayStartResult.Success
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            PlayStartResult.Error(e.message ?: context.getString(R.string.play_error_restore_failed))
        }
    }

    private data class CueHistoryInfo(
        val clipStartMs: Long,
        val clipEndMs: Long?,
        val artist: String?,
    )

    /** 从 CUE 分轨历史的 uniqueKey 还原该轨的裁剪区间与演出者。 */
    private suspend fun resolveCueHistoryInfo(
        storage: Storage,
        storageId: Int,
        uniqueKey: String,
    ): CueHistoryInfo? {
        val rest = uniqueKey.substringAfter("$storageId:", "")
        val trackNumber = rest.substringAfterLast("#cue=", "").toIntOrNull() ?: return null
        val cuePath = rest.substringBeforeLast("#cue=", "")
        if (cuePath.isBlank()) return null
        val cueFile = MediaSourceBuilder.createVirtualFile(cuePath, cuePath.substringAfterLast('/'))
        val bytes = withContext(Dispatchers.IO) {
            try {
                storage.readFileBytes(cueFile, 1024 * 1024)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        } ?: return null
        val text = runCatching {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                .decode(java.nio.ByteBuffer.wrap(bytes))
                .toString()
        }.getOrElse {
            String(bytes, charset("GB18030"))
        }
        val sheet = com.nichx.niplayer.player.kernel.audio.format.CueParser.parse(text)
        val track = sheet.tracks.firstOrNull { it.number == trackNumber } ?: return null
        return CueHistoryInfo(
            clipStartMs = track.startMs,
            clipEndMs = track.endMs,
            artist = track.performer ?: sheet.performer,
        )
    }

    /**
     * 构造同目录播放列表，支持连播。
     *
     * BUG-21 修复：按 [isAudio] 参数过滤音频或视频文件，与 [StorageFileViewModel.buildPlaylist]
     * 逻辑一致。原实现固定 isVideoFile 过滤，音频历史恢复后 playlist 为空。
     *
     * BUG-22 修复：本方法在 [ScreenRequestStore.put] 写入请求之后调用，失败不影响播放启动。
     *
     * @param isAudio true 过滤音频文件，false 过滤视频文件
     */
    private suspend fun buildAndSetPlaylist(
        storage: com.nichx.niplayer.storage.Storage,
        library: com.nichx.niplayer.database.entity.MediaLibraryEntity,
        currentFile: com.nichx.niplayer.storage.StorageFile,
        isAudio: Boolean,
    ) {
        try {
            val parentPath = currentFile.path.substringBeforeLast('/', missingDelimiterValue = "")
            val parentName = if (parentPath.isEmpty()) "" else parentPath.substringAfterLast('/')
            val parentDir = object : AbstractStorageFile(
                path = parentPath,
                name = parentName,
                isDirectory = true,
                length = 0L,
                lastModified = 0L,
            ) {}
            val files = withContext(Dispatchers.IO) { storage.listFiles(parentDir) }
            // BUG-21：按 isAudio 过滤对应类型文件
            val filter: (String) -> Boolean = if (isAudio) {
                { name -> MediaFileTypes.isAudioFile(name) }
            } else {
                { name -> MediaFileTypes.isVideoFile(name) }
            }
            // 排序修复：原实现未排序，SMB/WebDAV listFiles 返回服务端任意顺序，
            // 导致历史/快速访问恢复播放后，连播与播放列表面板顺序与文件浏览页不一致。
            // 改为与文件浏览页共用排序配置。
            val items = files
                .filter {
                    !it.isDirectory &&
                        filter(it.name) &&
                        !it.name.endsWith(".cue", ignoreCase = true)
                }
                .sortedWith(storageFileComparator(FileBrowserSettings.sortFlow.value))
                .map {
                    PlaylistItem(
                        libraryId = library.id,
                        filePath = it.path,
                        fileName = it.name,
                        mediaTypeValue = library.mediaType.value,
                        // BUG-26：携带文件大小
                        fileSize = it.length,
                    )
                }
            val startIndex = items.indexOfFirst { it.filePath == currentFile.path }
            if (startIndex >= 0) {
                requestStore.put(PlaylistSnapshot(items, startIndex))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // 播放列表构造失败不中断播放流程
        }
    }

    /**
     * 从快速访问书签播放文件（非文件夹）。
     *
     * 与 [startFromHistory] 共用「library → Storage → NxMediaSource → PlaybackRequest」链路，
     * 但数据源为 [QuickAccessEntity]（无续播位置，startPositionMs=0）。[HistoryDescriptor]
     * 的 uniqueKey 采用 `"${libraryId}:${storagePath}"`，与 [StorageFileViewModel.playFile]
     * 一致，使快速访问播放写入同一历史项，后续可在最近播放中续播。
     *
     * 文件夹书签不应调用本方法（由 [QuickAccessViewModel] 直接 emit 导航到文件浏览页）。
     */
    suspend fun startFromQuickAccess(item: QuickAccessEntity): PlayStartResult {
        if (item.isDirectory) return PlayStartResult.Error(context.getString(R.string.play_error_folder_bookmark))

        val library = withContext(Dispatchers.IO) { mediaLibraryDao.getById(item.libraryId) }
            ?: return PlayStartResult.Error(context.getString(R.string.play_error_library_deleted))

        val storage = withContext(Dispatchers.IO) { storageFactory.createOrNull(library) }
            ?: return PlayStartResult.Error(
                context.getString(
                    R.string.play_error_unsupported_storage,
                    context.getString(library.mediaType.storageNameRes),
                )
            )

        if (!isStorageReachable(library.mediaType, storage)) {
            return PlayStartResult.Error(context.getString(R.string.play_error_storage_unreachable))
        }

        return try {
            val file = MediaSourceBuilder.createVirtualFile(
                path = item.storagePath,
                name = item.name,
            )
            val uniqueKey = "${item.libraryId}:${item.storagePath}"
            // W-N7 修复：传入 uniqueKey 作为 mediaId
            val source = MediaSourceBuilder.buildMediaSource(storage, file, mediaId = uniqueKey)
            val isAudio = isAudioFile(item.name)
            // 自动方向模式：视频 + 自动方向时预读视频显示宽高比，进入播放器前锁定方向。
            val initialAspectRatio = if (!isAudio && PlayerSettings.orientationMode == 2) {
                PrePlayAspectReader.read(context, thumbnailManager, storage, item.libraryId, file)
            } else null
            requestStore.put(
                PlaybackRequest(
                    source = source,
                    title = item.name,
                    startPositionMs = 0L,
                    history = HistoryDescriptor(
                        uniqueKey = uniqueKey,
                        url = item.storagePath,
                        mediaTypeValue = library.mediaType.value,
                        storageId = item.libraryId,
                        storagePath = item.storagePath,
                    ),
                    isAudio = isAudio,
                    initialAspectRatio = initialAspectRatio,
                )
            )
            PlayStartResult.Success
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            PlayStartResult.Error(e.message ?: context.getString(R.string.play_error_open_failed))
        }
    }

    /**
     * 存储源级可达性校验：本地存储始终可达；远程存储（SMB/WebDAV/SAF）执行
     * [Storage.testConnection] 探测连接，失败或抛异常视为不可达。
     *
     * 该检查以「存储源」为粒度（同源内文件共享，单次探测），而非逐文件检测，
     * 避免进入播放器后才发现源不可达而陷入长时间无效加载。
     */
    private suspend fun isStorageReachable(mediaType: MediaType, storage: Storage): Boolean {
        if (mediaType == MediaType.LOCAL_STORAGE) return true
        return withContext(Dispatchers.IO) {
            try {
                storage.testConnection()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
        }
    }
}
