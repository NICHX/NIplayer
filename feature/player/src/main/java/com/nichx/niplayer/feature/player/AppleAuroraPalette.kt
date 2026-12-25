package com.nichx.niplayer.feature.player

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import com.nichx.niplayer.datastore.AppleAuroraMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.LinkedHashMap
import kotlin.math.abs
import kotlin.math.min

/**
 * Apple Music 极光背景的主题色板。
 *
 * 色板不再是 3×3 平均色：从封面聚类后按角色拆成
 * 主色 / 辅色 / 强调色 / 高光 / 阴影，供分层极光渲染与兜底使用。
 */
internal data class AppleArtworkPalette(
    val dominant: Color,
    val secondary: Color,
    val accent: Color,
    val highlight: Color,
    val shadow: Color,
    val average: Color,
    /** 用于构图种子（同一首歌的色源轨道不同，避免所有歌流动形状一模一样）。 */
    val seed: Int = 0,
    /** 是否为浅底极光：浅色封面用浅色色板 + 深色前景 ink，深色封面沿用深色色板 + 白色前景。 */
    val isLight: Boolean = false,
) {
    /** 兼容旧的 9 色接口（若仍有调用方按 cells 取色）。 */
    val cells: List<Color>
        get() = listOf(
            secondary, dominant, accent,
            dominant, highlight, dominant,
            shadow, secondary, dominant,
        )

    companion object {
        private const val DEFAULT_FALLBACK_HUE = 250f

        /** 无封面 / 加载中的兜底：使用给定主题色的色相 + 曲目 seed 微调。 */
        fun fallback(seed: Int = 0, tint: Color? = null): AppleArtworkPalette =
            buildNeutralPalette(0f, 0f, seed, tint?.hsl()?.get(0) ?: DEFAULT_FALLBACK_HUE)
    }
}

private const val PALETTE_GRID_PIXEL_STEP = 2
private const val KMEANS_K = 5
private const val KMEANS_ITERATIONS = 8

private val paletteCache = object : LinkedHashMap<String, AppleArtworkPalette>(0, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, AppleArtworkPalette>) =
        size > 16
}

// 组合（主线程）读取、LaunchedEffect（IO 线程）写入：accessOrder 的 LinkedHashMap 必须加锁
private fun paletteCacheGet(key: String): AppleArtworkPalette? =
    synchronized(paletteCache) { paletteCache[key] }

private fun paletteCachePut(key: String, palette: AppleArtworkPalette) {
    synchronized(paletteCache) { paletteCache[key] = palette }
}

/**
 * 读取封面并提取角色化主题色板；同一封面路径只计算一次。
 *
 * @param fallbackSeed 无封面或计算完成前兜底色板的种子（通常取歌名 hash）
 * @param auroraMode 极光档位（跟随封面 / 柔和 / 始终深色 / 关闭）
 * @param forceDark 旧参数兼容：为 true 时等价于 [AppleAuroraMode.ALWAYS_DARK]
 */
