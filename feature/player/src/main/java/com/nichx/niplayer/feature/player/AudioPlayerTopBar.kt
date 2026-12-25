package com.nichx.niplayer.feature.player

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import com.nichx.niplayer.datastore.AudioPlayerStyle
import com.nichx.niplayer.designsystem.components.NiAdaptiveContentColors
import com.nichx.niplayer.designsystem.components.NiGlassDropdownMenu
import com.nichx.niplayer.designsystem.components.NiGlassMenuPage
import com.nichx.niplayer.designsystem.components.NiGlassMenuSubPageHeader
import com.nichx.niplayer.designsystem.components.rememberNiAdaptiveContentColors
import com.nichx.niplayer.designsystem.motion.LocalNiReduceMotion
import com.nichx.niplayer.designsystem.theme.MotionTokens
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nichx.niplayer.feature.player.theme.ChromeSpec
import com.nichx.niplayer.feature.player.theme.ChromeTint
import com.nichx.niplayer.feature.player.theme.ChromeDarkInk


/** 播放器顶栏"更多"下拉菜单的页面态（单一玻璃菜单原地切换，避免子菜单开合时闪烁）。 */
internal enum class MoreMenuPage { Idle, Main, Speed, Appearance, SleepTimer }

/** 睡眠定时二级页可选分钟数（与原先弹窗内的选项一致）。 */
private val SleepTimerMinuteOptions = listOf(15, 30, 60, 90, 120)

/**
 * 顶栏操作按钮组：更多（内含倍速二级菜单 / 均衡器 / 睡眠定时 / 下载）。
 * 竖屏 TopBar 与横屏顶部行共用，保证按钮与菜单样式一致。
 */
