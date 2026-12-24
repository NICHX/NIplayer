package com.nichx.niplayer.designsystem.components

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import kotlin.math.abs
import kotlin.math.roundToInt

/** 静置轨道高度。 */
private val TrackRestHeight = 3.dp

/** 按住时轨道加粗高度。 */
private val TrackPressedHeight = 5.dp

/** 静置拇指半径。 */
private val ThumbRestRadius = 6.dp

/** 按住时拇指放大倍数。 */
private const val ThumbPressedScale = 1.4f

/** 横向滑条最小触摸高度。 */
private val SliderTouchHeight = 36.dp

/** 纵向滑条最小触摸宽度。 */
private val SliderTouchWidth = 36.dp

/**
 * 细条 + 弹性拇指滑条（横向）。
 *
 * 视觉语言：
 * - 轨道静置 3dp，按住拖动时加粗到 5dp；
 * - 拇指为实心主题色圆点（半径 6dp），按住时弹簧放大到 1.4 倍并带圆形光晕；
 * - 松手后轨道与拇指以 MediumBouncy 弹簧回弹。
 *
 * 交互：按下即跳到触点位置并跟手拖动；
 * [steps] > 0 时按等分档位吸附（与 Material Slider 语义一致：两端点之间档位数）。
 *
 * @param value 当前值（受控）
 * @param onValueChange 值变化回调（拖动中实时回调）
 * @param modifier 修饰符，默认撑满宽度、高 36dp
 * @param valueRange 取值范围
 * @param steps 两端点之间的离散档位数，0 为连续
 * @param enabled 是否可交互
 * @param activeColor 已选轨道与拇指颜色
 * @param trackColor 未选轨道颜色
 */
@Composable
fun NiSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    enabled: Boolean = true,
    activeColor: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f),
) {
    NiSliderCore(
        value = value,
        onValueChange = onValueChange,
        valueRange = valueRange,
        steps = steps,
        enabled = enabled,
        activeColor = activeColor,
        trackColor = trackColor,
        vertical = false,
        modifier = modifier.fillMaxWidth().height(SliderTouchHeight),
    )
}

/**
 * 细条 + 弹性拇指滑条（纵向，下小上大）。视觉与交互同 [NiSlider]，默认宽 36dp、高 200dp。
 */
@Composable
fun NiVerticalSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    enabled: Boolean = true,
    activeColor: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f),
) {
    NiSliderCore(
        value = value,
        onValueChange = onValueChange,
        valueRange = valueRange,
        steps = steps,
        enabled = enabled,
        activeColor = activeColor,
        trackColor = trackColor,
        vertical = true,
        modifier = modifier.width(SliderTouchWidth).height(200.dp),
    )
}

