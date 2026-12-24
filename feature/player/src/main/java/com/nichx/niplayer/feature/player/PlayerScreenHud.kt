package com.nichx.niplayer.feature.player

import android.content.res.Configuration
import android.graphics.Bitmap
import android.media.AudioManager
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.BatteryFull
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import com.nichx.niplayer.designsystem.motion.LocalNiReduceMotion
import com.nichx.niplayer.designsystem.theme.MotionTokens
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nichx.niplayer.player.kernel.PlaybackState
import com.nichx.niplayer.player.kernel.PlaylistItem
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.abs


internal val AbLoopColorA = Color(0xFFFFAB40)
internal val AbLoopColorB = Color(0xFFFF5252)

/** 进度条固定触摸区高度：拖动时轨道/拇指放大后仍完整容纳。 */
internal val ProgressBarHeight = 24.dp

/** 进度条两端留白：保证拇指在 0/1 位置与放大后都完整可见。 */
internal val ProgressThumbPadding = 10.dp

/** 静置轨道高度。 */
private val ProgressTrackHeight = 4.dp

/** 拖动时轨道加粗倍数。 */
private const val ProgressTrackPressedScale = 1.5f

/** 拖动时拇指放大倍数。 */
private const val ProgressThumbPressedScale = 1.25f

@Composable
internal fun PlayerProgressBar(
    positionFraction: Float,
    bufferedFraction: Float,
    durationMs: Long,
    abLoopA: Long?,
    abLoopB: Long?,
    onSeek: (Float) -> Unit,
    onSeekFinished: () -> Unit,
    onDragFractionChange: (Float?) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val isDragging = remember { mutableStateOf(false) }
    var dragFraction by remember { mutableStateOf(0f) }
    val primary = MaterialTheme.colorScheme.primary
    val primaryDark = MaterialTheme.colorScheme.primary

    val displayFraction = if (isDragging.value) dragFraction else positionFraction
    // 按下态动画：轨道加粗 + 拇指放大（MediumBouncy 轻微过冲回弹）
    val pressProgress by animateFloatAsState(
        targetValue = if (isDragging.value) 1f else 0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow,
        ),
        label = "progressPress",
    )
    // pointerInput(Unit) 不会随重组更新闭包：回调必须走 rememberUpdatedState 取最新值，
    // 否则进度条首次组合时 durationMs 仍为 0，onSeek 闭包里 `durationMs > 0` 恒为 false，
    // 松手落点被吞掉 → 拖动/点击看起来无效并跳回原位。
    val currentOnSeek by rememberUpdatedState(onSeek)
    val currentOnSeekFinished by rememberUpdatedState(onSeekFinished)
    val currentOnDragFractionChange by rememberUpdatedState(onDragFractionChange)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(ProgressBarHeight)
            // 无障碍（UX-3，2026-09-22）：本进度条是自绘 Canvas + pointerInput，
            // 原先没有任何语义信息 —— TalkBack 读不出「当前进度 / 总时长」，
            // 也无法用无障碍手势调节（视障用户完全无法 seek）。
            // 补三件事：进度范围、可读的当前值文本、可设置进度的动作。
            .semantics {
                progressBarRangeInfo = ProgressBarRangeInfo(
                    current = positionFraction.coerceIn(0f, 1f),
                    range = 0f..1f,
                )
                if (durationMs > 0) {
                    stateDescription = "${formatDuration((positionFraction * durationMs).toLong())} / " +
                        formatDuration(durationMs)
                }
                setProgress { target ->
                    currentOnSeek(target.coerceIn(0f, 1f))
                    currentOnSeekFinished()
                    true
                }
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val padding = ProgressThumbPadding.toPx()
                    fun fractionOf(x: Float): Float {
                        val trackWidth = size.width - padding * 2f
                        if (trackWidth <= 0f) return 0f
                        return ((x - padding) / trackWidth).coerceIn(0f, 1f)
                    }
                    isDragging.value = true
                    dragFraction = fractionOf(down.position.x)
                    currentOnDragFractionChange(dragFraction)
                    down.consume()

                    var released = false
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Main)
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) {
                            released = true
                            break
                        }
                        if (change.positionChanged()) {
                            dragFraction = fractionOf(change.position.x)
                            currentOnDragFractionChange(dragFraction)
                            change.consume()
                        }
                    }
                    isDragging.value = false
                    // 松手才落点（拖动期间只做预览：进度条跟随 + 取帧），
                    // 与横滑快进同一策略 —— 反复 seek 会让网络源不停 flush 进 Buffering。
                    // 手势被取消（指针丢失）时只清理预览，不提交 seek。
                    currentOnDragFractionChange(null)
                    if (released) {
                        currentOnSeek(dragFraction)
                        currentOnSeekFinished()
                    }
                }
            },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val paddingPx = ProgressThumbPadding.toPx()
            val trackWidth = (size.width - paddingPx * 2f).coerceAtLeast(0f)
            val centerY = size.height / 2f
            val trackHeight = lerp(
                ProgressTrackHeight.toPx(),
                ProgressTrackHeight.toPx() * ProgressTrackPressedScale,
                pressProgress.coerceIn(0f, 1f),
            )
            val cornerRadius = trackHeight / 2f
            val trackTop = centerY - trackHeight / 2f

            drawRoundRect(
                color = Color.White.copy(alpha = 0.12f),
                topLeft = Offset(paddingPx, trackTop),
                size = Size(trackWidth, trackHeight),
                cornerRadius = CornerRadius(cornerRadius, cornerRadius),
            )

            if (bufferedFraction > 0f) {
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.2f),
                    topLeft = Offset(paddingPx, trackTop),
                    size = Size(trackWidth * bufferedFraction.coerceIn(0f, 1f), trackHeight),
                    cornerRadius = CornerRadius(cornerRadius, cornerRadius),
                )
            }

            val display = displayFraction.coerceIn(0f, 1f)
            if (display > 0f) {
                val gradient = Brush.horizontalGradient(
                    colors = listOf(primaryDark, primary),
                    startX = paddingPx,
                    endX = paddingPx + trackWidth * display,
                )
                drawRoundRect(
                    brush = gradient,
                    topLeft = Offset(paddingPx, trackTop),
                    size = Size(trackWidth * display, trackHeight),
                    cornerRadius = CornerRadius(cornerRadius, cornerRadius),
                )
            }

            val a = abLoopA
            val b = abLoopB
            if (a != null && b != null && b > a && durationMs > 0) {
                val aX = paddingPx + (a.toFloat() / durationMs).coerceIn(0f, 1f) * trackWidth
                val bX = paddingPx + (b.toFloat() / durationMs).coerceIn(0f, 1f) * trackWidth
                drawRoundRect(
                    color = AbLoopColorA.copy(alpha = 0.4f),
                    topLeft = Offset(aX, trackTop),
                    size = Size((bX - aX).coerceAtLeast(2f), trackHeight),
                    cornerRadius = CornerRadius(cornerRadius, cornerRadius),
                )
                drawCircle(
                    color = AbLoopColorA,
                    radius = 4.dp.toPx(),
                    center = Offset(aX, centerY),
                )
                drawCircle(
                    color = AbLoopColorB,
                    radius = 4.dp.toPx(),
                    center = Offset(bX, centerY),
                )
            }

            val thumbX = paddingPx + trackWidth * display
            val thumbCenter = Offset(thumbX, centerY)
            val thumbScale = 1f + (ProgressThumbPressedScale - 1f) * pressProgress
            // 按下时的拇指光晕
            if (pressProgress > 0f) {
                drawCircle(
                    color = primary.copy(alpha = 0.18f * pressProgress.coerceIn(0f, 1f)),
                    radius = 8.dp.toPx() * thumbScale * 1.8f,
                    center = thumbCenter,
                )
            }
            drawCircle(
                color = Color.White,
                radius = 7.dp.toPx() * thumbScale,
                center = thumbCenter,
            )
            drawCircle(
                color = primary,
                radius = 6.dp.toPx() * thumbScale,
                center = thumbCenter,
            )
            drawCircle(
                color = Color.White,
                radius = 5.dp.toPx() * thumbScale,
                center = thumbCenter,
            )
        }
    }
}

