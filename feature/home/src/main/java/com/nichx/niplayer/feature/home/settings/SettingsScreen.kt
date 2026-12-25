package com.nichx.niplayer.feature.home.settings

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import com.nichx.niplayer.feature.home.R
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Cached
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PlayCircleOutline
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.nichx.niplayer.designsystem.components.NiScaffold
import com.nichx.niplayer.designsystem.components.NiTextField
import com.nichx.niplayer.designsystem.components.NiTopBar
import com.nichx.niplayer.designsystem.theme.NiExtraColors
import com.nichx.niplayer.feature.home.update.UpdateViewModel
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.LaunchedEffect
import com.nichx.niplayer.designsystem.components.NiInfoDialog
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.nichx.niplayer.navigation.Routes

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
    val handleEntryClick: (SettingsEntry) -> Unit = { entry ->
        entry.route?.let { onNavigateToGlobal(it) }
            ?: run {
                if (entry == SettingsEntry.UPDATE) {
                    updateViewModel.checkUpdate(auto = false)
                }
            }
    }
    val normalizedQuery = searchQuery.trim().lowercase()
    val settingTitle = stringResource(R.string.settings_entry_audio_player)
    val videoTitle = stringResource(R.string.settings_entry_player)
    val equalizerTitle = stringResource(R.string.settings_entry_equalizer)
    val secondaryIndex = remember(
        context,
        settingTitle,
        videoTitle,
        equalizerTitle,
    ) {
        buildSecondarySettingsIndex(context, settingTitle, videoTitle, equalizerTitle)
    }
    val filteredEntries = filterSettingsSearchRecords(normalizedQuery, topLevelSearchRecords(context)).mapNotNull { record ->
        SettingsEntry.entries.firstOrNull { it.name == record.id }
    }
    val secondaryMatches = filterSettingsSearchRecords(normalizedQuery, secondaryIndex.first)
    val secondaryByParent = secondaryIndex.second
    val filteredSecondarySettings = secondaryMatches.mapNotNull { secondaryByParent[it.id] }

    NiScaffold(
        topBar = { NiTopBar(title = stringResource(R.string.home_tab_settings)) },
    ) { padding ->
        // 底部导航栏避让：玻璃底栏悬浮在 8dp+系统导航栏高度上方（高度 64dp），预留清除空间
        val bottomBarClearance = with(LocalDensity.current) {
            WindowInsets.navigationBars.getBottom(this).toDp()
        } + 88.dp
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp, end = 16.dp,
                top = padding.calculateTopPadding() + 16.dp,
                bottom = padding.calculateBottomPadding() + bottomBarClearance,
            ),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            item(key = "settings_search") {
                SettingsSearchField(
                    query = searchQuery,
                    onQueryChange = { searchQuery = it },
                )
            }

            if (normalizedQuery.isEmpty()) {
                item(key = "app_info") {
                    AppInfoCard()
                }

                SettingsGroup.entries.forEach { group ->
                    item(key = "group_label_${group.name}") {
                        Text(
                            text = stringResource(group.labelRes),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(top = 8.dp, bottom = 4.dp, start = 4.dp),
                        )
                    }
                    item(key = "group_card_${group.name}") {
                        if (group == SettingsGroup.OTHER) {
                            // “其他”组：推广横幅（从 README 拉取，失败则隐藏）+ 赞助，均为外部链接
                            OtherGroupCard(promo = promo, onOpen = openExternal)
                        } else {
                            SettingsGroupCard(
                                entries = group.entries,
                                onItemClick = handleEntryClick,
                            )
                        }
                    }
                }
            } else {
                item(key = "search_result_label") {
                    Text(
                        text = stringResource(R.string.settings_search_results),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 8.dp, bottom = 4.dp, start = 4.dp),
                    )
                }
                item(key = "search_result_card") {
                    if (filteredEntries.isEmpty() && filteredSecondarySettings.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(NiExtraColors.current.surfaceLevel2)
                                .padding(horizontal = 16.dp, vertical = 20.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.settings_search_empty),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    } else {
                        SettingsGroupCard(
                            entries = filteredEntries,
                            onItemClick = handleEntryClick,
                        )
                    }
                }
                if (filteredSecondarySettings.isNotEmpty()) {
                    item(key = "search_secondary_label") {
                        Text(
                            text = stringResource(R.string.settings_search_secondary_results),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(top = 8.dp, bottom = 4.dp, start = 4.dp),
                        )
                    }
                    item(key = "search_secondary_card") {
                        SecondarySettingsCard(
                            items = filteredSecondarySettings,
                            onItemClick = { item -> handleEntryClick(item.parent) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AppInfoCard() {
    val context = LocalContext.current
    val (versionName, versionCode) = remember {
        try {
            val pkg = context.packageManager.getPackageInfo(context.packageName, 0)
            val code = if (android.os.Build.VERSION.SDK_INT >= 28) pkg.longVersionCode.toString() else "?"
            Pair(pkg.versionName ?: "unknown", code)
        } catch (_: Exception) {
            Pair("unknown", "?")
        }
    }
    // 构建类型：debug 包必然可调试，用 APK 调试标志判定（跨模块不依赖 BuildConfig 传递）
    val isDebug = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(NiExtraColors.current.surfaceLevel2)
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "N",
                    style = MaterialTheme.typography.headlineLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
            Spacer(Modifier.width(16.dp))
            Column {
                Text(
                    text = "NIplayer",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = versionName,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.settings_build_code, versionCode),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                    )
                    Spacer(Modifier.width(8.dp))
                    BuildTypeBadge(isDebug)
                }
            }
        }
    }
}

