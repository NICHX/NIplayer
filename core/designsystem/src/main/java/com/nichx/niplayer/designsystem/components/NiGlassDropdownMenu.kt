package com.nichx.niplayer.designsystem.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nichx.niplayer.designsystem.motion.LocalNiReduceMotion
import com.nichx.niplayer.designsystem.motion.niPressable
import com.nichx.niplayer.designsystem.theme.MotionTokens
import kotlin.uuid.Uuid

/**
 * 玻璃下拉菜单（**同窗口 overlay**，替代独立 Popup 窗口的 M3 DropdownMenu）。
 *
 * 内容投递到 [NiGlassOverlay]（[NiGlassOverlayKind.Dropdown] 形态），由 App 根部
 * [NiGlassOverlayHost] 在 [anchorBounds] 锚点处展开：backdrop 真模糊 + 半透明表面
 * （透明度随面板设置 [LocalNiGlassPanelOpacity]），消除跨独立窗口采样问题。
 *
 * 动画由 overlay 内部的**单一 progress** 驱动（见 `DropdownGlassOverlay`）：
 * 菜单自 [anchorBounds] 对应的那个角「长出来」并带过冲回弹。
 *
 * @param expanded 是否展开
 * @param onDismissRequest 关闭回调（点击外部 / 返回键触发）
 * @param anchorBounds 锚点按钮的**根坐标矩形**——由触发按钮 `onGloballyPositioned` 捕获：
 *   `IntRect(positionInRoot, size)`。菜单据此定位、决定展开方向与缩放起点。
 * @param content 菜单项内容（DropdownMenuItem 等）
 */
@Composable
fun NiGlassDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    anchorBounds: IntRect = IntRect.Zero,
    contentVersion: Any? = null,
    content: @Composable () -> Unit,
) {
    val overlayId = remember { "dropdown_${Uuid.random()}" }

    // expanded/anchor 控制展开与位置；contentVersion 变化时（如同一菜单内原地切换页面）
    // 重新经 showOrUpdate 投递，令根宿主用最新 [content] 就地刷新，避免「旧内容退场 + 新内容进场」闪烁。
    LaunchedEffect(expanded, anchorBounds, contentVersion) {
        if (expanded) {
            NiGlassOverlay.showOrUpdate(
                NiGlassOverlayRequest(
                    id = overlayId,
                    kind = NiGlassOverlayKind.Dropdown,
                    anchorBounds = anchorBounds,
                    onDismiss = onDismissRequest,
                ) {
                    content()
                },
            )
        } else {
            NiGlassOverlay.dismiss(overlayId)
        }
    }
    DisposableEffect(Unit) {
        onDispose { NiGlassOverlay.dismiss(overlayId) }
    }
}

/**
 * 下拉菜单内的**多级页容器**：根页 ↔ 二级页切换时做方向性水平滑移 + 交叉淡化，
 * 容器尺寸同步平滑过渡，避免内容原地硬切。
 *
 * - 方向按 [depthOf] 判断：深度增大（进入下一级）新页自右滑入、旧页向左滑出；
 *   深度减小（返回上一级）反向；同深度仅交叉淡化。
 * - 宽度延续：记录**根页**实测宽度，二级页以同宽布局（`Modifier.width`），
 *   因此切页时菜单宽度不跳变；根页自身宽度变化（如语言/内容差异）后也会沿用新值。
 * - 动效全部取 [MotionTokens]；开启「减少动态效果」时直切不做位移/尺寸动画。
 */
@Composable
fun <T> NiGlassMenuPage(
    page: T,
    depthOf: (T) -> Int,
    modifier: Modifier = Modifier,
    content: @Composable (T) -> Unit,
) {
    val reduceMotion = LocalNiReduceMotion.current
    val density = LocalDensity.current
    var rootWidth by remember { mutableStateOf(0.dp) }
    AnimatedContent(
        targetState = page,
        modifier = modifier,
        transitionSpec = {
            if (reduceMotion) {
                EnterTransition.None togetherWith ExitTransition.None
            } else {
                val fromDepth = depthOf(initialState)
                val toDepth = depthOf(targetState)
                val enterSpec = tween<Float>(MotionTokens.ENTER, easing = MotionTokens.easeEnter)
                val exitSpec = tween<Float>(MotionTokens.EXIT, easing = MotionTokens.easeExit)
                val slideSpec = tween<IntOffset>(MotionTokens.ENTER, easing = MotionTokens.easeEnter)
                val slideOutSpec = tween<IntOffset>(MotionTokens.EXIT, easing = MotionTokens.easeExit)
                // 位移取页面宽度的 1/4：短距离横移不卷入整块面板，读起来是「翻到下一页」而非推屏
                val shift: (Int) -> Int = { it / 4 }
                val transform = when {
                    toDepth > fromDepth -> (
                        slideInHorizontally(slideSpec) { shift(it) } + fadeIn(enterSpec)
                        ) togetherWith (
                        slideOutHorizontally(slideOutSpec) { -shift(it) } + fadeOut(exitSpec)
                        )
                    toDepth < fromDepth -> (
                        slideInHorizontally(slideSpec) { -shift(it) } + fadeIn(enterSpec)
                        ) togetherWith (
                        slideOutHorizontally(slideOutSpec) { shift(it) } + fadeOut(exitSpec)
                        )
                    else -> fadeIn(enterSpec) togetherWith fadeOut(exitSpec)
                }
                transform using SizeTransform(clip = true) { _, _ ->
                    tween(MotionTokens.ENTER, easing = MotionTokens.easeStandard)
                }
            }
        },
        label = "NiGlassMenuPage",
    ) { current ->
        val isRoot = depthOf(current) == 0
        val pageModifier = when {
            isRoot -> Modifier.onGloballyPositioned { coords ->
                val measured = with(density) { coords.size.width.toDp() }
                if (measured > 0.dp && measured != rootWidth) rootWidth = measured
            }
            rootWidth > 0.dp -> Modifier.width(rootWidth)
            else -> Modifier
        }
        Box(modifier = pageModifier) {
            content(current)
        }
    }
}

/**
 * 下拉菜单二级页的统一页头：圆形返回键 + 标题 + 细分隔线。
 *
 * 与 [NiGlassMenuPage] 配套使用，保证各处子页（倍速 / 外观 / 列数）的返回入口、
 * 字重、留白与分隔线一致。
 */
@Composable
fun NiGlassMenuSubPageHeader(
    title: String,
    backContentDescription: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    palette: NiAdaptiveContentColors = rememberNiAdaptiveContentColors(),
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 8.dp, end = 14.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(palette.metaBackground)
                    .niPressable(
                        pressedScale = MotionTokens.SCALE_PRESS_MIN,
                        onClick = onBack,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = backContentDescription,
                    tint = palette.textSecondary,
                    modifier = Modifier.size(18.dp),
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = title,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = palette.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        HorizontalDivider(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 2.dp),
            thickness = 0.5.dp,
            color = palette.divider,
        )
    }
}