@Composable
internal fun LockedOverlay(onToggleLock: () -> Unit) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        IconButton(
            onClick = onToggleLock,
            modifier = Modifier
                .size(72.dp)
                .clip(RoundedCornerShape(36.dp))
                .background(Color.Black.copy(alpha = 0.5f)),
        ) {
            Icon(
                imageVector = Icons.Rounded.Lock,
                contentDescription = stringResource(R.string.player_unlock),
                tint = Color.White,
                modifier = Modifier.size(36.dp),
            )
        }
    }
}

/** 单个 HUD 按钮的配置描述。 */
internal data class HudButtonConfig(
    val id: String,
    val icon: ImageVector,
    val contentDescription: String,
    val tint: Color = Color.White,
    val iconSize: Dp = 24.dp,
    val order: Int = 0,
    val side: HudButtonSide = HudButtonSide.LEFT,
    val enabled: Boolean = true,
    val onClick: () -> Unit = {},
    val onLongClick: (() -> Unit)? = null,
)

internal enum class HudButtonSide { LEFT, RIGHT }

/** 垂直排列的 HUD 按钮列（左列/右列），由配置列表驱动渲染。
 *
 * 高度自适应用于防止「把全部按钮放到一侧」时溢出 / 错位：
 * - 竖屏 ([portrait] = true)：按钮列在画面中下部区域垂直居中，区域下方预留底栏高度；
 * - 横屏 ([portrait] = false)：整屏垂直居中；
 * - 当某侧按钮太多而放不下时，先收缩按钮间距，再按单侧数量上限截断
 *   （横屏 3 个 / 竖屏 4 个；竖屏可用高度不足时还会进一步收缩），保证任何排布都不超出屏幕。
 */
@Composable
internal fun HudButtonColumn(
    configs: List<HudButtonConfig>,
    side: HudButtonSide,
    modifier: Modifier = Modifier,
    portrait: Boolean = false,
) {
    val sideConfigs = configs.filter { it.side == side }.sortedBy { it.order }
    val density = LocalDensity.current
    // 列占满整屏（fillMaxSize），用 side 把按钮固定在左/右边缘并垂直居中，
    // 保证约束高度可测（用于自适应间距/单边数量限制）。
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val fullH = with(density) { constraints.maxHeight.toDp() }
        // 底部为进度条与控制区，需预留空间避免按钮被遮挡/顶出屏幕
        val bottomReserve = if (portrait) 176.dp else 24.dp
        // 竖屏中部区域底部起点（按钮集中在中下部分，避开顶部挖孔与画面中心）
        val bandTop = if (portrait) fullH * 0.40f else 0.dp
        val avail = (fullH - bottomReserve - bandTop).coerceAtLeast(0.dp)

        val btn = 48.dp
        val minGap = 8.dp
        val idealGap = 12.dp
        val n = sideConfigs.size
        // 每侧数量硬上限：横屏 3 个、竖屏 4 个（仍会按可用高度进一步收缩以免溢出）
        val maxPerSide = if (portrait) 4 else 3
        // 间距自适应：优先 12dp，拥挤则收缩，下限 8dp
        val gap = when {
            n <= 1 -> 0.dp
            else -> maxOf(minGap, minOf((avail - btn * n) / (n - 1), idealGap))
        }
        // 单边数量限制：横屏 3 / 竖屏 4；仍放不下时再收缩到可容纳数
        val canFitAll = n <= 1 || (n <= maxPerSide && btn * n + minGap * (n - 1) <= avail)
        val shown = if (canFitAll) sideConfigs
        else sideConfigs.take(
            minOf(maxPerSide, ((avail + minGap).value / (btn + minGap).value).toInt().coerceAtLeast(1)),
        )

        val colHeight = btn * shown.size + gap * (shown.size - 1)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = bandTop, bottom = bottomReserve)
                .padding(horizontal = if (side == HudButtonSide.LEFT) 16.dp else 16.dp),
            contentAlignment = if (side == HudButtonSide.LEFT) Alignment.CenterStart else Alignment.CenterEnd,
        ) {
            Column(
                modifier = Modifier
                    .width(48.dp)
                    .height(colHeight),
                verticalArrangement = Arrangement.spacedBy(gap),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                shown.forEachIndexed { _, cfg ->
                    // 禁用的按钮：颜色弱化 + 忽略点击/长按
                    val effTint = if (cfg.enabled) cfg.tint else cfg.tint.copy(alpha = 0.35f)
                    // 禁用态（enabled=false）时用空操作：按钮可见但不响应点击
                    val noop: () -> Unit = {}
                    val effClick: () -> Unit = if (cfg.enabled) cfg.onClick else noop
                    if (cfg.onLongClick != null) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .playerHudGlass()
                                .combinedClickable(
                                    onClick = effClick,
                                    onLongClick = if (cfg.enabled) cfg.onLongClick else null,
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = cfg.icon,
                                contentDescription = cfg.contentDescription,
                                tint = effTint,
                                modifier = Modifier.size(cfg.iconSize),
                            )
                        }
                    } else {
                        PlayerHudButton(onClick = effClick) {
                            Icon(
                                imageVector = cfg.icon,
                                contentDescription = cfg.contentDescription,
                                tint = effTint,
                                modifier = Modifier.size(cfg.iconSize),
                            )
                        }
                    }
                }
            }
        }
    }
}

