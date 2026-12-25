package com.nichx.niplayer.feature.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.nichx.niplayer.designsystem.components.NiAdaptiveContentColors
import com.nichx.niplayer.designsystem.components.NiGlassOverlay
import com.nichx.niplayer.designsystem.components.NiGlassOverlayKind
import com.nichx.niplayer.designsystem.components.NiGlassOverlayRequest
import com.nichx.niplayer.designsystem.components.rememberNiAdaptiveContentColors
import com.nichx.niplayer.network.lyrics.LyricCandidate
import com.nichx.niplayer.network.lyrics.LyricProvider
import com.nichx.niplayer.network.lyrics.hasWordTimingLyrics

private const val LYRIC_SEARCH_OVERLAY_ID = "player_lyric_search"
private const val LYRIC_PREVIEW_OVERLAY_ID = "player_lyric_preview_dialog"

/**
 * 在线歌词搜索面板。
 *
 * 与播放列表面板一致，内容投递到全局玻璃浮层 [NiGlassOverlay] 渲染：
 * 保证模糊不循环采样，并天然支持点击遮罩 / 返回键关闭。
 * 面板关闭（从组合树移除）时由 [DisposableEffect] 兜底清理浮层。
 */
@Composable
fun LyricSearchSheet(
    onDismiss: () -> Unit,
    forceDarkSurface: Boolean = false,
    viewModel: LyricSearchViewModel = hiltViewModel(),
) {
    DisposableEffect(Unit) {
        onDispose { NiGlassOverlay.dismiss(LYRIC_SEARCH_OVERLAY_ID) }
    }
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    LaunchedEffect(Unit) {
        // ViewModel 绑定在导航条目上会被复用：每次打开都按当前曲目刷新查询词（切歌后不会沿用旧词）
        viewModel.prepareForCurrentTrack()
        NiGlassOverlay.show(
            NiGlassOverlayRequest(
                id = LYRIC_SEARCH_OVERLAY_ID,
                kind = NiGlassOverlayKind.BottomSheet,
                forceDarkSurface = forceDarkSurface,
                onDismiss = { currentOnDismiss() },
            ) {
                LyricSearchSheetContent(
                    viewModel = viewModel,
                    forceDarkSurface = forceDarkSurface,
                    onDismiss = { currentOnDismiss() },
                )
            },
        )
    }
}

