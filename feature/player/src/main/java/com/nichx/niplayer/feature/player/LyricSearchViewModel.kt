package com.nichx.niplayer.feature.player

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nichx.niplayer.network.lyrics.LyricCandidate
import com.nichx.niplayer.network.lyrics.LyricProvider
import com.nichx.niplayer.datastore.PlayerSettings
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
 * @property query 最近一次搜索使用的关键词（面板首次打开时也作为输入框初值）
 * @property isSearching 是否正在请求
 * @property hasSearched 是否至少完成过一次搜索（用于区分「未搜索」与「无结果」空态）
 * @property candidates 已按匹配度排序的候选
 * @property failedProviders 本次请求失败的来源
 * @property error 错误提示（全部来源失败 / 请求异常）
 */
data class LyricSearchUiState(
    val query: String = "",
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

    /**
     * 面板本次打开时的初始查询词（由当前曲目文件名 / 标题 / 时长推导）。
     *
     * 注意：Hilt ViewModel 绑定在导航返回栈条目上，面板关闭后再次打开会复用同一实例，
     * 因此必须在每次打开时通过 [prepareForCurrentTrack] 按当前曲目刷新，而不是只在 init 计算一次。
     */
    var initialQuery: String = ""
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
        val queryInfo = audioPlaybackManager.currentLyricSearchQuery()
        if (trackKey == boundTrackKey && initialQuery == queryInfo.keyword) return
        boundTrackKey = trackKey
        initialQuery = queryInfo.keyword
        searchJob?.cancel()
        searchJob = null
        _events.value = null
        _uiState.value = LyricSearchUiState(query = queryInfo.keyword)
        if (queryInfo.keyword.isNotBlank()) search(queryInfo.keyword)
    }

    /** 搜索在线歌词；重复调用会取消上一次未完成的请求。 */
    fun search(query: String) {
        val keyword = query.trim()
        _uiState.update { it.copy(query = query) }
        if (keyword.isEmpty()) return
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            _uiState.update { it.copy(isSearching = true, error = null) }
            try {
                val durationMs = audioPlaybackManager.currentLyricSearchQuery().durationMs
                val enabledProviders = LyricProvider.entries
                    .filter { PlayerSettings.isLyricProviderEnabled(it.name) }
                    .toSet()
                if (enabledProviders.isEmpty()) {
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
                var lastOutcome: com.nichx.niplayer.network.lyrics.LyricSearchOutcome? = null
                repository.searchStream(keyword, durationMs, enabledProviders).collect { outcome ->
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
                val finalOutcome = lastOutcome ?: com.nichx.niplayer.network.lyrics.LyricSearchOutcome(emptyList())
                val allFailed = finalOutcome.candidates.isEmpty() &&
                    finalOutcome.failedProviders.size == enabledProviders.size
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
