package com.nichx.niplayer.feature.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nichx.niplayer.designsystem.components.NiAdaptiveContentColors
import com.nichx.niplayer.designsystem.components.NiGlassOverlay
import com.nichx.niplayer.designsystem.components.NiGlassOverlayKind
import com.nichx.niplayer.designsystem.components.NiGlassOverlayRequest
import com.nichx.niplayer.designsystem.components.NiGlassSwitch
import com.nichx.niplayer.designsystem.components.rememberNiAdaptiveContentColors

private const val LYRIC_OPTIONS_OVERLAY_ID = "player_lyric_options"

/** 歌词面板的展示状态快照。 */
internal data class LyricOptionsUi(
    val forceDarkSurface: Boolean = false,
    val showTranslation: Boolean,
    val hasTranslation: Boolean,
    val perCharLyrics: Boolean,
    val sources: List<LyricSource>,
    val selectedSource: LyricSource?,
    val wordTimedSources: Set<LyricSource> = emptySet(),
)

/** 歌词面板的回调集合。 */
internal data class LyricOptionsCallbacks(
    val onToggleTranslation: () -> Unit,
    val onTogglePerChar: () -> Unit,
    val onSourceSelect: (LyricSource) -> Unit,
    val onSearchOnline: () -> Unit,
    val onRemoveOnline: () -> Unit,
    val onDismiss: () -> Unit,
)

/**
 * 歌词设置面板（独立玻璃底部面板）。
 *
 * 原先挤在「更多 → 歌词」二级下拉菜单里（显示翻译 / 来源列表 / 在线搜索 / 移除在线）
 * 已超出下拉菜单承载能力，改为专用底部面板：
 * - 显示组：显示翻译、逐字高亮；
 * - 歌词来源：单选列表（逐字 / LRC / 在线 / 内嵌）+ 来源说明；
 * - 在线歌词：在线搜索歌词、移除在线歌词。
 *
 * 配色走 [rememberNiAdaptiveContentColors]，在深色播放器 + 浅色主题下自动转为浅色字。
 */
@Composable
internal fun LyricOptionsSheet(
    ui: LyricOptionsUi,
    callbacks: LyricOptionsCallbacks,
) {
    val latestUi = rememberUpdatedState(ui)
    val latestCallbacks = rememberUpdatedState(callbacks)

    DisposableEffect(Unit) {
        onDispose { NiGlassOverlay.dismiss(LYRIC_OPTIONS_OVERLAY_ID) }
    }
    LaunchedEffect(Unit) {
        NiGlassOverlay.show(
            NiGlassOverlayRequest(
                id = LYRIC_OPTIONS_OVERLAY_ID,
                kind = NiGlassOverlayKind.BottomSheet,
                forceDarkSurface = latestUi.value.forceDarkSurface,
                onDismiss = { latestCallbacks.value.onDismiss() },
            ) {
                LyricOptionsContent(
                    ui = latestUi.value,
                    callbacks = latestCallbacks.value,
                )
            },
        )
    }
}

