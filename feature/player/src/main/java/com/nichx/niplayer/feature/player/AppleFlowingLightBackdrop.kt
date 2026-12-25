package com.nichx.niplayer.feature.player

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.IntSize
import androidx.core.graphics.ColorUtils
import com.nichx.niplayer.designsystem.motion.LocalNiReduceMotion
import java.util.LinkedHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** 调色板切换时的交叉淡入时长（ms）。 */
private const val PALETTE_FADE_MS = 720

/**
 * 流光网格尺寸。
 *
 * 32×68 放大到整屏时一个网格像素约 30+dp，丝带边缘会看出锯齿/台阶；
 * 提到 64×136（约 8700 像素，30fps 下 CPU 合成仍很轻）配合平滑边缘即可消除。
 */
private const val FLOW_MESH_WIDTH = 64
private const val FLOW_MESH_HEIGHT = 136

/** 流光帧间隔（ms）：约 30fps，够顺滑又不常驻满帧。 */
private const val FLOW_FRAME_INTERVAL_MS = 33L

/** 入场后延迟启动流动的时长（ms）：先让页面入场动画与首帧布局跑完，避免抢帧。 */
private const val FLOW_START_DELAY_MS = 320L

/**
 * 相位推进速度（弧度/秒）。
 *
 * 这是**最慢的那一项**的基准速度（主扭曲项乘数 = 1）：0.85 → 场形约 7.4s 走完一圈。
 * 巡游色源另有 1~3 倍频率，所以它们的周期在 2.5~7.4s，整体是「缓慢流动」而非「快速晃动」。
 */
private const val FLOW_SPEED = 0.85f

/** 域扭曲强度（屏幕归一化单位）——正是它让色场「流动」而不是原地呼吸。 */
private const val FLOW_WARP = 0.26f

/** 角色化色源数量（主色×2、辅色、强调色、高光）。 */
private const val FLOW_BLOB_COUNT = 5

/**
 * 相位回绕点（8π = 4 整圈）。
 *
 * **所有**相位乘数（扭曲的 0.5 / 0.75 / 1 / 1.25 / 1.5、巡游的整数）都是 0.25 的整数倍，
 * 因此回绕 8π 时每一项都恰好前进整数圈 → 相位归零的那一帧与起始帧**逐像素相同**，
 * 不会出现「每几秒跳一下」。若把某个乘数改成任意小数，这里必须同步放大回绕点。
 */
private const val FLOW_PHASE_PERIOD = 25.132742f

/**
 * 动态「流光」背景（对齐参考项目的 Flowing Light 场景）。
 *
 * 做法：把 9 个取色结果当作 9 个缓慢巡游的色源，在**很小的网格位图**上按「径向权重叠加 +
 * 两层正弦域扭曲」逐像素合成，再整体放大铺满屏幕——扭曲使色彩被"携带"着流动，而不是原地呼吸。
 * 网格 64×136，CPU 合成仍然很轻，也**不需要整屏模糊**。
 *
 * 几个必须守住的点：
 * - **双缓冲**：正在被 `setPixels` 写的那张不会被画，避免半帧撕裂；
 * - **组合时同步预填一帧**（在 `remember(palette)` 里直接写好）：进入页面 / 暂停态当帧就有内容，
 *   不会先空白一两帧再"跳"出来；
 * - **重绘由 [frameTick] 自增驱动**，而不是"把同一张位图重新赋给 State"——后者赋值前后相等，
 *   State 判定无变化、不失效，画面会一直停在空白，直到恢复播放换到另一张缓冲才突然出现；
 * - 只在**播放中**推进动画：暂停即停（不请求帧、不重绘），避免常驻动画耗电；
 * - 「减少动态效果」开启时只画一帧静态场。
 */