@Composable
internal fun rememberAppleArtworkPalette(
    coverPath: String?,
    fallbackSeed: Int = 0,
    fallbackTint: Color = Color(0xFF5B6CFF),
    forceDark: Boolean = false,
    auroraMode: AppleAuroraMode = AppleAuroraMode.FOLLOW_COVER,
): AppleArtworkPalette {
    val mode = if (forceDark) AppleAuroraMode.ALWAYS_DARK else auroraMode
    val fallbackHue = fallbackTint.hsl().get(0)
    val fallback = remember(fallbackSeed, fallbackTint) {
        AppleArtworkPalette.fallback(fallbackSeed, fallbackTint)
    }
    // 版本化路径（带 `?t=`）用作缓存/重组 key：匹配封面或动态封面覆盖同一个缓存文件时
    // 路径串会变化，从而触发重新取色；真正解码文件前再剥掉查询串。
    val versionedPath = coverPath?.takeIf { it.isNotBlank() }
    val decodePath = versionedPath?.stripCoverCacheBuster()?.takeIf { it.isNotBlank() }
    val cacheKey = "$versionedPath|${fallbackHue.toInt()}|${mode.key}"
    // 首帧就同步给出一个超小图快速色板：避免进入播放器的瞬间先用深色兜底，
    // 导致浅色封面的下半屏在异步取色完成前「黑一下」。
    val quickPalette = remember(versionedPath, fallbackHue, mode) {
        paletteCacheGet(cacheKey) ?: decodePath?.let { path ->
            runCatching { decodeQuickPalette(path, fallbackHue, mode) }.getOrNull()
        }
    }
    // 切换曲目时用新封面的快速色板起步；异步完整取色完成后再无感替换为精细色板
    var palette by remember(versionedPath, fallbackHue, mode) {
        mutableStateOf(quickPalette)
    }
    LaunchedEffect(versionedPath, fallbackSeed, fallbackHue, mode) {
        if (decodePath == null) {
            palette = fallback
            return@LaunchedEffect
        }
        paletteCacheGet(cacheKey)?.let {
            palette = it
            return@LaunchedEffect
        }
        val computed = withContext(Dispatchers.IO) {
            runCatching { decodePalette(decodePath, fallbackHue, mode) }.getOrNull()
        }
        if (computed != null) {
            paletteCachePut(cacheKey, computed)
            palette = computed
        } else {
            // 解码失败（文件缺失/损坏）：落到兜底，避免一直沿用上一首的色板
            palette = fallback
        }
    }
    return if (versionedPath == null) {
        fallback
    } else {
        palette ?: quickPalette ?: paletteCacheGet(cacheKey) ?: fallback
    }
}

/** 同步超小图快速取色（约 32px），仅用于首帧避免浅色封面先闪深色。 */
private fun decodeQuickPalette(path: String, fallbackHue: Float, mode: AppleAuroraMode): AppleArtworkPalette? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= 32 && bounds.outHeight / (sample * 2) >= 32) {
        sample *= 2
    }
    val decoded = BitmapFactory.decodeFile(
        path,
        BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        },
    ) ?: return null
    val result = runCatching { makePalette(decoded, path.hashCode(), fallbackHue, mode) }.getOrNull()
    decoded.recycle()
    return result
}

private fun decodePalette(path: String, fallbackHue: Float, mode: AppleAuroraMode): AppleArtworkPalette? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= 64 && bounds.outHeight / (sample * 2) >= 64) {
        sample *= 2
    }
    val decoded = BitmapFactory.decodeFile(
        path,
        BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        },
    ) ?: return null
    val result = runCatching { makePalette(decoded, path.hashCode(), fallbackHue, mode) }.getOrNull()
    decoded.recycle()
    return result
}

private data class Cluster(
    val color: Color,
    val weight: Float,
)

private fun makePalette(bitmap: Bitmap, seed: Int, fallbackHue: Float, mode: AppleAuroraMode): AppleArtworkPalette {
    val samples = ArrayList<FloatArray>(1024)
    val width = bitmap.width
    val height = bitmap.height
    var y = 0
    while (y < height) {
        var x = 0
        while (x < width) {
            val pixel = bitmap.getPixel(x, y)
            val a = (pixel ushr 24) and 0xFF
            if (a >= 128) {
                samples += floatArrayOf(
                    ((pixel shr 16) and 0xFF) / 255f,
                    ((pixel shr 8) and 0xFF) / 255f,
                    (pixel and 0xFF) / 255f,
                )
            }
            x += PALETTE_GRID_PIXEL_STEP
        }
        y += PALETTE_GRID_PIXEL_STEP
    }
    if (samples.isEmpty()) return buildNeutralPalette(0f, 0f, seed, fallbackHue)
    val clusters = kMeans(samples)
    if (clusters.isEmpty()) return buildNeutralPalette(0f, 0f, seed, fallbackHue)
    return buildPalette(clusters, seed, fallbackHue, coverIsLight = analyzeCoverIsLight(samples), mode = mode)
}

