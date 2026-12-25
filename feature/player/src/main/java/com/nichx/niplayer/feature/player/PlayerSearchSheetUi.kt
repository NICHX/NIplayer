package com.nichx.niplayer.feature.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nichx.niplayer.designsystem.components.NiAdaptiveContentColors
import com.nichx.niplayer.designsystem.components.NiTextField
import com.nichx.niplayer.designsystem.components.NiTextFieldDefaults

/**
 * 歌词 / 封面搜索抽屉共用的视觉件：大标题 + 副标题、双输入框、胶囊页签、
 * 提示行 + 搜索胶囊按钮、紧凑徽标。
 *
 * 视觉语言：标题醒目、输入区圆角填充、选中页签实心胶囊、结果行不留分隔线，
 * 以「内容分组 + 胶囊标签」为主（不展示评分数字圆环）。
 */

@Composable
internal fun SearchSheetHeader(
    title: String,
    subtitle: String?,
    palette: NiAdaptiveContentColors,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .padding(top = 6.dp, bottom = 12.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = palette.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (!subtitle.isNullOrBlank()) {
            Spacer(Modifier.size(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = palette.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 双输入框：歌曲名（较宽） + 歌手（可空）。回车即触发搜索。 */
@Composable
internal fun SearchQueryFields(
    title: String,
    artist: String,
    onTitleChange: (String) -> Unit,
    onArtistChange: (String) -> Unit,
    palette: NiAdaptiveContentColors,
    onSearch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        NiTextField(
            value = title,
            onValueChange = onTitleChange,
            modifier = Modifier.weight(1.2f),
            label = stringResource(R.string.player_search_field_title),
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            colors = searchSheetFieldColors(palette),
        )
        NiTextField(
            value = artist,
            onValueChange = onArtistChange,
            modifier = Modifier.weight(1f),
            label = stringResource(R.string.player_search_field_artist),
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onSearch() }),
            colors = searchSheetFieldColors(palette),
        )
    }
}

@Composable
internal fun searchSheetFieldColors(palette: NiAdaptiveContentColors): TextFieldColors =
    NiTextFieldDefaults.colors(
        focusedTextColor = palette.textPrimary,
        unfocusedTextColor = palette.textPrimary,
        focusedContainerColor = palette.metaBackground,
        unfocusedContainerColor = palette.metaBackground,
        focusedBorderColor = palette.accent,
        unfocusedBorderColor = palette.metaBorder,
        focusedLabelColor = palette.accent,
        unfocusedLabelColor = palette.textSecondary,
        cursorColor = palette.accent,
        focusedPlaceholderColor = palette.textSecondary,
        unfocusedPlaceholderColor = palette.textSecondary,
        focusedLeadingIconColor = palette.accent,
        unfocusedLeadingIconColor = palette.textSecondary,
        focusedTrailingIconColor = palette.accent,
        unfocusedTrailingIconColor = palette.textSecondary,
    )

/** 可横向滚动的胶囊页签（来源 / 封面类型筛选）。 */
@Composable
internal fun SearchPillTabs(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    palette: NiAdaptiveContentColors,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        labels.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            val shape = RoundedCornerShape(50)
            Box(
                modifier = Modifier
                    .clip(shape)
                    .background(if (selected) palette.accent else palette.metaBackground)
                    .border(0.5.dp, if (selected) palette.accent else palette.metaBorder, shape)
                    .clickable { onSelect(index) }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (selected) palette.onAccent else palette.textPrimary,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                )
            }
        }
    }
}

/** 胶囊按钮：filled（默认，品牌色）或 outlined（次要操作）。 */
@Composable
internal fun SearchPillButton(
    text: String,
    onClick: () -> Unit,
    palette: NiAdaptiveContentColors,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    loading: Boolean = false,
    enabled: Boolean = true,
    outlined: Boolean = false,
) {
    val shape = RoundedCornerShape(50)
    val background = when {
        !enabled -> palette.metaBackground.copy(alpha = 0.55f)
        outlined -> Color.Transparent
        else -> palette.accent
    }
    val borderColor = when {
        outlined -> palette.metaBorder
        !enabled -> Color.Transparent
        else -> palette.accent
    }
    val contentColor = when {
        !enabled -> palette.textSecondary.copy(alpha = 0.65f)
        outlined -> palette.textPrimary
        else -> palette.onAccent
    }
    Row(
        modifier = modifier
            .clip(shape)
            .background(background)
            .border(0.5.dp, borderColor, shape)
            .clickable(enabled = enabled && !loading, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (loading) {
            CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                strokeWidth = 2.dp,
                color = contentColor,
            )
        } else if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(18.dp),
            )
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            color = contentColor,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

/** 提示文案 + 右侧「搜索」胶囊按钮。 */
@Composable
internal fun SearchHintBar(
    hint: String,
    searching: Boolean,
    searchEnabled: Boolean,
    onSearch: () -> Unit,
    palette: NiAdaptiveContentColors,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = hint,
            style = MaterialTheme.typography.bodySmall,
            color = palette.textSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(12.dp))
        SearchPillButton(
            text = stringResource(R.string.player_lyric_search_action),
            onClick = onSearch,
            palette = palette,
            icon = Icons.Rounded.Search,
            loading = searching,
            enabled = searchEnabled,
        )
    }
}

/** 紧凑标签徽标：来源 / 逐字 / 翻译 / 动态等。 */
@Composable
internal fun SearchBadge(
    text: String,
    palette: NiAdaptiveContentColors,
    highlight: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(7.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(if (highlight) palette.accent.copy(alpha = 0.18f) else palette.metaBackground)
            .border(0.5.dp, if (highlight) palette.accent.copy(alpha = 0.45f) else palette.metaBorder, shape)
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = if (highlight) palette.accent else palette.textPrimary.copy(alpha = 0.9f),
            fontWeight = if (highlight) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
        )
    }
}

/** 列表空态 / 提示文案。 */
@Composable
internal fun SearchEmptyHint(
    text: String,
    palette: NiAdaptiveContentColors,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = palette.textSecondary,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 44.dp),
        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
    )
}