@Composable
private fun LyricSearchSheetContent(
    viewModel: LyricSearchViewModel,
    forceDarkSurface: Boolean,
    onDismiss: () -> Unit,
) {
    val uiState by viewModel.uiState.collectAsState()
    val events by viewModel.events.collectAsState()
    val palette = rememberNiAdaptiveContentColors(forceDarkSurface = forceDarkSurface)
    val keyboard = LocalSoftwareKeyboardController.current

    // 以初始歌名/歌手为 key：切歌（含面板打开期间自动切歌）后输入框同步更新为新曲目的查询词
    var title by remember(viewModel.initialTitle) { mutableStateOf(viewModel.initialTitle) }
    var artist by remember(viewModel.initialArtist) { mutableStateOf(viewModel.initialArtist) }
    var previewCandidate by remember { mutableStateOf<LyricCandidate?>(null) }

    DisposableEffect(Unit) {
        viewModel.startObservingTrack()
        onDispose {
            viewModel.stopObservingTrack()
            NiGlassOverlay.dismiss(LYRIC_PREVIEW_OVERLAY_ID)
        }
    }

    // 预览弹窗走全局玻璃浮层（与歌曲搜索面板同一套玻璃 + 自适应配色），而非独立的系统 Dialog
    LaunchedEffect(previewCandidate) {
        val candidate = previewCandidate
        if (candidate == null) {
            NiGlassOverlay.dismiss(LYRIC_PREVIEW_OVERLAY_ID)
            return@LaunchedEffect
        }
        NiGlassOverlay.show(
            NiGlassOverlayRequest(
                id = LYRIC_PREVIEW_OVERLAY_ID,
                kind = NiGlassOverlayKind.Dialog,
                forceDarkSurface = forceDarkSurface,
                onDismiss = { previewCandidate = null },
            ) {
                LyricPreviewDialogContent(
                    candidate = candidate,
                    forceDarkSurface = forceDarkSurface,
                    onDismiss = { previewCandidate = null },
                    onApply = {
                        previewCandidate = null
                        viewModel.apply(candidate)
                    },
                )
            },
        )
    }

    LaunchedEffect(events) {
        if (events == LyricSearchEvent.Applied) {
            viewModel.consumeEvent()
            onDismiss()
        }
    }

    val submit: () -> Unit = {
        keyboard?.hide()
        viewModel.search(title, artist, uiState.selectedProvider)
    }
    val providerTabs = remember(uiState.availableProviders) {
        listOf<LyricProvider?>(null) + uiState.availableProviders
    }
    val selectedTabIndex = providerTabs.indexOf(uiState.selectedProvider).coerceAtLeast(0)
    val tabLabels = providerTabs.map { provider ->
        provider?.let { providerLabel(it) } ?: stringResource(R.string.player_search_all_sources)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 16.dp),
    ) {
        SearchSheetHeader(
            title = stringResource(R.string.player_lyric_search_title),
            subtitle = viewModel.initialTrackLabel
                .takeIf { it.isNotBlank() }
                ?.let { stringResource(R.string.player_lyric_search_subtitle, it) },
            palette = palette,
        )

        SearchQueryFields(
            title = title,
            artist = artist,
            onTitleChange = { title = it },
            onArtistChange = { artist = it },
            palette = palette,
            onSearch = submit,
        )

        Spacer(Modifier.size(12.dp))

        SearchPillTabs(
            labels = tabLabels,
            selectedIndex = selectedTabIndex,
            onSelect = { index ->
                keyboard?.hide()
                viewModel.search(title, artist, providerTabs.getOrNull(index))
            },
            palette = palette,
        )

        Spacer(Modifier.size(12.dp))

        val hint = uiState.selectedProvider?.let { provider ->
            stringResource(R.string.player_lyric_search_source_hint, providerLabel(provider))
        } ?: stringResource(R.string.player_lyric_search_all_hint)
        SearchHintBar(
            hint = hint,
            searching = uiState.isSearching,
            searchEnabled = (title.isNotBlank() || artist.isNotBlank()) && !uiState.isSearching,
            onSearch = submit,
            palette = palette,
        )

        uiState.error?.let { error ->
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(top = 10.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(palette.errorBackground)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            ) {
                Text(
                    text = error,
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.errorContent,
                    fontWeight = FontWeight.Medium,
                )
            }
        }

        Spacer(Modifier.size(6.dp))

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 420.dp),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            itemsIndexed(
                items = uiState.candidates,
                // 用「稳定 ID + 下标」兜底：即便上游出现重复条目也不会触发 key 冲突崩溃
                key = { index, candidate -> "${candidate.id}#$index" },
            ) { _, candidate ->
                LyricCandidateRow(
                    candidate = candidate,
                    palette = palette,
                    onClick = { viewModel.apply(candidate) },
                    onPreview = { previewCandidate = candidate },
                )
            }

            if (uiState.candidates.isEmpty() && !uiState.isSearching && uiState.error == null) {
                item {
                    SearchEmptyHint(
                        text = if (uiState.hasSearched) {
                            stringResource(R.string.player_lyric_search_empty)
                        } else {
                            stringResource(R.string.player_lyric_search_hint)
                        },
                        palette = palette,
                    )
                }
            }
        }
    }
}