/**
 * 判断封面整体是否为浅色（决定极光走浅底还是深底）。
 *
 * 只看平均亮度会把「大面积黑白拼贴」误判成浅色，所以同时要求暗像素占比不高：
 * 平均亮度 ≥ 0.58 且明显暗部（亮度 < 0.28）占比 ≤ 32% 才算浅色封面。
 */
internal fun analyzeCoverIsLight(samples: List<FloatArray>): Boolean {
    if (samples.isEmpty()) return false
    var lumaSum = 0f
    var darkCount = 0
    for (sample in samples) {
        val luma = 0.2126f * sample[0] + 0.7152f * sample[1] + 0.0722f * sample[2]
        lumaSum += luma
        if (luma < 0.28f) darkCount++
    }
    val averageLuma = lumaSum / samples.size
    val darkRatio = darkCount.toFloat() / samples.size
    return averageLuma >= 0.58f && darkRatio <= 0.32f
}

/** 测试入口：用给定颜色（等权重聚类）走完整色板构建，验证明暗判定与色板明度值域。 */
internal fun buildApplePaletteForColors(
    colors: List<Color>,
    seed: Int = 0,
    fallbackHue: Float = 250f,
    forceDark: Boolean = false,
    auroraMode: AppleAuroraMode = AppleAuroraMode.FOLLOW_COVER,
): AppleArtworkPalette {
    val mode = if (forceDark) AppleAuroraMode.ALWAYS_DARK else auroraMode
    if (colors.isEmpty()) return applyAuroraMode(buildNeutralPalette(0f, 0f, seed, fallbackHue), mode)
    val samples = colors.map { color -> floatArrayOf(color.red, color.green, color.blue) }
    val weight = 1f / colors.size
    val clusters = colors.map { color -> Cluster(color, weight) }
    return buildPalette(
        clusters = clusters,
        seed = seed,
        fallbackHue = fallbackHue,
        coverIsLight = analyzeCoverIsLight(samples),
        mode = mode,
    )
}

private fun kMeans(samples: List<FloatArray>): List<Cluster> {
    val k = min(KMEANS_K, samples.size)
    val centers = ArrayList<FloatArray>(k)
    // 第一个中心取更“有颜色且可见”的样本：纯白/纯黑封面也能落到中间调
    centers += samples.maxByOrNull { rgb ->
        val hsl = rgbHsl(rgb)
        hsl[1] * (0.35f + hsl[2] * 0.65f)
    }!!.copyOf()
    // 最远点初始化：让初始中心尽量覆盖不同色相/明度
    while (centers.size < k) {
        var best: FloatArray? = null
        var bestDistance = -1f
        for (sample in samples) {
            var nearest = Float.MAX_VALUE
            for (center in centers) {
                val d = sqDistance(sample, center)
                if (d < nearest) nearest = d
            }
            if (nearest > bestDistance) {
                bestDistance = nearest
                best = sample
            }
        }
        if (best == null) break
        centers += best.copyOf()
    }
    val counts = IntArray(centers.size)
    val sums = Array(centers.size) { FloatArray(3) }
    repeat(KMEANS_ITERATIONS) {
        counts.fill(0)
        sums.forEach { it.fill(0f) }
        for (sample in samples) {
            var bestIndex = 0
            var bestDistance = Float.MAX_VALUE
            for (index in centers.indices) {
                val d = sqDistance(sample, centers[index])
                if (d < bestDistance) {
                    bestDistance = d
                    bestIndex = index
                }
            }
            counts[bestIndex]++
            sums[bestIndex][0] += sample[0]
            sums[bestIndex][1] += sample[1]
            sums[bestIndex][2] += sample[2]
        }
        for (index in centers.indices) {
            val count = counts[index]
            if (count > 0) {
                centers[index][0] = sums[index][0] / count
                centers[index][1] = sums[index][1] / count
                centers[index][2] = sums[index][2] / count
            }
        }
    }
    val total = samples.size.toFloat()
    return centers.indices
        .filter { counts[it] > 0 }
        .map { index ->
            Cluster(
                color = Color(centers[index][0], centers[index][1], centers[index][2]),
                weight = counts[index] / total,
            )
        }
        .sortedByDescending { it.weight }
}