@Composable
private fun SettingsSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
) {
    NiTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = Modifier.fillMaxWidth(),
        placeholder = stringResource(R.string.settings_search_settings),
        leadingIcon = {
            Icon(
                imageVector = Icons.Filled.Search,
                contentDescription = null,
            )
        },
        singleLine = true,
    )
}

/** 二级设置项（可直接定位到所属设置页）。 */
data class SecondarySettingItem(
    val id: String,
    val titleRes: Int,
    val subtitleRes: Int?,
    val parent: SettingsEntry,
    val aliases: String,
)

private fun topLevelSearchRecords(context: android.content.Context): List<SettingsSearchRecord> =
    SettingsEntry.entries.map { entry ->
        SettingsSearchRecord(
            id = entry.name,
            title = context.getString(entry.titleRes),
            subtitle = entry.subtitleRes?.let(context::getString).orEmpty(),
            aliases = settingsSearchAliases(entry),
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
            SettingsEntry.PLAYBACK_STATS,
            SettingsEntry.SCAN,
            SettingsEntry.CACHE,
            SettingsEntry.DOWNLOAD,
            SettingsEntry.BACKUP,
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

@Composable
private fun SecondarySettingsCard(
    items: List<SecondarySettingItem>,
    onItemClick: (SecondarySettingItem) -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(NiExtraColors.current.surfaceLevel2),
    ) {
        Column {
            items.forEachIndexed { index, item ->
                SecondarySettingRow(item) { onItemClick(item) }
                if (index < items.size - 1) {
                    HorizontalDivider(
                        modifier = Modifier.padding(start = 56.dp),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                    )
                }
            }
        }
    }
}

@Composable
private fun SecondarySettingRow(
    item: SecondarySettingItem,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(item.parent.iconBg),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = item.parent.icon,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(16.dp),
            )
        }
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f).padding(end = SettingsRowTrailingGap)) {
            Text(
                text = stringResource(item.titleRes),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            item.subtitleRes?.let { subRes ->
                Text(
                    text = stringResource(subRes),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.outline,
        )
    }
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

@Composable
private fun SettingsGroupCard(
    entries: List<SettingsEntry>,
    onItemClick: (SettingsEntry) -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(NiExtraColors.current.surfaceLevel2),
    ) {
        Column {
            entries.forEachIndexed { index, entry ->
                SettingsItemRow(entry) { onItemClick(entry) }
                if (index < entries.size - 1) {
                    HorizontalDivider(
                        modifier = Modifier.padding(start = 56.dp),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsItemRow(
    entry: SettingsEntry,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(entry.iconBg),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = entry.icon,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(16.dp),
            )
        }
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f).padding(end = SettingsRowTrailingGap)) {
            Text(
                text = stringResource(entry.titleRes),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            entry.subtitleRes?.let { subRes ->
                Text(
                    text = stringResource(subRes),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.outline,
        )
    }
}

/** “其他”组卡片：推广横幅（README 拉取成功才显示）+ 赞助。克制风格，与设置项行式一致。 */
@Composable
private fun OtherGroupCard(promo: PromoInfo?, onOpen: (String) -> Unit) {
    var showPromoDialog by remember { mutableStateOf(false) }
    val promoUrl = stringResource(R.string.promo_unraid_url)
    val sponsorUrl = stringResource(R.string.promo_sponsor_url)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(NiExtraColors.current.surfaceLevel2),
    ) {
        Column {
            if (promo != null) {
                // 推广横幅（小型，多行描述收进弹窗；点击看详情）
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showPromoDialog = true }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFF2095F4)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Info,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f).padding(end = SettingsRowTrailingGap)) {
                        Text(
                            text = promo.title,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = stringResource(R.string.promo_view_hint),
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
                    )
                }
                HorizontalDivider(
                    modifier = Modifier.padding(start = 56.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpen(sponsorUrl) }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFFF4A63C)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Filled.Link,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(16.dp),
                    )
                }
                Spacer(Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f).padding(end = SettingsRowTrailingGap)) {
                    Text(
                        text = stringResource(R.string.promo_sponsor_title),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = stringResource(R.string.promo_sponsor_sub),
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
                )
            }
        }
    }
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

