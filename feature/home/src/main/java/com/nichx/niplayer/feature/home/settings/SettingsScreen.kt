package com.nichx.niplayer.feature.home.settings

import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Cached
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Equalizer
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayCircleOutline
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nichx.niplayer.datastore.ThemeSettings
import com.nichx.niplayer.designsystem.components.NiInfoDialog
import com.nichx.niplayer.designsystem.components.NiScaffold
import com.nichx.niplayer.designsystem.components.NiTopBar
import com.nichx.niplayer.designsystem.motion.LocalNiReduceMotion
import com.nichx.niplayer.designsystem.motion.NiAnimatedVisibility
import com.nichx.niplayer.designsystem.theme.LocalNiWindowSizeClass
import com.nichx.niplayer.designsystem.theme.MotionTokens
import com.nichx.niplayer.designsystem.theme.NiExtraColors
import com.nichx.niplayer.designsystem.theme.NiScheme
import com.nichx.niplayer.designsystem.theme.NiWindowWidthSizeClass
import com.nichx.niplayer.feature.home.R
import com.nichx.niplayer.feature.home.update.UpdateViewModel
import com.nichx.niplayer.navigation.Routes
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 推广信息：标题 + 完整描述（从 GitHub README 解析）。 */
private data class PromoInfo(val title: String, val description: String)

private const val PROMO_RAW_BASE = "https://raw.githubusercontent.com/NICHX/unraid-assistant-releases"
private const val PROMO_JSDEIVR_BASE = "https://cdn.jsdelivr.net/gh/NICHX/unraid-assistant-releases"
// 描述兜底短语：README 改名（unRAID 助手 → unDash）后仍保留该句
private const val PROMO_DESC_MARK = "unRAID 服务器管理应用"
private val PROMO_BRANCHES = listOf("master", "main")

/**
 * 从 GitHub README 拉取推广段落并保证跟随 README 实时内容。
 *
 * 标题/描述通过解析 README 结构获得（首个一级标题 + 其后首段正文），
 * 不依赖写死的产品名，避免改名后显示旧名称。
 *
 * 源优先级：**raw 优先**（返回仓库最新内容，保证同步）；
 * **jsDelivr CDN** 兜底（`cdn.jsdelivr.net/gh/...@branch/README.md` 有大陆节点，
 * 但会因 CDN 缓存滞后于仓库最新提交，仅作为 raw 不可达时的回退）。
 * 全部失败/超时返回 null，调用方据此隐藏推广横幅。
 */
private suspend fun fetchPromoInfo(): PromoInfo? = withContext(Dispatchers.IO) {
    for (branch in PROMO_BRANCHES) {
        // raw 优先（实时最新），jsDelivr 兜底（大陆可达，可能有缓存延迟）
        val candidates = listOf(
            "$PROMO_RAW_BASE/$branch/README.md",
            "$PROMO_JSDEIVR_BASE@$branch/README.md",
        )
        for (url in candidates) {
            val body = fetchRaw(url) ?: continue
            val info = parsePromo(body)
            if (info != null) return@withContext info
        }
    }
    null
}

private fun fetchRaw(url: String): String? {
    var conn: HttpURLConnection? = null
    return try {
        conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000
            readTimeout = 8000
            setRequestProperty("User-Agent", "NIplayer")
        }
        if (conn.responseCode in 200..299) {
            conn.inputStream.bufferedReader().use { it.readText() }
        } else {
            null
        }
    } catch (e: Exception) {
        null
    } finally {
        try { conn?.disconnect() } catch (_: Exception) {}
    }
}

private fun parsePromo(body: String): PromoInfo? {
    val clean = body.replace("\r", "").removePrefix("\uFEFF")
    val lines = clean.lineSequence().map { it.trim() }.toList()

    // 标题：取 README 首个一级标题（# 行，且非 ## 多级标题），去掉 # 与首尾装饰字符
    val title = lines.firstOrNull { it.startsWith("# ") && !it.startsWith("##") }
        ?.removePrefix("#")
        ?.trim()
        ?.trimStart('>', '-', '*', ' ')
        ?: return null

    // 描述：紧随标题后的首段纯文本行（跳过标题/引用/列表/图片/代码块等非正文）
    val titleIdx = lines.indexOfFirst { it.startsWith("# ") && !it.startsWith("##") }
    val desc = if (titleIdx >= 0) {
        lines.drop(titleIdx + 1).firstOrNull { line ->
            line.isNotEmpty() &&
                !line.startsWith("#") &&
                !line.startsWith(">") &&
                !line.startsWith("-") &&
                !line.startsWith("*") &&
                !line.startsWith("|") &&
                !line.startsWith("<img") &&
                !line.startsWith("```") &&
                !line.startsWith("!")
        }
    } else null

    // 描述兜底：README 中任意包含产品关键短语的行（改名后描述仍保留该短语）
    val resolvedDesc = desc ?: lines.firstOrNull { it.contains(PROMO_DESC_MARK) }
    if (resolvedDesc.isNullOrBlank()) return null

    return PromoInfo(title, resolvedDesc)
}