private fun sqDistance(a: FloatArray, b: FloatArray): Float {
    val dr = a[0] - b[0]
    val dg = a[1] - b[1]
    val db = a[2] - b[2]
    return dr * dr + dg * dg + db * db
}

private fun rgbHsl(rgb: FloatArray): FloatArray = rgbToHsl(rgb[0], rgb[1], rgb[2])

/**
 * 纯 Kotlin RGB → HSL（0..1 输入，色相 0..360）。
 *
 * 不用 `ColorUtils`：它依赖 Android Framework，既让色板算法无法在 JVM 单测里验证，
 * 又引入 8-bit 量化误差。
 */
private fun rgbToHsl(r: Float, g: Float, b: Float): FloatArray {
    val max = maxOf(r, g, b)
    val min = minOf(r, g, b)
    val light = (max + min) / 2f
    val delta = max - min
    if (delta <= 1e-6f) return floatArrayOf(0f, 0f, light.coerceIn(0f, 1f))
    val sat = if (light > 0.5f) {
        delta / (2f - max - min)
    } else {
        delta / (max + min)
    }
    val hue = when (max) {
        r -> 60f * (((g - b) / delta) % 6f)
        g -> 60f * (((b - r) / delta) + 2f)
        else -> 60f * (((r - g) / delta) + 4f)
    }
    return floatArrayOf(normalizeHue(hue), sat.coerceIn(0f, 1f), light.coerceIn(0f, 1f))
}

/** 纯 Kotlin HSL → Color（色相 0..360，饱和度/亮度 0..1）。 */
private fun hslToColor(hue: Float, saturation: Float, lightness: Float): Color {
    val s = saturation.coerceIn(0f, 1f)
    val l = lightness.coerceIn(0f, 1f)
    val c = (1f - abs(2f * l - 1f)) * s
    val hp = normalizeHue(hue) / 60f
    val x = c * (1f - abs(hp % 2f - 1f))
    val (r1, g1, b1) = when {
        hp < 1f -> Triple(c, x, 0f)
        hp < 2f -> Triple(x, c, 0f)
        hp < 3f -> Triple(0f, c, x)
        hp < 4f -> Triple(0f, x, c)
        hp < 5f -> Triple(x, 0f, c)
        else -> Triple(c, 0f, x)
    }
    val m = l - c / 2f
    return Color(
        red = (r1 + m).coerceIn(0f, 1f),
        green = (g1 + m).coerceIn(0f, 1f),
        blue = (b1 + m).coerceIn(0f, 1f),
        alpha = 1f,
    )
}