@Composable
private fun LyricOptionsContent(
    ui: LyricOptionsUi,
    callbacks: LyricOptionsCallbacks,
) {
    val palette = rememberNiAdaptiveContentColors(forceDarkSurface = ui.forceDarkSurface)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 12.dp),
    ) {
        Text(
            text = stringResource(R.string.player_lyrics_menu),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = palette.textPrimary,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp),
        )

        SectionLabel(text = stringResource(R.string.player_lyric_options_display), palette = palette)

        SwitchRow(
            title = stringResource(R.string.player_lyric_show_translation),
            description = stringResource(
                if (ui.hasTranslation) {
                    R.string.player_lyric_options_translation_desc
                } else {
                    R.string.player_lyric_options_translation_unavailable
                },
            ),
            checked = ui.showTranslation && ui.hasTranslation,
            enabled = ui.hasTranslation,
            palette = palette,
            onCheckedChange = { callbacks.onToggleTranslation() },
        )
        SwitchRow(
            title = stringResource(R.string.player_lyric_options_per_char),
            description = stringResource(R.string.player_lyric_options_per_char_desc),
            checked = ui.perCharLyrics,
            enabled = true,
            palette = palette,
            onCheckedChange = { callbacks.onTogglePerChar() },
        )

        HorizontalDivider(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            thickness = 0.5.dp,
            color = palette.divider,
        )

        SectionLabel(text = stringResource(R.string.player_lyric_source), palette = palette)

        if (ui.sources.isEmpty()) {
            Text(
                text = stringResource(R.string.player_lyric_options_no_sources),
                style = MaterialTheme.typography.bodyMedium,
                color = palette.textSecondary,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
            )
        } else {
            ui.sources.forEachIndexed { index, source ->
                SourceRow(
                    source = source,
                    selected = source == ui.selectedSource,
                    wordTimed = source in ui.wordTimedSources,
                    palette = palette,
                    onClick = { callbacks.onSourceSelect(source) },
                )
                if (index < ui.sources.lastIndex) {
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 20.dp),
                        thickness = 0.5.dp,
                        color = palette.divider,
                    )
                }
            }
        }

        HorizontalDivider(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            thickness = 0.5.dp,
            color = palette.divider,
        )

        SectionLabel(text = stringResource(R.string.player_lyric_options_online_section), palette = palette)

        ActionRow(
            icon = Icons.Rounded.Search,
            text = stringResource(R.string.player_lyric_search_online),
            color = palette.textPrimary,
            iconColor = palette.textSecondary,
            palette = palette,
            onClick = { callbacks.onSearchOnline() },
        )
        if (ui.sources.contains(LyricSource.ONLINE)) {
            ActionRow(
                icon = Icons.Rounded.DeleteOutline,
                text = stringResource(R.string.player_lyric_remove_online),
                color = palette.danger,
                iconColor = palette.danger,
                palette = palette,
                onClick = { callbacks.onRemoveOnline() },
            )
        }
    }
}

@Composable
private fun SectionLabel(text: String, palette: NiAdaptiveContentColors) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        color = palette.textSecondary,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .padding(top = 6.dp, bottom = 4.dp),
    )
}

@Composable
private fun SwitchRow(
    title: String,
    description: String,
    checked: Boolean,
    enabled: Boolean,
    palette: NiAdaptiveContentColors,
    onCheckedChange: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = if (enabled) palette.textPrimary else palette.textTertiary,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = palette.textSecondary,
            )
        }
        NiGlassSwitch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = { onCheckedChange() },
        )
    }
}

@Composable
private fun SourceRow(
    source: LyricSource,
    selected: Boolean,
    wordTimed: Boolean,
    palette: NiAdaptiveContentColors,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = stringResource(source.labelRes),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (selected) palette.accent else palette.textPrimary,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = stringResource(sourceDescriptionRes(source)),
                style = MaterialTheme.typography.bodySmall,
                color = palette.textSecondary,
            )
        }
        TimelineBadge(wordTimed = wordTimed, palette = palette)
        if (selected) {
            Spacer(Modifier.size(8.dp))
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = null,
                tint = palette.accent,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun ActionRow(
    icon: ImageVector,
    text: String,
    color: Color,
    iconColor: Color,
    palette: NiAdaptiveContentColors,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconColor,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium,
            color = color,
        )
    }
}

/** 时间轴类型徽标：让用户一眼分辨该来源是逐字还是逐行歌词。 */
@Composable
private fun TimelineBadge(wordTimed: Boolean, palette: NiAdaptiveContentColors) {
    val shape = RoundedCornerShape(6.dp)
    val bg = if (wordTimed) palette.accent.copy(alpha = 0.18f) else palette.metaBackground
    val fg = if (wordTimed) palette.accent else palette.textSecondary
    Box(
        modifier = Modifier
            .clip(shape)
            .background(bg)
            .padding(horizontal = 7.dp, vertical = 2.dp),
    ) {
        Text(
            text = stringResource(
                if (wordTimed) R.string.player_lyric_word_timed else R.string.player_lyric_line_timed,
            ),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (wordTimed) FontWeight.SemiBold else FontWeight.Normal,
            color = fg,
            maxLines = 1,
        )
    }
}

private fun sourceDescriptionRes(source: LyricSource): Int = when (source) {
    LyricSource.NILYRIC -> R.string.player_lyric_source_desc_nilyric
    LyricSource.LRC -> R.string.player_lyric_source_desc_lrc
    LyricSource.ONLINE -> R.string.player_lyric_source_desc_online
    LyricSource.EMBEDDED -> R.string.player_lyric_source_desc_embedded
}