@Composable
internal fun TopBarActions(
    onDownload: () -> Unit,
    onEqualizer: () -> Unit,
    speedOptions: List<Float>,
    currentSpeedIndex: Int,
    onSpeedSelect: (Int) -> Unit,
    onMenuOpenChange: (Boolean) -> Unit = {},
    showDownload: Boolean = true,
    sleepTimerText: String = "",
    sleepTimer: SleepTimerMenuControls = SleepTimerMenuControls(),
    showExternalActions: Boolean = false,
    onOpenWith: () -> Unit = {},
    onShare: () -> Unit = {},
    onOpenMetadataMatch: () -> Unit = {},
    chrome: ChromeSpec,
    /**
     * 是否渲染「更多」按钮。
     *
     * 由**调用点**决定而非主题属性：Apple 把「更多」放在封面下方的歌名行里，
     * 但它的歌词页顶栏与横屏顶栏仍然需要这个按钮，所以不能按主题一刀切。
     */
    showMore: Boolean = true,
    /** 非空时在菜单里提供「外观」二级菜单用于切换主题。 */
    audioStyle: AudioPlayerStyle? = null,
    onStyleSelect: (AudioPlayerStyle) -> Unit = {},
    /** 歌词子菜单（显示翻译开关 / 歌词来源切换）。 */
    lyricMenu: LyricMenuControls = LyricMenuControls(),
) {
    val onSurface = MaterialTheme.colorScheme.onSurface
    // 顶栏配色族：Apple 压在封面图上用浅色圆底，其余跟随 Material 主题
    val moreContainerColor = when (chrome.tint) {
        ChromeTint.MATERIAL -> onSurface.copy(alpha = 0.08f)
        ChromeTint.LIGHT_ON_DARK -> Color.White.copy(alpha = 0.16f)
        ChromeTint.DARK_ON_LIGHT -> ChromeDarkInk.copy(alpha = 0.10f)
    }
    val moreIconColor = when (chrome.tint) {
        ChromeTint.MATERIAL -> onSurface.copy(alpha = 0.8f)
        ChromeTint.LIGHT_ON_DARK -> Color.White
        ChromeTint.DARK_ON_LIGHT -> ChromeDarkInk
    }
    val moreIcon = chrome.moreIcon
    val moreIconSize = chrome.moreIconSize
    val moreButtonSize = chrome.moreButtonSize
    // 外观三个选项的名称（子菜单用）
    val vinylStyleName = stringResource(R.string.player_audio_appearance_vinyl)
    val glassStyleName = stringResource(R.string.player_audio_appearance_glass)
    val appleMusicStyleName = stringResource(R.string.player_audio_appearance_apple_music)
    fun styleNameOf(option: AudioPlayerStyle): String = when (option) {
        AudioPlayerStyle.VINYL -> vinylStyleName
        AudioPlayerStyle.GLASS -> glassStyleName
        AudioPlayerStyle.APPLE_MUSIC -> appleMusicStyleName
    }
    var menuPage by remember { mutableStateOf(MoreMenuPage.Idle) }
    // 关闭菜单时冻结最后停留的页面：退场弹簧播放期间内容保持当前页，不因 menuPage 归 Idle 瞬间清空
    var lastMenuPage by remember { mutableStateOf(MoreMenuPage.Main) }
    // 更多/子菜单锚点（More 按钮屏幕坐标，供玻璃菜单定位）
    var moreMenuAnchor by remember { mutableStateOf(IntRect.Zero) }
    val safeSpeedIndex = currentSpeedIndex.coerceIn(0, speedOptions.lastIndex)

    LaunchedEffect(menuPage) {
        if (menuPage != MoreMenuPage.Idle) lastMenuPage = menuPage
    }
    // 任意下拉菜单展开/收起时通知外层（横屏用于暂停自动隐藏计时）
    LaunchedEffect(menuPage) {
        onMenuOpenChange(menuPage != MoreMenuPage.Idle)
    }

    val menuItemPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)

    Row(verticalAlignment = Alignment.CenterVertically) {
        // 睡眠定时进行中：顶栏显示剩余时间，点击直接打开睡眠定时二级菜单页
        if (sleepTimerText.isNotEmpty()) {
            Text(
                text = sleepTimerText,
                color = Color(0xFFFFAB40),
                fontSize = 11.sp,
                modifier = Modifier
                    .padding(horizontal = 4.dp)
                    .clip(CircleShape)
                    .clickable { menuPage = MoreMenuPage.SleepTimer },
            )
        }
        // 更多：外观（二级菜单）/ 倍速（二级菜单）/ 均衡器 / 睡眠定时 / 下载 收进溢出菜单
        if (showMore) Box(
            modifier = Modifier.onGloballyPositioned { coords ->
                // 锚点取触发按钮的根坐标矩形（供玻璃菜单定位 + 自该角长出来）
                val topLeft = coords.localToRoot(Offset.Zero)
                moreMenuAnchor = IntRect(IntOffset(topLeft.x.toInt(), topLeft.y.toInt()), coords.size)
            },
        ) {
            IconButton(onClick = { menuPage = MoreMenuPage.Main }) {
                Box(
                    modifier = Modifier
                        .size(moreButtonSize)
                        .clip(CircleShape)
                        .background(moreContainerColor),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = moreIcon,
                        contentDescription = stringResource(R.string.player_more),
                        tint = moreIconColor,
                        modifier = Modifier.size(moreIconSize),
                    )
                }
            }
            // 更多：单一玻璃菜单，按 menuPage 原地切换页面（主菜单/倍速/元数据），
            // 切换时同一 overlay 就地更新内容，避免「旧菜单退场 + 新菜单进场」在锚点重叠闪烁
            NiGlassDropdownMenu(
                expanded = menuPage != MoreMenuPage.Idle,
                onDismissRequest = { menuPage = MoreMenuPage.Idle },
                anchorBounds = moreMenuAnchor,
                contentVersion = menuPage,
            ) {
                // 玻璃下拉菜单颜色按面板实际明暗自适应（浅色主题压在深色播放器上时自动转浅色字）
                val menuPalette = rememberNiAdaptiveContentColors()
                val onSurface = menuPalette.textPrimary
                val onSurfaceVariant = menuPalette.textSecondary
                // 根页 ↔ 二级页（倍速 / 外观 / 睡眠定时）：方向性横移淡入淡出 + 宽度沿用根页
                NiGlassMenuPage(
                    page = if (menuPage == MoreMenuPage.Idle) lastMenuPage else menuPage,
                    depthOf = { page ->
                        when (page) {
                            MoreMenuPage.Speed, MoreMenuPage.Appearance, MoreMenuPage.SleepTimer -> 1
                            MoreMenuPage.Idle, MoreMenuPage.Main -> 0
                        }
                    },
                ) { currentPage ->
                when (currentPage) {
                    MoreMenuPage.Main -> Column(modifier = Modifier.fillMaxWidth()) {
                        // 外观：子菜单入口，尾部显示当前主题名 + 展开箭头
                        if (audioStyle != null) {
                            DropdownMenuItem(
                                modifier = Modifier.fillMaxWidth(),
                                text = {
                                    Text(
                                        text = stringResource(R.string.player_appearance),
                                        fontSize = 14.sp,
                                        color = onSurface,
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Rounded.Palette,
                                        contentDescription = null,
                                        tint = onSurfaceVariant,
                                        modifier = Modifier.size(20.dp),
                                    )
                                },
                                trailingIcon = {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        Text(
                                            text = styleNameOf(audioStyle),
                                            color = onSurfaceVariant,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                        )
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                            contentDescription = null,
                                            tint = onSurfaceVariant.copy(alpha = 0.7f),
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                },
                                contentPadding = menuItemPadding,
                                onClick = { menuPage = MoreMenuPage.Appearance },
                            )
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                                thickness = 0.5.dp,
                                color = onSurface.copy(alpha = 0.08f),
                            )
                        }
                        // 倍速：子菜单入口，尾部显示当前档位 + 展开箭头
                        DropdownMenuItem(
                            modifier = Modifier.fillMaxWidth(),
                            text = {
                                Text(
                                    text = stringResource(R.string.player_speed_icon),
                                    fontSize = 14.sp,
                                    color = onSurface,
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.Speed,
                                    contentDescription = null,
                                    tint = onSurfaceVariant,
                                    modifier = Modifier.size(20.dp),
                                )
                            },
                            trailingIcon = {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        text = formatSpeedLabel(speedOptions[safeSpeedIndex]),
                                        color = onSurfaceVariant,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                    )
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                        contentDescription = null,
                                        tint = onSurfaceVariant.copy(alpha = 0.7f),
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            },
                            contentPadding = menuItemPadding,
                            onClick = { menuPage = MoreMenuPage.Speed },
                        )
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                            thickness = 0.5.dp,
                            color = onSurface.copy(alpha = 0.08f),
                        )
                        // 歌词：打开独立歌词面板（显示翻译 / 逐字高亮 / 来源切换 / 在线歌词）
                        if (lyricMenu.isPresentable) {
                            DropdownMenuItem(
                                modifier = Modifier.fillMaxWidth(),
                                text = {
                                    Text(
                                        text = stringResource(R.string.player_lyrics_menu),
                                        fontSize = 14.sp,
                                        color = onSurface,
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Rounded.Lyrics,
                                        contentDescription = null,
                                        tint = onSurfaceVariant,
                                        modifier = Modifier.size(20.dp),
                                    )
                                },
                                trailingIcon = {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        lyricMenu.selectedSource?.let { source ->
                                            val label = stringResource(source.labelRes) +
                                                if (lyricMenu.selectedWordTimed) {
                                                    " · " + stringResource(R.string.player_lyric_word_timed)
                                                } else {
                                                    ""
                                                }
                                            Text(
                                                text = label,
                                                color = onSurfaceVariant,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Medium,
                                            )
                                        }
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                            contentDescription = null,
                                            tint = onSurfaceVariant.copy(alpha = 0.7f),
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                },
                                contentPadding = menuItemPadding,
                                onClick = {
                                    menuPage = MoreMenuPage.Idle
                                    lyricMenu.onOpenLyrics()
                                },
                            )
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                                thickness = 0.5.dp,
                                color = onSurface.copy(alpha = 0.08f),
                            )
                        }
                        DropdownMenuItem(
                            modifier = Modifier.fillMaxWidth(),
                            text = {
                                Text(
                                    text = stringResource(R.string.player_metadata_match_title),
                                    fontSize = 14.sp,
                                    color = onSurface,
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.Search,
                                    contentDescription = null,
                                    tint = onSurfaceVariant,
                                    modifier = Modifier.size(20.dp),
                                )
                            },
                            contentPadding = menuItemPadding,
                            onClick = {
                                menuPage = MoreMenuPage.Idle
                                onOpenMetadataMatch()
                            },
                        )
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                            thickness = 0.5.dp,
                            color = onSurface.copy(alpha = 0.08f),
                        )
                        DropdownMenuItem(
                            modifier = Modifier.fillMaxWidth(),
                            text = {
                                Text(
                                    text = stringResource(R.string.player_equalizer),
                                    fontSize = 14.sp,
                                    color = onSurface,
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.Equalizer,
                                    contentDescription = null,
                                    tint = onSurfaceVariant,
                                    modifier = Modifier.size(20.dp),
                                )
                            },
                            contentPadding = menuItemPadding,
                            onClick = {
                                menuPage = MoreMenuPage.Idle
                                onEqualizer()
                            },
                        )
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                            thickness = 0.5.dp,
                            color = onSurface.copy(alpha = 0.08f),
                        )
                        // 睡眠定时：子菜单入口，计时中显示剩余时间 + 展开箭头
                        DropdownMenuItem(
                            modifier = Modifier.fillMaxWidth(),
                            text = {
                                Text(
                                    text = stringResource(R.string.player_sleep_timer),
                                    fontSize = 14.sp,
                                    color = onSurface,
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.Bedtime,
                                    contentDescription = null,
                                    tint = onSurfaceVariant,
                                    modifier = Modifier.size(20.dp),
                                )
                            },
                            trailingIcon = {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    if (sleepTimerText.isNotEmpty()) {
                                        Text(
                                            text = sleepTimerText,
                                            color = if (sleepTimer.isActive) {
                                                menuPalette.accent
                                            } else {
                                                onSurfaceVariant
                                            },
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                        )
                                    }
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                        contentDescription = null,
                                        tint = onSurfaceVariant.copy(alpha = 0.7f),
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            },
                            contentPadding = menuItemPadding,
                            onClick = { menuPage = MoreMenuPage.SleepTimer },
                        )
                        if (showDownload) {
                            DropdownMenuItem(
                                modifier = Modifier.fillMaxWidth(),
                                text = {
                                    Text(
                                        text = stringResource(R.string.player_download_icon),
                                        fontSize = 14.sp,
                                        color = onSurface,
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Rounded.Download,
                                        contentDescription = null,
                                        tint = onSurfaceVariant,
                                        modifier = Modifier.size(20.dp),
                                    )
                                },
                                contentPadding = menuItemPadding,
                                onClick = {
                                    menuPage = MoreMenuPage.Idle
                                    onDownload()
                                },
                            )
                        }
                        if (showExternalActions) {
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                                thickness = 0.5.dp,
                                color = onSurface.copy(alpha = 0.08f),
                            )
                            DropdownMenuItem(
                                modifier = Modifier.fillMaxWidth(),
                                text = {
                                    Text(
                                        text = stringResource(R.string.player_open_with),
                                        fontSize = 14.sp,
                                        color = onSurface,
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                                        contentDescription = null,
                                        tint = onSurfaceVariant,
                                        modifier = Modifier.size(20.dp),
                                    )
                                },
                                contentPadding = menuItemPadding,
                                onClick = {
                                    menuPage = MoreMenuPage.Idle
                                    onOpenWith()
                                },
                            )
                            DropdownMenuItem(
                                modifier = Modifier.fillMaxWidth(),
                                text = {
                                    Text(
                                        text = stringResource(R.string.player_share),
                                        fontSize = 14.sp,
                                        color = onSurface,
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Rounded.Share,
                                        contentDescription = null,
                                        tint = onSurfaceVariant,
                                        modifier = Modifier.size(20.dp),
                                    )
                                },
                                contentPadding = menuItemPadding,
                                onClick = {
                                    menuPage = MoreMenuPage.Idle
                                    onShare()
                                },
                            )
                        }
                    }
                    MoreMenuPage.Speed -> Column(modifier = Modifier.fillMaxWidth()) {
                        NiGlassMenuSubPageHeader(
                            title = stringResource(R.string.player_speed_menu_title),
                            backContentDescription = stringResource(R.string.player_back),
                            onBack = { menuPage = MoreMenuPage.Main },
                            palette = menuPalette,
                        )
                        speedOptions.forEachIndexed { idx, speed ->
                            MenuOptionItem(
                                label = formatSpeedLabel(speed),
                                selected = idx == safeSpeedIndex,
                                palette = menuPalette,
                                onClick = {
                                    menuPage = MoreMenuPage.Idle
                                    onSpeedSelect(idx)
                                },
                            )
                        }
                    }
                    MoreMenuPage.Appearance -> Column(modifier = Modifier.fillMaxWidth()) {
                        NiGlassMenuSubPageHeader(
                            title = stringResource(R.string.player_audio_appearance),
                            backContentDescription = stringResource(R.string.player_back),
                            onBack = { menuPage = MoreMenuPage.Main },
                            palette = menuPalette,
                        )
                        // 从枚举派生：新增外观时自动出现在菜单里，不必手工同步这份清单
                        AudioPlayerStyle.entries.forEach { option ->
                            MenuOptionItem(
                                label = styleNameOf(option),
                                selected = option == audioStyle,
                                palette = menuPalette,
                                onClick = {
                                    menuPage = MoreMenuPage.Idle
                                    onStyleSelect(option)
                                },
                            )
                        }
                    }
                    MoreMenuPage.SleepTimer -> Column(modifier = Modifier.fillMaxWidth()) {
                        NiGlassMenuSubPageHeader(
                            title = stringResource(R.string.player_sleep_timer),
                            backContentDescription = stringResource(R.string.player_back),
                            onBack = { menuPage = MoreMenuPage.Main },
                            palette = menuPalette,
                        )
                        SleepTimerMinuteOptions.forEach { minutes ->
                            MenuOptionItem(
                                label = stringResource(R.string.player_sleep_timer_minutes, minutes),
                                selected = false,
                                palette = menuPalette,
                                onClick = {
                                    menuPage = MoreMenuPage.Idle
                                    sleepTimer.onSelectMinutes(minutes)
                                },
                            )
                        }
                        if (sleepTimer.isActive) {
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
                                thickness = 0.5.dp,
                                color = menuPalette.divider,
                            )
                            MenuOptionItem(
                                label = stringResource(R.string.player_sleep_timer_off),
                                selected = false,
                                palette = menuPalette,
                                destructive = true,
                                onClick = {
                                    menuPage = MoreMenuPage.Idle
                                    sleepTimer.onCancel()
                                },
                            )
                        }
                    }
                    MoreMenuPage.Idle -> {}
                }
                }
            }
        }
    }
}

