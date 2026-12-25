package com.nichx.niplayer.feature.player

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayCircleOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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

private const val COVER_SEARCH_OVERLAY_ID = "player_cover_search"
private const val COVER_PREVIEW_OVERLAY_ID = "player_cover_preview"

/**
 * 单独匹配封面面板：按歌名/歌手搜索封面候选（网易云 / QQ / Apple Music / Apple 动态封面）。
 */
@Composable
fun CoverSearchSheet(
    onDismiss: () -> Unit,
    forceDarkSurface: Boolean = false,
    hasMatchedCover: Boolean = false,
    viewModel: CoverSearchViewModel = hiltViewModel(),
) {
    DisposableEffect(Unit) {
        onDispose { NiGlassOverlay.dismiss(COVER_SEARCH_OVERLAY_ID) }
    }
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    LaunchedEffect(Unit) {
        viewModel.prepareForCurrentTrack()
        NiGlassOverlay.show(
            NiGlassOverlayRequest(
                id = COVER_SEARCH_OVERLAY_ID,
                kind = NiGlassOverlayKind.BottomSheet,
                forceDarkSurface = forceDarkSurface,
                onDismiss = { currentOnDismiss() },
            ) {
                CoverSearchSheetContent(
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
private fun CoverSearchSheetContent(
    viewModel: CoverSearchViewModel,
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
    var previewMotion by remember { mutableStateOf<AppleMotionCandidate?>(null) }

    DisposableEffect(Unit) {
        viewModel.startObservingTrack()
        onDispose {
            viewModel.stopObservingTrack()
            NiGlassOverlay.dismiss(COVER_PREVIEW_OVERLAY_ID)
        }
    }
    LaunchedEffect(previewMotion) {
        val candidate = previewMotion
        if (candidate == null) {
            NiGlassOverlay.dismiss(COVER_PREVIEW_OVERLAY_ID)
            return@LaunchedEffect
        }
        NiGlassOverlay.show(
            NiGlassOverlayRequest(
                id = COVER_PREVIEW_OVERLAY_ID,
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
        if (events == CoverSearchEvent.Applied) {
            viewModel.consumeEvent()
            onDismiss()
        }
    }
    val searching = uiState.isSearching || uiState.isSearchingMotion
    val submit: () -> Unit = {
        keyboard?.hide()
        if (uiState.mode == CoverSearchMode.MOTION) {
            viewModel.searchMotion(title, artist)
        } else {
            viewModel.search(title, artist)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 16.dp),
    ) {
        SearchSheetHeader(
            title = stringResource(R.string.player_cover_match),
            subtitle = viewModel.initialTrackLabel
                .takeIf { it.isNotBlank() }
                ?.let { stringResource(R.string.player_cover_match_subtitle, it) },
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

        if (hasMatchedCover) {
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

        Spacer(Modifier.size(12.dp))

        SearchPillTabs(
            labels = listOf(
                stringResource(R.string.player_cover_tab_static),
                stringResource(R.string.player_cover_tab_motion),
            ),
            selectedIndex = if (uiState.mode == CoverSearchMode.MOTION) 1 else 0,
            onSelect = { index ->
                keyboard?.hide()
                viewModel.setMode(
                    mode = if (index == 1) CoverSearchMode.MOTION else CoverSearchMode.STATIC,
                    title = title,
                    artist = artist,
                )
            },
            palette = palette,
        )

        Spacer(Modifier.size(12.dp))

        val hint = if (uiState.mode == CoverSearchMode.MOTION) {
            stringResource(R.string.player_cover_motion_search_hint)
        } else {
            stringResource(R.string.player_cover_static_hint)
        }
        SearchHintBar(
            hint = hint,
            searching = searching,
            searchEnabled = (title.isNotBlank() || artist.isNotBlank()) && !searching,
            onSearch = submit,
            palette = palette,
        )

        (if (uiState.mode == CoverSearchMode.MOTION) uiState.motionError else uiState.error)?.let { error ->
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
            if (uiState.mode == CoverSearchMode.STATIC) {
                itemsIndexed(
                    items = uiState.candidates,
                    key = { index, candidate -> "${candidate.id}#$index" },
                ) { _, candidate ->
                    CoverCandidateRow(
                        candidate = candidate,
                        palette = palette,
                        onClick = { viewModel.apply(candidate) },
                    )
                }
                if (uiState.candidates.isEmpty() && !uiState.isSearching && uiState.error == null) {
                    item {
                        SearchEmptyHint(
                            text = if (uiState.hasSearched) {
                                stringResource(R.string.player_cover_match_empty)
                            } else {
                                stringResource(R.string.player_cover_match_hint)
                            },
                            palette = palette,
                        )
                    }
                }
            } else {
                itemsIndexed(
                    items = uiState.motionCandidates,
                    key = { index, candidate -> "${candidate.id}#$index" },
                ) { _, candidate ->
                    MotionCoverCandidateRow(
                        candidate = candidate,
                        palette = palette,
                        onClick = { viewModel.applyMotion(candidate) },
                        onPreview = { previewMotion = candidate },
                    )
                }
                if (uiState.motionCandidates.isEmpty() && !uiState.isSearchingMotion &&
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
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(palette.metaBackground.copy(alpha = 0.55f))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AsyncImage(
            model = candidate.coverUrl,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(56.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(palette.metaBackground),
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
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(palette.metaBackground.copy(alpha = 0.55f))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AsyncImage(
            model = candidate.artworkUrl,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(56.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(palette.metaBackground),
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
        Spacer(Modifier.size(2.dp))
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
                .clip(RoundedCornerShape(18.dp))
                .background(palette.metaBackground),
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

@Composable
private fun providerLabel(provider: CoverProvider): String = stringResource(
    when (provider) {
        CoverProvider.NETEASE -> R.string.player_lyric_provider_netease
        CoverProvider.QQ_MUSIC -> R.string.player_lyric_provider_qq
        CoverProvider.APPLE_MUSIC -> R.string.player_lyric_provider_apple
    },
)