@Composable
fun SettingsScreen(
    onNavigateToGlobal: (String) -> Unit = {},
) {
    // 与 MainActivity 常驻的 UpdateDialogHost 共享同一 Activity 作用域 ViewModel：
    // 避免设置页另起独立实例，导致两处 host 同时渲染同一状态弹窗（偶发双份）
    val updateViewModel: UpdateViewModel =
        (LocalActivity.current as? ComponentActivity)?.let { host ->
            hiltViewModel(viewModelStoreOwner = host)
        } ?: hiltViewModel()
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    // 用系统浏览器打开外部链接（项目推广 / 赞助）
    val openExternal: (String) -> Unit = { url ->
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }
    }
    // 推广信息：从 GitHub README 运行时拉取，失败/超时则整体+只保留赞助（隐藏推广）
    var promo by remember { mutableStateOf<PromoInfo?>(null) }
    LaunchedEffect(Unit) {
        promo = fetchPromoInfo()
    }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    // 当前打开的大类页（null = 设置首页）；用 name 存便于 rememberSaveable
    var currentCategoryName by rememberSaveable { mutableStateOf<String?>(null) }
    val currentCategory = currentCategoryName?.let { name ->
        SettingsCategory.entries.firstOrNull { it.name == name }
    }
    // 大类页内返回：优先回到设置首页，而不是退出整个应用
    BackHandler(enabled = currentCategory != null) {
        currentCategoryName = null
    }
    val handleEntryClick: (SettingsEntry) -> Unit = { entry ->
        entry.route?.let { onNavigateToGlobal(it) }
            ?: run {
                if (entry == SettingsEntry.UPDATE) {
                    updateViewModel.checkUpdate(auto = false)
                }
            }
    }

    val themeConfig by ThemeSettings.themeFlow.collectAsStateWithLifecycle()
    val themeModeLabel = stringResource(themeModeLabelRes(themeConfig.mode))
    val schemeLabel = stringResource(NiScheme.fromKey(themeConfig.schemeKey).labelRes)

    val searchIndex = remember(context) {
        val audioTitle = context.getString(R.string.settings_entry_audio_player)
        val videoTitle = context.getString(R.string.settings_entry_player)
        val equalizerTitle = context.getString(R.string.settings_entry_equalizer)
        buildSettingsSearchIndex(context, audioTitle, videoTitle, equalizerTitle)
    }
    val normalizedQuery = searchQuery.trim().lowercase()
    val matchedRecords = remember(normalizedQuery, searchIndex) {
        filterSettingsSearchRecords(normalizedQuery, searchIndex.records)
            .sortedBy { settingsSearchScore(normalizedQuery, it) }
    }
    val searchResults: List<SettingsSearchResult> = matchedRecords.mapNotNull { record ->
        when {
            record.id.startsWith("cat:") -> {
                val category = SettingsCategory.entries.firstOrNull { "cat:${it.name}" == record.id }
                category?.let {
                    SettingsSearchResult(
                        key = record.id,
                        icon = it.icon,
                        title = record.title,
                        trail = context.getString(R.string.home_tab_settings),
                        description = record.subtitle,
                    ) { currentCategoryName = it.name }
                }
            }
            record.id.startsWith("entry:") -> {
                val entry = SettingsEntry.entries.firstOrNull { "entry:${it.name}" == record.id }
                entry?.let {
                    SettingsSearchResult(
                        key = record.id,
                        icon = it.icon,
                        title = record.title,
                        trail = record.parentLabel,
                        description = record.subtitle,
                    ) { handleEntryClick(it) }
                }
            }
            else -> {
                val secondary = searchIndex.secondaryById[record.id]
                secondary?.let {
                    SettingsSearchResult(
                        key = record.id,
                        icon = it.parent.icon,
                        title = record.title,
                        trail = record.parentLabel,
                        description = record.subtitle,
                    ) { handleEntryClick(it.parent) }
                }
            }
        }
    }

    // 大屏限制正文最大宽度并居中（与首页/媒体库一致）
    val contentMaxWidth = when (LocalNiWindowSizeClass.current.width) {
        NiWindowWidthSizeClass.Compact -> Dp.Unspecified
        NiWindowWidthSizeClass.Medium -> 720.dp
        NiWindowWidthSizeClass.Expanded -> 960.dp
    }
    // 底部导航栏避让：玻璃底栏悬浮在 8dp+系统导航栏高度上方（高度 64dp），预留清除空间
    val bottomBarClearance = with(LocalDensity.current) {
        WindowInsets.navigationBars.getBottom(this).toDp()
    } + 88.dp
    val homeListState = rememberLazyListState()
    val reduceMotion = LocalNiReduceMotion.current
    val versionName = remember(context) {
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "unknown"
        }.getOrDefault("unknown")
    }
    val versionCode = remember(context) {
        runCatching {
            val pkg = context.packageManager.getPackageInfo(context.packageName, 0)
            if (android.os.Build.VERSION.SDK_INT >= 28) pkg.longVersionCode.toString() else "?"
        }.getOrDefault("?")
    }
    val brandSummary = stringResource(R.string.settings_brand_version, versionName, versionCode) +
        " · " + schemeLabel + " · " + themeModeLabel

    NiScaffold(
        topBar = {
            NiTopBar(
                title = currentCategory?.let { stringResource(it.titleRes) }
                    ?: stringResource(R.string.home_tab_settings),
                navigationIcon = {
                    if (currentCategory != null) {
                        IconButton(onClick = { currentCategoryName = null }) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.back),
                            )
                        }
                    }
                },
            )
        },
    ) { padding ->
        AnimatedContent(
            targetState = currentCategory,
            transitionSpec = {
                if (reduceMotion) {
                    fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                } else {
                    val forward = targetState != null
                    (
                        slideInHorizontally(
                            tween(MotionTokens.PAGE_ENTER, easing = MotionTokens.easeEnter),
                        ) { if (forward) it else -it / 3 } +
                            fadeIn(tween(MotionTokens.ENTER))
                        ) togetherWith (
                        slideOutHorizontally(
                            tween(MotionTokens.ENTER, easing = MotionTokens.easeExit),
                        ) { if (forward) -it / 3 else it } +
                            fadeOut(tween(MotionTokens.EXIT))
                        )
                }
            },
            label = "settings-page",
        ) { category ->
            if (category == null) {
                SettingsHomeContent(
                    padding = padding,
                    contentMaxWidth = contentMaxWidth,
                    bottomBarClearance = bottomBarClearance,
                    listState = homeListState,
                    searchQuery = searchQuery,
                    onSearchQueryChange = { searchQuery = it },
                    onCancelSearch = {
                        searchQuery = ""
                        focusManager.clearFocus()
                    },
                    brandSummary = brandSummary,
                    onOpenTheme = { onNavigateToGlobal(Routes.Settings.SWITCH_THEME) },
                    themeModeLabel = themeModeLabel,
                    normalizedQuery = normalizedQuery,
                    searchResults = searchResults,
                    onOpenCategory = { currentCategoryName = it.name },
                )
            } else {
                SettingsCategoryContent(
                    category = category,
                    padding = padding,
                    contentMaxWidth = contentMaxWidth,
                    bottomBarClearance = bottomBarClearance,
                    promo = promo,
                    onOpenExternal = openExternal,
                    onEntryClick = handleEntryClick,
                    themeModeLabel = themeModeLabel,
                )
            }
        }
    }
}