enum class SettingsGroup(
    @StringRes val labelRes: Int,
    val entries: List<SettingsEntry>,
) {
    PLAYBACK(
        labelRes = R.string.settings_group_playback,
        entries = listOf(SettingsEntry.PLAYER, SettingsEntry.AUDIO_PLAYER, SettingsEntry.MEDIA_LIBRARY, SettingsEntry.PLAYBACK_STATS, SettingsEntry.SCAN, SettingsEntry.CACHE),
    ),
    STORAGE(
        labelRes = R.string.settings_group_storage,
        entries = listOf(SettingsEntry.DOWNLOAD, SettingsEntry.BACKUP),
    ),
    APPEARANCE(
        labelRes = R.string.settings_group_appearance,
        entries = listOf(SettingsEntry.THEME, SettingsEntry.ICON, SettingsEntry.LANGUAGE),
    ),
    EXPERIMENTAL(
        labelRes = R.string.settings_group_experimental,
        entries = listOf(SettingsEntry.EXPERIMENTAL),
    ),
    ABOUT(
        labelRes = R.string.settings_group_about,
        entries = listOf(SettingsEntry.UPDATE, SettingsEntry.ABOUT),
    ),
    OTHER(
        labelRes = R.string.settings_group_other,
        // 不参与通用行渲染，由 OtherGroupCard 定制（推广卡片 + 赞助）
        entries = emptyList(),
    ),
}

