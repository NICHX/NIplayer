package com.nichx.niplayer.feature.player

import android.content.Context
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nichx.niplayer.datastore.PlayerSettings
import com.nichx.niplayer.network.apple.AppleMotionCandidate
import com.nichx.niplayer.network.apple.AppleMusicCatalog
import com.nichx.niplayer.network.lyrics.CoverCandidate
import com.nichx.niplayer.network.lyrics.LyricCandidate
import com.nichx.niplayer.network.lyrics.LyricProvider
import com.nichx.niplayer.network.lyrics.LyricSearchOutcome
import com.nichx.niplayer.network.lyrics.OnlineCoverRepository
import com.nichx.niplayer.network.lyrics.OnlineLyricsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/** 统一元数据匹配页签：歌词 / 静态封面 / 动态封面。 */
enum class MetadataMatchMode(@StringRes val labelRes: Int) {
    LYRICS(R.string.player_metadata_tab_lyrics),
    COVER_STATIC(R.string.player_cover_tab_static),
    COVER_MOTION(R.string.player_cover_tab_motion),
}

/** 元数据匹配聚合状态：三类结果分区保存，切换页签不丢已有结果。 */
data class MetadataMatchUiState(
    val mode: MetadataMatchMode = MetadataMatchMode.LYRICS,
    val queryTitle: String = "",
    val queryArtist: String = "",
    val lyricProvider: LyricProvider? = null,
    val availableLyricProviders: List<LyricProvider> = emptyList(),
    val lyricCandidates: List<LyricCandidate> = emptyList(),
    val isSearchingLyrics: Boolean = false,
    val hasSearchedLyrics: Boolean = false,
    val lyricError: String? = null,
    val coverCandidates: List<CoverCandidate> = emptyList(),
    val isSearchingCover: Boolean = false,
    val hasSearchedCover: Boolean = false,
    val coverError: String? = null,
    val motionCandidates: List<AppleMotionCandidate> = emptyList(),
    val isSearchingMotion: Boolean = false,
    val motionSearched: Boolean = false,
    val motionError: String? = null,
) {
    val isSearching: Boolean
        get() = isSearchingLyrics || isSearchingCover || isSearchingMotion

    val currentError: String?
        get() = when (mode) {
            MetadataMatchMode.LYRICS -> lyricError
            MetadataMatchMode.COVER_STATIC -> coverError
            MetadataMatchMode.COVER_MOTION -> motionError
        }
}

enum class MetadataMatchEvent {
    Applied,
}

/**
 * 统一「元数据匹配」ViewModel：把原歌词搜索与封面匹配合并为一个面板。
 *
 * 同一组歌名/歌手字段在三个页签（歌词 / 静态封面 / 动态封面）间复用；
 * 一次搜索会同时发起歌词与封面（静态 / 动态）请求并分别保存结果，
 * 切页签直接展示已搜到的结果，不再按页签重复搜索。
 */