/** 设置首页内容：搜索框 + 品牌卡 + 大类列表（或搜索结果）。 */
@Composable
private fun SettingsHomeContent(
    padding: PaddingValues,
    contentMaxWidth: Dp,
    bottomBarClearance: Dp,
    listState: androidx.compose.foundation.lazy.LazyListState,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    onCancelSearch: () -> Unit,
    brandSummary: String,
    onOpenTheme: () -> Unit,
    themeModeLabel: String,
    normalizedQuery: String,
    searchResults: List<SettingsSearchResult>,
    onOpenCategory: (SettingsCategory) -> Unit,
) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = contentMaxWidth),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = padding.calculateTopPadding() + 12.dp,
                bottom = padding.calculateBottomPadding() + bottomBarClearance,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "settings_search") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SettingsSearchField(
                        value = searchQuery,
                        onValueChange = onSearchQueryChange,
                        modifier = Modifier.weight(1f),
                    )
                    NiAnimatedVisibility(
                        visible = searchQuery.isNotEmpty(),
                        enter = fadeIn(tween(MotionTokens.ENTER)) +
                            expandHorizontally(tween(MotionTokens.ENTER)),
                        exit = fadeOut(tween(MotionTokens.EXIT)) +
                            shrinkHorizontally(tween(MotionTokens.EXIT)),
                        label = "settings-search-cancel",
                    ) {
                        Text(
                            text = stringResource(R.string.cancel),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .padding(start = 12.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(onClick = onCancelSearch)
                                .padding(horizontal = 4.dp, vertical = 6.dp),
                        )
                    }
                }
            }

            if (normalizedQuery.isEmpty()) {
                item(key = "brand") {
                    SettingsBrandCard(summary = brandSummary, onClick = onOpenTheme)
                }
                item(key = "categories") {
                    SettingsCard {
                        SettingsCategory.entries.forEachIndexed { index, category ->
                            SettingsLinkRow(
                                icon = category.icon,
                                title = stringResource(category.titleRes),
                                description = stringResource(category.subtitleRes),
                                badge = categoryBadge(category, themeModeLabel),
                                onClick = { onOpenCategory(category) },
                            )
                            if (index < SettingsCategory.entries.lastIndex) {
                                SettingsDivider(startIndent = SettingsDividerIndentAfterIcon)
                            }
                        }
                    }
                }
            } else {
                item(key = "result_label") {
                    Text(
                        text = stringResource(R.string.settings_search_result_count, searchResults.size),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(start = 6.dp, top = 4.dp),
                    )
                }
                if (searchResults.isEmpty()) {
                    item(key = "search_empty") {
                        Text(
                            text = stringResource(R.string.settings_search_empty_query, searchQuery.trim()),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 6.dp, end = 6.dp, top = 24.dp),
                        )
                    }
                } else {
                    item(key = "results") {
                        SettingsCard {
                            searchResults.forEachIndexed { index, result ->
                                SettingsSearchResultRow(result = result, onClick = result.onClick)
                                if (index < searchResults.lastIndex) {
                                    SettingsDivider(startIndent = SettingsDividerIndentAfterIcon)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun categoryBadge(category: SettingsCategory, themeModeLabel: String): String? =
    if (category == SettingsCategory.APPEARANCE) themeModeLabel else null

/** 大类页内容：描述 + 该大类下全部入口卡片（系统类附加推广与赞助）。 */
@Composable
private fun SettingsCategoryContent(
    category: SettingsCategory,
    padding: PaddingValues,
    contentMaxWidth: Dp,
    bottomBarClearance: Dp,
    promo: PromoInfo?,
    onOpenExternal: (String) -> Unit,
    onEntryClick: (SettingsEntry) -> Unit,
    themeModeLabel: String,
) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = contentMaxWidth)
                .verticalScroll(rememberScrollState())
                .padding(
                    start = 16.dp,
                    end = 16.dp,
                    top = padding.calculateTopPadding() + 4.dp,
                    bottom = padding.calculateBottomPadding() + bottomBarClearance,
                ),
        ) {
            Text(
                text = stringResource(category.subtitleRes),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 6.dp, end = 6.dp, bottom = 8.dp),
            )
            when (category) {
                SettingsCategory.PLAYBACK -> {
                    CategoryLinksGroup(
                        title = stringResource(R.string.settings_category_group_players),
                        entries = listOf(SettingsEntry.AUDIO_PLAYER, SettingsEntry.PLAYER),
                        themeModeLabel = themeModeLabel,
                        onEntryClick = onEntryClick,
                    )
                    CategoryLinksGroup(
                        title = stringResource(R.string.settings_category_group_sound),
                        entries = listOf(SettingsEntry.EQUALIZER),
                        themeModeLabel = themeModeLabel,
                        onEntryClick = onEntryClick,
                    )
                }
                SettingsCategory.LIBRARY, SettingsCategory.STORAGE -> {
                    CategoryLinksGroup(
                        title = "",
                        entries = category.items,
                        themeModeLabel = themeModeLabel,
                        onEntryClick = onEntryClick,
                    )
                }
                SettingsCategory.APPEARANCE -> {
                    CategoryLinksGroup(
                        title = stringResource(R.string.settings_category_group_theme),
                        entries = listOf(SettingsEntry.THEME, SettingsEntry.ICON),
                        themeModeLabel = themeModeLabel,
                        onEntryClick = onEntryClick,
                    )
                    LanguageSettingsContent()
                }
                SettingsCategory.SYSTEM -> {
                    ExperimentalSettingsContent()
                    CategoryLinksGroup(
                        title = stringResource(R.string.settings_category_group_about),
                        entries = listOf(SettingsEntry.UPDATE, SettingsEntry.ABOUT),
                        themeModeLabel = themeModeLabel,
                        onEntryClick = onEntryClick,
                    )
                    SettingsGroupSection(title = stringResource(R.string.settings_group_promo)) {
                        OtherGroupRows(promo = promo, onOpen = onOpenExternal)
                    }
                }
            }
        }
    }
}