@Composable
private fun LyricCandidateRow(
    candidate: LyricCandidate,
    palette: NiAdaptiveContentColors,
    onClick: () -> Unit,
    onPreview: () -> Unit,
) {
    val title = candidate.title.ifBlank { stringResource(R.string.player_lyric_search_unknown) }
    val subtitle = listOfNotNull(
        candidate.artist.takeIf { it.isNotBlank() },
        candidate.album?.takeIf { it.isNotBlank() },
    ).joinToString(" · ")
    val wordTimed = hasWordTimingLyrics(candidate.lyrics)
    val shape = RoundedCornerShape(16.dp)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(palette.metaBackground.copy(alpha = 0.55f))
            .clickable(onClick = onClick)
            .padding(start = 14.dp, end = 4.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                // 最佳匹配不用评分数字，只留一个小圆点作为视觉提示
                if (candidate.isBestMatch) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(palette.accent),
                    )
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (subtitle.isNotEmpty()) {
                Spacer(Modifier.size(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.size(7.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                SearchBadge(text = providerLabel(candidate.provider), palette = palette)
                SearchBadge(
                    text = stringResource(
                        if (wordTimed) R.string.player_lyric_badge_word else R.string.player_lyric_badge_line,
                    ),
                    palette = palette,
                    highlight = wordTimed,
                )
                if (!candidate.translation.isNullOrBlank()) {
                    SearchBadge(
                        text = stringResource(R.string.player_lyric_search_has_translation),
                        palette = palette,
                    )
                }
                candidate.durationMs?.takeIf { it > 0L }?.let { duration ->
                    Text(
                        text = formatDuration(duration),
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textTertiary,
                    )
                }
            }
        }
        IconButton(
            onClick = onPreview,
            modifier = Modifier.size(36.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Visibility,
                contentDescription = stringResource(R.string.player_lyric_preview),
                tint = palette.textSecondary,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun providerLabel(provider: LyricProvider): String = stringResource(
    when (provider) {
        LyricProvider.LRCLIB -> R.string.player_lyric_provider_lrclib
        LyricProvider.NETEASE -> R.string.player_lyric_provider_netease
        LyricProvider.QQ_MUSIC -> R.string.player_lyric_provider_qq
        LyricProvider.KUGOU -> R.string.player_lyric_provider_kugou
        LyricProvider.KUWO -> R.string.player_lyric_provider_kuwo
    },
)

/** 候选歌词预览（玻璃弹窗内容，配色与面板 / 播放器同一套自适应色板）。 */
@Composable
private fun LyricPreviewDialogContent(
    candidate: LyricCandidate,
    forceDarkSurface: Boolean,
    onDismiss: () -> Unit,
    onApply: () -> Unit,
) {
    val palette = rememberNiAdaptiveContentColors(forceDarkSurface = forceDarkSurface)
    val merged = remember(candidate.id) {
        LyricTextMerger.merge(candidate.lyrics, candidate.translation)
    }
    val lines = remember(merged) { LrcParser.parse(merged) }
    val meta = listOfNotNull(
        candidate.artist.takeIf { it.isNotBlank() },
        candidate.album?.takeIf { it.isNotBlank() },
    ).joinToString(" · ")

    Column(modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        Text(
            text = candidate.title.ifBlank { stringResource(R.string.player_lyric_search_unknown) },
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = palette.textPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp),
        )
        if (meta.isNotEmpty()) {
            Text(
                text = meta,
                color = palette.textSecondary,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 8.dp),
            )
        }
        HorizontalDivider(
            modifier = Modifier.padding(horizontal = 16.dp),
            thickness = 0.5.dp,
            color = palette.divider,
        )
        if (lines.isEmpty()) {
            Text(
                text = stringResource(R.string.player_lyric_preview_empty),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 32.dp),
                color = palette.textSecondary,
                fontSize = 14.sp,
                textAlign = TextAlign.Center,
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 320.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 8.dp),
            ) {
                lines.forEach { line ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 5.dp),
                    ) {
                        Text(
                            text = line.text,
                            color = palette.textPrimary,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                        )
                        line.translation?.let { translation ->
                            Text(
                                text = translation,
                                modifier = Modifier.padding(top = 2.dp),
                                color = palette.textSecondary,
                                fontSize = 12.sp,
                                lineHeight = 17.sp,
                            )
                        }
                    }
                }
            }
        }
        HorizontalDivider(
            modifier = Modifier.padding(horizontal = 16.dp),
            thickness = 0.5.dp,
            color = palette.divider,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(R.string.player_cancel), color = palette.textSecondary)
            }
            Spacer(Modifier.size(8.dp))
            TextButton(onClick = onApply) {
                Text(
                    text = stringResource(R.string.player_lyric_preview_apply),
                    color = palette.accent,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}
