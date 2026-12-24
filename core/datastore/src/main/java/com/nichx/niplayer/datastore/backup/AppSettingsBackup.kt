package com.nichx.niplayer.datastore.backup

import com.nichx.niplayer.common.backup.BackupItem
import com.nichx.niplayer.common.backup.RestoreContext
import com.nichx.niplayer.datastore.AudioPlayerStyle
import com.nichx.niplayer.datastore.AudioSettings
import com.nichx.niplayer.datastore.DownloadSettings
import com.nichx.niplayer.datastore.FileBrowserSettings
import com.nichx.niplayer.datastore.GlassSettings
import com.nichx.niplayer.datastore.LanguageSettings
import com.nichx.niplayer.datastore.PlayHistorySyncSettings
import com.nichx.niplayer.datastore.PlayerControlLayout
import com.nichx.niplayer.datastore.PlayerSettings
import com.nichx.niplayer.datastore.SubtitleSettings
import com.nichx.niplayer.datastore.ThemeSettings
import com.nichx.niplayer.datastore.ThumbnailFramePosition
import com.nichx.niplayer.datastore.ThumbnailGenerationMode
import com.nichx.niplayer.datastore.ThumbnailSettings
import com.nichx.niplayer.datastore.VideoExtensionSettings
import com.nichx.niplayer.datastore.WebDavSettings
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import javax.inject.Inject

/**
 * 应用设置备份项（v2 格式）。
 *
 * 统一处理所有 MMKV 用户偏好设置的备份/恢复，替代旧版 BackupManager 中
 * `AppSettingsData` 的导出/恢复逻辑。
 *
 * **A1 架构修复（2026-09-21）**：本类原先位于 :core:database，使 Room 模块不得不依赖
 * :core:datastore（仅为导出 MMKV 设置）。备份 SPI 下移到 :core:common 后，本类随设置层
 * 迁入 :core:datastore 并自行 @IntoSet 注册，:core:database 的该依赖随之删除。
 * 备份 key 与全部 JSON 字段名**保持不变**，磁盘格式与旧版完全兼容。
 *
 * v2 变更：原顶层字段 `lrcApiUrl` / `lrcApiAuth` / `assrtToken` 并入 appSettings，
 * 不再作为 BackupData 顶层字段。v1 → v2 兼容由 BackupManager 处理。
 *
 * 2026-09-22 变更：配色方案由 `themeScheme`（ordinal，Int）改为 `themeSchemeKey`（稳定 key，String）。
 * 旧字段仅为导入老备份保留，新导出不再写入 —— 其余 JSON 字段名不变，故**不提升备份版本号**。
 *
 * 序列化采用 Moshi 原生 [JsonAdapter.toJsonValue] / [JsonAdapter.fromJsonValue] 模式
 * （基于 [Any] 松散对象），不依赖 JsonElement DOM（Moshi 1.15.2 不提供该 API）。
 *
 * 恢复语义：MMKV 设置均为"有就覆盖，没有就保留"，恢复模式对本项无影响。
 * 涉及存储源自增 id 的设置（缩略图按库配置、播放历史同步服务器）通过
 * [RestoreContext] 的 id 映射换成本机 id，映射缺失时跳过并记录告警。
 */
class AppSettingsBackup @Inject constructor() : BackupItem {

    override val key: String = "appSettings"

    private val adapter by lazy {
        Moshi.Builder().build().adapter(AppSettingsData::class.java)
    }