/** 大类页中的入口分组卡片。 */
@Composable
private fun CategoryLinksGroup(
    title: String,
    entries: List<SettingsEntry>,
    themeModeLabel: String,
    onEntryClick: (SettingsEntry) -> Unit,
) {
    SettingsGroupSection(title = title) {
        entries.forEachIndexed { index, entry ->
            SettingsLinkRow(
                icon = entry.icon,
                title = stringResource(entry.titleRes),
                description = entry.subtitleRes?.let { stringResource(it) },
                badge = if (entry == SettingsEntry.THEME) themeModeLabel else null,
                onClick = { onEntryClick(entry) },
            )
            if (index < entries.lastIndex) {
                SettingsDivider(startIndent = SettingsDividerIndentAfterIcon)
            }
        }
    }
}

/** 搜索结果行：图标 + 标题 + 所在位置面包屑 + 描述 + 箭头。 */
@Composable
private fun SettingsSearchResultRow(
    result: SettingsSearchResult,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SettingsIconTile(result.icon)
        Spacer(Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f).padding(end = SettingsRowTrailingGap)) {
            Text(
                text = result.title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (result.trail.isNotBlank()) {
                Text(
                    text = result.trail,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 1.dp),
                )
            }
            if (result.description.isNotBlank()) {
                Text(
                    text = result.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.outline,
            modifier = Modifier.size(18.dp),
        )
    }
}

/** 品牌卡：应用名 + 版本/当前主题摘要，点击进入主题设置（替代原先占位的应用信息卡）。 */
@Composable
private fun SettingsBrandCard(
    summary: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(SettingsCardShape)
            .background(NiExtraColors.current.surfaceLevel2)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(52.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(
                    Brush.linearGradient(
                        listOf(
                            MaterialTheme.colorScheme.primary,
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
                        ),
                    ),
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Filled.MusicNote,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(26.dp),
            )
        }
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f).padding(end = SettingsRowTrailingGap)) {
            Text(
                text = "NIplayer",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = summary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.outline,
            modifier = Modifier.size(18.dp),
        )
    }
}