// ===== 控件 HUD 按钮材质 =====
// 按用户要求回退按钮材质（仅保留弹窗材质修改）：中部侧边按钮恢复为原始生硬的半透明黑色
// 圆底（alpha=0.35），不使用玻璃描边，保持与改动前一致的视觉。
internal val HudButtonBg = Color.Black.copy(alpha = 0.35f)

/** 统一 HUD 圆形按钮外框：圆角裁剪 + 半透明黑色圆底。 */
internal fun Modifier.playerHudGlass(): Modifier = this
    .clip(CircleShape)
    .background(HudButtonBg)

/**
 * 统一 HUD 圆形按钮（单次点击）。用于旋转/去黑边/截图等功能按钮。
 * 图标颜色、尺寸、内容由调用方通过 [content] 提供，保证所有 HUD 按钮视觉一致。
 */
@Composable
internal fun PlayerHudButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier = modifier
            .size(48.dp)
            .playerHudGlass()
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
        content = content,
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun PlayerControllerLayer(
    title: String,
    state: PlaybackState,
    // P0-1 结构改造（2026-09-22）：下面三个是每 500ms 变化的播放进度 / 缓冲 / 网速。
    // 原先以 Long 直接传入，本层每次重组都会收到新值 —— 即便其余参数全等也永远无法跳过，
    // 于是播放中整层（全部 HUD 按钮、菜单、OSD）每秒被重组 2 次。
    // 改为传 StateFlow，由内部叶子组件自行 collect，把高频重组收敛到那几个组件。
    positionMsFlow: StateFlow<Long>,
    durationMs: Long,
    bufferedMsFlow: StateFlow<Long>,
    networkSpeedFlow: StateFlow<Long>,
    speedIndex: Int,
    abLoopA: Long?,
    abLoopB: Long?,
    speedLabel: String,
    scaleIndex: Int,
    playlistInfo: String,
    playlist: List<PlaylistItem>,
    currentIndex: Int,
    sleepTimerText: String,
    previousMusicVolume: Int,
    onPreviousMusicVolumeChange: (Int) -> Unit,
    onBack: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeek: (Float) -> Unit,
    onSeekFinished: () -> Unit,
    onToggleSpeedMenu: () -> Unit,
    onToggleMoreMenu: () -> Unit,
    onToggleAudioTrackMenu: () -> Unit,
    onCycleScale: () -> Unit,
    onAddSubtitle: () -> Unit,
    onSearchSubtitle: () -> Unit,
    onToggleLock: () -> Unit,
    onSkipPrevious: () -> Unit,
    onSkipNext: () -> Unit,
    onRewind: () -> Unit,
    onForward: () -> Unit,
    onScreenshot: () -> Unit,
    onSleepTimer: () -> Unit,
    onMediaInfo: () -> Unit,
    onLongPressSpeed: () -> Unit,
    onShowAbLoopDialog: () -> Unit,
    onQuickToggleAbLoop: () -> Unit,
    blackBarCropActive: Boolean = false,
    onToggleBlackBarCrop: () -> Unit = {},
    onPlayAtIndex: (Int) -> Unit,
    onTogglePlaylistDialog: () -> Unit,
    pipEnabled: Boolean = false,
    onPictureInPicture: () -> Unit = {},
    onDownload: () -> Unit = {},
    /** 本地文件（已下载/缓存直链）来源时为 false，隐藏下载按钮。 */
    showDownload: Boolean = true,
    /** 已按用户自定义好的 HUD 按钮配置（含所在侧与序），用于渲染左右列。 */
    hudButtons: List<HudButtonConfig> = emptyList(),
    /** 双指缩放是否处于放大态：为 true 时在进度条正上方显示「还原」按钮。 */
    zoomActive: Boolean = false,
    onResetZoom: () -> Unit = {},
    /** 底部控制栏要渲染的功能按钮 id（由「控制栏自定义」决定，已按 order 排序）。 */
    bottomEntryIds: List<String> = emptyList(),
    /**
     * 任意功能 id → HUD 按钮配置。让底栏能够渲染 HUD 类功能（旋转/截图/画中画…），
     * 与 HUD 列/「更多」菜单互为通用，从而实现「除播放控制外任意功能可放任意位置」。
     */
    ctrlButton: @Composable (String) -> HudButtonConfig? = { null },
    /** 拖动进度条跟手预览帧来源（由进度行叶子组件自行订阅，避免整层重组）。 */
    seekPreviewFlow: StateFlow<Bitmap?>,
    /** 预览气泡按片源宽高比渲染，避免竖屏/宽银幕片源留黑边。 */
    previewAspectRatio: Float = 16f / 9f,
    /**
     * 横滑快进拖动期间的目标进度（0..1）。非空时底部进度条跟随手指预览，
     * 而不是显示真实播放位置（拖动期间不下发 seek，位置本身不动）。
     */
    previewFraction: Float? = null,
    /** 拖动进度条时的目标位置（ms）：取实时预览帧（与横滑快进共用同一预览通道）。 */
    onSeekPreview: (Long) -> Unit = {},
    /** 拖动进度条松手：停止取帧（保留最后一帧，OSD 收起时清理）。 */
    onSeekPreviewEnd: () -> Unit = {},
) {
    val context = LocalContext.current
    val audioManager = remember { context.getSystemService(AudioManager::class.java) }

    val isPortrait = LocalConfiguration.current.orientation == Configuration.ORIENTATION_PORTRAIT

    var clockText by remember { mutableStateOf(formatClock()) }
    var batteryLevel by remember { mutableIntStateOf(getBatteryLevel(context)) }
    LaunchedEffect(Unit) {
        while (true) {
            clockText = formatClock()
            batteryLevel = getBatteryLevel(context)
            delay(30_000)
        }
    }

    Box(Modifier.fillMaxSize()) {

        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .height(120.dp)
                .background(
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            Color.Black.copy(alpha = 0.65f),
                            Color.Black.copy(alpha = 0.0f),
                        ),
                    ),
                ),
        )

        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(160.dp)
                .background(
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            Color.Black.copy(alpha = 0.0f),
                            Color.Black.copy(alpha = 0.7f),
                        ),
                    ),
                ),
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                // 用稳定的挖孔安全区替代 statusBarsPadding：进入播放页时系统栏是带动画收起的，
                // statusBars 的 inset 会逐帧变化，导致顶部控件先被顶到靠下位置、再升回最顶部；
                // displayCutout 是硬件挖孔 inset，系统栏隐藏时保持不变，控件从首帧就停在最终位置
                .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Top))
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(44.dp)) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = stringResource(R.string.player_back),
                    tint = Color.White,
                    modifier = Modifier.size(26.dp),
                )
            }
            Text(
                text = title,
                color = Color.White,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 8.dp),
            )
            // A-B 循环指示（竖屏空间紧张时隐藏）
            if (abLoopA != null && abLoopB != null && abLoopB > abLoopA && !isPortrait) {
                Icon(
                    imageVector = AbLoopIcon,
                    contentDescription = null,
                    tint = Color(0xFFFFAB40),
                    modifier = Modifier.size(20.dp),
                )
            }

            // P0-1 结构改造：网速每 500ms 变化，订阅收敛到本组件内部，
            // 避免把整个 PlayerControllerLayer 拖成每 500ms 重组一次。
            NetworkSpeedLabel(
                networkSpeedFlow = networkSpeedFlow,
                visible = !isPortrait,
            )

            Box(
                modifier = Modifier.width(48.dp).padding(horizontal = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = clockText,
                    color = Color.White,
                    fontSize = 12.sp,
                )
            }

            if (batteryLevel >= 0) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 4.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.BatteryFull,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(2.dp))
                    Text(
                        text = "$batteryLevel%",
                        color = Color.White,
                        fontSize = 11.sp,
                    )
                }
            }

            if (sleepTimerText.isNotEmpty()) {
                Text(
                    text = sleepTimerText,
                    color = Color(0xFFFFAB40),
                    fontSize = 11.sp,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }

            IconButton(onClick = onToggleMoreMenu, modifier = Modifier.size(44.dp)) {
                Icon(
                    imageVector = Icons.Rounded.MoreVert,
                    contentDescription = stringResource(R.string.player_more),
                    tint = Color.White,
                    modifier = Modifier.size(24.dp),
                )
            }
        }

        // 中部 HUD 侧边按钮（拱形左右列）：由配置驱动的按钮自由分布在左右列，
        // 每列自适应高度 + 单边数量限制，即使把全部按钮放到一侧也不会溢出 / 错位。
        Box(
            modifier = Modifier
                .fillMaxSize()
                .align(Alignment.TopCenter),
        ) {
            HudButtonColumn(
                configs = hudButtons,
                side = HudButtonSide.LEFT,
                modifier = Modifier.align(Alignment.CenterStart),
                portrait = isPortrait,
            )
            HudButtonColumn(
                configs = hudButtons,
                side = HudButtonSide.RIGHT,
                modifier = Modifier.align(Alignment.CenterEnd),
                portrait = isPortrait,
            )
        }

        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                // 底部挖孔 inset 是硬件稳定值，系统栏隐藏时不变化，避免进入时被导航栏顶起再下移的跳变
                .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Bottom))
                .padding(horizontal = 12.dp, vertical = 6.dp),
        ) {
            // 双指缩放还原：放大态下在进度条正上方居中显示（随控件一起显隐）
            if (zoomActive) {
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(20.dp))
                            .background(Color.Black.copy(alpha = 0.55f))
                            .clickable { onResetZoom() }
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.player_zoom_reset),
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
            }

            // P0-1 结构改造：进度条与时间文本是播放器里唯一必须每 500ms 刷新的部分。
            // 订阅收敛到 PlayerProgressInline 内部，使本层其余内容（HUD 按钮、菜单、OSD）
            // 不再因进度变化而重组。时间放在进度条两侧以降低底栏高度。
            PlayerProgressInline(
                positionMsFlow = positionMsFlow,
                bufferedMsFlow = bufferedMsFlow,
                durationMs = durationMs,
                abLoopA = abLoopA,
                abLoopB = abLoopB,
                onSeek = onSeek,
                onSeekFinished = onSeekFinished,
                previewFractionOverride = previewFraction,
                seekPreviewFlow = seekPreviewFlow,
                previewAspectRatio = previewAspectRatio,
                onSeekPreview = onSeekPreview,
                onSeekPreviewEnd = onSeekPreviewEnd,
            )

            Spacer(Modifier.height(6.dp))

            if (isPortrait) {
                // 竖屏：功能按钮行（≤7 个均匀分布，超出可横向滑动）+ 核心播放控制行
                val fnCount = bottomEntryIds.count { it != "bar_playback" }
                val fnScrollable = fnCount > 7
                BottomFunctionButtons(
                    ids = bottomEntryIds,
                    ctrlButton = ctrlButton,
                    speedIndex = speedIndex,
                    speedLabel = speedLabel,
                    scaleIndex = scaleIndex,
                    showDownload = showDownload,
                    playlist = playlist,
                    audioManager = audioManager,
                    previousMusicVolume = previousMusicVolume,
                    onPreviousMusicVolumeChange = onPreviousMusicVolumeChange,
                    onToggleSpeedMenu = onToggleSpeedMenu,
                    onCycleScale = onCycleScale,
                    onDownload = onDownload,
                    onToggleAudioTrackMenu = onToggleAudioTrackMenu,
                    onAddSubtitle = onAddSubtitle,
                    onTogglePlaylistDialog = onTogglePlaylistDialog,
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(
                            if (fnScrollable) {
                                Modifier.horizontalScroll(rememberScrollState())
                            } else {
                                Modifier
                            },
                        )
                        .padding(horizontal = 8.dp),
                    arrangement = if (fnScrollable) Arrangement.Start else Arrangement.SpaceEvenly,
                )

                Spacer(Modifier.height(6.dp))

                // 第二行：核心播放控制（默认居中；「播放控制」位于最左时整行靠左）
                PlaybackControlsRow(
                    state = state,
                    hasEpisodes = playlist.size > 1,
                    onSkipPrevious = onSkipPrevious,
                    onRewind = onRewind,
                    onTogglePlayPause = onTogglePlayPause,
                    onForward = onForward,
                    onSkipNext = onSkipNext,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                    arrangement = if (bottomEntryIds.firstOrNull() == "bar_playback") {
                        Arrangement.Start
                    } else {
                        Arrangement.Center
                    },
                )
            } else {
                // 横屏：与编辑器一致——「播放控制」居中时左侧按钮左对齐、右侧按钮右对齐；
                // 「播放控制」最左时功能按钮右对齐
                val playIdx = bottomEntryIds.indexOf("bar_playback")
                val before = if (playIdx > 0) bottomEntryIds.subList(0, playIdx) else emptyList()
                val after =
                    if (playIdx >= 0) bottomEntryIds.subList(playIdx + 1, bottomEntryIds.size) else emptyList()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (playIdx == 0) {
                        // 最左：播放控制贴左，功能按钮右对齐
                        PlaybackControlsRow(
                            state = state,
                            hasEpisodes = playlist.size > 1,
                            onSkipPrevious = onSkipPrevious,
                            onRewind = onRewind,
                            onTogglePlayPause = onTogglePlayPause,
                            onForward = onForward,
                            onSkipNext = onSkipNext,
                        )
                        Spacer(Modifier.weight(1f))
                        if (after.isNotEmpty()) {
                            BottomFunctionButtons(
                                ids = after,
                                ctrlButton = ctrlButton,
                                speedIndex = speedIndex,
                                speedLabel = speedLabel,
                                scaleIndex = scaleIndex,
                                showDownload = showDownload,
                                playlist = playlist,
                                audioManager = audioManager,
                                previousMusicVolume = previousMusicVolume,
                                onPreviousMusicVolumeChange = onPreviousMusicVolumeChange,
                                onToggleSpeedMenu = onToggleSpeedMenu,
                                onCycleScale = onCycleScale,
                                onDownload = onDownload,
                                onToggleAudioTrackMenu = onToggleAudioTrackMenu,
                                onAddSubtitle = onAddSubtitle,
                                onTogglePlaylistDialog = onTogglePlaylistDialog,
                            )
                        }
                    } else {
                        // 居中：左区左对齐 · 播放控制居中 · 右区右对齐
                        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                            if (before.isNotEmpty()) {
                                BottomFunctionButtons(
                                    ids = before,
                                    ctrlButton = ctrlButton,
                                    speedIndex = speedIndex,
                                    speedLabel = speedLabel,
                                    scaleIndex = scaleIndex,
                                    showDownload = showDownload,
                                    playlist = playlist,
                                    audioManager = audioManager,
                                    previousMusicVolume = previousMusicVolume,
                                    onPreviousMusicVolumeChange = onPreviousMusicVolumeChange,
                                    onToggleSpeedMenu = onToggleSpeedMenu,
                                    onCycleScale = onCycleScale,
                                    onDownload = onDownload,
                                    onToggleAudioTrackMenu = onToggleAudioTrackMenu,
                                    onAddSubtitle = onAddSubtitle,
                                    onTogglePlaylistDialog = onTogglePlaylistDialog,
                                )
                            }
                        }
                        PlaybackControlsRow(
                            state = state,
                            hasEpisodes = playlist.size > 1,
                            onSkipPrevious = onSkipPrevious,
                            onRewind = onRewind,
                            onTogglePlayPause = onTogglePlayPause,
                            onForward = onForward,
                            onSkipNext = onSkipNext,
                        )
                        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                            if (after.isNotEmpty()) {
                                BottomFunctionButtons(
                                    ids = after,
                                    ctrlButton = ctrlButton,
                                    speedIndex = speedIndex,
                                    speedLabel = speedLabel,
                                    scaleIndex = scaleIndex,
                                    showDownload = showDownload,
                                    playlist = playlist,
                                    audioManager = audioManager,
                                    previousMusicVolume = previousMusicVolume,
                                    onPreviousMusicVolumeChange = onPreviousMusicVolumeChange,
                                    onToggleSpeedMenu = onToggleSpeedMenu,
                                    onCycleScale = onCycleScale,
                                    onDownload = onDownload,
                                    onToggleAudioTrackMenu = onToggleAudioTrackMenu,
                                    onAddSubtitle = onAddSubtitle,
                                    onTogglePlaylistDialog = onTogglePlaylistDialog,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 网速标签（P0-1 结构改造，2026-09-22）。
 *
 * 单独抽出，把 [networkSpeedFlow] 的每 500ms 订阅收敛在本组件作用域内。
 * 若直接在 [PlayerControllerLayer] 主体读取，整层（HUD 按钮、菜单、OSD）都会被拖成
 * 每秒重组 2 次。本地文件源下速度恒为 0，本组件不渲染任何内容。
 */
@Composable
private fun NetworkSpeedLabel(
    networkSpeedFlow: StateFlow<Long>,
    visible: Boolean,
) {
    val networkSpeed by networkSpeedFlow.collectAsStateWithLifecycle()
    if (networkSpeed > 0L && visible) {
        Text(
            text = formatNetworkSpeed(networkSpeed),
            color = Color.White.copy(alpha = 0.65f),
            fontSize = 11.sp,
            modifier = Modifier.padding(horizontal = 6.dp),
        )
    }
}

/** 视频播放位置的上报周期（ms）：进度展示按等长线性补间抹平台阶。 */
private const val VideoPositionTickMs = 500

/**
 * seek 吸附阈值：单次位置变化超过总时长的该占比，即视为不连续（seek / 快进），
 * 进度条直接吸附而不补间。用「占总时长比例」而非绝对毫秒判定，好处是与倍速无关 ——
 * 正常播放每 tick 前进量 ≈ tick 周期，占比极小；而 seek 往往是大跨度跳变。
 */
private const val PositionJumpSnapFraction = 0.03f

/**
 * 拖动进度条松手后，进度条继续停留在目标位置的时长（ms）。
 *
 * seek 落点不是瞬时的（远程源尤其），若松手即把显示交还给实时位置，进度条会先弹回旧位置、
 * 等 seek 落地后再跳过去。这里用略长于位置刷新周期（[VideoPositionTickMs]）的保持时间兜底，
 * 既不出现回弹，也不会卡在预览位置。
 */
private const val SeekReleaseHoldMs = 600L

/**
 * 单手布局用的进度行：时间显示在进度条两侧（当前时间在左、剩余时间在右），
 * 省去独立的时间行，从而降低底部控制栏高度。
 */
@Composable
private fun PlayerProgressInline(
    positionMsFlow: StateFlow<Long>,
    bufferedMsFlow: StateFlow<Long>,
    durationMs: Long,
    abLoopA: Long?,
    abLoopB: Long?,
    onSeek: (Float) -> Unit,
    onSeekFinished: () -> Unit,
    /** 外部（横滑快进手势）传入的目标进度预览；非空时优先于内部拖条预览与平滑位置。 */
    previewFractionOverride: Float? = null,
    /** 拖动进度条跟手预览帧来源。 */
    seekPreviewFlow: StateFlow<Bitmap?>,
    /** 预览气泡按片源宽高比渲染。 */
    previewAspectRatio: Float = 16f / 9f,
    /** 拖动进度条时的目标位置（ms）：用于取预览帧（与横滑快进同一套实时画面预览）。 */
    onSeekPreview: (Long) -> Unit = {},
    /** 拖动进度条松手：停止取帧（保留最后一帧，由 OSD 收起时清理）。 */
    onSeekPreviewEnd: () -> Unit = {},
) {
    val positionMs by positionMsFlow.collectAsStateWithLifecycle()
    val bufferedMs by bufferedMsFlow.collectAsStateWithLifecycle()
    val seekPreview by seekPreviewFlow.collectAsStateWithLifecycle()
    // 拖动进度条时记录预览位置（fraction），两侧时间跟随显示目标时间
    var dragFractionPreview by remember { mutableStateOf<Float?>(null) }
    // 气泡退出动画期间仍需要最后一个拖动位置来定位
    var lastDragFraction by remember { mutableFloatStateOf(0f) }
    // 松手后短暂保留拖动预览位置：seek 落点需要时间（网络源尤其），立刻清掉会让进度条
    // 先弹回旧位置、等 seek 落地后再跳过去。计数作为"重新计时"的信号。
    var releaseHold by remember { mutableIntStateOf(0) }
    LaunchedEffect(releaseHold) {
        if (releaseHold > 0) {
            delay(SeekReleaseHoldMs)
            dragFractionPreview = null
        }
    }
    val reducedMotion = LocalNiReduceMotion.current

    // 进度平滑 + seek 吸附（BUG 修复）。
    //
    // 为什么平滑：位置每 ~500ms 才更新一次（NxMedia3Player.positionTicker），直接绑 UI 会
    // 一格格跳，故对**连续前进**做等长线性补间抹平台阶（只在叶子层做，不牵动整页重组）。
    //
    // 为什么要吸附：原实现用 animateFloatAsState 对 positionMs **无条件**补间 —— seek / 快进
    // 造成的位置跳变也被当成"连续前进"，于是松手后进度条会从旧位置缓缓滑向新位置，
    // 表现为「快进后进度条自己会跑」。现在先判断本次位置变化是否"不连续"：
    //   - 位置回退：正常播放不会回退，必是 seek；
    //   - 前进量超过总时长的 [PositionJumpSnapFraction]：相对占比判定，与倍速无关。
    // 不连续 → 直接吸附到目标（不补间）；连续 → 才走线性补间。
    val smoothedPosition = remember { Animatable(positionMs.toFloat()) }
    var lastRawPosition by remember { mutableLongStateOf(positionMs) }
    LaunchedEffect(positionMs, reducedMotion) {
        val target = positionMs.toFloat()
        val delta = positionMs - lastRawPosition
        val jumpFraction = if (durationMs > 0) abs(delta).toFloat() / durationMs else 1f
        val discontinuity = delta < 0L || jumpFraction > PositionJumpSnapFraction
        lastRawPosition = positionMs
        if (reducedMotion || discontinuity) {
            smoothedPosition.snapTo(target)
        } else {
            smoothedPosition.animateTo(
                targetValue = target,
                animationSpec = tween(VideoPositionTickMs, easing = LinearEasing),
            )
        }
    }
    val displayPositionMs = (previewFractionOverride ?: dragFractionPreview)
        ?.let { (it * durationMs).toLong() }
        ?: smoothedPosition.value.toLong()
    val previewPos = displayPositionMs
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = formatDuration(previewPos),
            color = Color.White.copy(alpha = 0.8f),
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
        )
        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 8.dp)
                .height(ProgressBarHeight),
        ) {
            PlayerProgressBar(
                positionFraction = if (durationMs > 0) displayPositionMs.toFloat() / durationMs else 0f,
                bufferedFraction = if (durationMs > 0) bufferedMs.toFloat() / durationMs else 0f,
                durationMs = durationMs,
                abLoopA = abLoopA,
                abLoopB = abLoopB,
                onSeek = onSeek,
                onSeekFinished = onSeekFinished,
                onDragFractionChange = { fraction ->
                    if (fraction != null) {
                        dragFractionPreview = fraction
                        lastDragFraction = fraction
                        releaseHold = 0
                        // 与横滑快进一致：拖动中只取预览帧（不下发 seek，松手才落点）
                        if (durationMs > 0) onSeekPreview((fraction * durationMs).toLong())
                    } else {
                        onSeekPreviewEnd()
                        releaseHold++
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
            // 拖动时的跟手预览气泡：预览帧 + 目标时间，跟随拇指并限制在进度条宽度内
            val bubbleVisible = dragFractionPreview != null
            val shownFraction = (dragFractionPreview ?: lastDragFraction).coerceIn(0f, 1f)
            val thumbX = ProgressThumbPadding + (maxWidth - ProgressThumbPadding * 2f) * shownFraction
            val bubbleX = (thumbX - ScrubPreviewWidth / 2f)
                .coerceIn(0.dp, (maxWidth - ScrubPreviewWidth).coerceAtLeast(0.dp))
            ScrubPreviewOverlay(
                visible = bubbleVisible,
                timeMs = (shownFraction * durationMs).toLong(),
                preview = seekPreview,
                aspectRatio = previewAspectRatio,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .offset(x = bubbleX, y = -(ProgressBarHeight + 10.dp))
                    // 允许气泡测出自身自然高度并向上溢出，不把进度条行撑高
                    .wrapContentHeight(align = Alignment.Bottom, unbounded = true),
            )
        }
        Text(
            text = "-${formatDuration((durationMs - previewPos).coerceAtLeast(0L))}",
            color = Color.White.copy(alpha = 0.6f),
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
        )
    }
}

/** 拖动进度条跟手预览宽度（比居中 OSD 预览卡更紧凑，避免遮挡画面主体）。 */
private val ScrubPreviewWidth = 136.dp

/** 跟手预览宽高比合理区间，极端竖屏/超宽片源不把气泡拉得过高或过扁。 */
private const val ScrubPreviewMinAspect = 0.75f
private const val ScrubPreviewMaxAspect = 2.6f

/** 跟手预览帧之间的交叉淡入时长（ms）。 */
private const val ScrubPreviewCrossfadeMs = 120

/** 跟手预览的显隐包裹：单独成组，避免在 Row/Box 嵌套作用域里与 RowScope 重载歧义。 */
@Composable
private fun ScrubPreviewOverlay(
    visible: Boolean,
    timeMs: Long,
    preview: Bitmap?,
    aspectRatio: Float,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(MotionTokens.QUICK)) +
            scaleIn(initialScale = 0.94f, animationSpec = tween(MotionTokens.QUICK)),
        exit = fadeOut(tween(MotionTokens.EXIT)) +
            scaleOut(targetScale = 0.96f, animationSpec = tween(MotionTokens.EXIT)),
        modifier = modifier,
    ) {
        ScrubPreviewBubble(
            timeMs = timeMs,
            preview = preview,
            aspectRatio = aspectRatio,
        )
    }
}