    override suspend fun snapshot(): Any? {
        val data = AppSettingsData(
            // 主题
            themeMode = ThemeSettings.themeMode.value,
            themeSchemeKey = ThemeSettings.themeSchemeKey,
            // 播放器（lastSpeedIndex 等运行时状态不备份）
            playerLongPressSpeed = PlayerSettings.longPressSpeed,
            playerAutoDetectBlackBars = PlayerSettings.autoDetectBlackBars,
            playerScaleModeIndex = PlayerSettings.scaleModeIndex,
            playerPitchPreservation = PlayerSettings.pitchPreservationEnabled,
            playerLongPressTimeoutMs = PlayerSettings.longPressTimeoutMs,
            playerSeekSensitivity = PlayerSettings.seekSensitivity,
            playerDoubleTapStepSeconds = PlayerSettings.doubleTapStepSeconds,
            playerOrientationMode = PlayerSettings.orientationMode,
            playerAudioPlayModeIndex = PlayerSettings.audioPlayModeIndex,
            playerAudioSpeedIndex = PlayerSettings.audioSpeedIndex,
            playerAudioPlayerStyle = PlayerSettings.audioPlayerStyle.name,
            playerRememberAudioProgress = PlayerSettings.rememberAudioProgress,
            playerAudioProgressMinMinutes = PlayerSettings.audioProgressMinDurationMinutes,
            playerControlLayouts = PlayerControlLayout.snapshotAll().ifEmpty { null },
            // 字幕
            subtitleAutoLoadSameName = SubtitleSettings.autoLoadSameNameSubtitle,
            subtitlePriority = SubtitleSettings.subtitlePriority,
            subtitleTextSizeFraction = SubtitleSettings.textSizeFraction,
            subtitleApplyEmbeddedStyles = SubtitleSettings.applyEmbeddedStyles,
            subtitleFontFamilyKey = SubtitleSettings.fontFamilyKey,
            subtitleFontWeight = SubtitleSettings.fontWeightKey,
            subtitleFontColor = SubtitleSettings.fontColor,
            subtitleOutlineWidth = SubtitleSettings.outlineWidth,
            subtitleOutlineColor = SubtitleSettings.outlineColor,
            subtitleBottomPaddingDp = SubtitleSettings.bottomPaddingDp,
            // 均衡器（10 段：band 索引 -> 增益 mB；旧版 5 段字段仅用于导入兼容）
            audioEqualizerEnabled = AudioSettings.equalizerEnabled,
            audioEqualizerPresetIndex = AudioSettings.equalizerPresetIndex,
            audioEqualizerBandLevelsV2 = AudioSettings.snapshotBandLevels().ifEmpty { null },
            audioEqualizerPreampMb = AudioSettings.equalizerPreampMb,
            audioEqualizerBalance = AudioSettings.balance,
            audioEqualizerMono = AudioSettings.mono,
            // 缩略图
            thumbnailGenerate = ThumbnailSettings.generateThumbnail,
            thumbnailGenerateVideo = ThumbnailSettings.generateForVideo,
            thumbnailGenerateImage = ThumbnailSettings.generateForImage,
            thumbnailGenerateAudio = ThumbnailSettings.generateForAudio,
            thumbnailSaveInSameDir = ThumbnailSettings.saveInSameDir,
            thumbnailUpdateOnExit = ThumbnailSettings.updateOnExit,
            thumbnailFramePositionKey = ThumbnailSettings.framePosition.key,
            thumbnailGenerationModeKey = ThumbnailSettings.generationMode.key,
            thumbnailLibraryModes = ThumbnailSettings.snapshotAllLibraryModes().ifEmpty { null },
            thumbnailLibraryWriteBacks = ThumbnailSettings.snapshotAllLibraryWriteBacks().ifEmpty { null },
            // 文件浏览
            fileSortBy = FileBrowserSettings.sortBy.value,
            fileSortAscending = FileBrowserSettings.sortAscending,
            fileShowOnlyMedia = FileBrowserSettings.showOnlyMediaFiles,
            fileShowHiddenFiles = FileBrowserSettings.showHiddenFiles,
            fileShowFileTypeBadge = FileBrowserSettings.showFileTypeBadge,
            fileShowFileSizeBadge = FileBrowserSettings.showFileSizeBadge,
            fileHideThumbFolder = FileBrowserSettings.hideThumbFolder,
            fileViewMode = FileBrowserSettings.viewMode.value,
            fileMediaFilter = FileBrowserSettings.mediaFilter.value,
            // 玻璃不透明度
            glassOpacity = GlassSettings.opacity,
            glassPanelOpacity = GlassSettings.panelOpacity,
            // 应用语言
            languageMode = LanguageSettings.languageMode.value,
            // 视频扩展名白名单
            videoExtensions = VideoExtensionSettings.supportText,
            // 下载目录（绝对路径，随备份导出便于恢复）
            downloadDirPath = DownloadSettings.downloadDirPath.ifBlank { null },
            downloadDirName = DownloadSettings.downloadDirName.ifBlank { null },
            downloadLrcWithAudio = DownloadSettings.downloadLrcWithAudio,
            // 播放历史云同步（deviceId 不备份：跨设备恢复后重新生成，避免设备冲突）
            historySyncEnabled = PlayHistorySyncSettings.enabled,
            historySyncAutoSync = PlayHistorySyncSettings.autoSync,
            historySyncLibraryId = WebDavSettings.libraryId.takeIf { it >= 0 },
            // Assrt 字幕 token（v2 并入 appSettings，不再顶层字段）
            assrtToken = SubtitleSettings.assrtToken.ifBlank { null },
        )
        return adapter.toJsonValue(data)
    }