@HiltViewModel
class MetadataMatchViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val lyricsRepository: OnlineLyricsRepository,
    private val coverRepository: OnlineCoverRepository,
    private val appleMusicCatalog: AppleMusicCatalog,
    private val audioPlaybackManager: AudioPlaybackManager,
) : ViewModel() {

    var initialQuery: String = ""
        private set
    var initialTitle: String = ""
        private set
    var initialArtist: String = ""
        private set
    var initialTrackLabel: String = ""
        private set

    private val _uiState = MutableStateFlow(MetadataMatchUiState())
    val uiState: StateFlow<MetadataMatchUiState> = _uiState.asStateFlow()

    private val _events = MutableStateFlow<MetadataMatchEvent?>(null)
    val events: StateFlow<MetadataMatchEvent?> = _events.asStateFlow()

    private var lyricsJob: Job? = null
    private var coverJob: Job? = null
    private var motionJob: Job? = null
    private var observeTrackJob: Job? = null
    private var boundTrackKey: String? = null

    private fun enabledProviders(): List<LyricProvider> =
        LyricProvider.entries.filter { PlayerSettings.isLyricProviderEnabled(it.name) }

    private fun keywordOf(title: String, artist: String): String =
        listOf(title.trim(), artist.trim()).filter { it.isNotEmpty() }.joinToString(" ")

    init {
        prepareForCurrentTrack()
    }

    /** 面板打开 / 切歌时调用：准备当前曲目与表单字段，曲目变化后自动搜索一次。 */
    fun prepareForCurrentTrack(initialMode: MetadataMatchMode? = null) {
        val desiredMode = initialMode ?: _uiState.value.mode
        val trackKey = audioPlaybackManager.currentTrackUniqueKey()
        val identity = audioPlaybackManager.currentLyricSearchIdentity()
        val title = identity.title.ifBlank { identity.alternateTitle.orEmpty() }
        val artist = identity.artist.ifBlank { identity.alternateArtist.orEmpty() }
        val keyword = keywordOf(title, artist)
        if (trackKey == boundTrackKey && initialQuery == keyword) {
            if (_uiState.value.mode != desiredMode) {
                _uiState.update {
                    it.copy(
                        mode = desiredMode,
                        queryTitle = it.queryTitle.ifBlank { title },
                        queryArtist = it.queryArtist.ifBlank { artist },
                    )
                }
            }
            return
        }
        boundTrackKey = trackKey
        initialQuery = keyword
        initialTitle = title
        initialArtist = artist
        initialTrackLabel = audioPlaybackManager.currentTitle.value
            .substringAfterLast('/')
            .substringBeforeLast('.')
            .ifBlank { title }
        cancelAllJobs()
        _events.value = null
        val providers = enabledProviders()
        val preservedProvider = _uiState.value.lyricProvider?.takeIf { it in providers }
        _uiState.value = MetadataMatchUiState(
            mode = desiredMode,
            queryTitle = title,
            queryArtist = artist,
            lyricProvider = preservedProvider,
            availableLyricProviders = providers,
        )
        if (keyword.isNotBlank()) search(title, artist)
    }

    fun startObservingTrack() {
        if (observeTrackJob?.isActive == true) return
        observeTrackJob = viewModelScope.launch {
            audioPlaybackManager.currentTitle.drop(1).collect {
                prepareForCurrentTrack()
            }
        }
    }

    fun stopObservingTrack() {
        observeTrackJob?.cancel()
        observeTrackJob = null
    }

    /** 切换页签：只更新当前页签与表单内容，结果已在同一次搜索中获取，不重复请求。 */
    fun selectMode(mode: MetadataMatchMode, title: String, artist: String) {
        _uiState.update {
            it.copy(mode = mode, queryTitle = title, queryArtist = artist)
        }
    }

    /** 点击搜索按钮：一次同时搜索歌词与封面（静态 / 动态），结果分别保存在各页签。 */
    fun search(title: String, artist: String) {
        val keyword = keywordOf(title, artist)
        _uiState.update { it.copy(queryTitle = title, queryArtist = artist) }
        if (keyword.isEmpty()) return
        searchLyrics(title, artist)
        searchStaticCover(title, artist)
        searchMotion(title, artist)
    }

    /** 切换歌词来源筛选：只重新搜索歌词，封面结果沿用已有结果。 */
    fun selectLyricProvider(provider: LyricProvider?, title: String, artist: String) {
        _uiState.update { it.copy(lyricProvider = provider, queryTitle = title, queryArtist = artist) }
        searchLyrics(title, artist)
    }

    private fun searchLyrics(title: String, artist: String) {
        val keyword = keywordOf(title, artist)
        val providers = enabledProviders()
        val selected = _uiState.value.lyricProvider?.takeIf { it in providers }
        _uiState.update {
            it.copy(
                queryTitle = title,
                queryArtist = artist,
                availableLyricProviders = providers,
                lyricProvider = selected,
            )
        }
        if (keyword.isEmpty()) return
        lyricsJob?.cancel()
        val targetProviders = selected?.let { setOf(it) } ?: providers.toSet()
        if (targetProviders.isEmpty()) {
            _uiState.update {
                it.copy(
                    isSearchingLyrics = false,
                    hasSearchedLyrics = true,
                    lyricCandidates = emptyList(),
                    lyricError = context.getString(R.string.player_lyric_no_provider_enabled),
                )
            }
            return
        }
        lyricsJob = viewModelScope.launch {
            _uiState.update { it.copy(isSearchingLyrics = true, lyricError = null) }
            try {
                val durationMs = audioPlaybackManager.currentLyricSearchQuery().durationMs
                var lastOutcome: LyricSearchOutcome? = null
                lyricsRepository.searchStream(keyword, durationMs, targetProviders).collect { outcome ->
                    lastOutcome = outcome
                    _uiState.update {
                        it.copy(
                            isSearchingLyrics = true,
                            hasSearchedLyrics = true,
                            lyricCandidates = outcome.candidates,
                            lyricError = null,
                        )
                    }
                }
                val finalOutcome = lastOutcome ?: LyricSearchOutcome(emptyList())
                val allFailed = finalOutcome.candidates.isEmpty() &&
                    finalOutcome.failedProviders.size == targetProviders.size
                _uiState.update {
                    it.copy(
                        isSearchingLyrics = false,
                        hasSearchedLyrics = true,
                        lyricCandidates = finalOutcome.candidates,
                        lyricError = if (allFailed) {
                            context.getString(R.string.player_lyric_search_failed)
                        } else {
                            null
                        },
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isSearchingLyrics = false,
                        hasSearchedLyrics = true,
                        lyricCandidates = emptyList(),
                        lyricError = e.message?.takeIf { msg -> msg.isNotBlank() }
                            ?: context.getString(R.string.player_lyric_search_failed),
                    )
                }
            }
        }
    }

    private fun searchStaticCover(title: String, artist: String) {
        val keyword = keywordOf(title, artist)
        _uiState.update {
            it.copy(queryTitle = title, queryArtist = artist)
        }
        if (keyword.isEmpty()) return
        coverJob?.cancel()
        coverJob = viewModelScope.launch {
            _uiState.update { it.copy(isSearchingCover = true, coverError = null) }
            try {
                val candidates = coverRepository.search(keyword)
                _uiState.update {
                    it.copy(
                        isSearchingCover = false,
                        hasSearchedCover = true,
                        coverCandidates = candidates,
                        coverError = null,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isSearchingCover = false,
                        hasSearchedCover = true,
                        coverCandidates = emptyList(),
                        coverError = e.message?.takeIf { msg -> msg.isNotBlank() }
                            ?: context.getString(R.string.player_cover_match_failed),
                    )
                }
            }
        }
    }

    private fun searchMotion(title: String, artist: String) {
        val keyword = keywordOf(title, artist)
        _uiState.update {
            it.copy(queryTitle = title, queryArtist = artist)
        }
        if (keyword.isEmpty()) return
        motionJob?.cancel()
        motionJob = viewModelScope.launch {
            _uiState.update { it.copy(isSearchingMotion = true, motionError = null) }
            try {
                val candidates = appleMusicCatalog.searchMotionCovers(
                    keyword = keyword,
                    regions = AppleMusicCatalog.DEFAULT_REGIONS,
                )
                _uiState.update {
                    it.copy(
                        isSearchingMotion = false,
                        motionSearched = true,
                        motionCandidates = candidates,
                        motionError = null,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isSearchingMotion = false,
                        motionSearched = true,
                        motionCandidates = emptyList(),
                        motionError = context.getString(R.string.player_cover_motion_failed),
                    )
                }
            }
        }
    }

    fun applyLyric(candidate: LyricCandidate) {
        viewModelScope.launch {
            val merged = withContext(Dispatchers.Default) {
                LyricTextMerger.merge(candidate.lyrics, candidate.translation)
            }
            if (merged.isBlank()) return@launch
            audioPlaybackManager.applyOnlineLyric(
                lyrics = merged,
                provider = candidate.provider.name,
                title = candidate.title,
                artist = candidate.artist,
                coverUrl = candidate.coverUrl,
            )
            _events.value = MetadataMatchEvent.Applied
        }
    }

    fun applyCover(candidate: CoverCandidate) {
        audioPlaybackManager.applyMatchedCover(candidate.coverUrl)
        _events.value = MetadataMatchEvent.Applied
    }

    fun applyMotion(candidate: AppleMotionCandidate) {
        audioPlaybackManager.applyAppleMotionCover(candidate)
        _events.value = MetadataMatchEvent.Applied
    }

    fun restoreDefaultCover() {
        audioPlaybackManager.clearMatchedCover()
        _events.value = MetadataMatchEvent.Applied
    }

    fun writeCoverBack() {
        audioPlaybackManager.writeMatchedCoverToDirectory()
    }

    fun consumeEvent() {
        _events.value = null
    }

    private fun cancelAllJobs() {
        lyricsJob?.cancel(); lyricsJob = null
        coverJob?.cancel(); coverJob = null
        motionJob?.cancel(); motionJob = null
    }
}
