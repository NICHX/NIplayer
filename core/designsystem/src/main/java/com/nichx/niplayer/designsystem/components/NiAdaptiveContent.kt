package com.nichx.niplayer.designsystem.components

import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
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
    return if (darkPanel) {
        val text = Color(0xFFF5F5F7)
        NiAdaptiveContentColors(
            isDarkSurface = true,
            textPrimary = text,
            textSecondary = text.copy(alpha = 0.82f),
            textTertiary = text.copy(alpha = 0.70f),
            accent = Color(0xFF9CC7FF),
            onAccent = Color(0xFF08233F),
            metaBackground = Color.White.copy(alpha = 0.10f),
            metaBorder = Color.White.copy(alpha = 0.26f),
            divider = Color.White.copy(alpha = 0.14f),
            errorBackground = Color(0xFF5A1F1F),
            errorContent = Color(0xFFFFDAD6),
            danger = Color(0xFFFF9B95),
        )
    } else {
        val text = Color(0xFF111318)
        val accent = MaterialTheme.colorScheme.primary
        NiAdaptiveContentColors(
            isDarkSurface = false,
            textPrimary = text,
            textSecondary = text.copy(alpha = 0.80f),
            textTertiary = text.copy(alpha = 0.66f),
            accent = accent,
            onAccent = MaterialTheme.colorScheme.onPrimary,
            metaBackground = text.copy(alpha = 0.08f),
            metaBorder = text.copy(alpha = 0.24f),
            divider = text.copy(alpha = 0.12f),
            errorBackground = MaterialTheme.colorScheme.errorContainer,
            errorContent = MaterialTheme.colorScheme.onErrorContainer,
            danger = MaterialTheme.colorScheme.error,
        )
    }
}
