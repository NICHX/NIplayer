package com.nichx.niplayer.feature.home.settings

import com.nichx.niplayer.feature.home.R
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nichx.niplayer.datastore.AppleAuroraMode
import com.nichx.niplayer.datastore.AudioPlayerStyle
import com.nichx.niplayer.datastore.PlayerSettings
import com.nichx.niplayer.network.lyrics.LyricProvider
import com.nichx.niplayer.player.kernel.audio.UsbBitPerfectState
import com.nichx.niplayer.player.kernel.audio.UsbBitPerfectStatus
import com.nichx.niplayer.player.kernel.audio.UsbBitPerfectWarning
import com.nichx.niplayer.player.kernel.audio.queryUsbBitPerfectSupport
import com.nichx.niplayer.designsystem.components.NiDialogItem
import com.nichx.niplayer.designsystem.components.NiListItemDialog
import com.nichx.niplayer.designsystem.components.NiScaffold
import com.nichx.niplayer.designsystem.components.NiTopBar
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nichx.niplayer.datastore.CoverLabelFontStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 音频播放器设置页：只保留与音频“播放行为 / 外观”直接相关的设置。
 *
 * 视频专属设置（内核、字幕、手势、方向、控制栏）见 [VideoPlayerSettingsScreen]。
 *
 * 两个分组：
 * - **音频播放**：记住音频播放进度、进度记录门槛、倍速音调保持
 * - **外观**：音频播放器外观样式、逐字歌词高亮开关、显示翻译开关、生成封面字体
 *
 * @param onBack 返回回调
 * @param onUsbBitPerfectChanged USB 独占开关变化后通知播放器应用（播放器实例在 :feature:player，本模块不依赖它）
 * @param usbBitPerfectState 播放器实时 USB bit-perfect 状态流（为 null 时回退到静态能力查询）
 */