enum class SettingsEntry(
    val route: String?,
    @StringRes val titleRes: Int,
    @StringRes val subtitleRes: Int?,
    val icon: ImageVector,
    val iconBg: Color,
) {
    PLAYER(
        route = Routes.Settings.SETTING_PLAYER,
        titleRes = R.string.settings_entry_player,
        subtitleRes = R.string.settings_entry_player_sub,
        icon = Icons.Filled.PlayCircleOutline,
        iconBg = Color(0xFF2095F4),
    ),
    AUDIO_PLAYER(
        route = Routes.Settings.SETTING_AUDIO,
        titleRes = R.string.settings_entry_audio_player,
        subtitleRes = R.string.settings_entry_audio_player_sub,
        icon = Icons.Filled.MusicNote,
        iconBg = Color(0xFF1DB954),
    ),
    MEDIA_LIBRARY(
        route = Routes.Settings.MEDIA_LIBRARY,
        titleRes = R.string.settings_entry_media_library,
        subtitleRes = R.string.settings_entry_media_library_sub,
        icon = Icons.Filled.PhotoLibrary,
        iconBg = Color(0xFF00ACC1),
    ),
    PLAYBACK_STATS(
        route = Routes.Settings.PLAYBACK_STATS,
        titleRes = R.string.settings_entry_playback_stats,
        subtitleRes = R.string.settings_entry_playback_stats_sub,
        icon = Icons.Filled.BarChart,
        iconBg = Color(0xFF26A69A),
    ),
    SCAN(
        route = Routes.Settings.SCAN_MANAGER,
        titleRes = R.string.settings_entry_scan,
        subtitleRes = R.string.settings_entry_scan_sub,
        icon = Icons.Filled.Search,
        iconBg = Color(0xFF9C27B0),
    ),
    CACHE(
        route = Routes.Settings.CACHE_MANAGER,
        titleRes = R.string.settings_entry_cache,
        subtitleRes = R.string.settings_entry_cache_sub,
        icon = Icons.Filled.Cached,
        iconBg = Color(0xFFFF6D00),
    ),
    DOWNLOAD(
        route = Routes.Storage.DOWNLOAD_MANAGER,
        titleRes = R.string.settings_entry_download,
        subtitleRes = R.string.settings_entry_download_sub,
        icon = Icons.Filled.ArrowDownward,
        iconBg = Color(0xFF43A047),
    ),
    BACKUP(
        route = Routes.Settings.BACKUP,
        titleRes = R.string.settings_entry_backup,
        subtitleRes = R.string.settings_entry_backup_sub,
        icon = Icons.Filled.Restore,
        iconBg = Color(0xFF546E7A),
    ),
    THEME(
        route = Routes.Settings.SWITCH_THEME,
        titleRes = R.string.settings_entry_theme,
        subtitleRes = R.string.settings_entry_theme_sub,
        icon = Icons.Filled.Palette,
        iconBg = Color(0xFF00ACC1),
    ),
    ICON(
        route = Routes.Settings.ICON,
        titleRes = R.string.settings_entry_icon,
        subtitleRes = R.string.settings_entry_icon_sub,
        icon = Icons.Filled.GridView,
        iconBg = Color(0xFF7E57C2),
    ),
    LANGUAGE(
        route = Routes.Settings.LANGUAGE,
        titleRes = R.string.settings_entry_language,
        subtitleRes = R.string.settings_entry_language_sub,
        icon = Icons.Filled.Language,
        iconBg = Color(0xFF6A1B9A),
    ),
    EXPERIMENTAL(
        route = Routes.Settings.EXPERIMENTAL,
        titleRes = R.string.settings_entry_experimental,
        subtitleRes = R.string.settings_entry_experimental_sub,
        icon = Icons.Filled.GridView,
        iconBg = Color(0xFFB8860B),
    ),
    EQUALIZER(
        route = Routes.Settings.EQUALIZER,
        titleRes = R.string.settings_entry_equalizer,
        subtitleRes = R.string.settings_entry_equalizer_sub,
        icon = Icons.Filled.MusicNote,
        iconBg = Color(0xFF8E24AA),
    ),
    UPDATE(
        route = null,
        titleRes = R.string.settings_entry_update,
        subtitleRes = R.string.settings_entry_update_sub,
        icon = Icons.Filled.SystemUpdate,
        iconBg = Color(0xFF00897B),
    ),
    ABOUT(
        route = Routes.Settings.ABOUT,
        titleRes = R.string.settings_entry_about,
        subtitleRes = R.string.settings_entry_about_sub,
        icon = Icons.Filled.Info,
        iconBg = Color(0xFF757575),
    ),
}