    override fun validate(data: Any?) {
        if (data != null) adapter.fromJsonValue(data)
    }

    override suspend fun restore(data: Any?, ctx: RestoreContext) {
        // mode 对 MMKV 设置无影响：设置都是"有就覆盖，没有就保留"
        if (data == null) return
        val s: AppSettingsData = adapter.fromJsonValue(data) ?: return

        // 主题
        s.themeMode?.let { ThemeSettings.restoreMode(it) }
        // 新格式存稳定 key；旧备份（本改动之前导出）里 themeScheme 是 ordinal，走换算路径
        s.themeSchemeKey?.let { ThemeSettings.restoreScheme(it) }
            ?: s.themeScheme?.let { ThemeSettings.restoreLegacyScheme(it) }
        // 播放器
        s.playerLongPressSpeed?.let { PlayerSettings.longPressSpeed = it }
        s.playerAutoDetectBlackBars?.let { PlayerSettings.autoDetectBlackBars = it }
        s.playerScaleModeIndex?.let { PlayerSettings.scaleModeIndex = it }
        s.playerPitchPreservation?.let { PlayerSettings.pitchPreservationEnabled = it }
        s.playerLongPressTimeoutMs?.let { PlayerSettings.longPressTimeoutMs = it }
        s.playerSeekSensitivity?.let { PlayerSettings.seekSensitivity = it }
        s.playerDoubleTapStepSeconds?.let { PlayerSettings.doubleTapStepSeconds = it }
        s.playerOrientationMode?.let { PlayerSettings.orientationMode = it }
        s.playerAudioPlayModeIndex?.let { PlayerSettings.audioPlayModeIndex = it }
        s.playerAudioSpeedIndex?.let { PlayerSettings.audioSpeedIndex = it }
        s.playerAudioPlayerStyle?.let { saved ->
            runCatching { PlayerSettings.audioPlayerStyle = AudioPlayerStyle.valueOf(saved) }
        }
        s.playerRememberAudioProgress?.let { PlayerSettings.rememberAudioProgress = it }
        s.playerAudioProgressMinMinutes?.let { PlayerSettings.audioProgressMinDurationMinutes = it }
        s.playerControlLayouts?.let { PlayerControlLayout.restoreAll(it) }
        // 字幕
        s.subtitleAutoLoadSameName?.let { SubtitleSettings.autoLoadSameNameSubtitle = it }
        s.subtitlePriority?.let { SubtitleSettings.subtitlePriority = it }
        s.subtitleTextSizeFraction?.let { SubtitleSettings.textSizeFraction = it }
        s.subtitleApplyEmbeddedStyles?.let { SubtitleSettings.applyEmbeddedStyles = it }
        s.subtitleFontFamilyKey?.let { SubtitleSettings.fontFamilyKey = it }
        s.subtitleFontWeight?.let { SubtitleSettings.fontWeightKey = it }
        s.subtitleFontColor?.let { SubtitleSettings.fontColor = it }
        s.subtitleOutlineWidth?.let { SubtitleSettings.outlineWidth = it }
        s.subtitleOutlineColor?.let { SubtitleSettings.outlineColor = it }
        s.subtitleBottomPaddingDp?.let { SubtitleSettings.bottomPaddingDp = it }
        // 均衡器：先恢复频段增益（restoreBandLevels 不改预设索引），再恢复预设索引原始值
        val newBands = s.audioEqualizerBandLevelsV2
        if (newBands != null) {
            AudioSettings.restoreBandLevels(newBands)
        } else {
            // 旧版 5 段备份：60Hz / 230Hz / 910Hz / 3.6k / 14k 映射到新 10 段近似频率档位
            s.audioEqualizerBandLevels?.forEach { (oldBand, level) ->
                val newBand = LEGACY_EQ_BAND_MAP.getOrNull(oldBand)
                if (newBand != null) {
                    AudioSettings.restoreBandLevels(mapOf(newBand to level))
                }
            }
        }
        s.audioEqualizerPresetIndex?.let { AudioSettings.equalizerPresetIndex = it }
        s.audioEqualizerEnabled?.let { AudioSettings.equalizerEnabled = it }
        s.audioEqualizerPreampMb?.let { AudioSettings.equalizerPreampMb = it }
        s.audioEqualizerBalance?.let { AudioSettings.balance = it }
        s.audioEqualizerMono?.let { AudioSettings.mono = it }
        // 缩略图
        s.thumbnailGenerate?.let { ThumbnailSettings.generateThumbnail = it }
        s.thumbnailGenerateVideo?.let { ThumbnailSettings.generateForVideo = it }
        s.thumbnailGenerateImage?.let { ThumbnailSettings.generateForImage = it }
        s.thumbnailGenerateAudio?.let { ThumbnailSettings.generateForAudio = it }
        s.thumbnailSaveInSameDir?.let { ThumbnailSettings.saveInSameDir = it }
        s.thumbnailUpdateOnExit?.let { ThumbnailSettings.updateOnExit = it }
        s.thumbnailFramePositionKey?.let { ThumbnailSettings.framePosition = ThumbnailFramePosition.fromKey(it) }
        s.thumbnailGenerationModeKey?.let { key ->
            ThumbnailSettings.generationMode = ThumbnailGenerationMode.fromKey(key)
        }
        s.thumbnailLibraryModes?.forEach { (backupLibraryId, key) ->
            val localId = ctx.mapLibraryId(backupLibraryId)
            if (localId == null) {
                ctx.warn("缩略图设置：存储源 #$backupLibraryId 不在备份中，已跳过")
            } else {
                ThumbnailSettings.setLibraryGenerationMode(localId, ThumbnailGenerationMode.fromKey(key))
            }
        }
        s.thumbnailLibraryWriteBacks?.forEach { (backupLibraryId, enabled) ->
            val localId = ctx.mapLibraryId(backupLibraryId)
            if (localId == null) {
                ctx.warn("缩略图回写设置：存储源 #$backupLibraryId 不在备份中，已跳过")
            } else {
                ThumbnailSettings.setLibraryWriteBack(localId, enabled)
            }
        }
        // 文件浏览
        s.fileSortBy?.let { FileBrowserSettings.setSortBy(FileBrowserSettings.SortBy.fromValue(it)) }
        s.fileSortAscending?.let { FileBrowserSettings.setSortAscending(it) }
        s.fileShowOnlyMedia?.let { FileBrowserSettings.showOnlyMediaFiles = it }
        s.fileShowHiddenFiles?.let { FileBrowserSettings.showHiddenFiles = it }
        s.fileShowFileTypeBadge?.let { FileBrowserSettings.showFileTypeBadge = it }
        s.fileShowFileSizeBadge?.let { FileBrowserSettings.showFileSizeBadge = it }
        s.fileHideThumbFolder?.let { FileBrowserSettings.hideThumbFolder = it }
        s.fileViewMode?.let { FileBrowserSettings.viewMode = FileBrowserSettings.ViewMode.fromValue(it) }
        s.fileMediaFilter?.let { FileBrowserSettings.mediaFilter = FileBrowserSettings.MediaFilter.fromValue(it) }
        // 玻璃不透明度
        s.glassOpacity?.let { GlassSettings.opacity = it }
        s.glassPanelOpacity?.let { GlassSettings.panelOpacity = it }
        // 应用语言
        s.languageMode?.let { LanguageSettings.setLanguageMode(LanguageSettings.Mode.fromValue(it)) }
        // 视频扩展名
        s.videoExtensions?.let { VideoExtensionSettings.supportText = it }
        // 下载目录
        s.downloadDirPath?.let { DownloadSettings.downloadDirPath = it }
        s.downloadDirName?.let { DownloadSettings.downloadDirName = it }
        s.downloadLrcWithAudio?.let { DownloadSettings.downloadLrcWithAudio = it }
        // 播放历史云同步：恢复开关与所选服务器。
        // deviceId 不随备份恢复也不重置：设备标识是本机的，新设备本身就还没有标识；
        // 在旧设备上重置只会破坏云备份文件名前缀与增量同步游标。
        s.historySyncEnabled?.let { PlayHistorySyncSettings.enabled = it }
        s.historySyncAutoSync?.let { PlayHistorySyncSettings.autoSync = it }
        s.historySyncLibraryId?.let { backupLibraryId ->
            val localId = ctx.mapLibraryId(backupLibraryId)
            if (localId == null) {
                ctx.warn("播放历史同步：服务器 #$backupLibraryId 不在备份中，已保留本机选择")
            } else {
                WebDavSettings.setLibraryId(localId)
            }
        }
        // Assrt 字幕 token（仅非空时覆盖）
        s.assrtToken?.let { if (it.isNotBlank()) SubtitleSettings.assrtToken = it }
    }

