package com.nichx.niplayer.feature.player

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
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
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.IntSize
import androidx.core.graphics.ColorUtils
import com.nichx.niplayer.datastore.AppleAuroraMode
import com.nichx.niplayer.datastore.PlayerSettings
import com.nichx.niplayer.designsystem.motion.LocalNiReduceMotion
import com.nichx.niplayer.player.kernel.audio.AudioRhythmBus
import java.util.LinkedHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.cos
import kotlin.math.exp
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
private const val FLOW_SPEED = 0.62f

/** 域扭曲强度（屏幕归一化单位）——正是它让色场「流动」而不是原地呼吸。 */
private const val FLOW_WARP = 0.18f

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
    auroraMode: AppleAuroraMode = AppleAuroraMode.FOLLOW_COVER,
) {
    // 关闭流光时由布局回落到封面网格/纯色渐变，这里不绘制流光层
    if (auroraMode == AppleAuroraMode.OFF) return
    val soft = auroraMode == AppleAuroraMode.SOFT
    Crossfade(
        targetState = palette,
        animationSpec = tween(durationMillis = PALETTE_FADE_MS, easing = FastOutSlowInEasing),
        label = "appleAuroraPalette",
        modifier = modifier.fillMaxSize(),
    ) { current ->
        FlowingLightLayer(
            palette = current,
            isPlaying = isPlaying,
            soft = soft,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Composable
private fun FlowingLightLayer(
    palette: AppleArtworkPalette,
    isPlaying: Boolean,
    soft: Boolean,
    modifier: Modifier = Modifier,
) {
    // API 33+ 优先使用 AGSL RuntimeShader 在 GPU 上渲染；低版本或 shader 编译/运行异常时回退 CPU 网格
    val field = remember(palette, soft) { buildFlowField(palette, soft) }
    val holder = remember { AuroraRhythmHolder() }
    val rhythmEnabled = PlayerSettings.appleAuroraRhythmEnabled
    LaunchedEffect(rhythmEnabled) {
        if (!rhythmEnabled) {
            holder.energy = 0f
            holder.beat = 0f
            return@LaunchedEffect
        }
        AudioRhythmBus.level.collect { level ->
            holder.energy = level.energy
            holder.beat = level.beat
        }
    }
    val agslShader = remember {
        if (Build.VERSION.SDK_INT >= 33) {
            runCatching { RuntimeShader(buildAuroraAgsShader()) }.getOrNull()
        } else {
            null
        }
    }
    if (agslShader != null) {
        AgslFlowingLightLayer(
            palette = palette,
            field = field,
            isPlaying = isPlaying,
            shader = agslShader,
            rhythm = holder,
            soft = soft,
            modifier = modifier,
        )
    } else {
        CpuFlowingLightLayer(
            palette = palette,
            isPlaying = isPlaying,
            soft = soft,
            rhythm = holder,
            modifier = modifier,
        )
    }
}

/** 极光节奏电平持有者：音频输出线程写入 StateFlow，界面协程写入此 holder 供绘制/动画循环读取。 */
private class AuroraRhythmHolder {
    @Volatile var energy: Float = 0f
    @Volatile var beat: Float = 0f
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
private fun AgslFlowingLightLayer(
    palette: AppleArtworkPalette,
    field: FlowField,
    isPlaying: Boolean,
    shader: RuntimeShader,
    rhythm: AuroraRhythmHolder,
    soft: Boolean,
    modifier: Modifier = Modifier,
) {
    val reduceMotion = LocalNiReduceMotion.current
    val phase = remember { mutableStateOf(0f) }
    val flowStarted = remember { booleanArrayOf(false) }
    val smoothed = remember { floatArrayOf(0f, 0f) }
    val brush = remember(shader) { ShaderBrush(shader) }

    LaunchedEffect(palette, isPlaying, reduceMotion, field) {
        if (reduceMotion || !isPlaying) return@LaunchedEffect
        if (!flowStarted[0]) {
            delay(FLOW_START_DELAY_MS)
            flowStarted[0] = true
        }
        var lastFrameNanos = 0L
        val intervalNanos = FLOW_FRAME_INTERVAL_MS * 1_000_000L
        while (true) {
            val frameNanos = withFrameNanos { it }
            val deltaNanos = if (lastFrameNanos == 0L) intervalNanos else frameNanos - lastFrameNanos
            if (deltaNanos < intervalNanos) continue
            val deltaMs = (deltaNanos / 1_000_000f).coerceIn(1f, 100f)
            lastFrameNanos = frameNanos
            // 二次平滑：把音频缓冲级节奏包络再按帧插值，避免视觉跳变
            smoothRhythmLevels(rhythm, smoothed, deltaMs)
            val intensity = if (soft) 0.5f else 1f
            val rhythmBoost = 1f + (smoothed[0] * 0.55f + smoothed[1] * 0.75f) * intensity
            phase.value = (phase.value +
                FLOW_SPEED * field.flowSpeed * rhythmBoost.coerceAtMost(2.2f) * deltaMs / 1_000f) %
                FLOW_PHASE_PERIOD
        }
    }

    Canvas(modifier = modifier.fillMaxSize()) {
        val currentPhase = phase.value
        val width = size.width.coerceAtLeast(1f)
        val height = size.height.coerceAtLeast(1f)
        val intensity = if (soft) 0.5f else 1f
        val rhythmEnergy = if (isPlaying) smoothed[0] * intensity else 0f
        val rhythmBeat = if (isPlaying) smoothed[1] * intensity else 0f
        applyAuroraUniforms(shader, palette, field, currentPhase, width, height, rhythmEnergy, rhythmBeat)
        drawRect(brush = brush, size = size)
        drawAuroraScrim(palette)
    }
}

@Composable
private fun CpuFlowingLightLayer(
    palette: AppleArtworkPalette,
    isPlaying: Boolean,
    soft: Boolean,
    rhythm: AuroraRhythmHolder,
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
    // 帧级平滑后的节奏电平：[0]=energy [1]=beat，避免音频缓冲边界视觉跳变
    val smoothedRhythm = remember { floatArrayOf(0f, 0f) }

    // 每个调色板只构建一次流动场参数（色源轨道、扭曲、丝带），避免每帧重建 RNG / 列表
    val field = remember(palette, soft) { buildFlowField(palette, soft) }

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

    LaunchedEffect(palette, isPlaying, reduceMotion, soft) {
        val flowSpeed = if (soft) FLOW_SPEED * 0.62f else FLOW_SPEED
        val intensity = if (soft) 0.5f else 1f
        // 写下一张缓冲，然后让 tick 自增：tick 单调递增 → 一定触发重绘（见类头说明）
        suspend fun renderFrame(phase: Float, energy: Float = 0f, beat: Float = 0f) {
            val writeIndex = frameTick.intValue % 2
            withContext(Dispatchers.Default) {
                fillFlowingLight(
                    pixels, FLOW_MESH_WIDTH, FLOW_MESH_HEIGHT, field, phase, centersX, centersY,
                    energy, beat,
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
            smoothRhythmLevels(rhythm, smoothedRhythm, deltaMs)
            val rhythmBoost = 1f + (smoothedRhythm[0] * 0.55f + smoothedRhythm[1] * 0.75f) * intensity
            phaseHolder[0] = (phaseHolder[0] +
                flowSpeed * rhythmBoost.coerceAtMost(2.2f) * deltaMs / 1_000f) % FLOW_PHASE_PERIOD
            renderFrame(
                phaseHolder[0],
                energy = smoothedRhythm[0] * intensity,
                beat = smoothedRhythm[1] * intensity,
            )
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
        drawAuroraScrim(palette)
    }
}

/** 把音频缓冲级节奏电平在绘制帧上做指数平滑，消除一闪一闪的跳变。 */
private fun smoothRhythmLevels(rhythm: AuroraRhythmHolder, smoothed: FloatArray, deltaMs: Float) {
    val energyK = (1f - exp(-deltaMs / 140f)).coerceIn(0f, 1f)
    val beatK = (1f - exp(-deltaMs / 170f)).coerceIn(0f, 1f)
    smoothed[0] += (rhythm.energy - smoothed[0]) * energyK
    smoothed[1] += (rhythm.beat - smoothed[1]) * beatK
    if (smoothed[0] < 0.002f) smoothed[0] = 0f
    if (smoothed[1] < 0.002f) smoothed[1] = 0f
}

/** 极光之上的一层很轻的明暗兜底，保证前景文字/控件对比度。 */
private fun DrawScope.drawAuroraScrim(palette: AppleArtworkPalette) {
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

/** AGSL 源：与 [fillFlowingLight] CPU 版本保持同一套色源/域扭曲/丝带公式。 */
private fun buildAuroraAgsShader(): String = buildString {
    appendLine(
        """
        uniform float2 uResolution;
        uniform float uPhase;
        uniform float3 uDominant;
        uniform float3 uSecondary;
        uniform float3 uAccent;
        uniform float3 uHighlight;
        uniform float3 uShadow;
        uniform float4 uWarp;
        uniform float4 uWarp2;
        uniform float4 uRibbon;
        uniform float2 uRhythm;
        uniform float2 uGradient;
        """.trimIndent(),
    )
    // 5 个色源（主色×2、辅色、强调色、高光）与轨道参数
    for (index in 0 until FLOW_BLOB_COUNT) {
        appendLine("uniform float4 uBlob$index;")
        appendLine("uniform float3 uBColor$index;")
        appendLine("uniform float uBlobPhase$index;")
    }
    appendLine(
        """
        float3 lerp3(float3 a, float3 b, float t) {
            return a + (b - a) * t;
        }

        half4 main(float2 fragCoord) {
            float2 uv = fragCoord / uResolution;
            float phase = uPhase;
            float wp = phase + uWarp.x;
            float warpX = sin(uv.y * 3.0 + wp) * cos(uv.x * uWarp.z - wp * 0.75)
                + 0.5 * sin((uv.x + uv.y) * uWarp2.x - wp * 1.25);
            float warpY = cos(uv.x * uWarp.w - wp) * sin(uv.y * 2.5 + wp * 0.5)
                + 0.5 * cos((uv.x - uv.y) * uWarp2.y + wp);
            float warpAmt = uWarp.y * (1.0 + uRhythm.x * 0.18 + uRhythm.y * 0.30);
            float su = uv.x + warpAmt * warpX;
            float sv = uv.y + warpAmt * warpY;
            su += warpAmt * 0.22 * sin(sv * 4.6 - wp * 1.5);
            sv += warpAmt * 0.22 * cos(su * 4.9 + wp * 1.5);

            float g = clamp(0.5 + (uv.x - 0.5) * uGradient.x + (uv.y - 0.5) * uGradient.y, 0.0, 1.0);
            float3 base = lerp3(uDominant, uSecondary, smoothstep(0.0, 0.75, g));
            base = lerp3(base, uAccent, smoothstep(0.65, 1.0, g) * 0.35);
            base = lerp3(base, uShadow, 0.10);
            float3 acc = base * 0.16;
            float total = 0.16;
        """.trimIndent(),
    )
    for (index in 0 until FLOW_BLOB_COUNT) {
        appendLine(
            """
            {
                float4 blob = uBlob$index;
                float cx = 0.5 + blob.y * 0.9 * sin(phase * blob.z + uBlobPhase$index + ${index}.0 * 1.1);
                float cy = 0.5 + blob.y * 0.9 * cos(phase * blob.w + uBlobPhase$index * 0.7 + ${index}.0 * 0.8);
                float dx = (su - cx) / blob.y;
                float dy = (sv - cy) / blob.y;
                float d2 = dx * dx + dy * dy;
                float falloff = 1.0 / (1.0 + d2 * 2.4);
                float w = falloff * falloff * blob.x * 3.0;
                total += w;
                acc += uBColor$index * w;
            }
            """.trimIndent(),
        )
    }
    appendLine(
        """
            float ribbon = sin((su * uRibbon.x + sv * 0.8) * uWarp2.z * 2.7
                + sv * uWarp2.w - phase * 1.5 + uRibbon.y);
            float ribbonT = smoothstep(-0.35, 1.0, ribbon);
            if (ribbonT > 0.0) {
                float w = ribbonT * ribbonT * uRibbon.z * (1.0 + uRhythm.y * 0.5);
                total += w;
                acc += uHighlight * w;
            }
            float3 col = acc / total;
            col *= 1.0 + uRhythm.y * 0.07 + uRhythm.x * 0.04;
            col = clamp(col, 0.0, 1.0);
            return half4(half3(col), 1.0);
        }
        """.trimIndent(),
    )
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun applyAuroraUniforms(
    shader: RuntimeShader,
    palette: AppleArtworkPalette,
    field: FlowField,
    phase: Float,
    width: Float,
    height: Float,
    rhythmEnergy: Float,
    rhythmBeat: Float,
) {
    fun setColor(name: String, color: Color) {
        shader.setFloatUniform(name, color.red, color.green, color.blue)
    }
    shader.setFloatUniform("uResolution", width, height)
    shader.setFloatUniform("uPhase", phase)
    shader.setFloatUniform("uRhythm", rhythmEnergy, rhythmBeat)
    setColor("uDominant", palette.dominant)
    setColor("uSecondary", palette.secondary)
    setColor("uAccent", palette.accent)
    setColor("uHighlight", palette.highlight)
    setColor("uShadow", palette.shadow)
    shader.setFloatUniform(
        "uWarp",
        field.warpPhase,
        field.warpStrength,
        field.warpAScale,
        field.warpBScale,
    )
    shader.setFloatUniform(
        "uWarp2",
        field.warpCScale,
        field.warpDScale,
        field.ribbonX,
        field.ribbonY,
    )
    shader.setFloatUniform(
        "uRibbon",
        field.ribbonDir,
        field.ribbonPhase,
        field.ribbonWeight,
        0f,
    )
    shader.setFloatUniform("uGradient", field.gradientX, field.gradientY)
    field.blobs.forEachIndexed { index, blob ->
        shader.setFloatUniform(
            "uBlob$index",
            blob.weight,
            blob.radius,
            blob.orbitX.toFloat(),
            blob.orbitY.toFloat(),
        )
        setColor("uBColor$index", blob.color)
        shader.setFloatUniform("uBlobPhase$index", blob.phaseOffset)
    }
}

/** 新分层极光：角色化权重色源 + 大色斑 + 高光流带，避免所有颜色等权混成一片。 */
private const val FLOW_BASE_WEIGHT = 0.16f
private const val FLOW_BLOB_FALLOFF = 2.4f

/**
 * 高光丝带：用 [FLOW_RIBBON_START]..[FLOW_RIBBON_END] 的柔化区间代替硬阈值。
 *
 * 硬阈值会在网格上画出等高线状的硬边，放大后就是用户看到的锯齿；柔和过渡后边缘平滑。
 */
private const val FLOW_RIBBON_START = -0.35f
private const val FLOW_RIBBON_END = 1.0f
private const val FLOW_RIBBON_WEIGHT = 0.06f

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
    val ribbonWeight: Float,
    /** 底层渐变方向（随机角度，避免深色永远固定在顶部）。 */
    val gradientX: Float,
    val gradientY: Float,
    val flowSpeed: Float,
)

private fun buildFlowField(palette: AppleArtworkPalette, soft: Boolean): FlowField {
    val seed = palette.seed
    val rng = java.util.Random(seed.toLong() * 31L + 17L)
    fun seededFloat() = rng.nextFloat() * 6.2831855f
    fun orbit(range: Int, min: Int = 1) = min + rng.nextInt(range)
    // 每个曲目使用不同的轨道频率 / 半径 / 权重 / 相位，避免所有歌流动形状雷同
    val blobs = listOf(
        FlowBlob(
            palette.dominant,
            weight = 0.30f + rng.nextFloat() * 0.10f,
            radius = 0.46f + rng.nextFloat() * 0.14f,
            orbitX = orbit(4, 1),
            orbitY = orbit(4, 2),
            phaseOffset = seededFloat(),
        ),
        FlowBlob(
            palette.dominant,
            weight = 0.19f + rng.nextFloat() * 0.08f,
            radius = 0.38f + rng.nextFloat() * 0.12f,
            orbitX = orbit(5, 1),
            orbitY = orbit(5, 1),
            phaseOffset = seededFloat(),
        ),
        FlowBlob(
            palette.secondary,
            weight = 0.16f + rng.nextFloat() * 0.07f,
            radius = 0.42f + rng.nextFloat() * 0.14f,
            orbitX = orbit(5, 1),
            orbitY = orbit(5, 1),
            phaseOffset = seededFloat(),
        ),
        FlowBlob(
            palette.accent,
            weight = 0.11f + rng.nextFloat() * 0.05f,
            radius = 0.34f + rng.nextFloat() * 0.12f,
            orbitX = orbit(5, 1),
            orbitY = orbit(5, 1),
            phaseOffset = seededFloat(),
        ),
        FlowBlob(
            palette.highlight,
            weight = 0.05f + rng.nextFloat() * 0.03f,
            radius = 0.28f + rng.nextFloat() * 0.10f,
            orbitX = orbit(5, 1),
            orbitY = orbit(5, 1),
            phaseOffset = seededFloat(),
        ),
    )
    return FlowField(
        palette = palette,
        blobs = blobs,
        warpPhase = seededFloat(),
        warpStrength = FLOW_WARP * (0.85f + rng.nextFloat() * 0.30f) * (if (soft) 0.62f else 1f),
        warpAScale = 2.6f + rng.nextFloat() * 0.8f,
        warpBScale = 2.2f + rng.nextFloat() * 0.8f,
        warpCScale = 3.4f + rng.nextFloat() * 0.8f,
        warpDScale = 4.0f + rng.nextFloat() * 0.8f,
        ribbonX = 0.6f + rng.nextFloat() * 0.5f,
        ribbonY = 0.5f + rng.nextFloat() * 0.4f,
        ribbonDir = if (rng.nextBoolean()) 1f else -1f,
        ribbonPhase = seededFloat(),
        ribbonWeight = FLOW_RIBBON_WEIGHT * (if (soft) 0.55f else 1f),
        gradientX = cos(rng.nextFloat() * 6.2831855f) * 1.05f,
        gradientY = sin(rng.nextFloat() * 6.2831855f) * 1.05f,
        flowSpeed = if (soft) 0.62f else 1f,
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
    rhythmEnergy: Float = 0f,
    rhythmBeat: Float = 0f,
) {
    val warpAmount = field.warpStrength * (1f + rhythmEnergy * 0.18f + rhythmBeat * 0.30f)
    val ribbonWeight = field.ribbonWeight * (1f + rhythmBeat * 0.5f)
    val colorGain = 1f + rhythmBeat * 0.07f + rhythmEnergy * 0.04f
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
            var sampleU = u + warpAmount * warpX
            var sampleV = v + warpAmount * warpY
            sampleU += warpAmount * 0.22f * sin(sampleV * 4.6f - wp * 1.5f)
            sampleV += warpAmount * 0.22f * cos(sampleU * 4.9f + wp * 1.5f)

            // 底层：以主色/辅色/强调色为主并随机渐变方向；暗部仅低比例混入，
            // 避免深色永远固定在上部，也避免高对比把色场切成窄条。
            val g = (0.5f + (u - 0.5f) * field.gradientX + (v - 0.5f) * field.gradientY)
                .coerceIn(0f, 1f)
            var base = lerpColor(palette.dominant, palette.secondary, smoothStep(g / 0.75f))
            base = lerpColor(base, palette.accent, smoothStep((g - 0.65f) / 0.35f) * 0.35f)
            base = lerpColor(base, palette.shadow, 0.10f)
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
                val weight = ribbonT * ribbonT * ribbonWeight
                totalWeight += weight
                red += palette.highlight.red * weight
                green += palette.highlight.green * weight
                blue += palette.highlight.blue * weight
            }

            pixels[pixelIndex++] = packArgb(
                red / totalWeight * colorGain,
                green / totalWeight * colorGain,
                blue / totalWeight * colorGain,
            )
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