/** 搜索框：胶囊形，聚焦时主色描边，有内容时显示清除按钮。 */
@Composable
private fun SettingsSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val focusManager = LocalFocusManager.current
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val shape = RoundedCornerShape(22.dp)
    val rim by animateColorAsState(
        if (focused) colors.primary.copy(alpha = 0.55f) else Color.Transparent,
        tween(MotionTokens.QUICK),
        label = "settings-search-rim",
    )
    val glyph by animateColorAsState(
        if (focused) colors.primary else colors.onSurfaceVariant,
        tween(MotionTokens.QUICK),
        label = "settings-search-glyph",
    )
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
        cursorBrush = SolidColor(colors.primary),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
        interactionSource = interaction,
        decorationBox = { inner ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .clip(shape)
                    .background(NiExtraColors.current.surfaceLevel2)
                    .border(1.5.dp, rim, shape)
                    .padding(start = 14.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Filled.Search,
                    contentDescription = null,
                    tint = glyph,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(8.dp))
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) {
                        Text(
                            text = stringResource(R.string.settings_search_settings),
                            style = MaterialTheme.typography.bodyLarge,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                    inner()
                }
                if (value.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .clickable { onValueChange("") },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(20.dp)
                                .clip(CircleShape)
                                .background(colors.onSurfaceVariant.copy(alpha = 0.3f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = stringResource(R.string.clear),
                                tint = colors.onSurface,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                    }
                }
            }
        },
    )
}

/** 搜索结果项（已解析为可直接渲染的数据）。 */
private data class SettingsSearchResult(
    val key: String,
    val icon: ImageVector,
    val title: String,
    val trail: String,
    val description: String,
    val onClick: () -> Unit,
)

/** 二级设置项（可直接定位到所属设置页）。 */
data class SecondarySettingItem(
    val id: String,
    val titleRes: Int,
    val subtitleRes: Int?,
    val parent: SettingsEntry,
    val aliases: String,
)

/** 设置搜索索引：全部记录 + 二级项映射（id 带 `sub:` 前缀）。 */
private data class SettingsSearchIndex(
    val records: List<SettingsSearchRecord>,
    val secondaryById: Map<String, SecondarySettingItem>,
)

/** 构建设置搜索索引：大类 + 全部一级入口 + 二级页内常用开关。 */
private fun buildSettingsSearchIndex(
    context: android.content.Context,
    audioTitle: String,
    videoTitle: String,
    equalizerTitle: String,
): SettingsSearchIndex {
    val records = mutableListOf<SettingsSearchRecord>()
    SettingsCategory.entries.forEach { category ->
        records += SettingsSearchRecord(
            id = "cat:${category.name}",
            title = context.getString(category.titleRes),
            subtitle = context.getString(category.subtitleRes),
            aliases = category.aliases,
        )
    }
    SettingsEntry.entries.forEach { entry ->
        val category = SettingsCategory.of(entry)
        records += SettingsSearchRecord(
            id = "entry:${entry.name}",
            title = context.getString(entry.titleRes),
            subtitle = entry.subtitleRes?.let(context::getString).orEmpty(),
            parentLabel = category?.let { context.getString(it.titleRes) }.orEmpty(),
            aliases = settingsSearchAliases(entry),
        )
    }
    val (secondaryRecords, secondaryMap) = buildSecondarySettingsIndex(
        context,
        audioTitle,
        videoTitle,
        equalizerTitle,
    )
    secondaryRecords.forEach { record ->
        records += record.copy(id = "sub:${record.id}")
    }
    return SettingsSearchIndex(
        records = records,
        secondaryById = secondaryMap.mapKeys { (id, _) -> "sub:$id" },
    )
}

/**
 * 构建二级设置搜索索引：返回（记录列表, recordId -> 二级项）。
 *
 * 覆盖音频播放器设置、播放器设置与均衡器页中对用户有意义的开关项，
 * 结果统一归到所属二级页面。
 */