@Composable
private fun NiSliderCore(
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    enabled: Boolean,
    activeColor: Color,
    trackColor: Color,
    vertical: Boolean,
    modifier: Modifier,
) {
    val span = valueRange.endInclusive - valueRange.start
    val fraction = if (span > 0f) ((value - valueRange.start) / span).coerceIn(0f, 1f) else 0f

    val currentOnValueChange by rememberUpdatedState(onValueChange)
    val currentValueRange by rememberUpdatedState(valueRange)
    val currentSteps by rememberUpdatedState(steps)

    var pressed by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(fraction) }

    // 拖动中跟手（tween(0)），非拖动状态外部值变化以弹簧过渡（如预设切换）
    val shownFraction by animateFloatAsState(
        targetValue = if (pressed) dragFraction else fraction,
        animationSpec = if (pressed) {
            tween(durationMillis = 0)
        } else {
            spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium)
        },
        label = "niSliderFraction",
    )
    val pressProgress by animateFloatAsState(
        targetValue = if (pressed && enabled) 1f else 0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow,
        ),
        label = "niSliderPress",
    )

    val currentValue = valueRange.start + shownFraction * span

    val gestureModifier = Modifier.pointerInput(enabled, vertical) {
        if (!enabled) return@pointerInput
        val thumbPadding = with(this) { ThumbRestRadius.toPx() }
        fun fractionOf(position: Offset): Float {
            val start: Float
            val end: Float
            val coordinate: Float
            if (vertical) {
                // 下小上大：底边为最小值，顶边为最大值
                val height = size.height.toFloat()
                if (height <= 0f) return 0.5f
                val pad = thumbPadding.coerceAtMost(height / 2f)
                start = height - pad
                end = pad
                coordinate = position.y
            } else {
                val width = size.width.toFloat()
                if (width <= 0f) return 0.5f
                val pad = thumbPadding.coerceAtMost(width / 2f)
                start = pad
                end = width - pad
                coordinate = position.x
            }
            val trackLength = end - start
            if (abs(trackLength) <= 1e-3f) return 0.5f
            return ((coordinate - start) / trackLength).coerceIn(0f, 1f)
        }

        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            pressed = true
            val startFraction = snapFraction(fractionOf(down.position), currentSteps)
            dragFraction = startFraction
            currentOnValueChange(valueAtFraction(startFraction, currentValueRange))
            down.consume()
            try {
                // 在 Initial 阶段消费全部移动：避免被外层 verticalScroll / horizontalScroll 抢走手势
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) break
                    if (change.positionChanged()) {
                        val nextFraction = snapFraction(fractionOf(change.position), currentSteps)
                        dragFraction = nextFraction
                        currentOnValueChange(valueAtFraction(nextFraction, currentValueRange))
                    }
                    change.consume()
                }
            } finally {
                pressed = false
            }
        }
    }

    val drawModifier = Modifier.drawBehind {
        val baseThumbRadius = ThumbRestRadius.toPx()
        val thumbRadius = baseThumbRadius * (1f + (ThumbPressedScale - 1f) * pressProgress)
        val trackThickness = lerp(
            TrackRestHeight.toPx(),
            TrackPressedHeight.toPx(),
            pressProgress.coerceIn(0f, 1f),
        )
        val activeTrackColor = activeColor
        val start: Offset
        val end: Offset
        if (vertical) {
            start = Offset(size.width / 2f, size.height - baseThumbRadius)
            end = Offset(size.width / 2f, baseThumbRadius)
        } else {
            start = Offset(baseThumbRadius, size.height / 2f)
            end = Offset(size.width - baseThumbRadius, size.height / 2f)
        }
        val thumbCenter = Offset(
            x = lerp(start.x, end.x, shownFraction),
            y = lerp(start.y, end.y, shownFraction),
        )

        // 未选轨道
        drawLine(
            color = trackColor,
            start = start,
            end = end,
            strokeWidth = trackThickness,
            cap = StrokeCap.Round,
        )
        // 已选轨道
        drawLine(
            color = activeTrackColor,
            start = start,
            end = thumbCenter,
            strokeWidth = trackThickness,
            cap = StrokeCap.Round,
        )
        // 按住时的拇指光晕
        if (pressProgress > 0f) {
            drawCircle(
                color = activeColor.copy(alpha = 0.16f * pressProgress.coerceIn(0f, 1f)),
                radius = thumbRadius * 2.1f,
                center = thumbCenter,
            )
        }
        // 拇指
        drawCircle(
            color = activeColor,
            radius = thumbRadius,
            center = thumbCenter,
        )
    }

    val semanticsModifier = Modifier.semantics {
        progressBarRangeInfo = ProgressBarRangeInfo(
            current = currentValue,
            range = valueRange,
            steps = steps,
        )
        if (enabled) {
            setProgress { target ->
                val clamped = target.coerceIn(valueRange.start, valueRange.endInclusive)
                currentOnValueChange(clamped)
                true
            }
        } else {
            disabled()
        }
    }

    Box(
        modifier = modifier
            .alpha(if (enabled) 1f else 0.4f)
            .then(semanticsModifier)
            .then(gestureModifier)
            .then(drawModifier),
    )
}

private fun snapFraction(raw: Float, steps: Int): Float {
    if (steps <= 0) return raw
    val segments = steps + 1
    return (raw * segments).roundToInt().toFloat() / segments
}

private fun valueAtFraction(
    fraction: Float,
    valueRange: ClosedFloatingPointRange<Float>,
): Float {
    val span = valueRange.endInclusive - valueRange.start
    return valueRange.start + fraction * span
}
