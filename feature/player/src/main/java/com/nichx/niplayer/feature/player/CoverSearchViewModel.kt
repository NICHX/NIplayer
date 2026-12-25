package com.nichx.niplayer.feature.player

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nichx.niplayer.network.lyrics.CoverCandidate
import com.nichx.niplayer.network.lyrics.OnlineCoverRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class CoverSearchUiState(
    val query: String = "",
    val isSearching: Boolean = false,
    val hasSearched: Boolean = false,
    val candidates: List<CoverCandidate> = emptyList(),
    val error: String? = null,
)

enum class CoverSearchEvent {
    Applied,
}

/**
 * 单独「匹配封面」面板 ViewModel。
 *
 * 与在线歌词搜索面板同构：打开时按当前曲目生成查询词并自动搜索；
 * 面板打开期间切歌会自动跟随刷新；选用后交给 [AudioPlaybackManager.applyMatchedCover] 下载并应用。
 */
@HiltViewModel
class CoverSearchViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: OnlineCoverRepository,
    private val audioPlaybackManager: AudioPlaybackManager,
) : ViewModel() {

    var initialQuery: String = ""
        private set

    private val _uiState = MutableStateFlow(CoverSearchUiState())
    val uiState: StateFlow<CoverSearchUiState> = _uiState.asStateFlow()

    private val _events = MutableStateFlow<CoverSearchEvent?>(null)
    val events: StateFlow<CoverSearchEvent?> = _events.asStateFlow()

    private var searchJob: Job? = null
    private var observeTrackJob: Job? = null
    private var boundTrackKey: String? = null

    init {
        prepareForCurrentTrack()
    }

    fun prepareForCurrentTrack() {
        val trackKey = audioPlaybackManager.currentTrackUniqueKey()
        val queryInfo = audioPlaybackManager.currentLyricSearchQuery()
        if (trackKey == boundTrackKey && initialQuery == queryInfo.keyword) return
        boundTrackKey = trackKey
        initialQuery = queryInfo.keyword
        searchJob?.cancel()
        searchJob = null
        _events.value = null
        _uiState.value = CoverSearchUiState(query = queryInfo.keyword)
        if (queryInfo.keyword.isNotBlank()) search(queryInfo.keyword)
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

    fun search(query: String) {
        val keyword = query.trim()
        _uiState.update { it.copy(query = query) }
        if (keyword.isEmpty()) return
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            _uiState.update { it.copy(isSearching = true, error = null) }
            try {
                val candidates = repository.search(keyword)
                _uiState.update {
                    it.copy(
                        isSearching = false,
                        hasSearched = true,
                        candidates = candidates,
                        error = if (candidates.isEmpty()) context.getString(R.string.player_cover_match_empty) else null,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isSearching = false,
                        hasSearched = true,
                        candidates = emptyList(),
                        error = e.message?.takeIf { msg -> msg.isNotBlank() }
                            ?: context.getString(R.string.player_cover_match_failed),
                    )
                }
            }
        }
    }

    fun apply(candidate: CoverCandidate) {
        audioPlaybackManager.applyMatchedCover(candidate.coverUrl)
        _events.value = CoverSearchEvent.Applied
    }

    /** 恢复默认封面（清除匹配封面，回落内嵌/目录封面）。 */
    fun restoreDefaultCover() {
        audioPlaybackManager.clearMatchedCover()
        _events.value = CoverSearchEvent.Applied
    }

    fun consumeEvent() {
        _events.value = null
    }
}
