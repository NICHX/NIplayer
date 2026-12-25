package com.nichx.niplayer.feature.player

import androidx.compose.runtime.State
import androidx.compose.ui.graphics.vector.ImageVector
import com.nichx.niplayer.datastore.AudioPlayerStyle

/**
 * 音频播放器两个布局（竖屏 / 横屏）共用的**状态**。
 *
 * 为什么要有它：改造前 `PortraitLayout` 有 43 个参数、`LandscapeLayout` 有 35 个，
 * 其中 35 个完全相同 —— 调用点（`AudioPlayerScreen`）要为两个布局各写一遍 80 行的实参表，
 * 而且「两个布局差在哪」这件事也被摊在了调用点上。
 *
 * 这是**超集**设计：横屏用不到 [showLyrics] / [playlist] / [currentIndex] / 邻居四项，
 * 忽略即可（按主题拆骨架时再按需收窄）。
 *
 * 注意**不标 `@Immutable`**：`List<*>` / `Any?` 无法保证不可变，标了就是撒谎。
 * Kotlin 2.x 的 Compose 强跳过模式下，不稳定参数仍会按 `equals` 比较后再决定是否跳过，
 * 而这是 `data class`，`equals` 是结构比较 —— 语义正确。
 */
internal data class AudioPlayerUiState(
    /** 有可播放内容（标题非空）。 */
    val hasActiveContent: Boolean,
    val playbackError: String?,
    /** 竖屏：当前是否停在歌词页。横屏不用（歌词常驻右列）。 */
    val showLyrics: Boolean,
    val lrcLines: List<LrcLine>,
    /** 实时播放位置。传 `State` 而非 `Long`：让读它的那一小块单独重组。 */
    val positionMs: State<Long>,
    val durationMs: Long,
    val title: String,
    val artist: String,
    val isPlaying: Boolean,
    val hasPrev: Boolean,
    val hasNext: Boolean,
    val coverPath: Any?,
    /** 竖屏：歌单与当前下标（序号显示、换片下标）。横屏不用。 */
    val playlist: List<*>,
    val currentIndex: Int,
    /** 邻居封面与预定的上/下一首下标（-1 = 没有）。只有黑胶主题会读。 */
    val neighborPrevCover: Any?,
    val neighborNextCover: Any?,
    val neighborPrevIndex: Int,
    val neighborNextIndex: Int,
    val playMode: Int,
    val modeIcon: ImageVector,
    val modeLabel: String,
    val speedOptions: List<Float>,
    val currentSpeedIndex: Int,
    val sleepTimerText: String,
    val showDownload: Boolean,
    val showExternalActions: Boolean,
    /** 播放器内「显示翻译」开关状态（与设置项同步）。 */
    val showTranslation: Boolean,
    /** 当前歌词是否含译文（为 true 才在菜单里提供「显示翻译」）。 */
    val hasTranslation: Boolean,
    /** 当前曲目可用的歌词来源（多于一个时才提供来源切换）。 */
    val lyricSources: List<LyricSource>,
    val selectedLyricSource: LyricSource?,
    /** 逐字高亮开关（歌词面板可实时切换）。 */
    val perCharLyrics: Boolean = false,
    /** AMLL 风格逐字特效（呼吸缩放 + 辉光脉动）。 */
    val amllLyricEffects: Boolean = true,
    /** 当前选中的歌词来源是否包含逐字时间轴。 */
    val selectedHasWordTiming: Boolean = false,
)

/** 音频播放器两个布局共用的**回调**。 */
internal data class AudioPlayerActions(
    val onRetry: () -> Unit,
    val onSeek: (Long) -> Unit,
    val onTogglePlay: () -> Unit,
    val onPrevious: () -> Unit,
    val onNext: () -> Unit,
    /** 竖屏：切换封面 ↔ 歌词页。横屏不用（歌词常驻）。 */
    val onToggleLyrics: () -> Unit,
    val onCyclePlayMode: () -> Unit,
    val onShowPlaylist: () -> Unit,
    val onBack: () -> Unit,
    val onDownload: () -> Unit,
    val onEqualizer: () -> Unit,
    val onSpeedSelect: (Int) -> Unit,
    val sleepTimer: SleepTimerMenuControls,
    val onOpenWith: () -> Unit,
    val onShare: () -> Unit,
    val onStyleSelect: (AudioPlayerStyle) -> Unit,
    /** 播放器内切换「显示翻译」。 */
    val onToggleTranslation: () -> Unit,
    /** 播放器内切换歌词来源。 */
    val onLyricSourceSelect: (LyricSource) -> Unit,
    /** 移除当前曲目已保存的在线歌词。 */
    val onRemoveOnline: () -> Unit,
    /** 打开歌词设置面板（显示翻译 / 逐字高亮 / 歌词来源）。 */
    val onOpenLyrics: () -> Unit,
    /** 打开统一元数据匹配面板（歌词 / 静态封面 / 动态封面）。 */
    val onOpenMetadataMatch: () -> Unit,
    /** 切换逐字高亮开关。 */
    val onTogglePerChar: () -> Unit,
)

/**
 * 「更多 → 歌词」入口的入参打包（状态 + 回调）。
 *
 * 歌词相关操作已收进独立的歌词面板（[LyricOptionsSheet]），更多菜单里只保留一个入口；
 * 这里只携带「入口是否展示 / 当前来源摘要 / 点击动作」三项。
 */
internal data class LyricMenuControls(
    val isPresentable: Boolean = false,
    val selectedSource: LyricSource? = null,
    val selectedWordTimed: Boolean = false,
    val onOpenLyrics: () -> Unit = {},
)

/**
 * 「更多 → 睡眠定时」二级菜单的入参打包（状态 + 回调）。
 *
 * 睡眠定时由独立选择弹窗改为下拉菜单二级页（与倍速 / 外观一致），
 * 这里只携带「是否在计时 / 选择分钟 / 关闭定时」三项。
 */
internal data class SleepTimerMenuControls(
    val isActive: Boolean = false,
    val onSelectMinutes: (Int) -> Unit = {},
    val onCancel: () -> Unit = {},
)