/**
 * 二级菜单的选项行：选中态为强调色胶囊底 + 强调色文字 + 勾选标记；
 * 底色与文字颜色短缓动过渡，勾选标记弹性缩放，按压沿用 Material 涟漪。
 */
@Composable
private fun MenuOptionItem(
    label: String,
    selected: Boolean,
    palette: NiAdaptiveContentColors,
    onClick: () -> Unit,
    destructive: Boolean = false,
) {
    val reduceMotion = LocalNiReduceMotion.current
    val colorSpec: FiniteAnimationSpec<Color> =
        if (reduceMotion) snap() else tween(MotionTokens.QUICK, easing = MotionTokens.easeStandard)
    val highlight by animateColorAsState(
        targetValue = if (selected && !destructive) palette.accent.copy(alpha = 0.16f) else Color.Transparent,
        animationSpec = colorSpec,
        label = "menuOptionHighlight",
    )
    val contentColor by animateColorAsState(
        targetValue = when {
            destructive -> palette.danger
            selected -> palette.accent
            else -> palette.textPrimary
        },
        animationSpec = colorSpec,
        label = "menuOptionText",
    )
    val checkProgress by animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = if (reduceMotion) snap() else MotionTokens.springPress,
        label = "menuOptionCheck",
    )
    val shape = RoundedCornerShape(12.dp)
    DropdownMenuItem(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp, vertical = 1.dp)
            .clip(shape)
            .background(highlight),
        text = {
            Text(
                text = label,
                fontSize = 14.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = contentColor,
            )
        },
        trailingIcon = if (destructive) {
            null
        } else {
            {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = null,
                    tint = palette.accent,
                    modifier = Modifier
                        .size(18.dp)
                        .graphicsLayer {
                            val scale = 0.6f + 0.4f * checkProgress
                            scaleX = scale
                            scaleY = scale
                            alpha = checkProgress
                        },
                )
            }
        },
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
        onClick = onClick,
    )
}