    override fun describe(data: Any?): String? {
        if (data == null) return null
        return "应用设置: 已恢复"
    }
}

/**
 * 应用设置快照（除数据库外的 MMKV 用户偏好，供备份导出/恢复）。
 *
 * 字段可空：null 表示该设置项在备份中缺失（旧版备份），恢复时跳过该项，避免误覆盖。
 */
/** 旧版 5 段均衡器（60/230/910/3.6k/14k Hz）到新版 10 段（31..16k Hz）的近似档位映射。 */
private val LEGACY_EQ_BAND_MAP = listOf(1, 3, 5, 7, 9)

@JsonClass(generateAdapter = true)
data class AppSettingsData(
    // 主题
    val themeMode: Int? = null,
    /** 配色方案稳定 key（2026-09-22 起）。 */
    val themeSchemeKey: String? = null,
    /**
     * 旧版备份里的配色方案 ordinal，**只用于导入老备份时换算**，新导出不再写入。
     *
     * 不写回该字段是刻意的：新枚举只有 12 套，其序号被老版本按 18 套解读会指向**另一套配色**，
     * 宁可让老版本跳过主题恢复，也不要写一个含义不同的值。
     */
    val themeScheme: Int? = null,
    // 播放器（lastSpeedIndex 等运行时状态不备份）
    val playerLongPressSpeed: Float? = null,
    val playerAutoDetectBlackBars: Boolean? = null,
    val playerScaleModeIndex: Int? = null,
    val playerPitchPreservation: Boolean? = null,
    val playerLongPressTimeoutMs: Int? = null,
    val playerSeekSensitivity: Float? = null,
    val playerDoubleTapStepSeconds: Int? = null,
    val playerOrientationMode: Int? = null,
    val playerAudioPlayModeIndex: Int? = null,
    val playerAudioSpeedIndex: Int? = null,
    // 音频播放器外观样式（AudioPlayerStyle 名称：VINYL / GLASS / APPLE_MUSIC）
    val playerAudioPlayerStyle: String? = null,
    // 音频进度记忆：开关 + 门槛（分钟）
    val playerRememberAudioProgress: Boolean? = null,
    val playerAudioProgressMinMinutes: Int? = null,
    // 播放器控制功能自定义布局（"ORIENTATION_id" -> "surface|visible|order"）
    val playerControlLayouts: Map<String, String>? = null,
    // 字幕
    val subtitleAutoLoadSameName: Boolean? = null,
    val subtitlePriority: String? = null,
    val subtitleTextSizeFraction: Float? = null,
    val subtitleApplyEmbeddedStyles: Boolean? = null,
    val subtitleFontFamilyKey: String? = null,
    val subtitleFontWeight: String? = null,
    val subtitleFontColor: Int? = null,
    val subtitleOutlineWidth: Float? = null,
    val subtitleOutlineColor: Int? = null,
    val subtitleBottomPaddingDp: Int? = null,
    // 均衡器（band 索引 -> 增益 mB）
    val audioEqualizerEnabled: Boolean? = null,
    val audioEqualizerPresetIndex: Int? = null,
    /** 旧版 5 段均衡器增益（仅导入兼容使用，新导出写 [audioEqualizerBandLevelsV2]）。 */
    val audioEqualizerBandLevels: Map<Int, Int>? = null,
    /** 新版 10 段均衡器增益（band 索引 -> mB）。 */
    val audioEqualizerBandLevelsV2: Map<Int, Int>? = null,
    val audioEqualizerPreampMb: Int? = null,
    val audioEqualizerBalance: Float? = null,
    val audioEqualizerMono: Boolean? = null,
    // 缩略图
    val thumbnailGenerate: Boolean? = null,
    val thumbnailGenerateVideo: Boolean? = null,
    val thumbnailGenerateImage: Boolean? = null,
    val thumbnailGenerateAudio: Boolean? = null,
    val thumbnailSaveInSameDir: Boolean? = null,
    val thumbnailUpdateOnExit: Boolean? = null,
    val thumbnailFramePositionKey: String? = null,
    val thumbnailGenerationModeKey: String? = null,
    val thumbnailLibraryModes: Map<Int, String>? = null,
    val thumbnailLibraryWriteBacks: Map<Int, Boolean>? = null,
    // 文件浏览
    val fileSortBy: Int? = null,
    val fileSortAscending: Boolean? = null,
    val fileShowOnlyMedia: Boolean? = null,
    val fileShowHiddenFiles: Boolean? = null,
    val fileShowFileTypeBadge: Boolean? = null,
    val fileShowFileSizeBadge: Boolean? = null,
    val fileHideThumbFolder: Boolean? = null,
    val fileViewMode: Int? = null,
    val fileMediaFilter: Int? = null,
    // 玻璃不透明度
    val glassOpacity: Float? = null,
    val glassPanelOpacity: Float? = null,
    // 应用语言
    val languageMode: Int? = null,
    // 视频扩展名白名单
    val videoExtensions: String? = null,
    // 下载目录（绝对路径，随备份导出便于恢复跨设备设定）
    val downloadDirPath: String? = null,
    val downloadDirName: String? = null,
    val downloadLrcWithAudio: Boolean? = null,
    // 播放历史云同步（deviceId 不备份：跨设备恢复后重新生成，避免设备冲突）
    val historySyncEnabled: Boolean? = null,
    val historySyncAutoSync: Boolean? = null,
    val historySyncLibraryId: Int? = null,
    // 已下线的在线歌词/音乐 API 配置：仅保留字段以兼容旧备份解析，不再写入与恢复
    val lrcApiUrl: String? = null,
    val lrcApiAuth: String? = null,
    // Assrt 字幕搜索 API token（SubtitleSettings.assrtToken）— v2 从 BackupData 顶层并入
    val assrtToken: String? = null,
)