@Composable
internal fun AppleFlowingLightBackdrop(
    palette: AppleArtworkPalette,
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
) {
    Crossfade(
        targetState = palette,
        animationSpec = tween(durationMillis = PALETTE_FADE_MS, easing = FastOutSlowInEasing),
        label = "appleAuroraPalette",
        modifier = modifier.fillMaxSize(),
    ) { current ->
        FlowingLightLayer(
            palette = current,
            isPlaying = isPlaying,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Composable
private fun FlowingLightLayer(
    palette: AppleArtworkPalette,
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
) {
    val reduceMotion = LocalNiReduceMotion.current
    val pixels = remember { IntArray(FLOW_MESH_WIDTH * FLOW_MESH_HEIGHT) }
    // 每帧只算一次色源中心（复用数组，避免逐像素重复三角函数与每帧分配）
    val centersX = remember { FloatArray(FLOW_BLOB_COUNT) }
    val centersY = remember { FloatArray(FLOW_BLOB_COUNT) }
    // 相位放在 effect 之外：暂停 / 恢复时从原处继续，不会跳回起点
    val phaseHolder = remember { floatArrayOf(0f) }
    // 本次「入场」是否已经启动过流动（同一页面内暂停/恢复不重复等待）
    val flowStarted = remember { booleanArrayOf(false) }

    // 每个调色板只构建一次流动场参数（色源轨道、扭曲、丝带），避免每帧重建 RNG / 列表
    val field = remember(palette) { buildFlowField(palette) }

    // 同步预填第一帧。这里用一次性 scratch，
    // 避免与「上一轮 palette 的动画协程」争用共享的 pixels / centers 数组。
    val bitmaps = remember(palette) {
        List(2) { Bitmap.createBitmap(FLOW_MESH_WIDTH, FLOW_MESH_HEIGHT, Bitmap.Config.ARGB_8888) }
            .also { buffers ->
                val scratch = IntArray(FLOW_MESH_WIDTH * FLOW_MESH_HEIGHT)
                val scratchCentersX = FloatArray(FLOW_BLOB_COUNT)
                val scratchCentersY = FloatArray(FLOW_BLOB_COUNT)
                fillFlowingLight(
                    scratch,
                    FLOW_MESH_WIDTH,
                    FLOW_MESH_HEIGHT,
                    field,
                    phaseHolder[0],
                    scratchCentersX,
                    scratchCentersY,
                )
                buffers[0].setPixels(
                    scratch, 0, FLOW_MESH_WIDTH, 0, 0, FLOW_MESH_WIDTH, FLOW_MESH_HEIGHT,
                )
            }
    }
    val images = remember(bitmaps) { bitmaps.map(Bitmap::asImageBitmap) }
    // 已完成帧数（从 1 起：预填的第一帧已就绪）。绘制取 (tick-1) 那张，写入取 tick%2 那张。
    val frameTick = remember(bitmaps) { mutableIntStateOf(1) }

    LaunchedEffect(palette, isPlaying, reduceMotion) {
        // 写下一张缓冲，然后让 tick 自增：tick 单调递增 → 一定触发重绘（见类头说明）
        suspend fun renderFrame(phase: Float) {
            val writeIndex = frameTick.intValue % 2
            withContext(Dispatchers.Default) {
                fillFlowingLight(
                    pixels, FLOW_MESH_WIDTH, FLOW_MESH_HEIGHT, field, phase, centersX, centersY,
                )
                val bitmap = bitmaps[writeIndex]
                if (!bitmap.isRecycled) {
                    bitmap.setPixels(
                        pixels, 0, FLOW_MESH_WIDTH, 0, 0, FLOW_MESH_WIDTH, FLOW_MESH_HEIGHT,
                    )
                }
            }
            frameTick.intValue += 1
        }

        // 先出一帧：换歌 / 暂停时底色也要立刻更新为当前调色板
        renderFrame(phaseHolder[0])
        if (reduceMotion || !isPlaying) return@LaunchedEffect

        // 本次入场的头几帧正被「页面入场动画 + 首帧布局 + 封面解码」占满，
        // 若此刻就开始 30fps 逐帧合成会与之抢帧（表现为进入播放器卡顿）。
        // 先静置一小段再推进流动；首帧已预填，观感上只是"静了一下"。
        // 同一页面内的暂停 / 恢复不重复等待，避免恢复时迟滞。
        if (!flowStarted[0]) {
            delay(FLOW_START_DELAY_MS)
            flowStarted[0] = true
        }

        var lastFrameNanos = 0L
        val intervalNanos = FLOW_FRAME_INTERVAL_MS * 1_000_000L
        while (true) {
            val frameNanos = withFrameNanos { it }
            // 首帧没有参照：直接用一帧的间隔当作步长（否则 delta=0 会永远 continue、一帧都画不出来）
            val deltaNanos = if (lastFrameNanos == 0L) intervalNanos else frameNanos - lastFrameNanos
            if (deltaNanos < intervalNanos) continue
            val deltaMs = (deltaNanos / 1_000_000f).coerceIn(1f, 100f)
            lastFrameNanos = frameNanos
            phaseHolder[0] = (phaseHolder[0] + FLOW_SPEED * deltaMs / 1_000f) % FLOW_PHASE_PERIOD
            renderFrame(phaseHolder[0])
        }
    }

    Canvas(modifier = modifier.fillMaxSize()) {
        // 在 draw 里读 State：帧更新只让绘制失效，不带上组合。
        // tick 从 1 起单调递增，故 (tick - 1) 恒非负，且每次写入都会换到另一张缓冲。
        val image = images[(frameTick.intValue - 1) % 2]
        drawImage(
            image = image,
            dstSize = IntSize(size.width.toInt().coerceAtLeast(1), size.height.toInt().coerceAtLeast(1)),
            filterQuality = FilterQuality.High,
        )
        if (palette.isLight) {
            // 浅底极光配深色前景：不压黑，改为一层很轻的白色薄雾让下半屏更柔和
            drawRect(
                brush = Brush.verticalGradient(
                    colorStops = arrayOf(
                        0f to Color.White.copy(alpha = 0.0f),
                        0.5f to Color.White.copy(alpha = 0.06f),
                        1f to Color.White.copy(alpha = 0.18f),
                    ),
                ),
            )
        } else {
            // 竖向压暗：只为白字/控件兜底，**尽量轻**——封面页能看到的流光恰好落在下半屏，
            // 压得太重会直接把流光"压成深色"。按最亮封面测算，底部仍有 ≈5:1 的白字对比度。
            drawRect(
                brush = Brush.verticalGradient(
                    colorStops = arrayOf(
                        0f to Color.Black.copy(alpha = 0.04f),
                        0.5f to Color.Black.copy(alpha = 0.08f),
                        1f to Color.Black.copy(alpha = 0.34f),
                    ),
                ),
            )
        }
    }
}

/** 新分层极光：角色化权重色源 + 大色斑 + 高光流带，避免所有颜色等权混成一片。 */
private const val FLOW_BASE_WEIGHT = 0.14f
private const val FLOW_BLOB_FALLOFF = 4.2f

/**
 * 高光丝带：用 [FLOW_RIBBON_START]..[FLOW_RIBBON_END] 的柔化区间代替硬阈值。
 *
 * 硬阈值会在网格上画出等高线状的硬边，放大后就是用户看到的锯齿；柔和过渡后边缘平滑。
 */
private const val FLOW_RIBBON_START = 0.55f
private const val FLOW_RIBBON_END = 1.0f
private const val FLOW_RIBBON_WEIGHT = 0.12f

private data class FlowBlob(
    val color: Color,
    val weight: Float,
    val radius: Float,
    val orbitX: Int,
    val orbitY: Int,
    val phaseOffset: Float,
)

/** 一个调色板对应的固定流动场参数（逐帧只推进 phase，不重复构建）。 */
private class FlowField(
    val palette: AppleArtworkPalette,
    val blobs: List<FlowBlob>,
    val warpPhase: Float,
    val warpStrength: Float,
    val warpAScale: Float,
    val warpBScale: Float,
    val warpCScale: Float,
    val warpDScale: Float,
    val ribbonX: Float,
    val ribbonY: Float,
    val ribbonDir: Float,
    val ribbonPhase: Float,
    val diagonalGradient: Boolean,
)

private fun buildFlowField(palette: AppleArtworkPalette): FlowField {
    val seed = palette.seed
    val rng = java.util.Random(seed.toLong() * 31L + 17L)
    fun seededFloat() = rng.nextFloat() * 6.2831855f
    fun orbit(range: Int, min: Int = 1) = min + rng.nextInt(range)
    // 每个曲目使用不同的轨道频率 / 半径 / 权重 / 相位，避免所有歌流动形状雷同
    val blobs = listOf(
        FlowBlob(
            palette.dominant,
            weight = 0.30f + rng.nextFloat() * 0.10f,
            radius = 0.33f + rng.nextFloat() * 0.09f,
            orbitX = orbit(4, 1),
            orbitY = orbit(4, 2),
            phaseOffset = seededFloat(),
        ),
        FlowBlob(
            palette.dominant,
            weight = 0.19f + rng.nextFloat() * 0.08f,
            radius = 0.25f + rng.nextFloat() * 0.08f,
            orbitX = orbit(5, 1),
            orbitY = orbit(5, 1),
            phaseOffset = seededFloat(),
        ),
        FlowBlob(
            palette.secondary,
            weight = 0.16f + rng.nextFloat() * 0.07f,
            radius = 0.29f + rng.nextFloat() * 0.09f,
            orbitX = orbit(5, 1),
            orbitY = orbit(5, 1),
            phaseOffset = seededFloat(),
        ),
        FlowBlob(
            palette.accent,
            weight = 0.11f + rng.nextFloat() * 0.05f,
            radius = 0.20f + rng.nextFloat() * 0.07f,
            orbitX = orbit(5, 1),
            orbitY = orbit(5, 1),
            phaseOffset = seededFloat(),
        ),
        FlowBlob(
            palette.highlight,
            weight = 0.05f + rng.nextFloat() * 0.03f,
            radius = 0.13f + rng.nextFloat() * 0.05f,
            orbitX = orbit(5, 1),
            orbitY = orbit(5, 1),
            phaseOffset = seededFloat(),
        ),
    )
    return FlowField(
        palette = palette,
        blobs = blobs,
        warpPhase = seededFloat(),
        warpStrength = FLOW_WARP * (0.85f + rng.nextFloat() * 0.30f),
        warpAScale = 2.6f + rng.nextFloat() * 0.8f,
        warpBScale = 2.2f + rng.nextFloat() * 0.8f,
        warpCScale = 4.4f + rng.nextFloat() * 1.1f,
        warpDScale = 5.2f + rng.nextFloat() * 1.2f,
        ribbonX = 0.8f + rng.nextFloat() * 0.7f,
        ribbonY = 0.6f + rng.nextFloat() * 0.5f,
        ribbonDir = if (rng.nextBoolean()) 1f else -1f,
        ribbonPhase = seededFloat(),
        diagonalGradient = (seed and 8) != 0,
    )
}

/** 逐像素合成流光场：按角色权重叠加柔光斑块，再经过两层域扭曲。 */
private fun fillFlowingLight(
    pixels: IntArray,
    width: Int,
    height: Int,
    field: FlowField,
    phase: Float,
    centersX: FloatArray,
    centersY: FloatArray,
) {
    val palette = field.palette
    val blobs = field.blobs
    for (index in blobs.indices) {
        val blob = blobs[index]
        centersX[index] = 0.5f + blob.radius * 0.9f * sin(phase * blob.orbitX + blob.phaseOffset + index * 1.1f)
        centersY[index] = 0.5f + blob.radius * 0.9f * cos(phase * blob.orbitY + blob.phaseOffset * 0.7f + index * 0.8f)
    }
    val wp = phase + field.warpPhase
    val xDenominator = (width - 1).coerceAtLeast(1).toFloat()
    val yDenominator = (height - 1).coerceAtLeast(1).toFloat()
    var pixelIndex = 0
    for (yIndex in 0 until height) {
        val v = yIndex / yDenominator
        for (xIndex in 0 until width) {
            val u = xIndex / xDenominator

            val warpX = sin(v * 3.0f + wp) * cos(u * field.warpAScale - wp * 0.75f) +
                0.5f * sin((u + v) * field.warpCScale - wp * 1.25f)
            val warpY = cos(u * field.warpBScale - wp) * sin(v * 2.5f + wp * 0.5f) +
                0.5f * cos((u - v) * field.warpDScale + wp)
            var sampleU = u + field.warpStrength * warpX
            var sampleV = v + field.warpStrength * warpY
            sampleU += field.warpStrength * 0.3f * sin(sampleV * 6.9f - wp * 1.5f)
            sampleV += field.warpStrength * 0.3f * cos(sampleU * 7.3f + wp * 1.5f)

            // 底层：从阴影 → 主色 → 辅色的柔和过渡（部分曲目走斜向，增加构图差异）
            val gradientT = if (field.diagonalGradient) {
                sampleU * 0.35f + sampleV * 0.65f
            } else {
                sampleV
            }
            val base = if (gradientT < 0.45f) {
                lerpColor(palette.shadow, palette.dominant, smoothStep(gradientT / 0.45f))
            } else {
                lerpColor(palette.dominant, palette.secondary, smoothStep((gradientT - 0.45f) / 0.55f))
            }
            var red = base.red * FLOW_BASE_WEIGHT
            var green = base.green * FLOW_BASE_WEIGHT
            var blue = base.blue * FLOW_BASE_WEIGHT
            var totalWeight = FLOW_BASE_WEIGHT

            for (index in blobs.indices) {
                val blob = blobs[index]
                val dx = (sampleU - centersX[index]) / blob.radius
                val dy = (sampleV - centersY[index]) / blob.radius
                val distanceSquared = dx * dx + dy * dy
                val falloff = 1f / (1f + distanceSquared * FLOW_BLOB_FALLOFF)
                val weight = falloff * falloff * blob.weight * 3.0f
                totalWeight += weight
                red += blob.color.red * weight
                green += blob.color.green * weight
                blue += blob.color.blue * weight
            }

            // 顶层高光流带：让极光有“丝带”感而不是一团均匀雾（柔化边缘，避免等高线锯齿）
            val ribbon = sin(
                (sampleU * field.ribbonDir + sampleV * 0.8f) * field.ribbonX * 2.7f +
                    sampleV * field.ribbonY - phase * 1.5f + field.ribbonPhase,
            )
            val ribbonT = smoothStep(
                (ribbon - FLOW_RIBBON_START) / (FLOW_RIBBON_END - FLOW_RIBBON_START),
            )
            if (ribbonT > 0f) {
                val weight = ribbonT * ribbonT * FLOW_RIBBON_WEIGHT
                totalWeight += weight
                red += palette.highlight.red * weight
                green += palette.highlight.green * weight
                blue += palette.highlight.blue * weight
            }

            pixels[pixelIndex++] = packArgb(red / totalWeight, green / totalWeight, blue / totalWeight)
        }
    }
}

private fun lerpColor(from: Color, to: Color, amount: Float): Color {
    val t = amount.coerceIn(0f, 1f)
    return Color(
        red = from.red + (to.red - from.red) * t,
        green = from.green + (to.green - from.green) * t,
        blue = from.blue + (to.blue - from.blue) * t,
        alpha = 1f,
    )
}

private fun smoothStep(value: Float): Float {
    val t = value.coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

private fun packArgb(red: Float, green: Float, blue: Float): Int =
    (0xFF shl 24) or
        ((red.coerceIn(0f, 1f) * 255f).roundToInt() shl 16) or
        ((green.coerceIn(0f, 1f) * 255f).roundToInt() shl 8) or
        (blue.coerceIn(0f, 1f) * 255f).roundToInt()