@Composable
internal fun TopBar(
    title: String,
    onBack: () -> Unit,
    onDownload: () -> Unit = {},
    onEqualizer: () -> Unit = {},
    speedOptions: List<Float> = listOf(1f),
    currentSpeedIndex: Int = 0,
    onSpeedSelect: (Int) -> Unit = {},
    showDownload: Boolean = true,
    sleepTimerText: String = "",
    sleepTimer: SleepTimerMenuControls = SleepTimerMenuControls(),
    showExternalActions: Boolean = false,
    onOpenWith: () -> Unit = {},
    onShare: () -> Unit = {},
    onOpenMetadataMatch: () -> Unit = {},
    chrome: ChromeSpec,
    audioStyle: AudioPlayerStyle? = null,
    onStyleSelect: (AudioPlayerStyle) -> Unit = {},
    lyricMenu: LyricMenuControls = LyricMenuControls(),
) {
    val onSurface = MaterialTheme.colorScheme.onSurface
    val backContainerColor = when (chrome.tint) {
        ChromeTint.MATERIAL -> onSurface.copy(alpha = 0.08f)
        ChromeTint.LIGHT_ON_DARK -> Color.Transparent
        ChromeTint.DARK_ON_LIGHT -> Color.Transparent
    }
    val iconTint = when (chrome.tint) {
        ChromeTint.MATERIAL -> onSurface.copy(alpha = 0.8f)
        ChromeTint.LIGHT_ON_DARK -> Color.White.copy(alpha = 0.9f)
        ChromeTint.DARK_ON_LIGHT -> ChromeDarkInk.copy(alpha = 0.9f)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(backContainerColor),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = stringResource(R.string.player_back),
                    tint = iconTint,
                )
            }
        }

        // 标题：空标题时（无此场景）不显示占位文本，用 Spacer 维持两端按钮间距
        if (title.isNotEmpty()) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = when (chrome.tint) {
                    ChromeTint.MATERIAL -> onSurface.copy(alpha = 0.9f)
                    ChromeTint.LIGHT_ON_DARK -> Color.White.copy(alpha = 0.9f)
                    ChromeTint.DARK_ON_LIGHT -> ChromeDarkInk.copy(alpha = 0.9f)
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        } else {
            Spacer(modifier = Modifier.weight(1f))
        }

        TopBarActions(
            onDownload = onDownload,
            onEqualizer = onEqualizer,
            speedOptions = speedOptions,
            currentSpeedIndex = currentSpeedIndex,
            onSpeedSelect = onSpeedSelect,
            showDownload = showDownload,
            sleepTimerText = sleepTimerText,
            sleepTimer = sleepTimer,
            showExternalActions = showExternalActions,
            onOpenWith = onOpenWith,
            onShare = onShare,
            chrome = chrome,
            audioStyle = audioStyle,
            onStyleSelect = onStyleSelect,
            onOpenMetadataMatch = onOpenMetadataMatch,
            lyricMenu = lyricMenu,
        )
    }
}

/** 倍速文字标签：整数档省略小数（1.0x、1.25x）。 */
internal fun formatSpeedLabel(speed: Float): String {
    return if (speed % 1f == 0f) {
        "${speed.toInt()}x"
    } else {
        "${speed}x"
    }
}


