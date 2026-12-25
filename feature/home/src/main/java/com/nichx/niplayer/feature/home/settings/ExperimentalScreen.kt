package com.nichx.niplayer.feature.home.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.filled.ViewInAr
import androidx.compose.material.icons.filled.ViewQuilt
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.nichx.niplayer.datastore.ExperimentalSettings
import com.nichx.niplayer.designsystem.components.NiConfirmDialog
import com.nichx.niplayer.feature.home.R

/**
 * “实验性功能”二级设置页：以开关启用/停用各实验性功能（默认关闭）。
 *
 * - VR 播放 / 平铺列表视图 / 瀑布流画廊 / 图片浏览联播视频 / 文件管理
 *
 * 其中「文件管理」涉及对用户文件的增删改（重命名/移动/复制/新建文件夹/删除），
 * 非主要功能且未做多机型实机验证，故开启前弹窗让用户确认风险。
 */
@Composable
fun ExperimentalScreen(
    onBack: () -> Unit = {},
) {
    SettingsPage(
        title = stringResource(R.string.settings_entry_experimental),
        onBack = onBack,
    ) {
        ExperimentalSettingsContent()
    }
}

/** 实验性功能开关组（设置大类页与独立页共用）。 */
@Composable
internal fun ExperimentalSettingsContent() {
    var vrEnabled by remember { mutableStateOf(ExperimentalSettings.vrPlaybackEnabled) }
    var flatListEnabled by remember { mutableStateOf(ExperimentalSettings.flatListViewEnabled) }
    var waterfallEnabled by remember { mutableStateOf(ExperimentalSettings.waterfallGalleryEnabled) }
    var viewerVideoEnabled by remember { mutableStateOf(ExperimentalSettings.viewerVideoEnabled) }
    var fileManagementEnabled by remember { mutableStateOf(ExperimentalSettings.fileManagementEnabled) }
    // 开启「文件管理」前的风险确认弹窗
    var showFileManagementWarning by remember { mutableStateOf(false) }

    SettingsGroupSection(title = stringResource(R.string.settings_entry_experimental)) {
            SettingSwitchRow(
                icon = Icons.Filled.ViewInAr,
                label = stringResource(R.string.settings_entry_experimental_vr),
                description = stringResource(R.string.settings_entry_experimental_vr_sub),
                checked = vrEnabled,
                onCheckedChange = {
                    vrEnabled = it
                    ExperimentalSettings.vrPlaybackEnabled = it
                },
            )
            SettingsRowDivider()
            SettingSwitchRow(
                icon = Icons.AutoMirrored.Filled.ViewList,
                label = stringResource(R.string.settings_entry_experimental_flat_list),
                description = stringResource(R.string.settings_entry_experimental_flat_list_sub),
                checked = flatListEnabled,
                onCheckedChange = {
                    flatListEnabled = it
                    ExperimentalSettings.flatListViewEnabled = it
                },
            )
            SettingsRowDivider()
            SettingSwitchRow(
                icon = Icons.Filled.ViewQuilt,
                label = stringResource(R.string.settings_entry_experimental_waterfall),
                description = stringResource(R.string.settings_entry_experimental_waterfall_sub),
                checked = waterfallEnabled,
                onCheckedChange = {
                    waterfallEnabled = it
                    ExperimentalSettings.waterfallGalleryEnabled = it
                },
            )
            SettingsRowDivider()
            SettingSwitchRow(
                icon = Icons.Filled.VideoLibrary,
                label = stringResource(R.string.settings_entry_experimental_viewer_video),
                description = stringResource(R.string.settings_entry_experimental_viewer_video_sub),
                checked = viewerVideoEnabled,
                onCheckedChange = {
                    viewerVideoEnabled = it
                    ExperimentalSettings.viewerVideoEnabled = it
                },
            )
            SettingsRowDivider()
            SettingSwitchRow(
                icon = Icons.Filled.FolderOpen,
                label = stringResource(R.string.settings_entry_experimental_file_management),
                description = stringResource(R.string.settings_entry_experimental_file_management_sub),
                checked = fileManagementEnabled,
                onCheckedChange = { checked ->
                    if (checked) {
                        // 开启前先弹风险确认，确认后才真正写入
                        showFileManagementWarning = true
                    } else {
                        fileManagementEnabled = false
                        ExperimentalSettings.fileManagementEnabled = false
                    }
                },
            )
        }

    if (showFileManagementWarning) {
        NiConfirmDialog(
            title = stringResource(R.string.experimental_file_management_warning_title),
            text = stringResource(R.string.experimental_file_management_warning_message),
            confirmText = stringResource(R.string.experimental_file_management_warning_confirm),
            dismissText = stringResource(R.string.experimental_file_management_warning_cancel),
            confirmDanger = true,
            onConfirm = {
                showFileManagementWarning = false
                fileManagementEnabled = true
                ExperimentalSettings.fileManagementEnabled = true
            },
            onDismiss = { showFileManagementWarning = false },
        )
    }
}
