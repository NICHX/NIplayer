package com.nichx.niplayer.feature.home.settings

import com.nichx.niplayer.feature.home.R
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudQueue
import androidx.compose.material.icons.filled.FilterAlt
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOff
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Label
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.Wallpaper
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nichx.niplayer.database.enums.MediaType
import com.nichx.niplayer.datastore.FileBrowserSettings
import com.nichx.niplayer.datastore.ThumbnailFramePosition
import com.nichx.niplayer.datastore.ThumbnailGenerationMode
import com.nichx.niplayer.datastore.ThumbnailSettings
import com.nichx.niplayer.designsystem.components.NiDialogItem
import com.nichx.niplayer.designsystem.components.NiDialogItemRow
import com.nichx.niplayer.designsystem.components.NiInfoDialog
import com.nichx.niplayer.designsystem.components.NiListItemDialog

/**
 * 媒体库设置页：收纳与“播放器”语义无关的媒体库/文件浏览设置。
 *
 * 从旧 [VideoPlayerSettingsScreen] 中剥离，包含三组：
 * - **缩略图**：全局缩略图生成总开关、媒体类型（视频/图片/音频）、回写与更新策略、
 *   生成时机、取帧位置
 * - **存储源缩略图**：按存储源独立覆盖全局生成时机（跟随全局/全部生成/仅播放后生成/关闭）
 * - **文件浏览**：仅显示媒体文件、显示隐藏文件/文件夹
 *
 * @param onBack 返回回调
 */