private fun buildPalette(
    clusters: List<Cluster>,
    seed: Int,
    fallbackHue: Float,
    coverIsLight: Boolean,
    mode: AppleAuroraMode,
): AppleArtworkPalette {
    // 浅色封面且不是「始终深色」→ 浅底极光（粉彩色板 + 深色前景 ink）
    val useLight = coverIsLight && mode != AppleAuroraMode.ALWAYS_DARK
    val byWeight = clusters.sortedByDescending { it.weight }
    if (byWeight.isEmpty()) {
        return applyAuroraMode(
            if (useLight) {
                buildLightNeutralPalette(0f, 0f, seed, fallbackHue)
            } else {
                buildNeutralPalette(0f, 0f, seed, fallbackHue)
            },
            mode,
        )
    }
    val colorful = clusters.filter { cluster ->
        val hsl = cluster.color.hsl()
        hsl[1] >= 0.12f && hsl[2] in 0.05f..0.95f && cluster.weight >= 0.015f
    }
    val colorfulWeight = colorful.sumOf { it.weight.toDouble() }.toFloat()
    if (colorful.isEmpty() || colorfulWeight < 0.06f) {
        val avg = byWeight.first().color.hsl()
        return applyAuroraMode(
            if (useLight) {
                buildLightNeutralPalette(avg[0], avg[1], seed, fallbackHue)
            } else {
                buildNeutralPalette(avg[0], avg[1], seed, fallbackHue)
            },
            mode,
        )
    }

    // 主色从“有彩度且面积较大”的聚类里选：避免封面大面积为黑/白时整个极光变随机色
    val primaryCluster = colorful.maxByOrNull { cluster ->
        val hsl = cluster.color.hsl()
        cluster.weight * 0.70f + hsl[1] * 0.30f
    } ?: colorful.first()
    val primaryHsl = primaryCluster.color.hsl()

    // 强调色：优先高彩度，同时倾向与主色近色相，避免五颜六色像调色盘
    val accentCluster = colorful.maxByOrNull { cluster ->
        val hsl = cluster.color.hsl()
        val hueDiff = hueDistanceDeg(hsl[0], primaryHsl[0]) / 180f
        hsl[1] * hsl[1] * (0.4f + hsl[2] * 0.6f) * (0.4f + cluster.weight) * (1f - hueDiff * 0.35f)
    } ?: primaryCluster
    val accentHsl = accentCluster.color.hsl()

    // 辅色：取与主色/强调色色相接近但有一定差异的聚类
    val remaining = clusters.filter { it !== accentCluster && it !== primaryCluster }
    val secondaryCluster = remaining.maxByOrNull { cluster ->
        val hsl = cluster.color.hsl()
        val hueDiff = hueDistanceDeg(hsl[0], accentHsl[0])
        val harmony = (1f - (hueDiff / 150f).coerceIn(0f, 1f)) * 0.8f + hsl[1] * 0.5f
        cluster.weight * 0.6f + harmony
    } ?: remaining.maxByOrNull { it.weight }

    val domHue = primaryHsl[0]
    val accHue = accentHsl[0]

    var secHue = secondaryCluster?.color?.hsl()?.get(0) ?: (domHue + 32f)
    if (hueDistanceDeg(secHue, domHue) < 16f) {
        secHue = domHue + if (normalizeHue(accHue) >= normalizeHue(domHue)) 28f else -28f
    }
    if (hueDistanceDeg(secHue, accHue) < 14f && hueDistanceDeg(domHue, accHue) >= 20f) {
        secHue = domHue + if (normalizeHue(accHue) >= normalizeHue(domHue)) -26f else 26f
    }
    val secHsl = secondaryCluster?.color?.hsl()

    val highlightCluster = clusters.maxByOrNull { it.color.flowLuminance() }
    val highlightHsl = highlightCluster?.color?.hsl()
    val highlightHue = if (highlightCluster != null && (highlightHsl?.get(1) ?: 0f) >= 0.08f) {
        highlightHsl!![0]
    } else {
        accHue
    }
    val shadowHsl = clusters.minByOrNull { it.color.flowLuminance() }?.color?.hsl()

    if (useLight) {
        // 浅底：保留封面的粉彩调性——高亮度、低饱和、暗部只用柔和的深一号颜色（不压黑）
        val domSat = (primaryHsl[1] * 0.95f).coerceIn(0.16f, 0.46f)
        val domLight = primaryHsl[2].coerceIn(0.74f, 0.86f)
        val accSat = (accentHsl[1] * 1.12f).coerceIn(0.28f, 0.58f)
        val accLight = accentHsl[2].coerceIn(0.58f, 0.74f)
        val secSat = ((secHsl?.get(1) ?: 0.35f) * 0.92f).coerceIn(0.14f, 0.42f)
        val secLight = (secHsl?.get(2) ?: 0.82f).coerceIn(0.80f, 0.90f)
        val highlightSat = ((highlightHsl?.get(1) ?: 0.20f) * 0.70f).coerceIn(0.08f, 0.28f)
        val highlightLight = (highlightHsl?.get(2) ?: 0.92f).coerceIn(0.88f, 0.95f)
        val shadow = hslColor(
            domHue,
            ((shadowHsl?.get(1) ?: domSat) * 0.78f).coerceIn(0.14f, 0.36f),
            (shadowHsl?.get(2) ?: 0.56f).coerceIn(0.48f, 0.62f),
        )
        val dominant = hslColor(domHue, domSat, domLight)
        val secondary = hslColor(normalizeHue(secHue), secSat, secLight)
        val accent = hslColor(accHue, accSat, accLight)
        val highlight = hslColor(normalizeHue(highlightHue), highlightSat, highlightLight)
        val average = blend(
            dominant to 0.55f,
            secondary to 0.25f,
            shadow to 0.12f,
            accent to 0.08f,
        )
        return applyAuroraMode(
            AppleArtworkPalette(
                dominant = dominant,
                secondary = secondary,
                accent = accent,
                highlight = highlight,
                shadow = shadow,
                average = average,
                seed = seed,
                isLight = true,
            ),
            mode,
        )
    }

    val domSat = (primaryHsl[1] * 1.18f).coerceIn(0.46f, 0.80f)
    val domLight = primaryHsl[2].coerceIn(0.17f, 0.27f)

    val accSat = (accentHsl[1] * 1.22f).coerceIn(0.58f, 0.88f)
    val accLight = accentHsl[2].coerceIn(0.32f, 0.44f)

    val secSat = ((secHsl?.get(1) ?: 0.58f) * 1.08f).coerceIn(0.42f, 0.74f)
    val secLight = (secHsl?.get(2) ?: 0.22f).coerceIn(0.19f, 0.30f)

    val highlightSat = ((highlightHsl?.get(1) ?: 0.28f) * 0.9f).coerceIn(0.18f, 0.44f)
    val highlightLight = (highlightHsl?.get(2) ?: 0.52f).coerceIn(0.44f, 0.58f)

    val shadow = hslColor(
        domHue,
        ((shadowHsl?.get(1) ?: domSat) * 0.85f).coerceIn(0.22f, 0.44f),
        (shadowHsl?.get(2) ?: 0.10f).coerceIn(0.07f, 0.12f),
    )
    val dominant = hslColor(domHue, domSat, domLight)
    val secondary = hslColor(normalizeHue(secHue), secSat, secLight)
    val accent = hslColor(accHue, accSat, accLight)
    val highlight = hslColor(normalizeHue(highlightHue), highlightSat, highlightLight)
    val average = blend(
        dominant to 0.55f,
        secondary to 0.25f,
        shadow to 0.12f,
        accent to 0.08f,
    )
    return applyAuroraMode(
        AppleArtworkPalette(
            dominant = dominant,
            secondary = secondary,
            accent = accent,
            highlight = highlight,
            shadow = shadow,
            average = average,
            seed = seed,
        ),
        mode,
    )
}

