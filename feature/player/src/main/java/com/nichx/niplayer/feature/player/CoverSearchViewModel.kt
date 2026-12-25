package com.nichx.niplayer.feature.player

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nichx.niplayer.network.apple.AppleMotionCandidate
import com.nichx.niplayer.network.apple.AppleMusicCatalog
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

enum class CoverSearchMode {
    STATIC,
    MOTION,
}

data class CoverSearchUiState(
    val query: String = "",
    val queryTitle: String = "",
    val queryArtist: String = "",
    val mode: CoverSearchMode = CoverSearchMode.STATIC,
    val isSearching: Boolean = false,
    val hasSearched: Boolean = false,
    val candidates: List<CoverCandidate> = emptyList(),
    val error: String? = null,
    val motionCandidates: List<AppleMotionCandidate> = emptyList(),
    val isSearchingMotion: Boolean = false,
    val motionSearched: Boolean = false,
    val motionError: String? = null,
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
    private val appleMusicCatalog: AppleMusicCatalog,
    private val audioPlaybackManager: AudioPlaybackManager,
) : ViewModel() {

    var initialQuery: String = ""
        private set

    /** 面板打开时的初始歌名 / 歌手（分成两个输入框）。 */
    var initialTitle: String = ""
        private set
    var initialArtist: String = ""
        private set

    /** 面板标题下方展示的当前曲目名。 */
    var initialTrackLabel: String = ""
        private set

    private val _uiState = MutableStateFlow(CoverSearchUiState())
    val uiState: StateFlow<CoverSearchUiState> = _uiState.asStateFlow()

    private val _events = MutableStateFlow<CoverSearchEvent?>(null)
    val events: StateFlow<CoverSearchEvent?> = _events.asStateFlow()

    private var searchJob: Job? = null
    private var motionJob: Job? = null
    private var observeTrackJob: Job? = null
    private var boundTrackKey: String? = null

    private fun keywordOf(title: String, artist: String): String =
        listOf(title.trim(), artist.trim()).filter { it.isNotEmpty() }.joinToString(" ")

    init {
        prepareForCurrentTrack()
    }

    fun prepareForCurrentTrack() {
        val trackKey = audioPlaybackManager.currentTrackUniqueKey()
        val identity = audioPlaybackManager.currentLyricSearchIdentity()
        val title = identity.title.ifBlank { identity.alternateTitle.orEmpty() }
        val artist = identity.artist.ifBlank { identity.alternateArtist.orEmpty() }
        val keyword = keywordOf(title, artist)
        if (trackKey == boundTrackKey && initialQuery == keyword) return
        boundTrackKey = trackKey
        initialQuery = keyword
        initialTitle = title
        initialArtist = artist
        initialTrackLabel = audioPlaybackManager.currentTitle.value
            .substringAfterLast('/')
            .substringBeforeLast('.')
            .ifBlank { title }
        searchJob?.cancel()
        searchJob = null
        motionJob?.cancel()
        motionJob = null
        val previousMode = _uiState.value.mode
        _events.value = null
        _uiState.value = CoverSearchUiState(
            query = keyword,
            queryTitle = title,
            queryArtist = artist,
            mode = previousMode,
        )
        if (keyword.isNotBlank()) {
            if (previousMode == CoverSearchMode.MOTION) searchMotion(title, artist) else search(title, artist)
        }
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

    fun search(title: String, artist: String) {
        val keyword = keywordOf(title, artist)
        _uiState.update { it.copy(query = keyword, queryTitle = title, queryArtist = artist) }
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

    /** 切换静态 / 动态封面页签；用当前输入框的歌名/歌手，首次切换时自动搜索。 */
    fun setMode(mode: CoverSearchMode, title: String, artist: String) {
        val state = _uiState.value
        if (state.mode == mode) return
        val keyword = keywordOf(title, artist)
        _uiState.update {
            it.copy(mode = mode, query = keyword, queryTitle = title, queryArtist = artist)
        }
        if (keyword.isEmpty()) return
        if (mode == CoverSearchMode.MOTION && !state.motionSearched) searchMotion(title, artist)
        if (mode == CoverSearchMode.STATIC && !state.hasSearched) search(title, artist)
    }

    /** 搜索 Apple Music 动态封面专辑。 */
    fun searchMotion(title: String, artist: String) {
        val keyword = keywordOf(title, artist)
        _uiState.update { it.copy(query = keyword, queryTitle = title, queryArtist = artist) }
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
                        motionError = if (candidates.isEmpty()) {
                            context.getString(R.string.player_cover_motion_empty)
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
                        isSearchingMotion = false,
                        motionSearched = true,
                        motionCandidates = emptyList(),
                        motionError = context.getString(R.string.player_cover_motion_failed),
                    )
                }
            }
        }
    }

    /** 应用 Apple Music 动态封面（同时缓存静态兜底图）。 */
    fun applyMotion(candidate: AppleMotionCandidate) {
        audioPlaybackManager.applyAppleMotionCover(candidate)
        _events.value = CoverSearchEvent.Applied
    }

    /** 恢复默认封面（清除匹配封面，回落内嵌/目录封面）。 */
    fun restoreDefaultCover() {
        audioPlaybackManager.clearMatchedCover()
        _events.value = CoverSearchEvent.Applied
    }

    /** 把当前匹配封面写回音频同目录 cover.jpg。 */
    fun writeCoverBack() {
        audioPlaybackManager.writeMatchedCoverToDirectory()
    }

    fun consumeEvent() {
        _events.value = null
    }
}
