package com.nichx.niplayer.feature.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import coil3.compose.AsyncImage
import com.nichx.niplayer.designsystem.components.NiAdaptiveContentColors
import com.nichx.niplayer.designsystem.components.NiGlassOverlay
import com.nichx.niplayer.designsystem.components.NiGlassOverlayKind
import com.nichx.niplayer.designsystem.components.NiGlassOverlayRequest
import com.nichx.niplayer.designsystem.components.NiTextField
import com.nichx.niplayer.designsystem.components.NiTextFieldDefaults
import com.nichx.niplayer.designsystem.components.rememberNiAdaptiveContentColors
import com.nichx.niplayer.network.lyrics.CoverCandidate
import com.nichx.niplayer.network.lyrics.LyricProvider

private const val COVER_SEARCH_OVERLAY_ID = "player_cover_search"

/**
 * 单独匹配封面面板：按歌名/歌手搜索封面候选（网易云 + QQ 音乐），点击即可应用到当前曲目。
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

    var query by remember(viewModel.initialQuery) { mutableStateOf(viewModel.initialQuery) }

    DisposableEffect(Unit) {
        viewModel.startObservingTrack()
        onDispose { viewModel.stopObservingTrack() }
    }
    LaunchedEffect(events) {
        if (events == CoverSearchEvent.Applied) {
            viewModel.consumeEvent()
            onDismiss()
        }
    }
    val submit: () -> Unit = {
        keyboard?.hide()
        viewModel.search(query)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 16.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.player_cover_match),
                style = MaterialTheme.typography.titleMedium,
                color = palette.textPrimary,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            if (hasMatchedCover) {
                Text(
                    text = stringResource(R.string.player_cover_restore_default),
                    style = MaterialTheme.typography.labelLarge,
                    color = palette.accent,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable {
                            keyboard?.hide()
                            viewModel.restoreDefaultCover()
                        }
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                )
                Spacer(Modifier.size(4.dp))
            }
            IconButton(
                onClick = submit,
                enabled = !uiState.isSearching && query.isNotBlank(),
            ) {
                if (uiState.isSearching) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = palette.accent,
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = stringResource(R.string.player_lyric_search_action),
                        tint = if (query.isNotBlank()) palette.accent else palette.textSecondary.copy(alpha = 0.5f),
                    )
                }
            }
        }

        NiTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            placeholder = stringResource(R.string.player_cover_match_placeholder),
            trailingIcon = {
                IconButton(onClick = submit, enabled = !uiState.isSearching && query.isNotBlank()) {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = stringResource(R.string.player_lyric_search_action),
                    )
                }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { submit() }),
            colors = coverSearchTextFieldColors(palette),
        )

        Spacer(Modifier.height(8.dp))

        uiState.error?.let { error ->
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(palette.errorBackground)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                Text(
                    text = error,
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.errorContent,
                    fontWeight = FontWeight.Medium,
                )
            }
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 420.dp),
        ) {
            itemsIndexed(
                items = uiState.candidates,
                key = { index, candidate -> "${candidate.id}#$index" },
            ) { index, candidate ->
                CoverCandidateRow(
                    candidate = candidate,
                    palette = palette,
                    onClick = { viewModel.apply(candidate) },
                )
                if (index < uiState.candidates.lastIndex) {
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 20.dp),
                        thickness = 0.5.dp,
                        color = palette.divider,
                    )
                }
            }
            if (uiState.candidates.isEmpty() && !uiState.isSearching && uiState.error == null) {
                item {
                    Text(
                        text = if (uiState.hasSearched) {
                            stringResource(R.string.player_cover_match_empty)
                        } else {
                            stringResource(R.string.player_cover_match_hint)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.textSecondary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 48.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun coverSearchTextFieldColors(palette: NiAdaptiveContentColors) = NiTextFieldDefaults.colors(
    focusedTextColor = palette.textPrimary,
    unfocusedTextColor = palette.textPrimary,
    focusedBorderColor = palette.accent,
    unfocusedBorderColor = palette.textPrimary.copy(alpha = 0.34f),
    cursorColor = palette.accent,
    focusedLabelColor = palette.accent,
    unfocusedLabelColor = palette.textSecondary,
    focusedPlaceholderColor = palette.textSecondary,
    unfocusedPlaceholderColor = palette.textSecondary,
    focusedLeadingIconColor = palette.accent,
    unfocusedLeadingIconColor = palette.textSecondary,
    focusedTrailingIconColor = palette.accent,
    unfocusedTrailingIconColor = palette.textSecondary,
)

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
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AsyncImage(
            model = candidate.coverUrl,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(64.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(palette.metaBackground),
        )
        Spacer(Modifier.size(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = candidate.title.ifBlank { stringResource(R.string.player_lyric_search_unknown) },
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                color = palette.textPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotEmpty()) {
                Spacer(Modifier.height(3.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(6.dp))
            val shape = RoundedCornerShape(6.dp)
            Box(
                modifier = Modifier
                    .clip(shape)
                    .background(palette.metaBackground)
                    .border(0.5.dp, palette.metaBorder, shape)
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            ) {
                Text(
                    text = providerLabel(candidate.provider),
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.textPrimary.copy(alpha = 0.92f),
                    maxLines = 1,
                )
            }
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
    },
)