/** 按档位收尾色板：柔和模式降低饱和度与对比度；其余档位原样返回。 */
private fun applyAuroraMode(palette: AppleArtworkPalette, mode: AppleAuroraMode): AppleArtworkPalette =
    if (mode == AppleAuroraMode.SOFT) softenPalette(palette) else palette

/** 柔和模式：向平均色/灰阶靠拢，降低色板饱和度与明暗对比。 */
internal fun softenPalette(palette: AppleArtworkPalette): AppleArtworkPalette {
    val avg = palette.average
    fun soften(color: Color): Color {
        val hsl = color.hsl()
        val desaturated = hslColor(hsl[0], (hsl[1] * 0.62f).coerceIn(0f, 1f), hsl[2])
        return blend(desaturated to 0.78f, avg to 0.22f)
    }
    val dominant = soften(palette.dominant)
    val secondary = soften(palette.secondary)
    val accent = soften(palette.accent)
    val highlight = soften(palette.highlight)
    val shadow = soften(palette.shadow)
    val average = blend(
        dominant to 0.55f,
        secondary to 0.25f,
        shadow to 0.12f,
        accent to 0.08f,
    )
    return palette.copy(
        dominant = dominant,
        secondary = secondary,
        accent = accent,
        highlight = highlight,
        shadow = shadow,
        average = average,
    )
}