private fun buildSecondarySettingsIndex(
    context: android.content.Context,
    audioTitle: String,
    videoTitle: String,
    equalizerTitle: String,
): Pair<List<SettingsSearchRecord>, Map<String, SecondarySettingItem>> {
    val items = mutableListOf<SecondarySettingItem>()
    fun add(id: String, titleRes: Int, subtitleRes: Int?, parent: SettingsEntry, aliases: String) {
        items += SecondarySettingItem(id, titleRes, subtitleRes, parent, aliases)
    }
    // 音频播放器设置
    add(
        "audio_remember_progress", R.string.player_remember_audio_progress,
        R.string.player_remember_audio_progress_desc, SettingsEntry.AUDIO_PLAYER,
        "音频进度 断点续播 记忆 有声书 播客 progress resume remember",
    )
    add(
        "audio_progress_threshold", R.string.player_audio_progress_threshold,
        R.string.player_audio_progress_threshold_title, SettingsEntry.AUDIO_PLAYER,
        "进度门槛 时长 分钟 threshold duration",
    )
    add(
        "audio_pitch_preserve", R.string.player_pitch_preserve,
        R.string.player_pitch_preserve_desc, SettingsEntry.AUDIO_PLAYER,
        "音调保持 变速 不变调 pitch preservation",
    )
    add(
        "audio_crossfade", R.string.player_audio_crossfade,
        R.string.player_audio_crossfade_desc, SettingsEntry.AUDIO_PLAYER,
        "切歌 淡入淡出 过渡 混音 crossfade fade",
    )
    add(
        "audio_usb_bit_perfect", R.string.player_usb_bit_perfect,
        R.string.player_usb_bit_perfect_active_desc, SettingsEntry.AUDIO_PLAYER,
        "usb 独占 bit-perfect 独占输出 采样率 位深 dac exclusive",
    )
    add(
        "audio_appearance", R.string.player_audio_appearance,
        R.string.player_audio_appearance_apple_music, SettingsEntry.AUDIO_PLAYER,
        "外观 黑胶 简约 封面 apple music vinyl glass style",
    )
    add(
        "audio_lyric_per_char", R.string.player_lyric_per_char,
        R.string.player_lyric_per_char_desc, SettingsEntry.AUDIO_PLAYER,
        "逐字歌词 高亮 卡拉ok lyrics per char highlight",
    )
    add(
        "audio_lyric_amll", R.string.player_lyric_amll,
        R.string.player_lyric_amll_desc, SettingsEntry.AUDIO_PLAYER,
        "amll 逐字特效 呼吸 缩放 辉光 effects",
    )
    add(
        "audio_lyric_translation", R.string.player_lyric_translation,
        R.string.player_lyric_translation_desc, SettingsEntry.AUDIO_PLAYER,
        "歌词翻译 译文 translation translate",
    )
    add(
        "audio_auto_motion_cover", R.string.player_auto_motion_cover,
        R.string.player_auto_motion_cover_desc, SettingsEntry.AUDIO_PLAYER,
        "自动应用动态封面 动态封面 apple motion cover",
    )
    add(
        "audio_aurora_mode", R.string.player_apple_aurora_mode,
        R.string.player_apple_aurora_mode_follow_desc, SettingsEntry.AUDIO_PLAYER,
        "极光 背景 柔和 始终深色 关闭 跟随封面 aurora background soft dark off",
    )
    add(
        "audio_aurora_rhythm", R.string.player_apple_aurora_rhythm,
        R.string.player_apple_aurora_rhythm_desc, SettingsEntry.AUDIO_PLAYER,
        "极光 律动 节奏 节拍 动效 音乐 aurora rhythm beat pulse",
    )
    add(
        "audio_cover_font", R.string.player_cover_font,
        R.string.player_cover_font_desc, SettingsEntry.AUDIO_PLAYER,
        "生成封面 字体 手写体 cover font",
    )
    add(
        "audio_lyric_providers", R.string.settings_lyric_providers_group,
        R.string.settings_lyric_provider_hint, SettingsEntry.AUDIO_PLAYER,
        "歌词来源 在线歌词 网易云 qq 酷狗 酷我 lrclib lyric provider",
    )
    add(
        "audio_lock_screen_lyric", R.string.player_lock_screen_lyric,
        R.string.player_lock_screen_lyric_desc, SettingsEntry.AUDIO_PLAYER,
        "锁屏歌词 通知栏 歌词 lock screen lyric notification",
    )
    // 播放器（视频）设置
    add(
        "video_decoder", R.string.settings_entry_player,
        R.string.settings_entry_player_sub, SettingsEntry.PLAYER,
        "视频 解码 硬解 软解 内核 decoder kernel hardware",
    )
    add(
        "video_subtitle", R.string.player_subtitle_title,
        R.string.settings_entry_player_sub, SettingsEntry.PLAYER,
        "字幕 外挂 字体 描边 subtitle",
    )
    // 均衡器页
    add(
        "equalizer_eq", R.string.settings_entry_equalizer,
        R.string.settings_entry_equalizer_sub, SettingsEntry.EQUALIZER,
        "均衡器 前级 声道 平衡 单声道 低音 高音 equalizer preamp balance mono",
    )
    val records = items.map { item ->
        val parentLabel = when (item.parent) {
            SettingsEntry.AUDIO_PLAYER -> audioTitle
            SettingsEntry.PLAYER -> videoTitle
            SettingsEntry.EQUALIZER -> equalizerTitle
            SettingsEntry.MEDIA_LIBRARY,
            SettingsEntry.SCAN,
            SettingsEntry.PLAYBACK_STATS,
            SettingsEntry.DOWNLOAD,
            SettingsEntry.BACKUP,
            SettingsEntry.CACHE,
            SettingsEntry.THEME,
            SettingsEntry.ICON,
            SettingsEntry.LANGUAGE,
            SettingsEntry.EXPERIMENTAL,
            SettingsEntry.UPDATE,
            SettingsEntry.ABOUT,
            -> ""
        }
        SettingsSearchRecord(
            id = item.id,
            title = context.getString(item.titleRes),
            subtitle = item.subtitleRes?.let(context::getString).orEmpty(),
            parentLabel = parentLabel,
            aliases = item.aliases,
        )
    }
    return records to items.associateBy { it.id }
}

