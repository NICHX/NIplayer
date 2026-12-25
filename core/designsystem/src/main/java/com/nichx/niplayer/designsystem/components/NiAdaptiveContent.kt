package com.nichx.niplayer.designsystem.components

import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance

/**
 * 玻璃面板上的自适应内容配色。
 *
 * 半透明玻璃面板会叠在任意页面（例如深色播放器）之上：仅按 Material 主题的
 * `onSurface` 取色在「浅色主题 + 深色背景」下会出现深色字压在深色玻璃上的低对比问题。
 * 本类按面板**实际估算底色**给出深浅两套高对比色板。
 */
@Immutable
data class NiAdaptiveContentColors(
    /** 面板是否应按「深色表面」处理（true 时文字为浅色）。 */
    val isDarkSurface: Boolean,
    val textPrimary: Color,
    val textSecondary: Color,
    val textTertiary: Color,
    val accent: Color,
    val onAccent: Color,
    val metaBackground: Color,
    val metaBorder: Color,
    val divider: Color,
    val errorBackground: Color,
    val errorContent: Color,
    /** 危险操作文字 / 图标颜色。 */
    val danger: Color,
)

/**
 * 计算当前玻璃面板应使用的内容色板。
 *
 * 估算方式与 [NiGlassBottomSheet] 的底色计算保持一致：
 * - 真模糊玻璃：`niGlassPanelSurfaceColor()` 与典型深色播放器底色（[darkBackdropAssumption]）叠加；
 * - 无 backdrop 降级：使用不透明 `niFrostSurfaceColor()`；
 * - 估算亮度低于 0.6 时按深色表面输出浅色文字，否则输出深色文字。
 */
@Composable
fun rememberNiAdaptiveContentColors(
    forceDarkSurface: Boolean = false,
): NiAdaptiveContentColors {
    val darkPanel = forceDarkSurface || run {
        // 默认按「面板叠在主题页面背景上」估算：跟随主题页面时浅底深字、深底浅字；
        // 特殊页面（如 Apple Music 风格的深色播放器）由调用方通过 forceDarkSurface 强制深色。
        val useGlass = LocalNiGlassEnabled.current && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        val effective = if (useGlass) {
            niGlassPanelSurfaceColor().compositeOver(MaterialTheme.colorScheme.background)
        } else {
            niFrostSurfaceColor()
        }
        effective.luminance() < 0.5f
    }
    val themePrimary = MaterialTheme.colorScheme.primary
    // 强调色始终跟随当前主题色；深色面板上若主题主色过暗，则按同一色相向白色提亮到可读亮度，
    // 避免此前硬编码浅蓝导致选中态与主题色不一致。
    val accent = readableAccentOnSurface(themePrimary, darkPanel)
    val accentInk = onAccentFor(accent)
    return if (darkPanel) {
        val text = Color(0xFFF5F5F7)
        NiAdaptiveContentColors(
            isDarkSurface = true,
            textPrimary = text,
            textSecondary = text.copy(alpha = 0.82f),
            textTertiary = text.copy(alpha = 0.70f),
            accent = accent,
            onAccent = accentInk,
            metaBackground = Color.White.copy(alpha = 0.10f),
            metaBorder = Color.White.copy(alpha = 0.26f),
            divider = Color.White.copy(alpha = 0.14f),
            errorBackground = Color(0xFF5A1F1F),
            errorContent = Color(0xFFFFDAD6),
            danger = Color(0xFFFF9B95),
        )
    } else {
        val text = Color(0xFF111318)
        NiAdaptiveContentColors(
            isDarkSurface = false,
            textPrimary = text,
            textSecondary = text.copy(alpha = 0.80f),
            textTertiary = text.copy(alpha = 0.66f),
            accent = accent,
            onAccent = accentInk,
            metaBackground = text.copy(alpha = 0.08f),
            metaBorder = text.copy(alpha = 0.24f),
            divider = text.copy(alpha = 0.12f),
            errorBackground = MaterialTheme.colorScheme.errorContainer,
            errorContent = MaterialTheme.colorScheme.onErrorContainer,
            danger = MaterialTheme.colorScheme.error,
        )
    }
}

/** 深色面板上保证主题强调色可读所需的最低相对亮度。 */
private const val DARK_ACCENT_MIN_LUMINANCE = 0.42f

/**
 * 让强调色既保持主题色相，又在当前面板底色上可读：
 * - 深色面板：过暗时与原主题色按比例向白色混合，直到达到最低亮度；
 * - 浅色面板：直接使用主题色（浅底上过亮的主色较少见，且 Material 主题已按明暗配对）。
 */
private fun readableAccentOnSurface(primary: Color, darkSurface: Boolean): Color {
    if (!darkSurface || primary.luminance() >= DARK_ACCENT_MIN_LUMINANCE) return primary
    var mix = 0.18f
    var candidate = lerp(primary, Color.White, mix)
    while (candidate.luminance() < DARK_ACCENT_MIN_LUMINANCE && mix < 0.9f) {
        mix = (mix + 0.12f).coerceAtMost(0.9f)
        candidate = lerp(primary, Color.White, mix)
    }
    return candidate
}

/** 按强调色实际亮度选择深/浅前景，保证选中胶囊与按钮文字对比度。 */
private fun onAccentFor(accent: Color): Color =
    if (accent.luminance() > 0.55f) Color(0xFF0B1520) else Color.White
