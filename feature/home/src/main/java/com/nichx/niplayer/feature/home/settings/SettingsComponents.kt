package com.nichx.niplayer.feature.home.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nichx.niplayer.designsystem.components.NiGlassSwitch
import com.nichx.niplayer.designsystem.components.NiScaffold
import com.nichx.niplayer.designsystem.components.NiTopBar
import com.nichx.niplayer.designsystem.theme.LocalNiWindowSizeClass
import com.nichx.niplayer.designsystem.theme.NiExtraColors
import com.nichx.niplayer.designsystem.theme.NiWindowWidthSizeClass
import com.nichx.niplayer.feature.home.R

/**
 * 设置行内「文本块」与「尾部控件」（开关 / 右值 / 信息图标 / 箭头）之间的水平间距。
 *
 * 文本块用 `weight(1f)` 占满剩余宽度，若不额外留白，说明文字会一直排到尾部控件边缘，
 * 长描述尤显拥挤。统一在此留出固定间隙。
 */
internal val SettingsRowTrailingGap = 16.dp

/** 设置页统一卡片圆角。 */
internal val SettingsCardShape = RoundedCornerShape(16.dp)

/** 带图标块的行内分割线缩进：16dp 卡片内边距 + 34dp 图标槽位 + 16dp 间距。 */
internal val SettingsDividerIndentAfterIcon: Dp = 66.dp

/**
 * 二级设置页统一骨架：顶栏（返回 + 标题）+ 居中限宽滚动内容区。
 *
 * 统一各二级页的内边距、最大宽度（与首页/媒体库一致）与滚动行为，
 * 避免每页各写一套 NiScaffold + Column + Spacer(padding) 导致间距不一致。
 */
@Composable
internal fun SettingsPage(
    title: String,
    onBack: () -> Unit,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    val contentMaxWidth = when (LocalNiWindowSizeClass.current.width) {
        NiWindowWidthSizeClass.Compact -> Dp.Unspecified
        NiWindowWidthSizeClass.Medium -> 720.dp
        NiWindowWidthSizeClass.Expanded -> 960.dp
    }
    NiScaffold(
        topBar = {
            NiTopBar(
                title = title,
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.back),
                        )
                    }
                },
                actions = actions,
            )
        },
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = contentMaxWidth)
                    .verticalScroll(rememberScrollState())
                    .padding(
                        start = 16.dp,
                        end = 16.dp,
                        top = padding.calculateTopPadding() + 8.dp,
                        bottom = padding.calculateBottomPadding() + 24.dp,
                    ),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                content = content,
            )
        }
    }
}

/**
 * 设置页统一图标块：中性灰圆角方块 + 白色图标。
 *
 * 参考 olbyine-music：设置项不再按功能随机分配高饱和底色（同屏像彩虹），
 * 统一中性灰，仅危险操作等特殊场景可通过 [tileColor] 覆盖。
 */
@Composable
internal fun SettingsIconTile(
    icon: ImageVector,
    modifier: Modifier = Modifier,
    tileColor: Color? = null,
) {
    val dark = NiExtraColors.current.isDark
    val background = tileColor ?: if (dark) Color(0xFF636366) else Color(0xFF8E8E93)
    Box(modifier.size(34.dp), contentAlignment = Alignment.Center) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(background),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(17.dp),
            )
        }
    }
}

/** 设置页统一卡片容器：surfaceLevel2 + 16dp 圆角。 */
@Composable
internal fun SettingsCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(SettingsCardShape)
            .background(NiExtraColors.current.surfaceLevel2),
    ) {
        Column(content = content)
    }
}

/** 设置页统一分割线：0.5dp 细线，起点与文字对齐（默认 16dp，带图标块的行传 [SettingsDividerIndentAfterIcon]）。 */
@Composable
internal fun SettingsDivider(startIndent: Dp = 16.dp) {
    HorizontalDivider(
        modifier = Modifier.padding(start = startIndent),
        thickness = 0.5.dp,
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
    )
}

/** 带图标块的设置行之间的分割线（缩进到文字起点）。 */
@Composable
internal fun SettingsRowDivider() {
    SettingsDivider(startIndent = SettingsDividerIndentAfterIcon)
}

/**
 * 设置页通用分组卡片：卡片外分组标题（Overline）+ surfaceLevel2 卡片容器。
 *
 * 参考 olbyine-music：分组标题不再配彩色小图标，保持克制；标题为空时只渲染卡片。
 */
@Composable
internal fun SettingsGroupSection(
    title: String,
    modifier: Modifier = Modifier,
    action: @Composable (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier = modifier.padding(top = if (title.isBlank()) 0.dp else 10.dp, bottom = 6.dp)) {
        if (title.isNotBlank()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 6.dp, end = 4.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                action?.let {
                    Spacer(Modifier.weight(1f))
                    it()
                }
            }
        }
        SettingsCard(content = content)
    }
}

/** 可点击的跳转行：中性图标块 + 标题 + 描述 + 可选右值 + 箭头。 */
@Composable
internal fun SettingsLinkRow(
    icon: ImageVector,
    title: String,
    description: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    badge: String? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SettingsIconTile(icon)
        Spacer(Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f).padding(end = SettingsRowTrailingGap)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!description.isNullOrBlank()) {
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        if (badge != null) {
            Text(
                text = badge,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(6.dp))
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.outline,
            modifier = Modifier.size(18.dp),
        )
    }
}

/** 行首图标块（可选）：提供图标时渲染中性图标块 + 16dp 间距。 */
@Composable
private fun LeadingIcon(icon: ImageVector?) {
    if (icon != null) {
        SettingsIconTile(icon)
        Spacer(Modifier.width(16.dp))
    }
}

/** 只读信息行：左标签 + 右值。 */
@Composable
internal fun SettingInfoRow(icon: ImageVector? = null, label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LeadingIcon(icon)
        Text(
            text = label,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.weight(1f).padding(end = SettingsRowTrailingGap),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 开关行：整行点击仅委托开关，移除涟漪（反馈由 Switch 承担）。 */
@Composable
internal fun SettingSwitchRow(
    icon: ImageVector? = null,
    label: String,
    description: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { onCheckedChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LeadingIcon(icon)
        Column(modifier = Modifier.weight(1f).padding(end = SettingsRowTrailingGap)) {
            Text(text = label, style = MaterialTheme.typography.titleMedium)
            description?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        NiGlassSwitch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

/** 可点击行：左标签（可带描述）+ 右值 + 可选信息图标，点击打开弹窗/子页（保留涟漪）。 */
@Composable
internal fun SettingClickRow(
    icon: ImageVector? = null,
    label: String,
    value: String,
    onClick: () -> Unit,
    description: String? = null,
    infoOnClick: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LeadingIcon(icon)
        Column(modifier = Modifier.weight(1f).padding(end = SettingsRowTrailingGap)) {
            Text(text = label, style = MaterialTheme.typography.titleMedium)
            description?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        infoOnClick?.let { cb ->
            Spacer(Modifier.size(8.dp))
            val interaction = remember { MutableInteractionSource() }
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .clickable(interactionSource = interaction, indication = null, onClick = cb),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.Info,
                    contentDescription = "?",
                    tint = MaterialTheme.colorScheme.outline,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}
