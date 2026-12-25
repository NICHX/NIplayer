package com.nichx.niplayer.feature.player

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nichx.niplayer.datastore.PlayerSettings
import com.nichx.niplayer.network.lyrics.LyricCandidate
import com.nichx.niplayer.network.lyrics.LyricProvider
import com.nichx.niplayer.network.lyrics.LyricSearchOutcome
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

/**
 * 在线歌词搜索面板的 UI 状态。
 *
 * @property query 最近一次搜索使用的关键词（歌名 + 歌手拼接，用于缓存/展示）
 * @property queryTitle 歌曲名输入
 * @property queryArtist 歌手输入（可空）
 * @property selectedProvider 当前选中的来源（null = 全部来源）
 * @property availableProviders 已启用、可作为筛选项的来源
 * @property isSearching 是否正在请求
 * @property hasSearched 是否至少完成过一次搜索（用于区分「未搜索」与「无结果」空态）
 * @property candidates 已按匹配度排序的候选
 * @property failedProviders 本次请求失败的来源
 * @property error 错误提示（全部来源失败 / 请求异常）
 */
data class LyricSearchUiState(
    val query: String = "",
    val queryTitle: String = "",
    val queryArtist: String = "",
    val selectedProvider: LyricProvider? = null,
    val availableProviders: List<LyricProvider> = emptyList(),
    val isSearching: Boolean = false,
    val hasSearched: Boolean = false,
    val candidates: List<LyricCandidate> = emptyList(),
    val failedProviders: List<LyricProvider> = emptyList(),
    val error: String? = null,
)

/** 在线歌词面板的一次性事件。 */
enum class LyricSearchEvent {
    /** 已选用候选并交给播放器应用，面板可关闭。 */
    Applied,
}

/**
 * 在线歌词多源搜索 ViewModel。
 *
 * 生命周期跟随搜索面板（面板关闭即销毁），每次打开都重新按当前曲目生成初始查询词并自动搜索一次。
 */
@HiltViewModel
class LyricSearchViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: OnlineLyricsRepository,
    private val audioPlaybackManager: AudioPlaybackManager,
) : ViewModel() {

    /** 面板本次打开时的初始查询词（由当前曲目文件名 / 标题 / 时长推导）。 */
    var initialQuery: String = ""
        private set

    /** 面板本次打开时的初始歌名 / 歌手（分成两个输入框）。 */
    var initialTitle: String = ""
        private set
    var initialArtist: String = ""
        private set

    /** 面板标题下方展示的当前曲目名。 */
    var initialTrackLabel: String = ""
        private set

    private val _uiState = MutableStateFlow(LyricSearchUiState())
    val uiState: StateFlow<LyricSearchUiState> = _uiState.asStateFlow()

    private val _events = MutableStateFlow<LyricSearchEvent?>(null)
    val events: StateFlow<LyricSearchEvent?> = _events.asStateFlow()

    private var searchJob: Job? = null

    /** 上次准备搜索时的曲目唯一键，用于判断是否需要按新曲目重置查询词与结果。 */
    private var boundTrackKey: String? = null

    /** 面板打开期间对当前曲目变化的监听；面板关闭即取消，避免后台自动发起搜索请求。 */
    private var observeTrackJob: Job? = null

    private fun enabledProviders(): List<LyricProvider> = LyricProvider.entries
        .filter { PlayerSettings.isLyricProviderEnabled(it.name) }

    private fun keywordOf(title: String, artist: String): String =
        listOf(title.trim(), artist.trim()).filter { it.isNotEmpty() }.joinToString(" ")

    init {
        prepareForCurrentTrack()
    }

    /** 面板内容开始展示时调用：监听播放器自动切歌，跟随刷新查询词并重新搜索。 */
    fun startObservingTrack() {
        if (observeTrackJob?.isActive == true) return
        observeTrackJob = viewModelScope.launch {
            audioPlaybackManager.currentTitle.drop(1).collect {
                prepareForCurrentTrack()
            }
        }
    }

    /** 面板关闭时调用：停止监听当前曲目变化。 */
    fun stopObservingTrack() {
        observeTrackJob?.cancel()
        observeTrackJob = null
    }

    /**
     * 按当前播放曲目刷新查询词与结果（面板每次打开 / 切歌时调用）。
     *
     * 曲目未变化时保留已有输入与结果（重复打开面板不打断用户刚要查看的内容）；
     * 曲目变化时取消进行中的请求、清空旧候选项，并用新曲目查询词自动搜索一次。
     */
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
        _events.value = null
        val providers = enabledProviders()
        val preservedProvider = _uiState.value.selectedProvider?.takeIf { it in providers }
        _uiState.value = LyricSearchUiState(
            query = keyword,
            queryTitle = title,
            queryArtist = artist,
            selectedProvider = preservedProvider,
            availableProviders = providers,
        )
        if (keyword.isNotBlank()) search(title, artist, preservedProvider)
    }

    /** 搜索在线歌词（歌名 + 歌手）。 */
    fun search(title: String, artist: String, provider: LyricProvider? = null) {
        val providers = enabledProviders()
        val effectiveProvider = provider?.takeIf { it in providers }
        val keyword = keywordOf(title, artist)
        _uiState.update {
            it.copy(
                query = keyword,
                queryTitle = title,
                queryArtist = artist,
                selectedProvider = effectiveProvider,
                availableProviders = providers,
            )
        }
        if (keyword.isEmpty()) return
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            _uiState.update { it.copy(isSearching = true, error = null) }
            try {
                val durationMs = audioPlaybackManager.currentLyricSearchQuery().durationMs
                val targetProviders = if (effectiveProvider != null) setOf(effectiveProvider) else providers.toSet()
                if (targetProviders.isEmpty()) {
                    _uiState.update {
                        it.copy(
                            isSearching = false,
                            hasSearched = true,
                            candidates = emptyList(),
                            failedProviders = emptyList(),
                            error = context.getString(R.string.player_lyric_no_provider_enabled),
                        )
                    }
                    return@launch
                }
                var lastOutcome: LyricSearchOutcome? = null
                repository.searchStream(keyword, durationMs, targetProviders).collect { outcome ->
                    lastOutcome = outcome
                    // 流式更新：哪个来源先返回就先展示它的候选，不必等最慢来源
                    _uiState.update {
                        it.copy(
                            isSearching = true,
                            hasSearched = true,
                            candidates = outcome.candidates,
                            failedProviders = outcome.failedProviders,
                            error = null,
                        )
                    }
                }
                val finalOutcome = lastOutcome ?: LyricSearchOutcome(emptyList())
                val allFailed = finalOutcome.candidates.isEmpty() &&
                    finalOutcome.failedProviders.size == targetProviders.size
                _uiState.update {
                    it.copy(
                        isSearching = false,
                        hasSearched = true,
                        candidates = finalOutcome.candidates,
                        failedProviders = finalOutcome.failedProviders,
                        error = if (allFailed) context.getString(R.string.player_lyric_search_failed) else null,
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
                        failedProviders = emptyList(),
                        error = e.message?.takeIf { msg -> msg.isNotBlank() }
                            ?: context.getString(R.string.player_lyric_search_failed),
                    )
                }
            }
        }
    }

    /** 选用某条候选：合并译文并交给播放器保存、切换来源。 */
    fun apply(candidate: LyricCandidate) {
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
            _events.value = LyricSearchEvent.Applied
        }
    }

    fun consumeEvent() {
        _events.value = null
    }
}