@Composable
fun AudioPlayerSettingsScreen(
    onBack: () -> Unit = {},
    onUsbBitPerfectChanged: () -> Unit = {},
    usbBitPerfectState: StateFlow<UsbBitPerfectState>? = null,
) {
    var rememberAudioProgress by remember { mutableStateOf(PlayerSettings.rememberAudioProgress) }
    var minMinutes by remember { mutableStateOf(PlayerSettings.audioProgressMinDurationMinutes) }
    var pitchPreservation by remember { mutableStateOf(PlayerSettings.pitchPreservationEnabled) }
    var audioPlayerStyle by remember { mutableStateOf(PlayerSettings.audioPlayerStyle) }
    var lyricPerChar by remember { mutableStateOf(PlayerSettings.lyricPerCharEnabled) }
    var lyricAmllEffects by remember { mutableStateOf(PlayerSettings.lyricAmllEffectsEnabled) }
    var autoMotionCover by remember { mutableStateOf(PlayerSettings.autoMotionCoverEnabled) }
    var autoMotionCoverWifiOnly by remember { mutableStateOf(PlayerSettings.autoMotionCoverWifiOnly) }
    var appleAuroraMode by remember { mutableStateOf(PlayerSettings.appleAuroraMode) }
    var appleAuroraRhythm by remember { mutableStateOf(PlayerSettings.appleAuroraRhythmEnabled) }
    var audioCrossfade by remember { mutableStateOf(PlayerSettings.audioCrossfadeEnabled) }
    var usbBitPerfect by remember { mutableStateOf(PlayerSettings.usbBitPerfectEnabled) }
    var lyricProviders by remember {
        mutableStateOf(LyricProvider.entries.associateWith { PlayerSettings.isLyricProviderEnabled(it.name) })
    }
    var lyricTranslation by remember { mutableStateOf(PlayerSettings.lyricTranslationEnabled) }
    var autoOnlineLyric by remember { mutableStateOf(PlayerSettings.autoOnlineLyricEnabled) }
    var lockScreenLyric by remember { mutableStateOf(PlayerSettings.lockScreenLyricEnabled) }
    var widgetTextSize by remember { mutableStateOf(PlayerSettings.lyricWidgetTextSizeSp) }
    var showThresholdDialog by remember { mutableStateOf(false) }
    var showAppearanceDialog by remember { mutableStateOf(false) }
    var showAuroraModeDialog by remember { mutableStateOf(false) }
    var showWidgetSizeDialog by remember { mutableStateOf(false) }

    // 生成封面的字体：应用不内置字体（CJK 手写体近 3MB），用户可自选一个字体文件，
    // 导入时会被复制到应用私有目录（见 CoverLabelFontStore）。
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val fallbackUsbState = remember {
        val support = queryUsbBitPerfectSupport(context)
        when {
            !PlayerSettings.usbBitPerfectEnabled ->
                UsbBitPerfectState(status = UsbBitPerfectStatus.DISABLED)
            !support.apiSupported ->
                UsbBitPerfectState(status = UsbBitPerfectStatus.UNSUPPORTED_API)
            support.usbDeviceName == null ->
                UsbBitPerfectState(status = UsbBitPerfectStatus.NO_USB_DEVICE)
            support.bitPerfectFormat == null ->
                UsbBitPerfectState(
                    status = UsbBitPerfectStatus.NO_BIT_PERFECT,
                    deviceName = support.usbDeviceName,
                )
            else -> UsbBitPerfectState(
                status = UsbBitPerfectStatus.ACTIVE,
                deviceName = support.usbDeviceName,
                mixerFormat = support.bitPerfectFormat,
            )
        }
    }
    val fallbackUsbFlow = remember { MutableStateFlow(fallbackUsbState) }
    val usbStateFlow = usbBitPerfectState ?: fallbackUsbFlow
    val usbState by usbStateFlow.collectAsStateWithLifecycle()
    var coverFontName by remember { mutableStateOf(PlayerSettings.coverLabelFontName) }
    var coverFontRejected by remember { mutableStateOf(false) }
    val pickCoverFont = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent(),
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) { CoverLabelFontStore.apply(context, uri) }
                if (ok) coverFontName = PlayerSettings.coverLabelFontName else coverFontRejected = true
            }
        }
    }

    val audioStyleLabel = appearanceLabelOf(audioPlayerStyle)
    val minMinutesLabel = stringResource(R.string.player_audio_progress_threshold_value, minMinutes)

    NiScaffold(
        topBar = {
            NiTopBar(
                title = stringResource(R.string.player_audio_settings_title),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(imageVector = Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Spacer(Modifier.height(padding.calculateTopPadding()))
            SettingsGroupSection(
                title = stringResource(R.string.player_audio_group_playback),
                icon = Icons.Filled.MusicNote,
                iconBg = Color(0xFF1DB954),
            ) {
                SettingSwitchRow(
                    label = stringResource(R.string.player_remember_audio_progress),
                    description = stringResource(R.string.player_remember_audio_progress_desc),
                    checked = rememberAudioProgress,
                    onCheckedChange = {
                        rememberAudioProgress = it
                        PlayerSettings.rememberAudioProgress = it
                    },
                )
                HorizontalDivider(modifier = Modifier.padding(start = 56.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                SettingClickRow(
                    label = stringResource(R.string.player_audio_progress_threshold),
                    value = minMinutesLabel,
                    onClick = { showThresholdDialog = true },
                )
                HorizontalDivider(modifier = Modifier.padding(start = 56.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                SettingSwitchRow(
                    label = stringResource(R.string.player_pitch_preserve),
                    description = stringResource(R.string.player_pitch_preserve_desc),
                    checked = pitchPreservation,
                    onCheckedChange = {
                        pitchPreservation = it
                        PlayerSettings.pitchPreservationEnabled = it
                    },
                )
                HorizontalDivider(modifier = Modifier.padding(start = 56.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                SettingSwitchRow(
                    label = stringResource(R.string.player_audio_crossfade),
                    description = stringResource(R.string.player_audio_crossfade_desc),
                    checked = audioCrossfade,
                    onCheckedChange = {
                        audioCrossfade = it
                        PlayerSettings.audioCrossfadeEnabled = it
                    },
                )
                HorizontalDivider(modifier = Modifier.padding(start = 56.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                SettingSwitchRow(
                    label = stringResource(R.string.player_usb_bit_perfect),
                    description = usbBitPerfectDescription(usbState),
                    checked = usbBitPerfect,
                    onCheckedChange = {
                        usbBitPerfect = it
                        PlayerSettings.usbBitPerfectEnabled = it
                        onUsbBitPerfectChanged()
                    },
                )
            }

            SettingsGroupSection(
                title = stringResource(R.string.player_audio_group_appearance),
                icon = Icons.Filled.Palette,
                iconBg = Color(0xFF00ACC1),
            ) {
                SettingClickRow(
                    label = stringResource(R.string.player_audio_appearance),
                    value = audioStyleLabel,
                    onClick = { showAppearanceDialog = true },
                )
                HorizontalDivider(modifier = Modifier.padding(start = 56.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                SettingSwitchRow(
                    label = stringResource(R.string.player_lyric_per_char),
                    description = stringResource(R.string.player_lyric_per_char_desc),
                    checked = lyricPerChar,
                    onCheckedChange = {
                        lyricPerChar = it
                        PlayerSettings.lyricPerCharEnabled = it
                    },
                )
                HorizontalDivider(modifier = Modifier.padding(start = 56.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                SettingSwitchRow(
                    label = stringResource(R.string.player_lyric_amll),
                    description = stringResource(R.string.player_lyric_amll_desc),
                    checked = lyricAmllEffects,
                    onCheckedChange = {
                        lyricAmllEffects = it
                        PlayerSettings.lyricAmllEffectsEnabled = it
                    },
                )
                HorizontalDivider(modifier = Modifier.padding(start = 56.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                SettingSwitchRow(
                    label = stringResource(R.string.player_lyric_translation),
                    description = stringResource(R.string.player_lyric_translation_desc),
                    checked = lyricTranslation,
                    onCheckedChange = {
                        lyricTranslation = it
                        PlayerSettings.lyricTranslationEnabled = it
                    },
                )
                HorizontalDivider(modifier = Modifier.padding(start = 56.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                SettingSwitchRow(
                    label = stringResource(R.string.player_auto_motion_cover),
                    description = stringResource(R.string.player_auto_motion_cover_desc),
                    checked = autoMotionCover,
                    onCheckedChange = {
                        autoMotionCover = it
                        PlayerSettings.autoMotionCoverEnabled = it
                    },
                )
                HorizontalDivider(modifier = Modifier.padding(start = 56.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                SettingSwitchRow(
                    label = stringResource(R.string.player_auto_motion_cover_wifi_only),
                    description = stringResource(R.string.player_auto_motion_cover_wifi_only_desc),
                    checked = autoMotionCoverWifiOnly,
                    onCheckedChange = {
                        autoMotionCoverWifiOnly = it
                        PlayerSettings.autoMotionCoverWifiOnly = it
                    },
                )
                HorizontalDivider(modifier = Modifier.padding(start = 56.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                SettingClickRow(
                    label = stringResource(R.string.player_apple_aurora_mode),
                    value = auroraModeLabel(appleAuroraMode),
                    description = auroraModeDescription(appleAuroraMode),
                    onClick = { showAuroraModeDialog = true },
                )
                HorizontalDivider(modifier = Modifier.padding(start = 56.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                SettingSwitchRow(
                    label = stringResource(R.string.player_apple_aurora_rhythm),
                    description = stringResource(R.string.player_apple_aurora_rhythm_desc),
                    checked = appleAuroraRhythm,
                    onCheckedChange = {
                        appleAuroraRhythm = it
                        PlayerSettings.appleAuroraRhythmEnabled = it
                    },
                )
                HorizontalDivider(modifier = Modifier.padding(start = 56.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                SettingClickRow(
                    label = stringResource(R.string.player_cover_font),
                    value = coverFontName.ifEmpty { stringResource(R.string.player_cover_font_default) },
                    description = stringResource(R.string.player_cover_font_desc),
                    onClick = { pickCoverFont.launch("*/*") },
                )
                if (coverFontName.isNotEmpty()) {
                    HorizontalDivider(modifier = Modifier.padding(start = 56.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    SettingClickRow(
                        label = stringResource(R.string.player_cover_font_reset),
                        value = "",
                        onClick = {
                            scope.launch {
                                withContext(Dispatchers.IO) { CoverLabelFontStore.apply(context, null) }
                                coverFontName = ""
                            }
                        },
                    )
                }
            }
            SettingsGroupSection(
                title = stringResource(R.string.settings_lyric_providers_group),
                icon = Icons.Filled.Search,
                iconBg = Color(0xFF3949AB),
            ) {
                SettingSwitchRow(
                    label = stringResource(R.string.player_auto_online_lyric),
                    description = stringResource(R.string.player_auto_online_lyric_desc),
                    checked = autoOnlineLyric,
                    onCheckedChange = {
                        autoOnlineLyric = it
                        PlayerSettings.autoOnlineLyricEnabled = it
                    },
                )
                HorizontalDivider(
                    modifier = Modifier.padding(start = 56.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                )
                SettingSwitchRow(
                    label = stringResource(R.string.player_lock_screen_lyric),
                    description = stringResource(R.string.player_lock_screen_lyric_desc),
                    checked = lockScreenLyric,
                    onCheckedChange = {
                        lockScreenLyric = it
                        PlayerSettings.lockScreenLyricEnabled = it
                    },
                )
                HorizontalDivider(
                    modifier = Modifier.padding(start = 56.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                )
                LyricProvider.entries.forEachIndexed { index, provider ->
                    if (index > 0) {
                        HorizontalDivider(
                            modifier = Modifier.padding(start = 56.dp),
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                        )
                    }
                    SettingSwitchRow(
                        label = lyricProviderLabel(provider),
                        description = stringResource(R.string.settings_lyric_provider_hint),
                        checked = lyricProviders[provider] ?: true,
                        onCheckedChange = { enabled ->
                            lyricProviders = lyricProviders + (provider to enabled)
                            PlayerSettings.setLyricProviderEnabled(provider.name, enabled)
                        },
                    )
                }
                HorizontalDivider(
                    modifier = Modifier.padding(start = 56.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                )
                SettingClickRow(
                    label = stringResource(R.string.player_lyric_widget_text_size),
                    value = stringResource(R.string.player_lyric_widget_text_size_value, widgetTextSize),
                    description = stringResource(R.string.player_lyric_widget_text_size_desc),
                    onClick = { showWidgetSizeDialog = true },
                )
            }
            Spacer(Modifier.height(padding.calculateBottomPadding()))
        }
    }

    if (coverFontRejected) {
        AlertDialog(
            onDismissRequest = { coverFontRejected = false },
            title = { Text(stringResource(R.string.player_cover_font)) },
            text = { Text(stringResource(R.string.player_cover_font_invalid)) },
            confirmButton = {
                TextButton(onClick = { coverFontRejected = false }) {
                    Text(stringResource(R.string.confirm))
                }
            },
        )
    }

    if (showAppearanceDialog) {
        NiListItemDialog(
            title = stringResource(R.string.player_audio_appearance),
            onDismiss = { showAppearanceDialog = false },
            // 从枚举派生：新增外观时自动出现在列表里，不必手工同步
            items = AudioPlayerStyle.entries.map { option ->
                NiDialogItem(
                    label = appearanceLabelOf(option),
                    isSelected = audioPlayerStyle == option,
                    onClick = {
                        audioPlayerStyle = option
                        PlayerSettings.audioPlayerStyle = option
                        showAppearanceDialog = false
                    },
                )
            },
        )
    }

    if (showAuroraModeDialog) {
        NiListItemDialog(
            title = stringResource(R.string.player_apple_aurora_mode),
            onDismiss = { showAuroraModeDialog = false },
            items = AppleAuroraMode.entries.map { option ->
                NiDialogItem(
                    label = auroraModeLabel(option),
                    isSelected = appleAuroraMode == option,
                    onClick = {
                        appleAuroraMode = option
                        PlayerSettings.appleAuroraMode = option
                        showAuroraModeDialog = false
                    },
                )
            },
        )
    }

    if (showWidgetSizeDialog) {
        NiListItemDialog(
            title = stringResource(R.string.player_lyric_widget_text_size),
            onDismiss = { showWidgetSizeDialog = false },
            items = PlayerSettings.LYRIC_WIDGET_TEXT_SIZE_OPTIONS.map { size ->
                NiDialogItem(
                    label = stringResource(R.string.player_lyric_widget_text_size_value, size),
                    isSelected = widgetTextSize == size,
                    onClick = {
                        widgetTextSize = size
                        PlayerSettings.lyricWidgetTextSizeSp = size
                        showWidgetSizeDialog = false
                    },
                )
            },
        )
    }

    if (showThresholdDialog) {
        NiListItemDialog(
            title = stringResource(R.string.player_audio_progress_threshold_title),
            onDismiss = { showThresholdDialog = false },
            items = PlayerSettings.AUDIO_PROGRESS_MIN_MINUTES_OPTIONS
                .map { minutes ->
                    NiDialogItem(
                        label = stringResource(R.string.player_audio_progress_threshold_value, minutes),
                        isSelected = minMinutes == minutes,
                        onClick = {
                            minMinutes = minutes
                            PlayerSettings.audioProgressMinDurationMinutes = minutes
                            showThresholdDialog = false
                        },
                    )
                },
        )
    }
}

@Composable
private fun usbBitPerfectDescription(state: UsbBitPerfectState): String {
    val base = when (state.status) {
        UsbBitPerfectStatus.DISABLED -> stringResource(R.string.player_usb_bit_perfect_disabled_desc)
        UsbBitPerfectStatus.UNSUPPORTED_API -> stringResource(R.string.player_usb_bit_perfect_unsupported_android)
        UsbBitPerfectStatus.NO_USB_DEVICE -> stringResource(R.string.player_usb_bit_perfect_no_device)
        UsbBitPerfectStatus.NO_BIT_PERFECT -> stringResource(
            R.string.player_usb_bit_perfect_unsupported_device,
            state.deviceName ?: "USB Audio",
        )
        UsbBitPerfectStatus.FAILED -> stringResource(
            R.string.player_usb_bit_perfect_failed_desc,
            state.deviceName ?: "USB Audio",
        )
        UsbBitPerfectStatus.ACTIVE -> stringResource(
            R.string.player_usb_bit_perfect_active_desc,
            state.deviceName ?: "USB Audio",
            state.mixerFormat ?: "—",
        )
    }
    if (state.status != UsbBitPerfectStatus.ACTIVE) return base
    return buildList {
        add(base)
        state.sourceFormat?.let {
            add(stringResource(R.string.player_usb_bit_perfect_source_desc, it))
        }
        when (state.formatMatched) {
            true -> add(stringResource(R.string.player_usb_bit_perfect_format_matched))
            false -> add(stringResource(R.string.player_usb_bit_perfect_format_mismatch))
            null -> Unit
        }
        state.warnings.forEach { add(usbBitPerfectWarningLabel(it)) }
    }.joinToString("\n")
}

@Composable
private fun usbBitPerfectWarningLabel(warning: UsbBitPerfectWarning): String = stringResource(
    when (warning) {
        UsbBitPerfectWarning.SAMPLE_RATE_MISMATCH -> R.string.player_usb_bit_perfect_warn_sample_rate
        UsbBitPerfectWarning.BIT_DEPTH_MISMATCH -> R.string.player_usb_bit_perfect_warn_bit_depth
        UsbBitPerfectWarning.SOURCE_BIT_DEPTH_UNKNOWN -> R.string.player_usb_bit_perfect_warn_unknown_depth
        UsbBitPerfectWarning.DSD_NOT_BIT_PERFECT -> R.string.player_usb_bit_perfect_warn_dsd
        UsbBitPerfectWarning.MQA_NOT_SUPPORTED -> R.string.player_usb_bit_perfect_warn_mqa
    },
)

@Composable
private fun lyricProviderLabel(provider: LyricProvider): String = stringResource(
    when (provider) {
        LyricProvider.LRCLIB -> R.string.settings_lyric_provider_lrclib
        LyricProvider.NETEASE -> R.string.settings_lyric_provider_netease
        LyricProvider.QQ_MUSIC -> R.string.settings_lyric_provider_qq
        LyricProvider.KUGOU -> R.string.settings_lyric_provider_kugou
        LyricProvider.KUWO -> R.string.settings_lyric_provider_kuwo
    },
)

/** Apple 极光档位名称。 */
@Composable
private fun auroraModeLabel(mode: AppleAuroraMode): String = stringResource(
    when (mode) {
        AppleAuroraMode.FOLLOW_COVER -> R.string.player_apple_aurora_mode_follow
        AppleAuroraMode.SOFT -> R.string.player_apple_aurora_mode_soft
        AppleAuroraMode.ALWAYS_DARK -> R.string.player_apple_aurora_mode_always_dark
        AppleAuroraMode.OFF -> R.string.player_apple_aurora_mode_off
    },
)

/** Apple 极光档位说明。 */
@Composable
private fun auroraModeDescription(mode: AppleAuroraMode): String = stringResource(
    when (mode) {
        AppleAuroraMode.FOLLOW_COVER -> R.string.player_apple_aurora_mode_follow_desc
        AppleAuroraMode.SOFT -> R.string.player_apple_aurora_mode_soft_desc
        AppleAuroraMode.ALWAYS_DARK -> R.string.player_apple_aurora_mode_always_dark_desc
        AppleAuroraMode.OFF -> R.string.player_apple_aurora_mode_off_desc
    },
)

/** 外观名称。**唯一**的一处 `AudioPlayerStyle` → 名称映射（穷尽 `when`，新增外观时编译器会报缺分支）。 */
@Composable
private fun appearanceLabelOf(style: AudioPlayerStyle): String = when (style) {
    AudioPlayerStyle.VINYL -> stringResource(R.string.player_audio_appearance_vinyl)
    AudioPlayerStyle.GLASS -> stringResource(R.string.player_audio_appearance_glass)
    AudioPlayerStyle.APPLE_MUSIC -> stringResource(R.string.player_audio_appearance_apple_music)
}