/** 设置项搜索别名：覆盖二级页内的常见功能关键词（中英文），让用户搜「歌词 / 均衡器 / 字幕」也能定位到对应设置页。 */
private fun settingsSearchAliases(entry: SettingsEntry): String = when (entry) {
    SettingsEntry.PLAYER -> "播放器 视频 解码 硬解 软解 字幕 手势 屏幕 player video decoder subtitle gesture"
    SettingsEntry.AUDIO_PLAYER -> "音频 歌词 逐字 在线歌词 音质 封面 均衡器 音效 睡眠 audio lyrics lrc cover equalizer"
    SettingsEntry.MEDIA_LIBRARY -> "媒体库 文件 浏览 隐藏 排序 缩略图 视图 画廊 平铺 library browser thumbnail grid gallery"
    SettingsEntry.PLAYBACK_STATS -> "播放统计 时长 次数 stats history"
    SettingsEntry.SCAN -> "扫描 索引 媒体扫描 scan index"
    SettingsEntry.CACHE -> "缓存 清理 缩略图 封面 cache clear"
    SettingsEntry.DOWNLOAD -> "下载 队列 传输 download queue"
    SettingsEntry.BACKUP -> "备份 恢复 webdav 云同步 backup restore sync"
    SettingsEntry.THEME -> "主题 颜色 深色 浅色 液态玻璃 壁纸 theme color dark light glass"
    SettingsEntry.ICON -> "图标 icon launcher"
    SettingsEntry.LANGUAGE -> "语言 中文 英文 language"
    SettingsEntry.EXPERIMENTAL -> "实验性 功能 vr 平铺列表 experimental beta"
    SettingsEntry.UPDATE -> "更新 版本 升级 update version"
    SettingsEntry.ABOUT -> "关于 版本 开源 赞助 about sponsor"
    SettingsEntry.EQUALIZER -> "均衡器 音效 前级 声道 单声道 低音 高音 equalizer eq audio effect preamp balance mono bass"
}

/** “推广与赞助”分组行：推广横幅（README 拉取成功才显示）+ 赞助，均为外部链接或详情弹窗。 */
@Composable
private fun OtherGroupRows(promo: PromoInfo?, onOpen: (String) -> Unit) {
    var showPromoDialog by remember { mutableStateOf(false) }
    val promoUrl = stringResource(R.string.promo_unraid_url)
    val sponsorUrl = stringResource(R.string.promo_sponsor_url)
    if (promo != null) {
        SettingsLinkRow(
            icon = Icons.Filled.Info,
            title = promo.title,
            description = stringResource(R.string.promo_view_hint),
            onClick = { showPromoDialog = true },
        )
        SettingsDivider(startIndent = SettingsDividerIndentAfterIcon)
    }
    SettingsLinkRow(
        icon = Icons.Filled.Link,
        title = stringResource(R.string.promo_sponsor_title),
        description = stringResource(R.string.promo_sponsor_sub),
        onClick = { onOpen(sponsorUrl) },
    )
    // 推广详情弹窗：完整描述 + 跳转按钮
    if (showPromoDialog && promo != null) {
        NiInfoDialog(
            title = promo.title,
            onDismiss = { showPromoDialog = false },
            actions = {
                TextButton(onClick = { showPromoDialog = false }) {
                    Text(stringResource(R.string.cancel))
                }
                TextButton(onClick = {
                    showPromoDialog = false
                    onOpen(promoUrl)
                }) { Text(stringResource(R.string.promo_view_open)) }
            },
        ) {
            Text(
                text = promo.description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .heightIn(max = 240.dp)
                    .verticalScroll(rememberScrollState()),
            )
        }
    }
}

/** 设置首页大类：按用途归类，点进去是该类相关的全部设置入口。 */
enum class SettingsCategory(
    @StringRes val titleRes: Int,
    @StringRes val subtitleRes: Int,
    val icon: ImageVector,
    val items: List<SettingsEntry>,
    val aliases: String,
) {
    PLAYBACK(
        titleRes = R.string.settings_category_playback,
        subtitleRes = R.string.settings_category_playback_sub,
        icon = Icons.Filled.PlayCircleOutline,
        items = listOf(SettingsEntry.AUDIO_PLAYER, SettingsEntry.PLAYER, SettingsEntry.EQUALIZER),
        aliases = "播放 音频 视频 播放器 均衡器 歌词 音效 audio video player equalizer lyrics",
    ),
    LIBRARY(
        titleRes = R.string.settings_category_library,
        subtitleRes = R.string.settings_category_library_sub,
        icon = Icons.Filled.PhotoLibrary,
        items = listOf(SettingsEntry.MEDIA_LIBRARY, SettingsEntry.SCAN, SettingsEntry.PLAYBACK_STATS),
        aliases = "媒体库 缩略图 扫描 屏蔽 播放记录 统计 library thumbnail scan stats",
    ),
    APPEARANCE(
        titleRes = R.string.settings_category_appearance,
        subtitleRes = R.string.settings_category_appearance_sub,
        icon = Icons.Filled.Palette,
        items = listOf(SettingsEntry.THEME, SettingsEntry.ICON, SettingsEntry.LANGUAGE),
        aliases = "外观 主题 配色 颜色 深色 浅色 图标 语言 theme color dark light icon language",
    ),
    STORAGE(
        titleRes = R.string.settings_category_storage,
        subtitleRes = R.string.settings_category_storage_sub,
        icon = Icons.Filled.CloudSync,
        items = listOf(SettingsEntry.DOWNLOAD, SettingsEntry.BACKUP, SettingsEntry.CACHE),
        aliases = "存储 传输 下载 上传 备份 恢复 缓存 storage transfer download upload backup restore cache",
    ),
    SYSTEM(
        titleRes = R.string.settings_category_system,
        subtitleRes = R.string.settings_category_system_sub,
        icon = Icons.Filled.Info,
        items = listOf(SettingsEntry.EXPERIMENTAL, SettingsEntry.UPDATE, SettingsEntry.ABOUT),
        aliases = "系统 实验 实验性 更新 检查更新 关于 赞助 system experimental update about sponsor",
    );

    companion object {
        fun of(entry: SettingsEntry): SettingsCategory? = entries.firstOrNull { entry in it.items }
    }
}