/**
 * 深色兜底（黑白 / 低彩封面或强制深色）：以中性低饱和为主，色相跟随主题色（或封面残余色调），
 * 并用曲目 seed 做小范围偏移；不再生成明显的绿/紫/蓝随机极光。
 */
private fun buildNeutralPalette(avgHue: Float, avgSat: Float, seed: Int, fallbackHue: Float): AppleArtworkPalette {
    val direction = if ((seed ushr 1) and 1 == 0) 1f else -1f
    val baseHue = if (avgSat >= 0.06f) avgHue else normalizeHue(fallbackHue + direction * 10f)
    val hueJitter = ((seed ushr 3) and 0xF) / 15f * 12f - 6f
    val hue = normalizeHue(baseHue + hueJitter)
    val shadow = hslColor(hue, 0.10f, 0.08f)
    val dominant = hslColor(normalizeHue(hue + 5f * direction), 0.15f, 0.20f)
    val secondary = hslColor(normalizeHue(hue - 16f * direction), 0.17f, 0.25f)
    val accent = hslColor(normalizeHue(hue + 12f * direction), 0.22f, 0.38f)
    val highlight = hslColor(normalizeHue(hue + 4f * direction), 0.12f, 0.52f)
    val average = blend(
        dominant to 0.55f,
        secondary to 0.25f,
        shadow to 0.12f,
        accent to 0.08f,
    )
    return AppleArtworkPalette(
        dominant = dominant,
        secondary = secondary,
        accent = accent,
        highlight = highlight,
        shadow = shadow,
        average = average,
        seed = seed,
    )
}

/**
 * 浅色低彩 / 黑白封面兜底：中性低饱和的明亮粉彩色板，色相跟随封面色或主题色。
 */
private fun buildLightNeutralPalette(avgHue: Float, avgSat: Float, seed: Int, fallbackHue: Float): AppleArtworkPalette {
    val direction = if ((seed ushr 1) and 1 == 0) 1f else -1f
    val baseHue = if (avgSat >= 0.06f) avgHue else normalizeHue(fallbackHue + direction * 10f)
    val hueJitter = ((seed ushr 3) and 0xF) / 15f * 12f - 6f
    val hue = normalizeHue(baseHue + hueJitter)
    val shadow = hslColor(hue, 0.14f, 0.58f)
    val dominant = hslColor(normalizeHue(hue + 5f * direction), 0.18f, 0.80f)
    val secondary = hslColor(normalizeHue(hue - 16f * direction), 0.20f, 0.86f)
    val accent = hslColor(normalizeHue(hue + 12f * direction), 0.26f, 0.66f)
    val highlight = hslColor(normalizeHue(hue + 4f * direction), 0.12f, 0.94f)
    val average = blend(
        dominant to 0.55f,
        secondary to 0.25f,
        shadow to 0.12f,
        accent to 0.08f,
    )
    return AppleArtworkPalette(
        dominant = dominant,
        secondary = secondary,
        accent = accent,
        highlight = highlight,
        shadow = shadow,
        average = average,
        seed = seed,
        isLight = true,
    )
}

private fun normalizeHue(hue: Float): Float = ((hue % 360f) + 360f) % 360f

private fun hueDistanceDeg(a: Float, b: Float): Float {
    val d = abs(normalizeHue(a) - normalizeHue(b))
    return min(d, 360f - d)
}

private fun Color.hsl(): FloatArray = rgbToHsl(red, green, blue)

private fun hslColor(hue: Float, saturation: Float, lightness: Float): Color =
    hslToColor(hue, saturation, lightness)

private fun blend(vararg items: Pair<Color, Float>): Color {
    var r = 0f
    var g = 0f
    var b = 0f
    var total = 0f
    items.forEach { (color, weight) ->
        r += color.red * weight
        g += color.green * weight
        b += color.blue * weight
        total += weight
    }
    if (total <= 0f) return Color.Black
    return Color(r / total, g / total, b / total, 1f)
}

internal fun Color.flowLuminance(): Float = 0.2126f * red + 0.7152f * green + 0.0722f * blue