/**
 * 拖动进度条时的跟手预览气泡：上帧卡 + 下时间胶囊，整体锚定在拇指上方。
 * 帧未就绪（远程取帧慢或不支持预览）时只显示时间胶囊，优雅降级。
 */
@Composable
private fun ScrubPreviewBubble(
    timeMs: Long,
    preview: Bitmap?,
    aspectRatio: Float,
    modifier: Modifier = Modifier,
) {
    val cardShape = RoundedCornerShape(12.dp)
    Box(
        modifier = modifier.width(ScrubPreviewWidth),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            AnimatedVisibility(
                visible = preview != null,
                enter = fadeIn(tween(MotionTokens.QUICK)) + expandVertically(tween(MotionTokens.QUICK)),
                exit = fadeOut(tween(MotionTokens.EXIT)) + shrinkVertically(tween(MotionTokens.EXIT)),
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        modifier = Modifier
                            .width(ScrubPreviewWidth)
                            .aspectRatio(
                                aspectRatio.coerceIn(ScrubPreviewMinAspect, ScrubPreviewMaxAspect),
                            )
                            .shadow(10.dp, cardShape)
                            .clip(cardShape)
                            .background(Color.Black.copy(alpha = 0.45f))
                            .border(0.5.dp, Color.White.copy(alpha = 0.14f), cardShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Crossfade(
                            targetState = preview,
                            animationSpec = tween(ScrubPreviewCrossfadeMs),
                            label = "scrubPreview",
                        ) { frame ->
                            if (frame != null) {
                                val image = remember(frame) { frame.asImageBitmap() }
                                Image(
                                    bitmap = image,
                                    contentDescription = null,
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                }
            }
            Text(
                text = formatDuration(timeMs),
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(Color.Black.copy(alpha = 0.72f))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }
    }
}

/**
 * 核心播放控制行（上一集 / 快退 / 播放暂停 / 快进 / 下一集），竖屏与横屏共用。
 *
 * [arrangement] 决定整行在可用宽度内的对齐方式：竖屏「居中」预设用 Center、
 * 「最左」预设用 Start；横屏由外层三段式布局决定位置。
 */
@Composable
private fun PlaybackControlsRow(
    state: PlaybackState,
    hasEpisodes: Boolean,
    onSkipPrevious: () -> Unit,
    onRewind: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onForward: () -> Unit,
    onSkipNext: () -> Unit,
    modifier: Modifier = Modifier,
    arrangement: Arrangement.Horizontal = Arrangement.Center,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = arrangement,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (hasEpisodes) {
            IconButton(onClick = onSkipPrevious, modifier = Modifier.size(44.dp)) {
                Icon(
                    imageVector = Icons.Rounded.SkipPrevious,
                    contentDescription = stringResource(R.string.player_episode_previous),
                    tint = Color.White,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
        IconButton(onClick = onRewind, modifier = Modifier.size(48.dp)) {
            Icon(
                imageVector = Icons.Rounded.Replay10,
                contentDescription = stringResource(R.string.player_rewind_10s),
                tint = Color.White,
                modifier = Modifier.size(26.dp),
            )
        }
        IconButton(
            onClick = onTogglePlayPause,
            modifier = Modifier
                .size(56.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.18f)),
        ) {
            Icon(
                imageVector = if (state is PlaybackState.Playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                contentDescription = if (state is PlaybackState.Playing) stringResource(R.string.player_pause) else stringResource(R.string.player_play),
                tint = Color.White,
                modifier = Modifier.size(32.dp),
            )
        }
        IconButton(onClick = onForward, modifier = Modifier.size(48.dp)) {
            Icon(
                imageVector = Icons.Rounded.Forward10,
                contentDescription = stringResource(R.string.player_forward_10s),
                tint = Color.White,
                modifier = Modifier.size(26.dp),
            )
        }
        if (hasEpisodes) {
            IconButton(onClick = onSkipNext, modifier = Modifier.size(44.dp)) {
                Icon(
                    imageVector = Icons.Rounded.SkipNext,
                    contentDescription = stringResource(R.string.player_episode_next),
                    tint = Color.White,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
    }
}

/**
 * 底部控制栏的功能按钮组（受「控制栏自定义」驱动）。
 *
 * [ids] 为要渲染的功能 id（已按 order 排序）：默认含 倍速 / 画面比例 / 音量 / 下载 /
 * 音轨 / 字幕 / 选集。用户可在设置里隐藏、排序，或把某功能移到 HUD 左/右列或「更多」菜单
 * （移出后不再出现在底栏）。
 */
@Composable
private fun BottomFunctionButtons(
    ids: List<String>,
    ctrlButton: @Composable (String) -> HudButtonConfig?,
    speedIndex: Int,
    speedLabel: String,
    scaleIndex: Int,
    showDownload: Boolean,
    playlist: List<PlaylistItem>,
    audioManager: AudioManager?,
    previousMusicVolume: Int,
    onPreviousMusicVolumeChange: (Int) -> Unit,
    onToggleSpeedMenu: () -> Unit,
    onCycleScale: () -> Unit,
    onDownload: () -> Unit,
    onToggleAudioTrackMenu: () -> Unit,
    onAddSubtitle: () -> Unit,
    onTogglePlaylistDialog: () -> Unit,
    modifier: Modifier = Modifier,
    arrangement: Arrangement.Horizontal = Arrangement.Start,
) {
    val primary = MaterialTheme.colorScheme.primary
    var muted by remember {
        mutableStateOf(audioManager?.getStreamVolume(AudioManager.STREAM_MUSIC) == 0)
    }
    LaunchedEffect(previousMusicVolume) {
        muted = audioManager?.getStreamVolume(AudioManager.STREAM_MUSIC) == 0
    }
    Row(
        modifier = modifier,
        horizontalArrangement = arrangement,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ids.forEach { id ->
            // 「播放控制」整组单独渲染，不在这里出按钮
            if (id == "bar_playback") return@forEach
            when (id) {
                "bar_speed" -> TextButton(onClick = onToggleSpeedMenu, modifier = Modifier.height(44.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.Speed,
                            contentDescription = stringResource(R.string.player_speed_icon),
                            tint = if (speedIndex != 1) primary else Color.White.copy(alpha = 0.85f),
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(2.dp))
                        Text(
                            text = speedLabel,
                            color = if (speedIndex != 1) primary else Color.White.copy(alpha = 0.85f),
                            fontSize = 14.sp,
                            fontWeight = if (speedIndex != 1) FontWeight.Bold else FontWeight.Normal,
                        )
                    }
                }
                "bar_scale" -> IconButton(onClick = onCycleScale, modifier = Modifier.size(44.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.AspectRatio,
                        contentDescription = stringResource(R.string.player_scale_icon),
                        tint = if (scaleIndex != 0) primary else Color.White.copy(alpha = 0.85f),
                        modifier = Modifier.size(22.dp),
                    )
                }
                "bar_volume" -> IconButton(
                    onClick = { muted = toggleVolumeButton(audioManager, onPreviousMusicVolumeChange) },
                    modifier = Modifier.size(44.dp),
                ) {
                    Icon(
                        imageVector = if (muted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                        contentDescription = if (muted) stringResource(R.string.player_unmute) else stringResource(R.string.player_mute),
                        tint = if (muted) primary else Color.White.copy(alpha = 0.85f),
                        modifier = Modifier.size(22.dp),
                    )
                }
                "bar_download" -> if (showDownload) {
                    IconButton(onClick = onDownload, modifier = Modifier.size(44.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.ArrowDownward,
                            contentDescription = stringResource(R.string.player_download_icon),
                            tint = Color.White.copy(alpha = 0.85f),
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
                "bar_audio" -> IconButton(onClick = onToggleAudioTrackMenu, modifier = Modifier.size(44.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.MusicNote,
                        contentDescription = stringResource(R.string.player_audio_track),
                        tint = Color.White.copy(alpha = 0.85f),
                        modifier = Modifier.size(22.dp),
                    )
                }
                "bar_subtitle" -> IconButton(onClick = onAddSubtitle, modifier = Modifier.size(44.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.Subtitles,
                        contentDescription = stringResource(R.string.player_subtitle),
                        tint = Color.White.copy(alpha = 0.85f),
                        modifier = Modifier.size(22.dp),
                    )
                }
                "bar_playlist" -> if (playlist.isNotEmpty()) {
                    IconButton(onClick = onTogglePlaylistDialog, modifier = Modifier.size(44.dp)) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ViewList,
                            contentDescription = stringResource(R.string.player_episode_list_icon),
                            tint = Color.White.copy(alpha = 0.85f),
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
                // 其余任意功能（HUD 类：旋转 / 截图 / 画中画 / 后台播放 / 锁屏 / AB 循环…）
                // 统一按 HUD 按钮配置渲染，实现「除播放控制外任意功能可放任意位置」
                else -> ctrlButton(id)?.let { cfg ->
                    IconButton(
                        onClick = { if (cfg.enabled) cfg.onClick() },
                        modifier = Modifier.size(44.dp),
                    ) {
                        Icon(
                            imageVector = cfg.icon,
                            contentDescription = cfg.contentDescription,
                            tint = cfg.tint.copy(alpha = if (cfg.enabled) 0.85f else 0.35f),
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
            }
        }
    }
}