enum class SettingsEntry(
    val route: String?,
    @StringRes val titleRes: Int,
    @StringRes val subtitleRes: Int?,
    val icon: ImageVector,
) {
    PLAYER(
        route = Routes.Settings.SETTING_PLAYER,
        titleRes = R.string.settings_entry_player,
        subtitleRes = R.string.settings_entry_player_sub,
        icon = Icons.Filled.PlayCircleOutline,
    ),
    AUDIO_PLAYER(
        route = Routes.Settings.SETTING_AUDIO,
        titleRes = R.string.settings_entry_audio_player,
        subtitleRes = R.string.settings_entry_audio_player_sub,
        icon = Icons.Filled.MusicNote,
    ),
    EQUALIZER(
        route = Routes.Settings.EQUALIZER,
        titleRes = R.string.settings_entry_equalizer,
        subtitleRes = R.string.settings_entry_equalizer_sub,
        icon = Icons.Filled.Equalizer,
    ),
    MEDIA_LIBRARY(
        route = Routes.Settings.MEDIA_LIBRARY,
        titleRes = R.string.settings_entry_media_library,
        subtitleRes = R.string.settings_entry_media_library_sub,
        icon = Icons.Filled.PhotoLibrary,
    ),
    SCAN(
        route = Routes.Settings.SCAN_MANAGER,
        titleRes = R.string.settings_entry_scan,
        subtitleRes = R.string.settings_entry_scan_sub,
        icon = Icons.Filled.Search,
    ),
    PLAYBACK_STATS(
        route = Routes.Settings.PLAYBACK_STATS,
        titleRes = R.string.settings_entry_playback_stats,
        subtitleRes = R.string.settings_entry_playback_stats_sub,
        icon = Icons.Filled.BarChart,
    ),
    DOWNLOAD(
        route = Routes.Storage.DOWNLOAD_MANAGER,
        titleRes = R.string.settings_entry_download,
        subtitleRes = R.string.settings_entry_download_sub,
        icon = Icons.Filled.ArrowDownward,
    ),
    BACKUP(
        route = Routes.Settings.BACKUP,
        titleRes = R.string.settings_entry_backup,
        subtitleRes = R.string.settings_entry_backup_sub,
        icon = Icons.Filled.Restore,
    ),
    CACHE(
        route = Routes.Settings.CACHE_MANAGER,
        titleRes = R.string.settings_entry_cache,
        subtitleRes = R.string.settings_entry_cache_sub,
        icon = Icons.Filled.Cached,
    ),
    THEME(
        route = Routes.Settings.SWITCH_THEME,
        titleRes = R.string.settings_entry_theme,
        subtitleRes = R.string.settings_entry_theme_sub,
        icon = Icons.Filled.Palette,
    ),
    ICON(
        route = Routes.Settings.ICON,
        titleRes = R.string.settings_entry_icon,
        subtitleRes = R.string.settings_entry_icon_sub,
        icon = Icons.Filled.GridView,
    ),
    LANGUAGE(
        route = Routes.Settings.LANGUAGE,
        titleRes = R.string.settings_entry_language,
        subtitleRes = R.string.settings_entry_language_sub,
        icon = Icons.Filled.Language,
    ),
    EXPERIMENTAL(
        route = Routes.Settings.EXPERIMENTAL,
        titleRes = R.string.settings_entry_experimental,
        subtitleRes = R.string.settings_entry_experimental_sub,
        icon = Icons.Filled.Science,
    ),
    UPDATE(
        route = null,
        titleRes = R.string.settings_entry_update,
        subtitleRes = R.string.settings_entry_update_sub,
        icon = Icons.Filled.SystemUpdate,
    ),
    ABOUT(
        route = Routes.Settings.ABOUT,
        titleRes = R.string.settings_entry_about,
        subtitleRes = R.string.settings_entry_about_sub,
        icon = Icons.Filled.Info,
    ),
}

private fun themeModeLabelRes(mode: ThemeSettings.Mode): Int = when (mode) {
    ThemeSettings.Mode.LIGHT -> R.string.theme_mode_light
    ThemeSettings.Mode.DARK -> R.string.theme_mode_dark
    ThemeSettings.Mode.SYSTEM -> R.string.theme_mode_system
}
