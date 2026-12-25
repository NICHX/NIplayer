package com.nichx.niplayer.feature.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayCircleOutline
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import coil3.compose.AsyncImage
import com.nichx.niplayer.designsystem.components.NiAdaptiveContentColors
import com.nichx.niplayer.designsystem.components.NiGlassOverlay
import com.nichx.niplayer.designsystem.components.NiGlassOverlayKind
import com.nichx.niplayer.designsystem.components.NiGlassOverlayRequest
import com.nichx.niplayer.designsystem.components.rememberNiAdaptiveContentColors
import com.nichx.niplayer.network.apple.AppleMotionCandidate
import com.nichx.niplayer.network.lyrics.CoverCandidate
import com.nichx.niplayer.network.lyrics.CoverProvider
import com.nichx.niplayer.network.lyrics.LyricCandidate
import com.nichx.niplayer.network.lyrics.LyricProvider
import com.nichx.niplayer.network.lyrics.hasWordTimingLyrics

private const val METADATA_MATCH_OVERLAY_ID = "player_metadata_match"
private const val LYRIC_PREVIEW_OVERLAY_ID = "player_metadata_lyric_preview"
private const val MOTION_PREVIEW_OVERLAY_ID = "player_metadata_motion_preview"

/**
 * 统一「元数据匹配」面板：把原歌词搜索与封面匹配合并为一个抽屉。
 *
 * 顶部一个整合搜索框（歌名 + 歌手 + 搜索按钮），下方用页签切换
 * 「歌词 / 静态封面 / 动态封面」，三组结果分别保留；候选项不使用卡片背景。
 */
@Composable
fun MetadataMatchSheet(
    initialMode: MetadataMatchMode = MetadataMatchMode.LYRICS,
    onDismiss: () -> Unit,
    forceDarkSurface: Boolean = false,
    hasMatchedCover: Boolean = false,
    viewModel: MetadataMatchViewModel = hiltViewModel(),
) {
    DisposableEffect(Unit) {
        onDispose {
            NiGlassOverlay.dismiss(METADATA_MATCH_OVERLAY_ID)
            NiGlassOverlay.dismiss(LYRIC_PREVIEW_OVERLAY_ID)
            NiGlassOverlay.dismiss(MOTION_PREVIEW_OVERLAY_ID)
        }
    }
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    LaunchedEffect(Unit) {
        viewModel.prepareForCurrentTrack(initialMode)
        NiGlassOverlay.show(
            NiGlassOverlayRequest(
                id = METADATA_MATCH_OVERLAY_ID,
                kind = NiGlassOverlayKind.BottomSheet,
                forceDarkSurface = forceDarkSurface,
                onDismiss = { currentOnDismiss() },
            ) {
                MetadataMatchSheetContent(
                    viewModel = viewModel,
                    forceDarkSurface = forceDarkSurface,
                    hasMatchedCover = hasMatchedCover,
                    onDismiss = { currentOnDismiss() },
                )
            },
        )
    }
}