@Composable
fun MediaLibrarySettingsScreen(
    onBack: () -> Unit = {},
    viewModel: MediaLibrarySettingsViewModel = hiltViewModel(),
) {
    var generateThumbnail by remember { mutableStateOf(ThumbnailSettings.generateThumbnail) }
    var generateForVideo by remember { mutableStateOf(ThumbnailSettings.generateForVideo) }
    var generateForImage by remember { mutableStateOf(ThumbnailSettings.generateForImage) }
    var generateForAudio by remember { mutableStateOf(ThumbnailSettings.generateForAudio) }
    var saveInSameDir by remember { mutableStateOf(ThumbnailSettings.saveInSameDir) }
    var updateOnExit by remember { mutableStateOf(ThumbnailSettings.updateOnExit) }
    var framePosition by remember { mutableStateOf(ThumbnailSettings.framePosition) }
    var generationMode by remember { mutableStateOf(ThumbnailSettings.generationMode) }
    var showOnlyMediaFiles by remember { mutableStateOf(FileBrowserSettings.showOnlyMediaFiles) }
    var showHiddenFiles by remember { mutableStateOf(FileBrowserSettings.showHiddenFiles) }
    var hideThumbFolder by remember { mutableStateOf(FileBrowserSettings.hideThumbFolder) }
    var hideNoMediaFolders by remember { mutableStateOf(FileBrowserSettings.hideNoMediaFolders) }
    var showFileTypeBadge by remember { mutableStateOf(FileBrowserSettings.showFileTypeBadge) }
    var showFileSizeBadge by remember { mutableStateOf(FileBrowserSettings.showFileSizeBadge) }
    var showFramePositionDialog by remember { mutableStateOf(false) }
    var showStorageHelpDialog by remember { mutableStateOf(false) }
    var showGenerationModeDialog by remember { mutableStateOf(false) }
    var configDialogLibId by remember { mutableStateOf<Int?>(null) }

    SettingsPage(
        title = stringResource(R.string.media_library_settings_title),
        onBack = onBack,
    ) {
        SettingsGroupSection(
            title = stringResource(R.string.player_thumbnail_title),
        ) {
            SettingSwitchRow(
                icon = Icons.Filled.Wallpaper,
                label = stringResource(R.string.player_thumbnail_enable),
                description = stringResource(R.string.player_thumbnail_enable_desc),
                checked = generateThumbnail,
                onCheckedChange = {
                    generateThumbnail = it
                    ThumbnailSettings.generateThumbnail = it
                },
            )
            if (generateThumbnail) {
                SettingsRowDivider()
                SettingSwitchRow(
                    icon = Icons.Filled.Movie,
                    label = stringResource(R.string.player_thumbnail_video),
                    description = stringResource(R.string.player_thumbnail_video_desc),
                    checked = generateForVideo,
                    onCheckedChange = {
                        generateForVideo = it
                        ThumbnailSettings.generateForVideo = it
                    },
                )
                SettingsRowDivider()
                SettingSwitchRow(
                    icon = Icons.Filled.Image,
                    label = stringResource(R.string.player_thumbnail_image),
                    description = stringResource(R.string.player_thumbnail_image_desc),
                    checked = generateForImage,
                    onCheckedChange = {
                        generateForImage = it
                        ThumbnailSettings.generateForImage = it
                    },
                )
                SettingsRowDivider()
                SettingSwitchRow(
                    icon = Icons.Filled.MusicNote,
                    label = stringResource(R.string.player_thumbnail_audio),
                    description = stringResource(R.string.player_thumbnail_audio_desc),
                    checked = generateForAudio,
                    onCheckedChange = {
                        generateForAudio = it
                        ThumbnailSettings.generateForAudio = it
                    },
                )
                SettingsRowDivider()
                SettingSwitchRow(
                    icon = Icons.Filled.SaveAlt,
                    label = stringResource(R.string.player_thumbnail_upload),
                    description = stringResource(R.string.player_thumbnail_upload_desc),
                    checked = saveInSameDir,
                    onCheckedChange = {
                        saveInSameDir = it
                        ThumbnailSettings.saveInSameDir = it
                    },
                )
                SettingsRowDivider()
                SettingSwitchRow(
                    icon = Icons.Filled.Sync,
                    label = stringResource(R.string.player_thumbnail_update_on_exit),
                    description = stringResource(R.string.player_thumbnail_update_on_exit_desc),
                    checked = updateOnExit,
                    onCheckedChange = {
                        updateOnExit = it
                        ThumbnailSettings.updateOnExit = it
                    },
                )
                SettingsRowDivider()
                SettingClickRow(
                    icon = Icons.Filled.Schedule,
                    label = stringResource(R.string.player_thumbnail_timing),
                    value = stringResource(generationMode.labelRes),
                    onClick = { showGenerationModeDialog = true },
                )
                SettingsRowDivider()
                SettingClickRow(
                    icon = Icons.Filled.Tune,
                    label = stringResource(R.string.player_thumbnail_frame),
                    value = stringResource(framePosition.labelRes),
                    onClick = { showFramePositionDialog = true },
                )
            }
        }

        SettingsGroupSection(
            title = stringResource(R.string.player_storage_thumbnail_title),
            action = {
                IconButton(onClick = { showStorageHelpDialog = true }) {
                    Icon(
                        imageVector = Icons.Filled.Info,
                        contentDescription = stringResource(R.string.lrcapi_help),
                        tint = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.size(18.dp),
                    )
                }
            },
        ) {
            val libraries by viewModel.libraries.collectAsStateWithLifecycle()
            val displayLibraries = remember(libraries) {
                libraries.filter { lib ->
                    // 仅远程存储需要按源配置：回写/生成时机针对服务器过度读取（封控）设计，
                    // 本地与 SAF 无服务器可回写，且无读取风险，自动生成本地缩略图即可
                    lib.mediaType == MediaType.SMB_SERVER || lib.mediaType == MediaType.WEBDAV_SERVER
                }
            }
            if (displayLibraries.isEmpty()) {
                SettingInfoRow(
                    icon = Icons.Filled.CloudQueue,
                    label = stringResource(R.string.player_storage_remote_empty),
                    value = stringResource(R.string.player_storage_remote_empty_value),
                )
            } else {
                displayLibraries.forEachIndexed { index, lib ->
                    val typeLabel = when (lib.mediaType) {
                        MediaType.SMB_SERVER -> "SMB"
                        MediaType.WEBDAV_SERVER -> "WebDAV"
                        MediaType.LOCAL_STORAGE -> stringResource(R.string.storage_type_local)
                        MediaType.EXTERNAL_STORAGE -> "SAF"
                        MediaType.OTHER_STORAGE, MediaType.QUICK_ACCESS -> ""
                    }
                    val libMode = ThumbnailSettings.getLibraryGenerationMode(lib.id)
                    val libWriteBack = ThumbnailSettings.getLibraryWriteBack(lib.id)
                    val summary = buildString {
                        append(libMode?.let { stringResource(it.labelRes) }
                            ?: stringResource(R.string.thumbnail_default))
                        when (libWriteBack) {
                            true -> append(stringResource(R.string.thumbnail_wb_on))
                            false -> append(stringResource(R.string.thumbnail_wb_off))
                            null -> {}
                        }
                    }
                    SettingClickRow(
                        icon = Icons.Filled.Storage,
                        label = lib.displayName,
                        value = summary,
                        description = typeLabel,
                        onClick = { configDialogLibId = lib.id },
                    )
                    if (index < displayLibraries.size - 1) {
                        SettingsRowDivider()
                    }
                }
            }
        }

        SettingsGroupSection(
            title = stringResource(R.string.player_browser_title),
        ) {
            SettingSwitchRow(
                icon = Icons.Filled.FilterAlt,
                label = stringResource(R.string.player_media_only),
                description = stringResource(R.string.player_media_only_desc),
                checked = showOnlyMediaFiles,
                onCheckedChange = {
                    showOnlyMediaFiles = it
                    FileBrowserSettings.showOnlyMediaFiles = it
                },
            )
            SettingsRowDivider()
            SettingSwitchRow(
                icon = Icons.Filled.Visibility,
                label = stringResource(R.string.player_show_hidden),
                description = stringResource(R.string.player_show_hidden_desc),
                checked = showHiddenFiles,
                onCheckedChange = {
                    showHiddenFiles = it
                    FileBrowserSettings.showHiddenFiles = it
                },
            )
            SettingsRowDivider()
            SettingSwitchRow(
                icon = Icons.Filled.FolderOff,
                label = stringResource(R.string.player_hide_thumb_folder),
                description = stringResource(R.string.player_hide_thumb_folder_desc),
                checked = hideThumbFolder,
                onCheckedChange = {
                    hideThumbFolder = it
                    FileBrowserSettings.hideThumbFolder = it
                },
            )
            SettingsRowDivider()
            SettingSwitchRow(
                icon = Icons.Filled.Folder,
                label = stringResource(R.string.player_hide_no_media_folders),
                description = stringResource(R.string.player_hide_no_media_folders_desc),
                checked = hideNoMediaFolders,
                onCheckedChange = {
                    hideNoMediaFolders = it
                    FileBrowserSettings.hideNoMediaFolders = it
                },
            )
            SettingsRowDivider()
            SettingSwitchRow(
                icon = Icons.Filled.Label,
                label = stringResource(R.string.player_show_type_badge),
                description = stringResource(R.string.player_show_type_badge_desc),
                checked = showFileTypeBadge,
                onCheckedChange = {
                    showFileTypeBadge = it
                    FileBrowserSettings.showFileTypeBadge = it
                },
            )
            SettingsRowDivider()
            SettingSwitchRow(
                icon = Icons.Filled.Storage,
                label = stringResource(R.string.player_show_size_badge),
                description = stringResource(R.string.player_show_size_badge_desc),
                checked = showFileSizeBadge,
                onCheckedChange = {
                    showFileSizeBadge = it
                    FileBrowserSettings.showFileSizeBadge = it
                },
            )
        }
    }

    if (showFramePositionDialog) {
        NiListItemDialog(
            title = stringResource(R.string.player_frame_position_title),
            onDismiss = { showFramePositionDialog = false },
            items = ThumbnailFramePosition.entries.map { option ->
                NiDialogItem(
                    label = stringResource(option.labelRes),
                    isSelected = framePosition == option,
                    onClick = {
                        framePosition = option
                        ThumbnailSettings.framePosition = option
                        showFramePositionDialog = false
                    },
                )
            },
        )
    }

    if (showGenerationModeDialog) {
        NiListItemDialog(
            title = stringResource(R.string.player_thumbnail_timing_title),
            onDismiss = { showGenerationModeDialog = false },
            items = ThumbnailGenerationMode.entries.map { option ->
                NiDialogItem(
                    label = stringResource(option.labelRes),
                    isSelected = generationMode == option,
                    onClick = {
                        generationMode = option
                        ThumbnailSettings.generationMode = option
                        showGenerationModeDialog = false
                    },
                )
            },
        )
    }

    val configLibId = configDialogLibId
    if (configLibId != null) {
        val libs by viewModel.libraries.collectAsStateWithLifecycle()
        val lib = libs.firstOrNull { it.id == configLibId }
        var selectedMode by rememberSaveable(configLibId) {
            mutableStateOf(ThumbnailSettings.getLibraryGenerationMode(configLibId))
        }
        var selectedWriteBack by rememberSaveable(configLibId) {
            mutableStateOf(ThumbnailSettings.getLibraryWriteBack(configLibId))
        }
        val dialogTitle = stringResource(
            R.string.player_storage_config_title,
            lib?.displayName ?: stringResource(R.string.player_storage_config_fallback),
        )
        val globalWriteBack = if (saveInSameDir) R.string.thumbnail_writeback_enabled
        else R.string.thumbnail_writeback_disabled
        val groupHeader: @Composable (Int) -> Unit = { labelRes ->
            Text(
                text = stringResource(labelRes),
                modifier = Modifier.padding(start = 8.dp, top = 10.dp, bottom = 4.dp),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        NiInfoDialog(title = dialogTitle, onDismiss = { configDialogLibId = null }) {
            groupHeader(R.string.player_thumbnail_timing)
            NiDialogItemRow(
                NiDialogItem(
                    label = stringResource(R.string.thumbnail_follow_global, stringResource(generationMode.labelRes)),
                    isSelected = selectedMode == null,
                    onClick = {
                        selectedMode = null
                        ThumbnailSettings.setLibraryGenerationMode(configLibId, null)
                    },
                ),
            )
            ThumbnailGenerationMode.entries.forEach { option ->
                NiDialogItemRow(
                    NiDialogItem(
                        label = stringResource(option.labelRes),
                        isSelected = selectedMode == option,
                        onClick = {
                            selectedMode = option
                            ThumbnailSettings.setLibraryGenerationMode(configLibId, option)
                        },
                    ),
                )
            }
            HorizontalDivider(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
            )
            groupHeader(R.string.player_thumbnail_upload)
            NiDialogItemRow(
                NiDialogItem(
                    label = stringResource(R.string.thumbnail_follow_global, stringResource(globalWriteBack)),
                    isSelected = selectedWriteBack == null,
                    onClick = {
                        selectedWriteBack = null
                        ThumbnailSettings.setLibraryWriteBack(configLibId, null)
                    },
                ),
            )
            NiDialogItemRow(
                NiDialogItem(
                    label = stringResource(R.string.thumbnail_writeback_enabled),
                    isSelected = selectedWriteBack == true,
                    onClick = {
                        selectedWriteBack = true
                        ThumbnailSettings.setLibraryWriteBack(configLibId, true)
                    },
                ),
            )
            NiDialogItemRow(
                NiDialogItem(
                    label = stringResource(R.string.thumbnail_writeback_disabled),
                    isSelected = selectedWriteBack == false,
                    onClick = {
                        selectedWriteBack = false
                        ThumbnailSettings.setLibraryWriteBack(configLibId, false)
                    },
                ),
            )
        }
    }

    if (showStorageHelpDialog) {
        NiInfoDialog(
            title = stringResource(R.string.player_storage_thumbnail_title),
            onDismiss = { showStorageHelpDialog = false },
        ) {
            Text(
                stringResource(R.string.player_storage_help_intro),
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.size(12.dp))
            Text(
                stringResource(R.string.player_storage_help_detail),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.size(12.dp))
            Text(
                stringResource(R.string.player_storage_help_writeback_detail),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