@Composable
private fun MetadataMatchSheetContent(
    viewModel: MetadataMatchViewModel,
    forceDarkSurface: Boolean,
    hasMatchedCover: Boolean,
    onDismiss: () -> Unit,
) {
    val uiState by viewModel.uiState.collectAsState()
    val events by viewModel.events.collectAsState()
    val palette = rememberNiAdaptiveContentColors(forceDarkSurface = forceDarkSurface)
    val keyboard = LocalSoftwareKeyboardController.current

    var title by remember(viewModel.initialTitle) { mutableStateOf(viewModel.initialTitle) }
    var artist by remember(viewModel.initialArtist) { mutableStateOf(viewModel.initialArtist) }
    var previewLyric by remember { mutableStateOf<LyricCandidate?>(null) }
    var previewMotion by remember { mutableStateOf<AppleMotionCandidate?>(null) }

    DisposableEffect(Unit) {
        viewModel.startObservingTrack()
        onDispose { viewModel.stopObservingTrack() }
    }

    LaunchedEffect(previewLyric) {
        val candidate = previewLyric
        if (candidate == null) {
            NiGlassOverlay.dismiss(LYRIC_PREVIEW_OVERLAY_ID)
            return@LaunchedEffect
        }
        NiGlassOverlay.show(
            NiGlassOverlayRequest(
                id = LYRIC_PREVIEW_OVERLAY_ID,
                kind = NiGlassOverlayKind.Dialog,
                forceDarkSurface = forceDarkSurface,
                onDismiss = { previewLyric = null },
            ) {
                LyricPreviewDialogContent(
                    candidate = candidate,
                    forceDarkSurface = forceDarkSurface,
                    onDismiss = { previewLyric = null },
                    onApply = {
                        previewLyric = null
                        viewModel.applyLyric(candidate)
                    },
                )
            },
        )
    }

    LaunchedEffect(previewMotion) {
        val candidate = previewMotion
        if (candidate == null) {
            NiGlassOverlay.dismiss(MOTION_PREVIEW_OVERLAY_ID)
            return@LaunchedEffect
        }
        NiGlassOverlay.show(
            NiGlassOverlayRequest(
                id = MOTION_PREVIEW_OVERLAY_ID,
                kind = NiGlassOverlayKind.Dialog,
                forceDarkSurface = forceDarkSurface,
                onDismiss = { previewMotion = null },
            ) {
                MotionCoverPreviewDialogContent(
                    candidate = candidate,
                    forceDarkSurface = forceDarkSurface,
                    onDismiss = { previewMotion = null },
                    onApply = {
                        previewMotion = null
                        viewModel.applyMotion(candidate)
                    },
                )
            },
        )
    }

    LaunchedEffect(events) {
        if (events == MetadataMatchEvent.Applied) {
            viewModel.consumeEvent()
            onDismiss()
        }
    }

    val submit: () -> Unit = {
        keyboard?.hide()
        viewModel.search(title, artist)
    }
    val providerOptions = remember(uiState.availableLyricProviders) {
        listOf<LyricProvider?>(null) + uiState.availableLyricProviders
    }
    val selectedProviderIndex = providerOptions.indexOf(uiState.lyricProvider).coerceAtLeast(0)
    // 固定抽屉高度（与玻璃底部面板默认上限一致）：加载中/结果为空/切换页签/出错时
    // 面板高度保持不变，避免内容撑开或塌缩引起的跳变；键盘弹出时由外层约束收窄。
    val density = LocalDensity.current
    val containerHeightPx = LocalWindowInfo.current.containerSize.height
    val sheetHeight = with(density) {
        (containerHeightPx * 0.8f).toDp().coerceAtLeast(360.dp)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(sheetHeight)
            .padding(bottom = 16.dp),
    ) {
        SearchSheetHeader(
            title = stringResource(R.string.player_metadata_match_title),
            subtitle = viewModel.initialTrackLabel
                .takeIf { it.isNotBlank() }
                ?.let { stringResource(R.string.player_metadata_match_subtitle, it) },
            palette = palette,
        )

        // 重新设计的统一表单：一个圆角搜索条内包含歌名 / 歌手 / 搜索按钮
        MetadataSearchForm(
            title = title,
            artist = artist,
            onTitleChange = { title = it },
            onArtistChange = { artist = it },
            searching = uiState.isSearching,
            onSubmit = submit,
            palette = palette,
        )

        Spacer(Modifier.size(12.dp))

        SearchPillTabs(
            labels = MetadataMatchMode.entries.map { stringResource(it.labelRes) },
            selectedIndex = uiState.mode.ordinal,
            onSelect = { index ->
                keyboard?.hide()
                viewModel.selectMode(MetadataMatchMode.entries[index], title, artist)
            },
            palette = palette,
        )

        if (uiState.mode == MetadataMatchMode.LYRICS && uiState.availableLyricProviders.isNotEmpty()) {
            Spacer(Modifier.size(8.dp))
            SearchPillTabs(
                labels = providerOptions.map { provider ->
                    provider?.let { providerLabel(it) }
                        ?: stringResource(R.string.player_search_all_sources)
                },
                selectedIndex = selectedProviderIndex,
                onSelect = { index ->
                    keyboard?.hide()
                    viewModel.selectLyricProvider(providerOptions.getOrNull(index), title, artist)
                },
                palette = palette,
            )
        }

        if (hasMatchedCover && uiState.mode != MetadataMatchMode.LYRICS) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(top = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SearchPillButton(
                    text = stringResource(R.string.player_cover_restore_default),
                    onClick = {
                        keyboard?.hide()
                        viewModel.restoreDefaultCover()
                    },
                    palette = palette,
                    outlined = true,
                )
                SearchPillButton(
                    text = stringResource(R.string.player_cover_write_back_short),
                    onClick = {
                        keyboard?.hide()
                        viewModel.writeCoverBack()
                    },
                    palette = palette,
                    outlined = true,
                )
            }
        }

        val hint = when (uiState.mode) {
            MetadataMatchMode.LYRICS -> uiState.lyricProvider?.let { provider ->
                stringResource(R.string.player_lyric_search_source_hint, providerLabel(provider))
            } ?: stringResource(R.string.player_lyric_search_all_hint)
            MetadataMatchMode.COVER_STATIC -> stringResource(R.string.player_cover_static_hint)
            MetadataMatchMode.COVER_MOTION -> stringResource(R.string.player_cover_motion_search_hint)
        }
        Text(
            text = hint,
            style = MaterialTheme.typography.bodySmall,
            color = palette.textSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(top = 10.dp),
        )

        uiState.currentError?.let { error ->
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
                .weight(1f),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(0.dp),
        ) {
            when (uiState.mode) {
                MetadataMatchMode.LYRICS -> {
                    itemsIndexed(
                        items = uiState.lyricCandidates,
                        key = { index, candidate -> "lyric:${candidate.id}#$index" },
                    ) { index, candidate ->
                        Column {
                            LyricCandidateRow(
                                candidate = candidate,
                                palette = palette,
                                onClick = { viewModel.applyLyric(candidate) },
                                onPreview = { previewLyric = candidate },
                            )
                            if (index < uiState.lyricCandidates.lastIndex) {
                                CandidateDivider(palette)
                            }
                        }
                    }
                    if (uiState.lyricCandidates.isEmpty() &&
                        !uiState.isSearchingLyrics &&
                        uiState.lyricError == null
                    ) {
                        item {
                            SearchEmptyHint(
                                text = if (uiState.hasSearchedLyrics) {
                                    stringResource(R.string.player_lyric_search_empty)
                                } else {
                                    stringResource(R.string.player_lyric_search_hint)
                                },
                                palette = palette,
                            )
                        }
                    }
                }
                MetadataMatchMode.COVER_STATIC -> {
                    itemsIndexed(
                        items = uiState.coverCandidates,
                        key = { index, candidate -> "cover:${candidate.id}#$index" },
                    ) { index, candidate ->
                        Column {
                            CoverCandidateRow(
                                candidate = candidate,
                                palette = palette,
                                onClick = { viewModel.applyCover(candidate) },
                            )
                            if (index < uiState.coverCandidates.lastIndex) {
                                CandidateDivider(palette)
                            }
                        }
                    }
                    if (uiState.coverCandidates.isEmpty() &&
                        !uiState.isSearchingCover &&
                        uiState.coverError == null
                    ) {
                        item {
                            SearchEmptyHint(
                                text = if (uiState.hasSearchedCover) {
                                    stringResource(R.string.player_cover_match_empty)
                                } else {
                                    stringResource(R.string.player_cover_match_hint)
                                },
                                palette = palette,
                            )
                        }
                    }
                }
                MetadataMatchMode.COVER_MOTION -> {
                    itemsIndexed(
                        items = uiState.motionCandidates,
                        key = { index, candidate -> "motion:${candidate.id}#$index" },
                    ) { index, candidate ->
                        Column {
                            MotionCoverCandidateRow(
                                candidate = candidate,
                                palette = palette,
                                onClick = { viewModel.applyMotion(candidate) },
                                onPreview = { previewMotion = candidate },
                            )
                            if (index < uiState.motionCandidates.lastIndex) {
                                CandidateDivider(palette)
                            }
                        }
                    }
                    if (uiState.motionCandidates.isEmpty() &&
                        !uiState.isSearchingMotion &&
                        uiState.motionError == null
                    ) {
                        item {
                            SearchEmptyHint(
                                text = if (uiState.motionSearched) {
                                    stringResource(R.string.player_cover_motion_empty)
                                } else {
                                    stringResource(R.string.player_cover_motion_hint)
                                },
                                palette = palette,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CandidateDivider(palette: NiAdaptiveContentColors) {
    HorizontalDivider(
        thickness = 0.5.dp,
        color = palette.divider.copy(alpha = 0.7f),
    )
}

/** 统一搜索条：单行歌名 + 歌手 + 搜索按钮，替代原先两块独立输入框 + 外部搜索按钮。 */
@Composable
private fun MetadataSearchForm(
    title: String,
    artist: String,
    onTitleChange: (String) -> Unit,
    onArtistChange: (String) -> Unit,
    searching: Boolean,
    onSubmit: () -> Unit,
    palette: NiAdaptiveContentColors,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(16.dp)
    val enabled = (title.isNotBlank() || artist.isNotBlank()) && !searching
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .clip(shape)
            .border(0.5.dp, palette.metaBorder, shape)
            .padding(start = 14.dp, end = 6.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .weight(1.2f)
                .padding(vertical = 12.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            BasicTextField(
                value = title,
                onValueChange = onTitleChange,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(
                    color = palette.textPrimary,
                    fontWeight = FontWeight.Medium,
                ),
                cursorBrush = SolidColor(palette.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                decorationBox = { inner ->
                    Box {
                        if (title.isEmpty()) {
                            Text(
                                text = stringResource(R.string.player_search_field_title),
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.textSecondary,
                                maxLines = 1,
                            )
                        }
                        inner()
                    }
                },
            )
        }
        Box(
            modifier = Modifier
                .width(1.dp)
                .height(22.dp)
                .background(palette.divider),
        )
        Box(
            modifier = Modifier
                .weight(0.9f)
                .padding(horizontal = 12.dp, vertical = 12.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            BasicTextField(
                value = artist,
                onValueChange = onArtistChange,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = palette.textPrimary),
                cursorBrush = SolidColor(palette.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { if (enabled) onSubmit() }),
                decorationBox = { inner ->
                    Box {
                        if (artist.isEmpty()) {
                            Text(
                                text = stringResource(R.string.player_search_field_artist),
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        inner()
                    }
                },
            )
        }
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(if (enabled) palette.accent else palette.metaBackground)
                .clickable(enabled = enabled, onClick = onSubmit),
            contentAlignment = Alignment.Center,
        ) {
            if (searching) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = palette.onAccent,
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = stringResource(R.string.player_lyric_search_action),
                    tint = if (enabled) palette.onAccent else palette.textSecondary,
                    modifier = Modifier.size(20.dp),
                )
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
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(top = 12.dp, bottom = 12.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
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
private fun CoverCandidateRow(
    candidate: CoverCandidate,
    palette: NiAdaptiveContentColors,
    onClick: () -> Unit,
) {
    val subtitle = listOfNotNull(
        candidate.artist.takeIf { it.isNotBlank() },
        candidate.album?.takeIf { it.isNotBlank() },
    ).joinToString(" · ")
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AsyncImage(
            model = candidate.coverUrl,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(54.dp)
                .clip(RoundedCornerShape(12.dp)),
        )
        Spacer(Modifier.size(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = candidate.title.ifBlank { stringResource(R.string.player_lyric_search_unknown) },
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = palette.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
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
        }
        Spacer(Modifier.size(8.dp))
        SearchBadge(text = providerLabel(candidate.provider), palette = palette)
    }
}

@Composable
private fun MotionCoverCandidateRow(
    candidate: AppleMotionCandidate,
    palette: NiAdaptiveContentColors,
    onClick: () -> Unit,
    onPreview: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AsyncImage(
            model = candidate.artworkUrl,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(54.dp)
                .clip(RoundedCornerShape(12.dp)),
        )
        Spacer(Modifier.size(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = candidate.title.ifBlank { stringResource(R.string.player_lyric_search_unknown) },
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = palette.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (candidate.artist.isNotBlank()) {
                Spacer(Modifier.size(2.dp))
                Text(
                    text = candidate.artist,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.size(8.dp))
        IconButton(onClick = onPreview, modifier = Modifier.size(36.dp)) {
            Icon(
                imageVector = Icons.Filled.PlayCircleOutline,
                contentDescription = stringResource(R.string.player_cover_preview),
                tint = palette.textPrimary,
                modifier = Modifier.size(26.dp),
            )
        }
        Column(
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            SearchBadge(
                text = stringResource(R.string.player_cover_motion_badge),
                palette = palette,
                highlight = true,
            )
            SearchBadge(
                text = stringResource(R.string.player_lyric_provider_apple),
                palette = palette,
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

@Composable
private fun providerLabel(provider: CoverProvider): String = stringResource(
    when (provider) {
        CoverProvider.NETEASE -> R.string.player_lyric_provider_netease
        CoverProvider.QQ_MUSIC -> R.string.player_lyric_provider_qq
        CoverProvider.APPLE_MUSIC -> R.string.player_lyric_provider_apple
    },
)

/** 候选歌词预览（玻璃弹窗内容）。 */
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

/** 动态封面预览弹窗内容：静音循环 HLS 预览 + 应用/取消。 */
@Composable
private fun MotionCoverPreviewDialogContent(
    candidate: AppleMotionCandidate,
    forceDarkSurface: Boolean,
    onDismiss: () -> Unit,
    onApply: () -> Unit,
) {
    val palette = rememberNiAdaptiveContentColors(forceDarkSurface = forceDarkSurface)
    Column(modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        Text(
            text = stringResource(R.string.player_cover_preview_title),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = palette.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp),
        )
        val meta = listOf(candidate.title, candidate.artist)
            .filter { it.isNotBlank() }
            .joinToString(" · ")
        if (meta.isNotEmpty()) {
            Text(
                text = meta,
                color = palette.textSecondary,
                style = MaterialTheme.typography.bodySmall,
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
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp)
                .aspectRatio(1f)
                .clip(RoundedCornerShape(18.dp)),
        ) {
            MotionCoverVideo(
                url = candidate.motionUrl,
                modifier = Modifier.fillMaxSize(),
            )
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
                    text = stringResource(R.string.player_cover_preview_apply),
                    color = palette.accent,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}
