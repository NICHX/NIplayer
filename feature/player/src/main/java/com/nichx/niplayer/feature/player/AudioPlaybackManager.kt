package com.nichx.niplayer.feature.player

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.annotation.StringRes
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioTrackAudioOutputProvider
import androidx.media3.exoplayer.source.ClippingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import com.nichx.niplayer.common.media.EmbeddedId3
import com.nichx.niplayer.common.media.ExternalMediaShare
import com.nichx.niplayer.datastore.AudioPlayerStyle
import com.nichx.niplayer.datastore.PlayerSettings
import com.nichx.niplayer.datastore.ThumbnailSettings
import com.nichx.niplayer.database.dao.MediaLibraryDao
import com.nichx.niplayer.database.dao.PlayHistoryDao
import com.nichx.niplayer.database.entity.PlayHistoryEntity
import com.nichx.niplayer.database.entity.resumeStartPositionMs
import com.nichx.niplayer.database.enums.MediaType
import com.nichx.niplayer.database.security.EncryptedFolderManager
import com.nichx.niplayer.player.kernel.HistoryDescriptor
import com.nichx.niplayer.player.kernel.MediaSourceBuilder
import com.nichx.niplayer.player.kernel.NxMediaSource
import com.nichx.niplayer.player.kernel.PlaylistItem
import com.nichx.niplayer.player.kernel.audio.AudioEffectConfig
import com.nichx.niplayer.player.kernel.audio.AudioEffectConfigProvider
import com.nichx.niplayer.player.kernel.audio.AudioRhythmBus
import com.nichx.niplayer.player.kernel.audio.SoftwareAudioEffectsProvider
import com.nichx.niplayer.player.kernel.audio.UsbBitPerfectState
import com.nichx.niplayer.player.kernel.audio.UsbSourceFormat
import com.nichx.niplayer.storage.Storage
import com.nichx.niplayer.storage.StorageFactory
import okhttp3.OkHttpClient
import okhttp3.Request
import com.nichx.niplayer.thumbnail.ThumbnailManager
import com.nichx.niplayer.feature.player.audioformat.LosslessAudioExtractorsFactory
import com.nichx.niplayer.network.apple.AppleMotionCandidate
import com.nichx.niplayer.network.apple.AppleMusicCatalog
import com.nichx.niplayer.network.lyrics.LyricProvider
import com.nichx.niplayer.network.lyrics.LyricsSearchService
import com.nichx.niplayer.network.lyrics.OnlineLyricsRepository
import com.nichx.niplayer.network.lyrics.hasWordTimingLyrics
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 音频播放模式（0=顺序循环 / 1=随机 / 2=单曲循环）。
 *
 * 索引与 [PlayerSettings.audioPlayModeIndex] 对齐，保证切换与持久化一致。
 */
enum class PlayMode(@StringRes val labelRes: Int) {
    Loop(R.string.player_play_mode_order),
    Shuffle(R.string.player_play_mode_shuffle),
    Single(R.string.player_play_mode_single),
}

/**
 * 歌词来源。
 *
 * 同一首歌可能同时存在多个来源：同名 `.nilyric`（逐字）、同名 `.lrc`（逐行 / 译文对照）、
 * 音频文件内嵌歌词（ID3 `USLT` / FLAC `LYRICS`）。播放器内可在这些来源之间切换「加载哪一个」。
 */
enum class LyricSource(@StringRes val labelRes: Int) {
    /** 同名 `.nilyric`（含字级时间轴）。 */
    NILYRIC(R.string.player_lyric_source_nilyric),

    /** 同名 `.lrc`（标准逐行，可能含「原文 + 译文」对照）。 */
    LRC(R.string.player_lyric_source_lrc),

    /** 用户通过「在线搜索歌词」选用并缓存到应用目录的歌词。 */
    ONLINE(R.string.player_lyric_source_online),

    /** 音频文件内嵌歌词。 */
    EMBEDDED(R.string.player_lyric_source_embedded),
}

/**
 * 本地音频（file://）封面缓存的过期判定容差：源文件修改时间需比缓存写入时间晚这么多才重算，
 * 避免文件时间戳与缓存时间戳的细微差异导致反复重算。
 */
private const val LOCAL_COVER_MTIME_SLACK_MS = 5 * 60 * 1000L

/** 切歌过渡混音：旧曲淡出时长（ms）。 */
private const val CROSSFADE_FADE_OUT_MS = 260L

/** 切歌过渡混音：新曲淡入时长（ms）。 */
private const val CROSSFADE_FADE_IN_MS = 420L

/**
 * 剥掉封面路径上的 `?t=` cache-buster，得到可直接读文件 / 解码的路径。
 *
 * 见 [AudioPlaybackManager.updateCoverPath]：对 UI 暴露的封面路径带 `?t=` 时间戳，
 * 用于绕过 Coil 的内存缓存；真正读文件时必须先剥掉。
 */
internal fun String.stripCoverCacheBuster(): String = substringBefore("?t=")

@OptIn(UnstableApi::class)
@Singleton
class AudioPlaybackManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val mediaLibraryDao: MediaLibraryDao,
    private val storageFactory: StorageFactory,
    private val playHistoryDao: PlayHistoryDao,
    private val encryptedFolderManager: EncryptedFolderManager,
    private val thumbnailManager: ThumbnailManager,
    private val audioEffectConfigProvider: AudioEffectConfigProvider,
    private val lyricsSearchService: LyricsSearchService,
    private val onlineLyricsRepository: OnlineLyricsRepository,
    private val appleMusicCatalog: AppleMusicCatalog,
    private val okHttpClient: OkHttpClient,
) {
    private var exoPlayer: ExoPlayer? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    // 专用于 storage.close() 的结构化作用域，避免每次切歌都新建游离 CoroutineScope
    private val closeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** USB 独占 / bit-perfect 控制器：监听 USB 插拔并按设置请求系统 bit-perfect 混音属性。 */
    private val usbBitPerfectController = UsbBitPerfectController(context)
    val usbBitPerfectStatus: StateFlow<UsbBitPerfectState> = usbBitPerfectController.state

    /** 当前曲目文件名（用于推断 DSD/MQA 等源格式特征）。 */
    private var currentUsbFileName: String? = null

    /** bit-perfect 开启时旁路软件音效链（均衡器/平衡/单声道），避免处理破坏原始采样。 */
    @Volatile
    private var usbBitPerfectBypassEffects: Boolean = PlayerSettings.usbBitPerfectEnabled

    init {
        usbBitPerfectController.start(usbBitPerfectBypassEffects)
    }

    private var currentStorage: com.nichx.niplayer.storage.Storage? = null

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private val _currentTitle = MutableStateFlow("")
    val currentTitle: StateFlow<String> = _currentTitle.asStateFlow()

    private val _currentArtist = MutableStateFlow("")
    val currentArtist: StateFlow<String> = _currentArtist.asStateFlow()

    private val _audioCoverPath = MutableStateFlow<String?>(null)
    val audioCoverPath: StateFlow<String?> = _audioCoverPath.asStateFlow()

    private val _positionMs = MutableStateFlow(0L)
    val positionMs: StateFlow<Long> = _positionMs.asStateFlow()

    private val _durationMs = MutableStateFlow(0L)
    val durationMs: StateFlow<Long> = _durationMs.asStateFlow()

    private val _playlist = MutableStateFlow<List<PlaylistItem>>(emptyList())
    val playlist: StateFlow<List<PlaylistItem>> = _playlist.asStateFlow()

    private val _currentIndex = MutableStateFlow(-1)
    val currentIndex: StateFlow<Int> = _currentIndex.asStateFlow()

    private val _upcomingPreviousIndex = MutableStateFlow(-1)

    /** 预定的「上一首」下标（随机模式同样向前退一位）。 */
    val upcomingPreviousIndex: StateFlow<Int> = _upcomingPreviousIndex.asStateFlow()

    private val _upcomingNextIndex = MutableStateFlow(-1)

    /**
     * 预定的「下一首」下标。
     *
     * 随机模式下随机值在**切歌那一刻**就定下来（而不是等到播放时才抽），
     * 这样 UI 的「下一张唱片」预览与实际会播放的是同一首。
     */
    val upcomingNextIndex: StateFlow<Int> = _upcomingNextIndex.asStateFlow()

    /** 当前播放模式索引，从持久化设置恢复。 */
    private val _playModeIndex = MutableStateFlow(PlayerSettings.audioPlayModeIndex)
    val playModeIndex: StateFlow<Int> = _playModeIndex.asStateFlow()

    /** 循环切换播放模式（顺序→随机→单曲→顺序），并持久化。 */
    fun cyclePlayMode() {
        val next = (_playModeIndex.value + 1) % PlayMode.entries.size
        _playModeIndex.value = next
        PlayerSettings.audioPlayModeIndex = next
        // 播放模式变了 →「下一首是谁」随之变化，重算预定下标
        refreshUpcomingIndices()
    }

    /** 当前播放倍速，UI 可订阅显示；由 [setPlaybackSpeed] 修改，切歌后保持。 */
    private val _playbackSpeed = MutableStateFlow(1f)
    val playbackSpeed: StateFlow<Float> = _playbackSpeed.asStateFlow()

    /**
     * 设置播放倍速。ExoPlayer 对音频/视频均原生支持变速，切歌（重新
     * setMediaSource）后速度保持，无需每次切歌重新应用。
     */
    fun setPlaybackSpeed(speed: Float) {
        val clamped = speed.coerceAtLeast(0.25f)
        _playbackSpeed.value = clamped
        applyPlaybackParameters(clamped)
    }

    /**
     * 设置音调保持（变速不变调），并实时持久化到 [PlayerSettings]。
     *
     * BUG 修复：Manager 是 @Singleton，若把设置值缓存进字段，切换后到进程重启前都不会
     * 更新，导致“倍速音调保持”设置对音频不生效。这里统一读写 [PlayerSettings]，
     * [applyPlaybackParameters] 也读取实时值，保证设置即时生效。
     */
    fun setPitchPreservation(enabled: Boolean) {
        PlayerSettings.pitchPreservationEnabled = enabled
        applyPlaybackParameters(_playbackSpeed.value)
    }

    /** 应用倍速与音调参数（pitch=1 保持音调；pitch=speed 变速变调）。 */
    private fun applyPlaybackParameters(speed: Float) {
        val pitch = if (PlayerSettings.pitchPreservationEnabled) 1.0f else speed
        exoPlayer?.setPlaybackParameters(PlaybackParameters(speed, pitch))
    }

    private val _lrcText = MutableStateFlow<String?>(null)
    val lrcText: StateFlow<String?> = _lrcText.asStateFlow()

    /** 同目录同名 `.nilyric`（逐字歌词，含字级时间轴）内容；无则为 null。 */
    private val _wordLrcText = MutableStateFlow<String?>(null)
    val wordLrcText: StateFlow<String?> = _wordLrcText.asStateFlow()

    /** 当前曲目各来源的原始内容（不随「选择哪一个」变化）。 */
    private data class LyricBundle(
        val nilyric: String?,
        val lrc: String?,
        val embedded: String?,
        val online: String?,
    )

    private val _lyricBundle = MutableStateFlow(LyricBundle(null, null, null, null))

    /** 是否已尝试读过内嵌歌词（兜底或手动切换触发）；未读时菜单仍给出「内嵌」入口做懒加载。 */
    @Volatile
    private var embeddedProbed = false

    /** 手动切换触发的内嵌读取任务（IO），用于去重与切歌时作废。 */
    @Volatile
    private var embeddedLoadJob: Job? = null

    /**
     * 当前曲目可选的歌词来源（按 NILYRIC → LRC → EMBEDDED 优先级排序）；无歌词时为空。
     *
     * 内嵌来源**懒加载**：未探测过就列出（供用户手动切换时按需读取），探测过则仅在确有内容时列出。
     */
    private val _availableLyricSources = MutableStateFlow<List<LyricSource>>(emptyList())
    val availableLyricSources: StateFlow<List<LyricSource>> = _availableLyricSources.asStateFlow()

    /** 当前选中的歌词来源；无歌词时为 null。切歌后重置为该曲目的默认来源。 */
    private val _selectedLyricSource = MutableStateFlow<LyricSource?>(null)
    val selectedLyricSource: StateFlow<LyricSource?> = _selectedLyricSource.asStateFlow()

    /** 各可用来源中带逐字时间轴（逐字可高亮）的来源集合。 */
    private val _wordTimedLyricSources = MutableStateFlow<Set<LyricSource>>(emptySet())
    val wordTimedLyricSources: StateFlow<Set<LyricSource>> = _wordTimedLyricSources.asStateFlow()

    /** 歌词相关的一次性提示（如「未找到内嵌歌词」），由 UI 弹 snackbar。 */
    private val _lyricEvents = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val lyricEvents: SharedFlow<String> = _lyricEvents.asSharedFlow()

    /** 封面匹配结果提示（成功 / 失败），由 UI 弹 snackbar。 */
    private val _coverEvents = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val coverEvents: SharedFlow<String> = _coverEvents.asSharedFlow()

    /** 当前曲目是否已有匹配封面（用于「恢复默认封面」入口显示）。 */
    private val _hasMatchedCover = MutableStateFlow(false)
    val hasMatchedCover: StateFlow<Boolean> = _hasMatchedCover.asStateFlow()

    /** 当前曲目的 Apple Music 动态封面 HLS 地址（null 表示未应用）。 */
    private val _motionCoverUrl = MutableStateFlow<String?>(null)
    val motionCoverUrl: StateFlow<String?> = _motionCoverUrl.asStateFlow()

    /** 歌词加载世代号：切歌后旧协程的分阶段写入据此丢弃（@Volatile 保证跨线程可见）。 */
    @Volatile
    private var lyricLoadGeneration = 0

    /**
     * 为当前曲目异步加载歌词，结果写入 [lrcText] 与 [wordLrcText]。
     *
     * 只主动读取与音频同目录同名的边车文件（`.nilyric` / `.lrc`，都是小文件）。
     * **内嵌歌词不在此处无条件读取**（要读音频头部、远程代价高）：
     * - 兜底：同名边车都不存在时，才顺带读一次内嵌；
     * - 手动切换：用户在播放器里切到「内嵌歌词」时按需读取（见 [selectLyricSource]）。
     *
     * 各来源都会记录进 [availableLyricSources]，默认选中优先级最高者（`.nilyric` → `.lrc` → 内嵌）。
     *
     * 远程存储（SMB/WebDAV）走 `Storage` 流，本地文件直接读 [File]。
     * 此外会读取用户此前通过「在线搜索歌词」选用并缓存在应用目录的结果（[OnlineLyricStore]）；
     * **不主动发起任何在线请求** —— 在线匹配只在播放器内由用户手动触发（见 [applyOnlineLyric]）。
     *
     * 与封面一致，挂在 Manager 常驻协程上，不依赖 UI 层存活，切歌即加载。
     */
    fun loadLrcForCurrentSong() {
        val history = currentHistory ?: return
        val storageId = history.storageId
        val filePath = history.storagePath ?: return
        val generation = ++lyricLoadGeneration
        scope.launch(Dispatchers.IO) {
            try {
                val savedOnline = OnlineLyricStore.read(context, history.uniqueKey)
                val online = savedOnline?.lyrics
                val onlineSelected = savedOnline?.selected == true
                val fileName = filePath.substringAfterLast('/')
                val nameWithoutExt = fileName.substringBeforeLast('.')
                val dirPath = filePath.substringBeforeLast('/')
                fun sibling(ext: String): String =
                    if (dirPath == filePath) {
                        "$nameWithoutExt.$ext"
                    } else {
                        "$dirPath/$nameWithoutExt.$ext"
                    }
                val hasBaseName = nameWithoutExt.isNotEmpty() && nameWithoutExt != fileName

                if (storageId != null) {
                    // Remote storage (SMB/WebDAV): read lyrics via Storage streams
                    val library = mediaLibraryDao.getById(storageId) ?: return@launch
                    val storage = storageFactory.createOrNull(library) ?: return@launch
                    try {
                        val word = if (hasBaseName) readRemoteLyrics(storage, sibling("nilyric")) else null
                        val lrc = if (hasBaseName) readRemoteLyrics(storage, sibling("lrc")) else null
                        // 兜底：无同名边车时才读内嵌（复用同一连接）
                        val fallbackEmbedded = if (word == null && lrc == null) {
                            readRemoteEmbeddedLyrics(storage, filePath)
                        } else {
                            null
                        }
                        if (!isCurrentLoad(generation)) return@launch
                        applyLoadedLyrics(
                            nilyric = word,
                            lrc = lrc,
                            embedded = fallbackEmbedded,
                            online = online,
                            onlineSelected = onlineSelected,
                            probed = word == null && lrc == null,
                        )
                        if (word == null && lrc == null && fallbackEmbedded == null && online == null) {
                            maybeAutoMatchOnlineLyric(history, generation)
                        }
                    } finally {
                        // 取消后普通 suspend 调用会立刻抛 CancellationException，清理必须在 NonCancellable 中执行
                        withContext(NonCancellable) { storage.close() }
                    }
                } else {
                    // Local file: try direct File access
                    val word = if (hasBaseName) readLocalLyrics(sibling("nilyric")) else null
                    val lrc = if (hasBaseName) readLocalLyrics(sibling("lrc")) else null
                    val fallbackEmbedded = if (word == null && lrc == null) {
                        readLocalEmbeddedLyrics(filePath)
                    } else {
                        null
                    }
                    if (!isCurrentLoad(generation)) return@launch
                    applyLoadedLyrics(
                        nilyric = word,
                        lrc = lrc,
                        embedded = fallbackEmbedded,
                        online = online,
                        onlineSelected = onlineSelected,
                        probed = word == null && lrc == null,
                    )
                    if (word == null && lrc == null && fallbackEmbedded == null && online == null) {
                        maybeAutoMatchOnlineLyric(history, generation)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (isCurrentLoad(generation)) {
                    applyLoadedLyrics(
                        nilyric = null,
                        lrc = null,
                        embedded = null,
                        online = OnlineLyricStore.read(context, history.uniqueKey)?.lyrics,
                        onlineSelected = false,
                        probed = true,
                    )
                }
            }
        }
    }

    /** 本次加载是否仍对应当前曲目（切歌后旧协程的写入据此丢弃）。 */
    private fun isCurrentLoad(generation: Int): Boolean = generation == lyricLoadGeneration

    /**
     * 记录本次读到的各来源内容并刷新来源清单（选择重置为默认优先级最高者）。
     *
     * @param probed 本次是否已尝试读内嵌歌词（兜底路径为 true，仅边车路径为 false）
     */
    private fun applyLoadedLyrics(
        nilyric: String?,
        lrc: String?,
        embedded: String?,
        online: String?,
        onlineSelected: Boolean,
        probed: Boolean,
    ) {
        embeddedLoadJob?.cancel()
        embeddedProbed = probed
        _lyricBundle.value = LyricBundle(nilyric, lrc, embedded, online)
        // 上次退出时正在使用在线歌词 → 加载后仍优先选中 ONLINE；否则走默认优先级
        _selectedLyricSource.value = if (onlineSelected && online != null) LyricSource.ONLINE else null
        refreshAvailableSources()
    }

    /** 自动在线歌词匹配尝试记录（本会话内每曲最多一次，上限 200 条避免无限增长）。 */
    private val autoOnlineLyricAttemptedKeys = LinkedHashSet<String>()

    @Volatile
    private var autoOnlineLyricJob: Job? = null

    /**
     * 无本地歌词（边车 / 内嵌 / 已缓存）时，按用户启用的来源自动在线匹配一次并缓存。
     *
     * 结果仅在仍为当前曲目且用户未关闭开关时应用，不弹窗打扰；关闭设置后完全不发起请求。
     */
    private fun maybeAutoMatchOnlineLyric(history: HistoryDescriptor, generation: Int) {
        if (!PlayerSettings.autoOnlineLyricEnabled) return
        if (_lyricBundle.value.online != null) return
        val providers = LyricProvider.entries.filter { PlayerSettings.isLyricProviderEnabled(it.name) }
        if (providers.isEmpty()) return
        val key = history.uniqueKey
        synchronized(autoOnlineLyricAttemptedKeys) {
            if (key in autoOnlineLyricAttemptedKeys) return
            autoOnlineLyricAttemptedKeys.add(key)
            while (autoOnlineLyricAttemptedKeys.size > MAX_AUTO_LYRIC_ATTEMPTED_KEYS) {
                autoOnlineLyricAttemptedKeys.remove(autoOnlineLyricAttemptedKeys.first())
            }
        }
        val query = buildLyricSearchQuery(
            title = _currentTitle.value,
            path = history.storagePath,
            durationMs = _durationMs.value,
        )
        if (query.keyword.isBlank()) return
        autoOnlineLyricJob?.cancel()
        autoOnlineLyricJob = scope.launch {
            val outcome = try {
                onlineLyricsRepository.search(
                    keyword = query.keyword,
                    durationMs = query.durationMs,
                    enabledProviders = providers.toSet(),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                return@launch
            }
            val best = outcome.candidates.firstOrNull { !it.instrumental && it.lyrics.isNotBlank() }
                ?: return@launch
            val merged = LyricTextMerger.merge(best.lyrics, best.translation)
            val saved = withContext(Dispatchers.IO) {
                OnlineLyricStore.write(
                    context = context,
                    uniqueKey = key,
                    data = SavedOnlineLyric(
                        lyrics = merged,
                        provider = best.provider.name,
                        title = best.title,
                        artist = best.artist,
                        selected = true,
                    ),
                )
            }
            if (!saved) return@launch
            if (!PlayerSettings.autoOnlineLyricEnabled) return@launch
            if (!isCurrentLoad(generation) || currentHistory?.uniqueKey != key) return@launch
            _lyricBundle.value = _lyricBundle.value.copy(online = merged)
            _selectedLyricSource.value = LyricSource.ONLINE
            refreshAvailableSources()
        }
    }

    /** 依据 [LyricBundle] 与 [embeddedProbed] 重算可选来源，并在当前选择失效时回落到默认来源。 */
    private fun refreshAvailableSources() {
        val bundle = _lyricBundle.value
        val sources = buildList {
            if (bundle.nilyric != null) add(LyricSource.NILYRIC)
            if (bundle.lrc != null) add(LyricSource.LRC)
            if (bundle.online != null) add(LyricSource.ONLINE)
            // 未探测过也给出入口（首次选中时懒加载）；探测过则仅在确有内容时列出
            if (!embeddedProbed || bundle.embedded != null) add(LyricSource.EMBEDDED)
        }
        _availableLyricSources.value = sources
        _wordTimedLyricSources.value = buildSet {
            if (hasWordTimingLyrics(bundle.nilyric)) add(LyricSource.NILYRIC)
            if (hasWordTimingLyrics(bundle.lrc)) add(LyricSource.LRC)
            if (hasWordTimingLyrics(bundle.online)) add(LyricSource.ONLINE)
            if (hasWordTimingLyrics(bundle.embedded)) add(LyricSource.EMBEDDED)
        }
        val selected = _selectedLyricSource.value
        if (selected == null || selected !in sources) {
            _selectedLyricSource.value = sources.firstOrNull()
        }
        applyLyricSelection()
    }

    /** 按当前选择把内容投递到 [lrcText] / [wordLrcText]。 */
    private fun applyLyricSelection() {
        val bundle = _lyricBundle.value
        when (_selectedLyricSource.value) {
            LyricSource.NILYRIC -> {
                // 逐字优先：字级时间轴取 `.nilyric`，译文仍取同名 `.lrc`（若有）做对照
                _wordLrcText.value = bundle.nilyric
                _lrcText.value = bundle.lrc
            }
            LyricSource.LRC -> {
                _wordLrcText.value = null
                _lrcText.value = bundle.lrc
            }
            LyricSource.ONLINE -> {
                _wordLrcText.value = null
                _lrcText.value = bundle.online
            }
            LyricSource.EMBEDDED -> {
                _wordLrcText.value = null
                _lrcText.value = bundle.embedded
            }
            null -> {
                _wordLrcText.value = null
                _lrcText.value = null
            }
        }
    }

    /**
     * 切换当前曲目使用的歌词来源。
     *
     * 切到尚未读取的「内嵌歌词」时**按需读取**（不预先无条件读），读完后自动切换；
     * 读不到则保持原来源并提示。其余来源切换只改渲染所用内容，不重新读盘。
     */
    fun selectLyricSource(source: LyricSource) {
        if (source == LyricSource.EMBEDDED && !embeddedProbed && _lyricBundle.value.embedded == null) {
            loadEmbeddedLyricsAndSelect()
            return
        }
        if (source !in _availableLyricSources.value) return
        if (_selectedLyricSource.value == source) return
        _selectedLyricSource.value = source
        applyLyricSelection()
        persistOnlineSelection(source == LyricSource.ONLINE)
    }

    /** 把「是否正在使用在线歌词」写回缓存（仅在已存在在线歌词时生效）。 */
    private fun persistOnlineSelection(selected: Boolean) {
        if (_lyricBundle.value.online == null) return
        val uniqueKey = currentHistory?.uniqueKey ?: return
        scope.launch(Dispatchers.IO) {
            OnlineLyricStore.setSelected(context, uniqueKey, selected)
        }
    }

    /**
     * 当前曲目的在线歌词搜索条件（自动生成的查询词 + 歌名 / 文件路径 / 时长）。
     *
     * UI 打开「在线搜索歌词」面板时据此预填搜索框并参与候选排序。
     */
    internal fun currentLyricSearchQuery(): LyricSearchQuery = buildLyricSearchQuery(
        title = _currentTitle.value,
        path = currentHistory?.storagePath,
        durationMs = _durationMs.value,
    )

    /** 当前曲目的稳定唯一键（用于判断在线歌词搜索面板是否跨曲目复用）。 */
    internal fun currentTrackUniqueKey(): String? = currentHistory?.uniqueKey

    /** 当前曲目的「歌名 / 歌手」拆分（用于在线歌词、封面搜索面板的初始输入框）。 */
    internal fun currentLyricSearchIdentity(): MotionSearchIdentity =
        motionSearchIdentity(title = _currentTitle.value, path = currentHistory?.storagePath)

    /**
     * 应用用户选中的在线歌词：持久化到应用目录并立即切换为 [LyricSource.ONLINE]。
     *
     * @param lyrics 已合并译文的最终 LRC 文本
     * @param provider 来源标识（LRCLIB / NETEASE / QQ_MUSIC）
     * @param title 候选歌名（仅作记录）
     * @param artist 候选歌手（仅作记录）
     */
    fun applyOnlineLyric(
        lyrics: String,
        provider: String,
        title: String,
        artist: String,
        coverUrl: String? = null,
    ) {
        if (lyrics.isBlank()) return
        val history = currentHistory ?: return
        val uniqueKey = history.uniqueKey
        val generation = lyricLoadGeneration
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                val written = OnlineLyricStore.write(
                    context = context,
                    uniqueKey = uniqueKey,
                    data = SavedOnlineLyric(
                        lyrics = lyrics,
                        provider = provider,
                        title = title,
                        artist = artist,
                        selected = true,
                    ),
                )
                if (written) writeLocalLyricSidecar(history, lyrics)
                written
            }
            if (!saved) {
                _lyricEvents.tryEmit(context.getString(R.string.player_lyric_search_save_failed))
                return@launch
            }
            // 保存期间已切歌 → 丢弃，避免把上一首的歌词挂到当前曲目
            if (!isCurrentLoad(generation)) return@launch
            _lyricBundle.value = _lyricBundle.value.copy(online = lyrics)
            _selectedLyricSource.value = LyricSource.ONLINE
            refreshAvailableSources()
            // 搜索歌词时同步返回的封面：仅在当前无封面时应用，避免覆盖用户本地封面
            if (!coverUrl.isNullOrBlank() && _audioCoverPath.value == null) {
                val coverPath = withContext(Dispatchers.IO) {
                    val bytes = downloadCoverBytes(coverUrl) ?: return@withContext null
                    val saved = OnlineCoverStore.save(context, uniqueKey, bytes)
                    val sid = history.storageId
                    val storagePath = history.storagePath
                    if (sid != null && !storagePath.isNullOrBlank()) {
                        thumbnailManager.setMatchedAudioCover(sid, storagePath, bytes)
                    }
                    saved
                }
                if (coverPath != null && isCurrentLoad(generation) && _audioCoverPath.value == null) {
                    _hasMatchedCover.value = true
                    updateCoverPath(coverPath)
                }
            }
        }
    }

    /**
     * 应用 Apple Music 动态封面：静态封面写入匹配封面缓存作为加载/失败兜底，
     * 动态 HLS 地址按曲目持久化并驱动播放器封面层播放。
     */
    fun applyAppleMotionCover(candidate: AppleMotionCandidate) {
        coverSelectionGeneration++
        autoMotionCoverJob?.cancel()
        appleMotionCoverJob?.cancel()
        motionArtworkRetryJob?.cancel()
        appleMotionCoverJob = scope.launch { applyAppleMotionCoverSuspend(candidate, notify = true) }
    }

    /** 手动应用动态封面的任务（与自动检索分开，便于取消）。 */
    @Volatile
    private var appleMotionCoverJob: Job? = null

    /**
     * 应用动态封面（挂起版，随调用方协程取消）。
     *
     * 在下载前记录 [coverSelectionGeneration]：若期间用户恢复默认或手动换了封面，
     * 立即放弃写入，避免把已过期的 Apple 图覆盖回用户选择。
     */
    private suspend fun applyAppleMotionCoverSuspend(candidate: AppleMotionCandidate, notify: Boolean) {
        val history = currentHistory ?: return
        val key = history.uniqueKey
        val generation = lyricLoadGeneration
        val selection = coverSelectionGeneration
        val coverPath = withContext(Dispatchers.IO) {
            val bytes = downloadCoverBytes(candidate.artworkUrl)
            if (selection != coverSelectionGeneration || currentHistory?.uniqueKey != key) {
                return@withContext null
            }
            val saved = if (bytes != null) {
                val path = OnlineCoverStore.save(context, key, bytes, userSelected = true)
                val sid = history.storageId
                val storagePath = history.storagePath
                if (sid != null && !storagePath.isNullOrBlank()) {
                    thumbnailManager.setMatchedAudioCover(sid, storagePath, bytes)
                }
                path
            } else {
                null
            }
            AppleMotionCoverStore.write(context, key, candidate)
            saved
        }
        if (!isCurrentLoad(generation) || currentHistory?.uniqueKey != key) return
        if (selection != coverSelectionGeneration) return
        coverMissKeys.remove(key)
        if (coverPath != null) updateCoverPath(coverPath)
        _hasMatchedCover.value = true
        _motionCoverUrl.value = candidate.motionUrl
        if (notify) _coverEvents.tryEmit(context.getString(R.string.player_cover_motion_applied))
    }

    /** 动态封面记录存在但静态兜底图缺失时的补下载去重与任务。 */
    private val motionArtworkRetryKeys = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    @Volatile
    private var motionArtworkRetryJob: Job? = null

    /**
     * 补下载动态封面记录里的静态兜底图（artworkUrl）。
     *
     * 没有它时动态视频能播，但静态封面为空 → 极光只能落回兜底色；
     * 下载成功后用新的 `?t=` 版本路径触发封面与极光重新取色。
     * 期间用户若恢复默认 / 手动换封面（[coverSelectionGeneration] 变化）则放弃。
     */
    private fun retrySavedMotionArtwork(history: HistoryDescriptor, saved: SavedMotionCover) {
        if (saved.artworkUrl.isBlank()) return
        val key = history.uniqueKey
        if (!motionArtworkRetryKeys.add(key)) return
        val selection = coverSelectionGeneration
        motionArtworkRetryJob?.cancel()
        motionArtworkRetryJob = scope.launch {
            val path = withContext(Dispatchers.IO) {
                val bytes = downloadCoverBytes(saved.artworkUrl) ?: return@withContext null
                if (selection != coverSelectionGeneration || currentHistory?.uniqueKey != key) {
                    return@withContext null
                }
                // 用户已恢复默认 / 动态记录已被清理：不要写回
                if (OnlineCoverStore.isDismissed(context, key) || AppleMotionCoverStore.read(context, key) == null) {
                    return@withContext null
                }
                val savedPath = OnlineCoverStore.save(context, key, bytes, userSelected = true)
                if (savedPath != null) {
                    val sid = history.storageId
                    val storagePath = history.storagePath
                    if (sid != null && !storagePath.isNullOrBlank()) {
                        thumbnailManager.setMatchedAudioCover(sid, storagePath, bytes)
                    }
                }
                savedPath
            }
            if (path == null) {
                // 失败允许下次播放重试
                motionArtworkRetryKeys.remove(key)
                return@launch
            }
            if (currentHistory?.uniqueKey != key || selection != coverSelectionGeneration) return@launch
            updateCoverPath(path)
            _hasMatchedCover.value = true
        }
    }

    /** 自动动态封面尝试闸门：单曲一次、失败指数退避、尝试集合上限（纯逻辑见 [MotionCoverAttemptGate]）。 */
    private val motionAutoAttemptGate = MotionCoverAttemptGate()

    /** 自动动态封面检索任务：切歌 / 手动操作时作废，避免旧结果落到新曲目上。 */
    @Volatile
    private var autoMotionCoverJob: Job? = null

    /**
     * 封面选择版本号：恢复默认 / 手动选封面 / 手动应用动态封面时递增。
     * 后台下载任务凭它判断结果是否已过期，避免覆盖用户刚做出的选择。
     */
    @Volatile
    private var coverSelectionGeneration = 0L

    /** 封面路径版本号（单调递增），见 [updateCoverPath]。 */
    private val coverVersionSeq = java.util.concurrent.atomic.AtomicLong(0L)

    /**
     * 供播放器页恢复前台（例如刚在设置里打开开关）时补触发一次自动动态封面。
     */
    fun requestAutoMotionCover() {
        val history = currentHistory ?: return
        scheduleAutoMotionCover(history)
    }

    /**
     * 自动搜索并应用动态封面（由 [PlayerSettings.autoMotionCoverEnabled] 控制，默认开启）。
     *
     * 跳过条件：已有动态封面 / 用户手动恢复过默认封面 / 用户手动选过静态封面。
     * 检索与匹配全部在后台完成，成功时静默应用（不弹提示，避免每首歌都打扰）。
     */
    private fun scheduleAutoMotionCover(history: HistoryDescriptor) {
        if (!PlayerSettings.autoMotionCoverEnabled) return
        // 动态封面只在 Apple 风格展示；其它风格下不自动拉取，避免无谓流量与覆盖原静态封面
        if (PlayerSettings.audioPlayerStyle != AudioPlayerStyle.APPLE_MUSIC) return
        val key = history.uniqueKey
        if (_motionCoverUrl.value != null || AppleMotionCoverStore.read(context, key) != null) return
        if (OnlineCoverStore.isDismissed(context, key)) return
        if (OnlineCoverStore.userSelectedPath(context, key) != null) return
        // 仅 Wi-Fi 自动匹配：计费网络下跳过（不消耗尝试次数，回到 Wi-Fi 后可重试）
        if (PlayerSettings.autoMotionCoverWifiOnly && !isUnmeteredNetwork()) return
        if (!motionAutoAttemptGate.canAttempt(key, System.currentTimeMillis())) return
        motionAutoAttemptGate.markAttempted(key)
        val identity = motionSearchIdentity(title = _currentTitle.value, path = history.storagePath)
        val keyword = listOf(identity.title, identity.artist)
            .filter { it.isNotBlank() }
            .joinToString(" ")
        if (keyword.isBlank()) return
        autoMotionCoverJob?.cancel()
        autoMotionCoverJob = scope.launch {
            val candidates = try {
                appleMusicCatalog.searchMotionCovers(
                    keyword = keyword,
                    regions = AppleMusicCatalog.DEFAULT_REGIONS,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // 网络异常：记录退避并允许该曲目下次播放重试
                motionAutoAttemptGate.onFailure(System.currentTimeMillis())
                motionAutoAttemptGate.forget(key)
                return@launch
            }
            if (candidates.isEmpty()) {
                motionAutoAttemptGate.onFailure(System.currentTimeMillis())
                return@launch
            }
            motionAutoAttemptGate.onSuccess()
            val best = pickAutoMotionCandidate(candidates, identity.title, identity.artist)
                ?: identity.alternateTitle?.let { altTitle ->
                    pickAutoMotionCandidate(
                        candidates = candidates,
                        trackTitle = altTitle,
                        trackArtist = identity.alternateArtist.orEmpty(),
                    )
                }
                ?: return@launch
            if (!PlayerSettings.autoMotionCoverEnabled) return@launch
            if (currentHistory?.uniqueKey != key) return@launch
            applyAppleMotionCoverSuspend(best, notify = false)
        }
    }

    /** 当前网络是否为非计费网络（Wi-Fi / 以太网）；用于「仅 Wi-Fi 自动匹配」策略。 */
    private fun isUnmeteredNetwork(): Boolean = runCatching {
        val cm = context.getSystemService(android.net.ConnectivityManager::class.java) ?: return true
        val network = cm.activeNetwork ?: return false
        val capabilities = cm.getNetworkCapabilities(network) ?: return false
        capabilities.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }.getOrDefault(true)

    /**
     * 单独匹配封面：下载用户选中的封面候选、缓存到应用目录并立即应用到当前曲目。
     */
    fun applyMatchedCover(coverUrl: String) {
        coverSelectionGeneration++
        autoMotionCoverJob?.cancel()
        appleMotionCoverJob?.cancel()
        motionArtworkRetryJob?.cancel()
        val history = currentHistory ?: return
        val key = history.uniqueKey
        val generation = lyricLoadGeneration
        val selection = coverSelectionGeneration
        scope.launch {
            val path = withContext(Dispatchers.IO) {
                val bytes = downloadCoverBytes(coverUrl) ?: return@withContext null
                if (selection != coverSelectionGeneration || currentHistory?.uniqueKey != key) {
                    return@withContext null
                }
                val saved = OnlineCoverStore.save(context, key, bytes, userSelected = true)
                val sid = history.storageId
                val storagePath = history.storagePath
                if (sid != null && !storagePath.isNullOrBlank()) {
                    thumbnailManager.setMatchedAudioCover(sid, storagePath, bytes)
                }
                saved
            }
            if (path == null) {
                if (selection == coverSelectionGeneration) {
                    _coverEvents.tryEmit(context.getString(R.string.player_cover_match_failed))
                }
                return@launch
            }
            coverMissKeys.remove(key)
            if (!isCurrentLoad(generation) || currentHistory?.uniqueKey != key) return@launch
            if (selection != coverSelectionGeneration) return@launch
            AppleMotionCoverStore.delete(context, key)
            _motionCoverUrl.value = null
            _hasMatchedCover.value = true
            updateCoverPath(path)
            _coverEvents.tryEmit(context.getString(R.string.player_cover_match_applied))
        }
    }

    /**
     * 写回文件：把当前匹配封面写入音频同目录的 `cover.jpg`。
     *
     * - 远程/扩展存储通过 [Storage.saveFile] 写入同目录 `cover.jpg`；
     * - 本地直链若为真实文件路径则直接写入其父目录；
     * - 这是目录级封面，会影响同目录下没有独立封面的音频（与既有目录封面机制一致）。
     */
    fun writeMatchedCoverToDirectory() {
        val history = currentHistory ?: return
        val key = history.uniqueKey
        val sid = history.storageId
        val storagePath = history.storagePath
        val localUrl = history.url
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                val coverPath = OnlineCoverStore.path(context, key) ?: return@withContext false
                val bytes = runCatching { java.io.File(coverPath).readBytes() }.getOrNull()
                    ?.takeIf { it.isNotEmpty() } ?: return@withContext false
                if (sid != null && !storagePath.isNullOrBlank()) {
                    val library = mediaLibraryDao.getById(sid) ?: return@withContext false
                    val storage = storageFactory.createOrNull(library) ?: return@withContext false
                    try {
                        val dir = storagePath.substringBeforeLast('/', missingDelimiterValue = "")
                        val target = if (dir.isEmpty()) "cover.jpg" else "$dir/cover.jpg"
                        if (storage.saveFile(target, bytes)) return@withContext true
                        // LocalStorage 不支持 saveFile 时尝试直写真实路径
                        val real = history.url.takeIf { it.startsWith("/") }?.let { java.io.File(it).parentFile }
                        if (real != null) {
                            val out = java.io.File(real, "cover.jpg")
                            runCatching { out.writeBytes(bytes) }.isSuccess
                        } else {
                            false
                        }
                    } finally {
                        withContext(NonCancellable) { closeStorageQuietly(storage) }
                    }
                } else {
                    // 本地直链/下载缓存
                    val parent = when {
                        localUrl.startsWith("file://") -> java.io.File(localUrl.removePrefix("file://")).parentFile
                        localUrl.startsWith("/") -> java.io.File(localUrl).parentFile
                        else -> null
                    } ?: return@withContext false
                    runCatching { java.io.File(parent, "cover.jpg").writeBytes(bytes) }.isSuccess
                }
            }
            _coverEvents.tryEmit(
                context.getString(
                    if (ok) R.string.player_cover_write_back_done else R.string.player_cover_write_back_failed,
                ),
            )
        }
    }

    /** 关闭存储连接：忽略关闭异常，避免覆盖封面写入结果（需在 NonCancellable 中调用）。 */
    private suspend fun closeStorageQuietly(storage: Storage) {
        try {
            storage.close()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // 忽略关闭异常
        }
    }

    /**
     * 恢复默认封面：清除匹配封面（手动/自动/歌词附带），回落内嵌/目录封面；
     * 同时记录抑制标记，避免自动匹配立刻重新拉回在线封面。
     */
    fun clearMatchedCover() {
        coverSelectionGeneration++
        autoMotionCoverJob?.cancel()
        appleMotionCoverJob?.cancel()
        motionArtworkRetryJob?.cancel()
        val history = currentHistory ?: return
        val key = history.uniqueKey
        val generation = lyricLoadGeneration
        val sid = history.storageId
        val storagePath = history.storagePath
        scope.launch {
            withContext(Dispatchers.IO) {
                OnlineCoverStore.delete(context, key)
                OnlineCoverStore.markDismissed(context, key)
                AppleMotionCoverStore.delete(context, key)
                if (sid != null && !storagePath.isNullOrBlank()) {
                    thumbnailManager.clearMatchedAudioCover(sid, storagePath)
                }
            }
            if (!isCurrentLoad(generation) || currentHistory?.uniqueKey != key) return@launch
            _motionCoverUrl.value = null
            _hasMatchedCover.value = false
            refreshAudioCover(history)
            _coverEvents.tryEmit(context.getString(R.string.player_cover_restored))
        }
    }

    /**
     * 本地直链音频：把选用的在线歌词写为同目录同名 `.lrc` 侧车（仅在目标不存在时写入）。
     *
     * 远程存储（SMB / WebDAV，storageId != null）与目标已存在 `.lrc` 时不写，避免覆盖用户已有歌词。
     */
    private fun writeLocalLyricSidecar(history: HistoryDescriptor, lyrics: String) {
        if (history.storageId != null) return
        val audioPath = history.storagePath?.takeIf { it.isNotBlank() } ?: return
        runCatching {
            val dot = audioPath.lastIndexOf('.')
            val slash = audioPath.lastIndexOf('/')
            if (dot <= slash + 1) return
            val sidecar = File(audioPath.substring(0, dot) + ".lrc")
            if (sidecar.exists()) return
            sidecar.parentFile?.let { if (!it.exists()) it.mkdirs() }
            sidecar.writeText(lyrics)
        }
    }

    /**
     * 移除当前曲目的在线歌词缓存并回落到本地来源（无本地歌词则回到「内嵌」/空白）。
     */
    fun removeOnlineLyric() {
        val history = currentHistory ?: return
        val uniqueKey = history.uniqueKey
        val generation = lyricLoadGeneration
        scope.launch {
            withContext(Dispatchers.IO) { OnlineLyricStore.delete(context, uniqueKey) }
            if (!isCurrentLoad(generation) || currentHistory?.uniqueKey != uniqueKey) return@launch
            val hadOnline = _lyricBundle.value.online != null
            _lyricBundle.value = _lyricBundle.value.copy(online = null)
            if (_selectedLyricSource.value == LyricSource.ONLINE) {
                _selectedLyricSource.value = null
            }
            refreshAvailableSources()
            if (hadOnline) {
                _lyricEvents.tryEmit(context.getString(R.string.player_lyric_online_removed))
            }
        }
    }

    /** 手动切到内嵌歌词时的按需读取（读不到则提示并保持原来源）。 */
    private fun loadEmbeddedLyricsAndSelect() {
        if (embeddedLoadJob?.isActive == true) return
        val filePath = currentHistory?.storagePath ?: return
        val storageId = currentHistory?.storageId
        val generation = lyricLoadGeneration
        embeddedLoadJob = scope.launch(Dispatchers.IO) {
            val embedded = readEmbeddedLyrics(filePath, storageId)
            if (!isCurrentLoad(generation)) return@launch
            embeddedProbed = true
            if (embedded != null) {
                _lyricBundle.value = _lyricBundle.value.copy(embedded = embedded)
                refreshAvailableSources()
                _selectedLyricSource.value = LyricSource.EMBEDDED
                applyLyricSelection()
                persistOnlineSelection(false)
            } else {
                refreshAvailableSources()
                _lyricEvents.tryEmit(context.getString(R.string.player_lyric_embedded_not_found))
            }
        }
    }

    /** 读取指定音频文件的内嵌歌词（本地/远程各自路径）。 */
    private suspend fun readEmbeddedLyrics(filePath: String, storageId: Int?): String? {
        if (storageId == null) return readLocalEmbeddedLyrics(filePath)
        val library = mediaLibraryDao.getById(storageId) ?: return null
        val storage = storageFactory.createOrNull(library) ?: return null
        return try {
            readRemoteEmbeddedLyrics(storage, filePath)
        } finally {
            withContext(NonCancellable) { storage.close() }
        }
    }

    /**
     * 读取远程存储上的同目录歌词边车。
     *
     * 先判断存在再打开：SMB 下 jcifs 只读打开不存在的路径会带 O_CREAT，
     * 在服务器上生成 0 字节幽灵文件（SmbRandomAccessFile 的 "r" 模式）。
     */
    private suspend fun readRemoteLyrics(storage: Storage, path: String): String? {
        if (!storage.fileExists(path)) return null
        val file = MediaSourceBuilder.createVirtualFile(path, path.substringAfterLast('/'))
        return storage.openInputStream(file)?.use { input ->
            input.bufferedReader().readText().takeIf { it.isNotBlank() }
        }
    }

    /** 读取本地同目录歌词边车；不存在或内容为空时返回 null。 */
    private fun readLocalLyrics(path: String): String? {
        val file = File(path)
        return if (file.exists()) file.readText().takeIf { it.isNotBlank() } else null
    }

    /**
     * 读取远程音频文件的内嵌歌词：先读一份头部；标签区被截断时按所需长度追读一次。
     * AIFF / DSF / DFF 的 ID3 标签不在文件开头，走容器标签定位读取。
     */
    private suspend fun readRemoteEmbeddedLyrics(storage: Storage, audioPath: String): String? {
        val file = MediaSourceBuilder.createVirtualFile(audioPath, audioPath.substringAfterLast('/'))
        var head = storage.readFileBytes(file, EmbeddedLyricsReader.DEFAULT_HEAD_BYTES)
        if (head != null) {
            EmbeddedLyricsReader.parse(head)?.let { return it }
            val required = EmbeddedLyricsReader.requiredHeadBytes(head)
            if (required != null) {
                head = storage.readFileBytes(file, required)
                if (head != null) EmbeddedLyricsReader.parse(head)?.let { return it }
            }
        }
        return ContainerTagReader.readStorageTag(storage, file)?.let { EmbeddedId3.parseUslt(it) }
    }

    /**
     * 读取本地音频文件的内嵌歌词：先读一份头部；标签区被截断时按所需长度追读一次。
     * AIFF / DSF / DFF 的 ID3 标签不在文件开头，走容器标签定位读取。
     */
    private suspend fun readLocalEmbeddedLyrics(audioPath: String): String? {
        val file = File(audioPath)
        if (!file.exists()) return null
        var head = file.readHead(EmbeddedLyricsReader.DEFAULT_HEAD_BYTES)
        if (head != null) {
            EmbeddedLyricsReader.parse(head)?.let { return it }
            val required = EmbeddedLyricsReader.requiredHeadBytes(head)
            if (required != null) {
                head = file.readHead(required)
                if (head != null) EmbeddedLyricsReader.parse(head)?.let { return it }
            }
        }
        val tag = ContainerTagReader.readLocalTag(file) ?: return null
        return EmbeddedId3.parseUslt(tag)
    }

    /** 读取文件开头的至多 [maxBytes] 字节；读取失败返回 null。 */
    private fun File.readHead(maxBytes: Int): ByteArray? = try {
        inputStream().use { input ->
            val out = ByteArrayOutputStream(minOf(maxBytes, 64 * 1024))
            val buffer = ByteArray(8 * 1024)
            var total = 0
            while (total < maxBytes) {
                val read = input.read(buffer, 0, minOf(buffer.size, maxBytes - total))
                if (read == -1) break
                out.write(buffer, 0, read)
                total += read
            }
            out.toByteArray()
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private var _currentSource: NxMediaSource? = null
    val currentSource: NxMediaSource? get() = _currentSource

    /** 当前是否为本地文件（已下载/缓存直链）来源，UI 据此隐藏下载按钮。 */
    private val _isLocalSource = MutableStateFlow(false)
    val isLocalSource: StateFlow<Boolean> = _isLocalSource.asStateFlow()
    private var _currentPositionMs: Long = 0L

    /**
     * 待生效的 seek 目标位置（ms）。seekTo 为异步操作，ExoPlayer 执行完成前
     * [currentPosition] 仍是旧值，轮询协程若在此期间覆盖 [_positionMs] 会导致
     * 进度条"先回旧位置再跳到位"的闪跳。此标记用于告知轮询协程暂停同步。
     */
    private var _pendingSeekMs: Long? = null

    /** seekTo 调用时刻（elapsedRealtime），轮询协程据此等待 seek 生效静默期。 */
    private var _pendingSeekSetAt: Long = 0L

    /** 网络类播放错误自动重试次数（成功播放后清零）。 */
    private var autoRetryCount = 0

    private var lastCoverBitmap: Bitmap? = null

    /** 封面提取协程 Job，切歌时取消旧的避免旧封面覆盖新封面。 */
    private var audioCoverJob: Job? = null

    /** 播放错误时通知外部。外部监听者（PlayerViewModel）收到后通过 messageEvent 展示给用户。 */
    var onPlaybackError: ((String) -> Unit)? = null

    /**
     * 切歌成功（[switchToIndex] 完成）时通知外部，参数为新曲目的历史描述符。
     * 外部监听者（PlayerViewModel）据此刷新封面 / LRC 等 UI 状态。
     */
    var onTrackChanged: ((HistoryDescriptor) -> Unit)? = null

    /** 当前播放曲目的历史描述符，Manager 自维护（切歌时更新，供进度保存使用）。 */
    @Volatile
    var currentHistory: HistoryDescriptor? = null

    /** 串行化切歌全流程，避免快速连续切歌时进度保存与状态覆盖竞争。 */
    private val switchMutex = Mutex()

    /** 当前播放错误信息，null 表示无错误。UI 层据此显示错误状态。 */
    private val _playbackError = MutableStateFlow<String?>(null)
    val playbackError: StateFlow<String?> = _playbackError.asStateFlow()

    /**
     * 软件音频效果链快照（10 段均衡器 / 前级 / 声道平衡 / 单声道）。
     *
     * 由 [audioEffectConfigProvider] 在设置变更时重新采样，写入此 @Volatile 字段；
     * 内核输出链在每个缓冲写入前读取该快照，下一块音频即生效，无需重建 AudioOutput。
     */
    @Volatile
    private var audioEffectConfig: AudioEffectConfig = audioEffectConfigProvider.current()

    /** 从设置层重新采样音频效果配置（设置页开关 / 滑块变更后调用）。 */
    fun applyEqualizerSettings() {
        audioEffectConfig = audioEffectConfigProvider.current()
    }

    /** 实时应用音频效果参数（滑块拖动 / 预设点击路径）。 */
    fun applyEqualizerLive() {
        audioEffectConfig = audioEffectConfigProvider.current()
    }

    /** 设置页切换「USB 独占 / bit-perfect」后应用到播放链路。 */
    fun applyUsbBitPerfectSettings() {
        val enabled = PlayerSettings.usbBitPerfectEnabled
        usbBitPerfectBypassEffects = enabled
        usbBitPerfectController.setEnabled(enabled)
        // 旁路状态会直接影响效果链，立刻刷新一次配置
        audioEffectConfig = audioEffectConfigProvider.current()
    }

    private val playerListener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            when (playbackState) {
                Player.STATE_READY -> {
                    val player = exoPlayer ?: return
                    val dur = player.duration
                    if (dur > 0 && dur != C.TIME_UNSET) {
                        _durationMs.value = dur
                    }
                    updateUsbSourceFormat(player)
                }
                Player.STATE_ENDED -> {
                    // 曲目播放完毕先保存最终进度（_currentPositionMs 为最后一次轮询的实际位置，
                    // 约等于时长；极短曲目可能未及轮询，退化为用时长作为最终位置），再清零 UI 位置，
                    // 最后按播放模式切换下一首。原实现靠外部回调保存进度，UI 层销毁后进度会丢失。
                    val endedDuration = _durationMs.value
                    val endedPosition = _currentPositionMs.takeIf { it > 0 } ?: endedDuration
                    _positionMs.value = 0L
                    _isPlaying.value = false
                    if (endedPosition > 0) {
                        saveFinalProgress(endedPosition, endedDuration)
                    }
                    scope.launch {
                        // 播放完毕按播放模式处理
                        if (_currentIndex.value >= 0 && _playlist.value.isNotEmpty()) {
                            when (PlayMode.entries[_playModeIndex.value]) {
                                PlayMode.Single -> {
                                    seekTo(0L)
                                    exoPlayer?.playWhenReady = true
                                }
                                PlayMode.Shuffle, PlayMode.Loop -> playNext()
                            }
                        }
                    }
                }
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _isPlaying.value = isPlaying
            // 播放/暂停立即联动桌面小组件与锁屏歌词通知（暂停时同步收起锁屏歌词）
            refreshLyricWidget(_positionMs.value)
            // 成功恢复播放：重置自动重试计数，供下次网络故障再次使用
            if (isPlaying) {
                autoRetryCount = 0
                if (exoPlayer?.playbackState == Player.STATE_READY) {
                    usbBitPerfectController.refresh()
                }
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            mediaItem?.mediaMetadata?.let { meta ->
                meta.title?.toString()?.takeIf { it.isNotEmpty() }?.let {
                    _currentTitle.value = it
                }
                meta.artist?.toString()?.takeIf { it.isNotEmpty() }?.let {
                    _currentArtist.value = it
                }
            }
        }

        override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
            _isPlaying.value = false
            // 尝试解析 HTTP 错误码
            val httpCode = extractHttpStatusCode(error)
            val msg = if (httpCode != null) {
                when (httpCode) {
                    401 -> context.getString(R.string.player_play_failed_401)
                    403 -> context.getString(R.string.player_play_failed_403)
                    404 -> context.getString(R.string.player_play_failed_404)
                    in 500..599 -> context.getString(R.string.player_play_failed_server, httpCode)
                    else -> context.getString(R.string.player_play_failed_http, httpCode)
                }
            } else {
                val causeMsg = error.message ?: error::class.simpleName ?: context.getString(R.string.player_unknown_error)
                when (error.cause) {
                    is java.io.FileNotFoundException -> context.getString(R.string.player_play_failed_file_not_found)
                    is java.io.IOException -> context.getString(R.string.player_play_failed_network, causeMsg)
                    else -> context.getString(R.string.player_play_failed_generic, causeMsg)
                }
            }
            _playbackError.value = msg
            onPlaybackError?.invoke(msg)

            // 自动重试：仅对网络/IO 类可恢复错误（SMB/WebDAV 临时断网、连接超时等），
            // 有限次数 + 指数退避（1s/2s/4s），确定性错误（401/403/404/5xx）不重试。
            if (shouldAutoRetry(error)) {
                if (autoRetryCount < MAX_AUTO_RETRY) {
                    autoRetryCount++
                    val backoffMs = AUTO_RETRY_BASE_MS shl (autoRetryCount - 1)
                    android.util.Log.w(TAG, "播放失败，${autoRetryCount}/$MAX_AUTO_RETRY 次自动重试，${backoffMs}ms 后重试")
                    scope.launch {
                        delay(backoffMs)
                        retry()
                    }
                } else {
                    // 达到上限：本次会话不再自动重试，等待用户手动操作（重试按钮/切歌）
                    autoRetryCount = 0
                }
            }
        }
    }

    /** 判断播放错误是否值得自动重试（网络/IO 类可恢复错误，排除 HTTP 确定性错误）。 */
    private fun shouldAutoRetry(error: androidx.media3.common.PlaybackException): Boolean {
        // 有明确 HTTP 响应码（401/403/404/5xx 等）属确定性错误，重试无意义
        if (extractHttpStatusCode(error) != null) return false
        // 通过 errorCode 精确识别网络/超时类错误，避免对解码/格式错误盲目重试
        return when (error.errorCode) {
            androidx.media3.common.PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            androidx.media3.common.PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
            androidx.media3.common.PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
            androidx.media3.common.PlaybackException.ERROR_CODE_TIMEOUT -> true
            else -> false
        }
    }

    private fun ensurePlayer(): ExoPlayer {
        exoPlayer?.let { return it }
        val player = ExoPlayer.Builder(context)
            .setAudioAttributes(AudioAttributes.DEFAULT, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setAudioOutputProvider(
                SoftwareAudioEffectsProvider(
                    delegate = AudioTrackAudioOutputProvider.Builder(context).build(),
                    config = {
                        if (usbBitPerfectBypassEffects) AudioEffectConfig.DEFAULT else audioEffectConfig
                    },
                    rhythmEnabled = { PlayerSettings.appleAuroraRhythmEnabled },
                ),
            )
            .build()
        // 与视频侧对齐：变速播放时默认保持音调不变
        val restoredSpeed = PlayerSettings.audioSpeedIndex.let { idx ->
            AudioPlaybackSpeedValues.getOrNull(idx) ?: 1f
        }
        player.setPlaybackParameters(
            PlaybackParameters(
                restoredSpeed,
                if (PlayerSettings.pitchPreservationEnabled) 1.0f else restoredSpeed,
            ),
        )
        _playbackSpeed.value = restoredSpeed
        player.addListener(playerListener)
        exoPlayer = player

        scope.launch {
            // 周期保存调度：首次 5s 保存快照，之后每 30s 一次。
            // 该逻辑挂在 Manager 的常驻协程上，不依赖 UI 层（PlayerViewModel）存活，
            // MusicBar 场景 / 进程被杀前也能定期落盘当前曲目进度。
            var playedSeconds = 0
            var nextSaveAt = PROGRESS_FIRST_SAVE_DELAY_S
            while (isActive) {
                val p = exoPlayer ?: break
                // 空闲（未播放且无待处理 seek）时挂起，等真正开始播放再恢复：
                // 避免暂停/停止后仍以 1Hz 常驻唤醒，拖住系统进入深度休眠、造成后台耗电。
                if (!p.isPlaying && _pendingSeekMs == null) {
                    _isPlaying.first { it }
                    continue
                }
                val current = p.currentPosition.coerceAtLeast(0)
                val pending = _pendingSeekMs
                if (pending != null) {
                    // seek 生效静默期（250ms）：期间不覆盖 UI 位置，等待 seek 实际生效。
                    // 否则 seek 朝后（目标 < 当前）时旧位置仍 >= 目标，pending 会被过早
                    // 清除并用旧值覆盖 UI，造成"先回旧位置再跳到位"的闪跳。
                    val seekAge = SystemClock.elapsedRealtime() - _pendingSeekSetAt
                    if (seekAge >= SEEK_SETTLE_MS && current >= pending) {
                        _pendingSeekMs = null
                        _positionMs.value = current
                    }
                } else if (p.isPlaying) {
                    _positionMs.value = current
                }
                _currentPositionMs = current
                refreshLyricWidget(current)

                // 周期保存：仅播放中保存（避免 STATE_ENDED 后 position=0 覆盖进度）
                playedSeconds++
                if (playedSeconds >= nextSaveAt) {
                    nextSaveAt = playedSeconds + PROGRESS_SAVE_INTERVAL_S
                    if (p.isPlaying) {
                        try {
                            saveCurrentProgress()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            android.util.Log.w(TAG, "周期性保存进度失败: ${e.message}", e)
                        }
                    }
                }
                delay(1000)
            }
        }
        return player
    }

    /** 读取播放器解析出的音频格式，更新 USB bit-perfect 源格式比对信息。 */
    private fun updateUsbSourceFormat(player: ExoPlayer) {
        val format = runCatching { player.audioFormat }.getOrNull()
        val bitDepth = when (format?.pcmEncoding) {
            C.ENCODING_PCM_8BIT -> 8
            C.ENCODING_PCM_16BIT -> 16
            C.ENCODING_PCM_24BIT -> 24
            C.ENCODING_PCM_32BIT -> 32
            C.ENCODING_PCM_FLOAT -> 32
            else -> null
        }
        val source = UsbSourceFormat.forFile(
            fileName = currentUsbFileName,
            sampleRateHz = format?.sampleRate?.takeIf { it > 0 },
            bitDepth = bitDepth,
            channels = format?.channelCount?.takeIf { it > 0 },
        )
        usbBitPerfectController.updateSourceFormat(source)
    }

    fun getPlayer(): ExoPlayer? = exoPlayer

    fun play(
        source: NxMediaSource,
        title: String,
        coverPath: String?,
        artist: String = "",
        startPositionMs: Long = 0L,
        playlist: List<PlaylistItem> = emptyList(),
        startIndex: Int = -1,
        history: HistoryDescriptor? = null,
        clipStartMs: Long = 0L,
        clipEndMs: Long? = null,
    ) {
        val player = ensurePlayer()

        _currentTitle.value = title
        _currentArtist.value = artist
        _audioCoverPath.value = coverPath.asValidCoverPath()
        // 在 IO 线程预解码封面 Bitmap 并缓存，避免通知刷新时在主线程重复解码
        decodeCoverAsync(_audioCoverPath.value)
        _positionMs.value = startPositionMs
        _durationMs.value = 0L
        _playlist.value = playlist
        _currentIndex.value = startIndex
        refreshUpcomingIndices()
        // 同步当前曲目的历史描述符（切歌/首播均在此更新，供进度保存使用）
        currentHistory = history
        // 先落 _currentSource：loadLocalAudioCover() 在 refreshAudioCover 内同步读取它，
        // 若此时仍是上一曲/首播的 null，本地封面提取会直接 return（本地音频无封面 bug）
        _currentSource = source
        // 异步提取新曲目封面（缓存命中立即替换，未命中则 Storage/API 提取；
        // 提取期间保留上一曲封面，避免切歌瞬间闪烁空白）
        if (history != null) {
            refreshAudioCover(history)
            // 异步加载同目录/远程歌词（与封面一致，不依赖 UI 层存活）
            loadLrcForCurrentSong()
        }
        // 清除上次的播放错误，让 UI 恢复正常显示
        _playbackError.value = null
        // 切歌时清除残留的 seek 标记，避免影响新曲目的进度显示
        _pendingSeekMs = null

        val metadata = MediaMetadata.Builder()
            .setTitle(title)
            .setArtist(artist.ifEmpty { null })
            .build()

        val mediaItem = MediaItem.Builder()
            .setMediaId(source.mediaId.ifEmpty { source.uri.toString() })
            .setUri(source.uri)
            .setMediaMetadata(metadata)
            .build()

        val customAudioExtractors = LosslessAudioExtractorsFactory()
        val rawMediaSource = when (source) {
            is NxMediaSource.Http -> {
                val dataSourceFactory = DefaultHttpDataSource.Factory()
                    .setAllowCrossProtocolRedirects(true)
                    .setKeepPostFor302Redirects(false)
                source.headers.forEach { (key, value) ->
                    dataSourceFactory.setDefaultRequestProperties(mapOf(key to value))
                }
                ProgressiveMediaSource.Factory(dataSourceFactory, customAudioExtractors)
                    .createMediaSource(mediaItem)
            }
            is NxMediaSource.Local -> {
                val dataSourceFactory = DefaultDataSource.Factory(context)
                ProgressiveMediaSource.Factory(dataSourceFactory, customAudioExtractors)
                    .createMediaSource(mediaItem)
            }
            is NxMediaSource.DataSource -> {
                ProgressiveMediaSource.Factory(source.factory, customAudioExtractors)
                    .createMediaSource(mediaItem)
            }
        }
        // CUE 分轨：按 INDEX 01 查找到下一轨的区间裁剪播放
        val safeClipStart = clipStartMs.coerceAtLeast(0L)
        val safeClipEnd = clipEndMs?.takeIf { it > safeClipStart }
        val mediaSource = if (safeClipStart > 0L || safeClipEnd != null) {
            ClippingMediaSource.Builder(rawMediaSource)
                .setStartPositionUs(safeClipStart * 1000L)
                .apply {
                    if (safeClipEnd != null) setEndPositionUs(safeClipEnd * 1000L)
                }
                .build()
        } else {
            rawMediaSource
        }

        _isLocalSource.value = source is NxMediaSource.Local

        val fileName = title.takeIf { it.contains('.') } ?: source.uri.lastPathSegment ?: title
        currentUsbFileName = fileName
        closeStorageAsync()
        currentStorage = (source as? NxMediaSource.DataSource)?.storage

        player.stop()
        player.setMediaSource(mediaSource, startPositionMs.coerceAtLeast(0))
        player.prepare()
        player.play()
        // 切歌过渡混音：新曲音量从 0 淡入（关闭开关则直接满音量）
        startFadeInOnPlay()

        usbBitPerfectController.updateSourceFormat(UsbSourceFormat.forFile(fileName))
        usbBitPerfectController.refresh()
        startService()
    }

    /**
     * 更新播放列表与当前索引（不重启播放器）。
     *
     * BUG-H2 修复：首页英雄卡/播放历史恢复经 PlayStarter 异步构造同目录列表，
     * 可能晚于 [play] 调用（SMB/WebDAV listFiles 耗时 1-3 秒）。列表就绪后调用
     * 本方法同步，使「下一首/上一首」与播放列表面板立即可用。
     */
    fun updatePlaylist(items: List<PlaylistItem>, startIndex: Int) {
        if (items.isEmpty() || startIndex !in items.indices) return
        _playlist.value = items
        _currentIndex.value = startIndex
        refreshUpcomingIndices()
    }

    fun togglePlayPause() {
        val player = exoPlayer ?: return
        if (player.isPlaying) {
            player.pause()
        } else {
            player.play()
            usbBitPerfectController.refresh()
        }
    }

    /** 音量淡入/淡出任务（切歌过渡混音用）；切歌频繁时旧任务必须作废。 */
    @Volatile
    private var volumeFadeJob: Job? = null

    private fun smoothFade(t: Float): Float = t * t * (3f - 2f * t)

    /**
     * 切歌前淡出当前曲目（[PlayerSettings.audioCrossfadeEnabled] 开启时）。
     *
     * 串行步骤用可取消的 `delay`；若淡出过程中播放被暂停则提前停止。
     */
    private suspend fun fadeOutForTrackSwitch(player: ExoPlayer) {
        volumeFadeJob?.cancel()
        if (!PlayerSettings.audioCrossfadeEnabled) {
            player.volume = 1f
            return
        }
        if (!player.isPlaying) return
        val startVolume = player.volume.coerceIn(0f, 1f)
        if (startVolume <= 0.01f) return
        val steps = 8
        val stepMs = CROSSFADE_FADE_OUT_MS / steps
        for (step in 1..steps) {
            if (!player.isPlaying) break
            val t = step / steps.toFloat()
            player.volume = startVolume * (1f - smoothFade(t))
            delay(stepMs)
        }
        player.volume = 0f
    }

    /** 新曲起播时从 0 淡入到满音量；关闭开关则立即满音量。 */
    private fun startFadeInOnPlay() {
        val player = exoPlayer ?: return
        volumeFadeJob?.cancel()
        if (!PlayerSettings.audioCrossfadeEnabled) {
            player.volume = 1f
            return
        }
        player.volume = 0f
        volumeFadeJob = scope.launch {
            val steps = 12
            val stepMs = CROSSFADE_FADE_IN_MS / steps
            for (step in 1..steps) {
                if (exoPlayer !== player) return@launch
                val t = step / steps.toFloat()
                player.volume = smoothFade(t)
                delay(stepMs)
            }
            if (exoPlayer === player) player.volume = 1f
        }
    }

    fun seekTo(positionMs: Long) {
        val player = exoPlayer ?: return
        val target = positionMs.coerceAtLeast(0)
        // 先标记 pending 并立即更新 UI 位置，避免轮询协程用旧的 currentPosition 覆盖导致闪跳
        _pendingSeekMs = target
        _pendingSeekSetAt = SystemClock.elapsedRealtime()
        _positionMs.value = target
        player.seekTo(target)
    }

    /**
     * 计算下一首索引。依据播放模式：
     * - 顺序循环：末位回到 0
     * - 随机：随机挑选，避免与当前相同（列表 > 1 时）
     * - 单曲循环：返回当前索引（保持重播）
     */
    fun nextIndex(current: Int): Int {
        val size = _playlist.value.size
        if (size == 0) return -1
        return when (PlayMode.entries[_playModeIndex.value]) {
            PlayMode.Loop -> if (current >= size - 1) 0 else current + 1
            PlayMode.Single -> current.coerceIn(0, size - 1)
            PlayMode.Shuffle -> {
                if (size <= 1) current.coerceIn(0, size - 1)
                else {
                    var next = kotlin.random.Random.nextInt(size)
                    while (next == current) {
                        next = kotlin.random.Random.nextInt(size)
                    }
                    next
                }
            }
        }
    }

    /** 计算上一首索引（仅顺序模式支持，随机/单曲循环同样向前回退一位）。 */
    fun previousIndex(current: Int): Int {
        val size = _playlist.value.size
        if (size == 0) return -1
        return if (current <= 0) size - 1 else current - 1
    }

    /**
     * 依据当前下标 / 列表 / 播放模式，刷新「上/下一首」的预定下标。
     *
     * 任何会改变"下一首是谁"的时机（切歌、列表更新、切播放模式、清空）都要调用，
     * 保证 [upcomingNextIndex] / [upcomingPreviousIndex] 始终对应当前曲目。
     */
    private fun refreshUpcomingIndices() {
        val current = _currentIndex.value
        if (current < 0) {
            _upcomingPreviousIndex.value = -1
            _upcomingNextIndex.value = -1
        } else {
            _upcomingPreviousIndex.value = previousIndex(current)
            _upcomingNextIndex.value = nextIndex(current)
        }
    }

    /**
     * 切换到指定索引的曲目（音频全流程：保存旧进度 → 查库 → 重建 Storage → 建 Source →
     * 查续播位置 → 播放 → 记录历史 → 通知 UI 刷新封面/LRC）。
     *
     * 该能力下沉自 PlayerViewModel（原 playAtIndex 音频分支），使切歌不再依赖 UI 层存活，
     * MusicBar / 通知栏 / 全屏页统一走此处。失败返回 false 且不中断当前播放。
     */
    suspend fun switchToIndex(index: Int): Boolean {
        val list = _playlist.value
        if (index !in list.indices) return false
        val item = list[index]
        return switchMutex.withLock {
            try {
                // 切歌前先保存当前曲目进度（position=0 时内部跳过，避免覆盖）
                saveCurrentProgress()

                val library = withContext(Dispatchers.IO) { mediaLibraryDao.getById(item.libraryId) }
                    ?: return@withLock false
                val storage = withContext(Dispatchers.IO) { storageFactory.create(library) }
                    ?: return@withLock false
                val file = MediaSourceBuilder.createVirtualFile(item.filePath, item.fileName, item.fileSize)
                val uniqueKey = item.uniqueKeyOverride ?: "${library.id}:${item.filePath}"
                // W-N7：以 uniqueKey 作为 mediaId，与应用层唯一键一致，便于 MediaSession 集成
                val source = MediaSourceBuilder.buildMediaSource(storage, file, mediaId = uniqueKey)
                val startPositionMs = withContext(Dispatchers.IO) {
                    playHistoryDao.getPlayHistory(uniqueKey, library.id)
                        ?.resumeStartPositionMs(
                            isAudio = true,
                            rememberAudioProgress = PlayerSettings.rememberAudioProgress,
                            audioMinDurationMs = PlayerSettings.audioProgressMinDurationMs,
                        ) ?: 0L
                }
                val displayTitle = item.titleForDisplay
                val displayArtist = item.displayArtist?.takeIf { it.isNotBlank() } ?: displayTitle

                val newHistory = HistoryDescriptor(
                    uniqueKey = uniqueKey,
                    url = item.filePath,
                    mediaTypeValue = item.mediaTypeValue,
                    storageId = library.id,
                    storagePath = item.filePath,
                    fileSize = item.fileSize,
                    playlistId = currentHistory?.playlistId,
                )
                // 旧曲先淡出，再由 play() 让新曲淡入，听感上是一段连续的过渡
                exoPlayer?.let { player -> fadeOutForTrackSwitch(player) }
                play(
                    source = source,
                    title = displayTitle,
                    coverPath = _audioCoverPath.value,
                    artist = displayArtist,
                    startPositionMs = startPositionMs,
                    playlist = _playlist.value,
                    startIndex = index,
                    history = newHistory,
                    clipStartMs = item.clipStartMs,
                    clipEndMs = item.clipEndMs,
                )
                recordPlayStart(newHistory, displayTitle, startPositionMs)
                onTrackChanged?.invoke(newHistory)
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                exoPlayer?.volume = 1f
                android.util.Log.w(TAG, "switchToIndex($index) failed", e)
                onPlaybackError?.invoke(context.getString(R.string.player_switch_failed, e.message ?: e::class.simpleName))
                false
            }
        }
    }

    /** 播放下一首（按当前播放模式计算索引，内部直接切歌，不依赖外部回调）。 */
    fun playNext() {
        if (_playlist.value.isEmpty()) return
        scope.launch {
            // 用**切歌时就定下**的「下一首」（随机模式下这样 UI 预览与实际播放才一致）；
            // 预定值不可用时（如列表刚变）回退为按最新下标现算。
            // 用掉之后立刻为新的当前曲目重新预算，因此连点三次仍会依次前进
            // （协程在 Mutex 串行执行，第二次读到的是第一次算好的下一首）。
            val planned = _upcomingNextIndex.value
            val index = if (planned in _playlist.value.indices) {
                planned
            } else {
                nextIndex(_currentIndex.value)
            }
            if (index >= 0) {
                _upcomingPreviousIndex.value = previousIndex(index)
                _upcomingNextIndex.value = nextIndex(index)
                switchToIndex(index)
            }
        }
    }

    /** 播放上一首（向前回退一位，内部直接切歌，不依赖外部回调）。 */
    fun playPrevious() {
        if (_playlist.value.isEmpty()) return
        scope.launch {
            // 与 playNext 一致：优先用预定值，避免连点回退时跳位
            val planned = _upcomingPreviousIndex.value
            val index = if (planned in _playlist.value.indices) {
                planned
            } else {
                previousIndex(_currentIndex.value)
            }
            if (index >= 0) {
                _upcomingPreviousIndex.value = previousIndex(index)
                _upcomingNextIndex.value = nextIndex(index)
                switchToIndex(index)
            }
        }
    }

    /** 是否有活跃的音频会话（列表非空且当前曲目有效）。 */
    fun hasActiveAudio(): Boolean = _currentTitle.value.isNotEmpty() && _playlist.value.isNotEmpty()

    /**
     * 「用其他应用打开」：把当前本地音频经系统选择器交给外部应用，返回是否成功。
     * 远程源（HTTP / SMB 无本地 Uri）不支持时返回 false。
     */
    fun requestOpenWithExternalApp(): Boolean {
        val uri = (_currentSource as? NxMediaSource.Local)?.uri ?: return false
        return ExternalMediaShare.launchOpenWith(
            context,
            uri,
            ExternalMediaShare.mimeTypeOf(_currentTitle.value),
        )
    }

    /** 「分享」：把当前本地音频经系统分享面板发送，返回是否成功。 */
    fun requestShareExternal(): Boolean {
        val uri = (_currentSource as? NxMediaSource.Local)?.uri ?: return false
        return ExternalMediaShare.launchShare(
            context,
            uri,
            ExternalMediaShare.mimeTypeOf(_currentTitle.value),
        )
    }

    /** 是否还存在下一首（通知栏「下一曲」按钮可用性）。 */
    fun hasNextInPlaylist(): Boolean {
        val size = _playlist.value.size
        if (size == 0) return false
        return when (PlayMode.entries[_playModeIndex.value]) {
            PlayMode.Single -> true
            PlayMode.Loop, PlayMode.Shuffle -> size > 1
        }
    }

    /** 是否还存在上一首（通知栏「上一曲」按钮可用性）。 */
    fun hasPreviousInPlaylist(): Boolean = _playlist.value.size > 1

    /** 同步保存当前播放进度（切歌前 / UI 退出时调用）。position=0 时跳过，避免覆盖已有进度。 */
    suspend fun saveCurrentProgress() {
        val history = currentHistory ?: return
        val storageId = history.storageId ?: return
        val position = _positionMs.value
        if (position <= 0) return
        saveProgressInternal(history, storageId, position, _durationMs.value)
    }

    /** 曲目播放结束（STATE_ENDED）时保存最终进度。 */
    private fun saveFinalProgress(positionMs: Long, durationMs: Long) {
        val history = currentHistory ?: return
        val storageId = history.storageId ?: return
        if (positionMs <= 0) return
        scope.launch {
            saveProgressInternal(history, storageId, positionMs, durationMs)
        }
    }

    /**
     * 进度落盘内部实现（upsert），由 [saveCurrentProgress] / [saveFinalProgress] 复用。
     *
     * 用 PlayHistoryDao.upsertProgress（@Transaction 包裹 query+update/insert），Room 在
     * 数据库层加事务锁串行化，确保与记录历史的并发安全。
     */
    private suspend fun saveProgressInternal(
        history: HistoryDescriptor,
        storageId: Int,
        position: Long,
        duration: Long,
    ) {
        // 音频进度策略：关闭「记住音频播放进度」或总时长不足用户设定门槛（普通歌曲）时不落盘，
        // 避免短音频被记录进度后切歌从中间续播。
        if (!PlayerSettings.rememberAudioProgress || duration < PlayerSettings.audioProgressMinDurationMs) return
        // 文件夹访问加密：加密目录内的文件不写入播放历史（含进度）
        if (encryptedFolderManager.isWithinEncrypted(storageId, history.storagePath)) return
        withContext(Dispatchers.IO + NonCancellable) {
            val mediaType = MediaType.fromValue(history.mediaTypeValue)
            val title = history.url.substringAfterLast('/')
            val newEntity = PlayHistoryEntity(
                videoName = title,
                url = history.url,
                mediaType = mediaType,
                videoPosition = position,
                videoDuration = duration,
                playTime = Date(),
                uniqueKey = history.uniqueKey,
                storagePath = history.storagePath,
                storageId = storageId,
                httpHeader = history.httpHeader,
            )
            playHistoryDao.upsertProgress(
                uniqueKey = history.uniqueKey,
                storageId = storageId,
                newPosition = position,
                newDuration = duration,
                newPlayTime = newEntity.playTime,
                newEntity = newEntity,
            )
        }
    }

    /** 记录新曲目开始播放（切歌后调用），写入 play_history 作为历史来源。 */
    private suspend fun recordPlayStart(
        history: HistoryDescriptor,
        title: String,
        startPositionMs: Long,
    ) {
        val storageId = history.storageId ?: return
        // 文件夹访问加密：加密目录内的文件不写入播放历史
        if (encryptedFolderManager.isWithinEncrypted(storageId, history.storagePath)) return
        val mediaType = MediaType.fromValue(history.mediaTypeValue)
        val now = Date()
        val newEntity = PlayHistoryEntity(
            videoName = title,
            url = history.url,
            mediaType = mediaType,
            videoPosition = startPositionMs,
            playTime = now,
            uniqueKey = history.uniqueKey,
            storagePath = history.storagePath,
            storageId = storageId,
            httpHeader = history.httpHeader,
            playlistId = history.playlistId,
        )
        playHistoryDao.upsertPlayStart(
            uniqueKey = history.uniqueKey,
            storageId = storageId,
            newPlayTime = now,
            newEntity = newEntity,
        )
    }

    /**
     * 为指定曲目异步提取专辑封面，结果通过 [_audioCoverPath] 暴露。
     *
     * 封面提取从 PlayerViewModel 下沉到 Manager：MusicBar / 全屏页 / 通知栏
     * 统一订阅 [_audioCoverPath]，无论 UI 层（PlayerViewModel）是否存活，
     * 切歌后封面都能同步更新。优先级：本地缓存 → Storage 提取 → API 兜底。
     */
    private fun refreshAudioCover(history: HistoryDescriptor) {
        // 切歌先作废上一首仍在跑的封面提取，避免晚到的结果覆盖当前曲目（下面多处会提前 return）
        audioCoverJob?.cancel()
        val savedMotion = AppleMotionCoverStore.read(context, history.uniqueKey)
        _hasMatchedCover.value =
            OnlineCoverStore.hasSavedCover(context, history.uniqueKey) || savedMotion != null
        _motionCoverUrl.value = savedMotion?.motionUrl
        // 自动检索并应用动态封面（设置开关默认开启；已有动态封面 / 用户手动封面时跳过）
        scheduleAutoMotionCover(history)
        if (savedMotion != null) {
            // 已应用动态封面：优先用它的静态兜底图驱动封面与极光取色，
            // 避免缩略图生成关闭 / 无内嵌封面 / 远程源时极光落回兜底色。
            val motionArtwork = OnlineCoverStore.userSelectedPath(context, history.uniqueKey)
            if (motionArtwork != null) {
                updateCoverPath(motionArtwork)
                return
            }
            // 记录在但静态图缺失（例如上次下载失败）：后台补下载一次
            retrySavedMotionArtwork(history, savedMotion)
        }
        // 受总开关与音频封面开关双重控制
        if (!ThumbnailSettings.generateThumbnail || !ThumbnailSettings.generateForAudio) {
            _audioCoverPath.value = null
            setCoverBitmap(null)
            return
        }
        val sid = history.storageId
        if (sid != null) {
            // 播放后生成策略检查：关闭模式不提取封面
            if (!ThumbnailSettings.shouldGenerateOnPlayback(sid)) {
                _audioCoverPath.value = null
                setCoverBitmap(null)
                return
            }
            loadStorageAudioCover(history, sid)
            return
        }
        // 无 storageId（本地直链/下载缓存），走 MediaMetadataRetriever 本地提取
        loadLocalAudioCover(history)
    }

    /** 通过 Storage 抽象层提取音频封面（SMB/WebDAV/ExternalStorage）。 */
    private fun loadStorageAudioCover(history: HistoryDescriptor, sid: Int) {
        val filePath = history.storagePath ?: return
        val fileName = history.url.substringAfterLast('/')
        val fileSize = history.fileSize
        val uniqueKey = history.uniqueKey

        // 用户手动匹配的封面优先于内嵌 / 目录封面，保证重新播放仍展示指定封面
        OnlineCoverStore.userSelectedPath(context, history.uniqueKey)?.let { userPath ->
            updateCoverPath(userPath)
            return
        }

        // 先检查本地缓存：源文件未被外部更新过才命中，避免创建不必要的 Storage 连接
        val cachedPath = thumbnailManager.getCachedAudioCoverPath(sid, filePath, fileSize, 0L)
        if (cachedPath != null) {
            _audioCoverPath.value = cachedPath
            updateCoverPath(cachedPath)
            return
        }
        // 有本地缓存但已过期（用户用外部工具就地换过内嵌封面）：跳过服务端 .cover 侧车预取
        // （那是旧图），直接从源文件重新提取
        val staleLocalCache = thumbnailManager.getCachedAudioCoverPath(sid, filePath) != null

        // 缩略图总开关 / 音频封面开关关闭时不生成、不上传（仍可使用上面命中的本地缓存）
        if (!ThumbnailSettings.generateThumbnail || !ThumbnailSettings.generateForAudio) return

        // 取消旧的封面生成协程，避免快速切歌时旧协程完成后覆盖新歌封面
        audioCoverJob?.cancel()
        audioCoverJob = scope.launch(Dispatchers.IO) {
            try {
                if (currentHistory?.uniqueKey != uniqueKey) return@launch
                val library = mediaLibraryDao.getById(sid) ?: return@launch
                val storage = storageFactory.create(library) ?: return@launch
                try {
                    val file = MediaSourceBuilder.createVirtualFile(filePath, fileName, fileSize)
                    var loaded = false
                    if (!staleLocalCache) {
                        thumbnailManager.preloadAudioCovers(storage, sid, listOf(file)) { _, coverPath ->
                            if (currentHistory?.uniqueKey == uniqueKey) {
                                _audioCoverPath.value = coverPath
                                updateCoverPath(coverPath)
                                loaded = true
                            }
                        }
                    }
                    if (!loaded) {
                        val path = thumbnailManager.generateAudioCover(storage, sid, file)
                        if (path != null) {
                            // 源文件更新过：服务端 .cover 侧车可能还是旧图，先删旧的再传新的
                            if (staleLocalCache) thumbnailManager.deleteServerAudioCover(storage, file)
                            thumbnailManager.uploadAudioCover(storage, file)
                            if (currentHistory?.uniqueKey == uniqueKey) {
                                _audioCoverPath.value = path
                                updateCoverPath(path)
                            }
                        } else {
                            // 无本地封面（内嵌 + 同级目录 cover.jpg 均未命中）→ 尝试在线封面匹配
                            val onlinePath = resolveOnlineCover(history)
                            if (currentHistory?.uniqueKey != uniqueKey) return@launch
                            if (onlinePath != null) {
                                _hasMatchedCover.value = true
                                updateCoverPath(onlinePath)
                            } else {
                                _audioCoverPath.value = null
                                updateCoverPath(null)
                            }
                        }
                    }
                } finally {
                    // 取消后普通 suspend 调用会立刻抛 CancellationException，清理必须在 NonCancellable 中执行
                    withContext(NonCancellable) { storage.close() }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (currentHistory?.uniqueKey == uniqueKey) {
                    _audioCoverPath.value = null
                    updateCoverPath(null)
                }
            }
        }
    }

    /** 本地文件（下载缓存/SAF content://）直接通过 MediaMetadataRetriever 提取封面，无内嵌时尝试在线匹配。 */
    private fun loadLocalAudioCover(history: HistoryDescriptor) {
        val source = _currentSource as? NxMediaSource.Local ?: return
        val uniqueKey = history.uniqueKey
        audioCoverJob?.cancel()
        audioCoverJob = scope.launch(Dispatchers.IO) {
            try {
                if (currentHistory?.uniqueKey != uniqueKey) return@launch
                // 用户手动匹配的封面优先于内嵌封面缓存
                OnlineCoverStore.userSelectedPath(context, uniqueKey)?.let { userPath ->
                    if (currentHistory?.uniqueKey == uniqueKey) updateCoverPath(userPath)
                    return@launch
                }
                val uri = source.uri
                val cacheKey = "local_audio_${md5(uri.toString())}"
                val cacheFile = File(context.cacheDir, "audio_covers/$cacheKey.jpg")
                // 本地 file:// 源被就地更新过（换过内嵌封面）时丢弃旧缓存；content:// 无法廉价取
                // 时间戳，不做判断（沿用旧行为）
                if (cacheFile.exists() && uri.scheme == "file") {
                    val sourceTime = runCatching { File(uri.path.orEmpty()).lastModified() }.getOrDefault(0L)
                    if (sourceTime > 0L && sourceTime > cacheFile.lastModified() + LOCAL_COVER_MTIME_SLACK_MS) {
                        cacheFile.delete()
                    }
                }
                if (cacheFile.exists() && cacheFile.length() > 0) {
                    val path = cacheFile.absolutePath
                    if (currentHistory?.uniqueKey == uniqueKey) {
                        _audioCoverPath.value = path
                        updateCoverPath(path)
                    }
                    return@launch
                }
                // 本地 file:// 冷门容器（AIFF / DSF / DFF）：ID3 可能在容器块或文件尾部，
                // 自行定位解析 APIC 封面，不依赖平台 MediaMetadataRetriever。
                if (uri.scheme == "file") {
                    val localFile = File(uri.path.orEmpty())
                    val embeddedPicture = ContainerTagReader.readLocalTag(localFile)
                        ?.let { EmbeddedId3.parseFirstApic(it) }
                    if (embeddedPicture != null) {
                        val bitmap = BitmapFactory.decodeByteArray(embeddedPicture, 0, embeddedPicture.size)
                        if (bitmap != null) {
                            cacheFile.parentFile?.mkdirs()
                            FileOutputStream(cacheFile).use { out ->
                                bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)
                            }
                            val path = cacheFile.absolutePath
                            if (currentHistory?.uniqueKey == uniqueKey) {
                                _audioCoverPath.value = path
                                updateCoverPath(path)
                            }
                            return@launch
                        }
                    }
                }
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(context, uri)
                    val pictureData = retriever.embeddedPicture
                    if (pictureData != null) {
                        val bitmap = BitmapFactory.decodeByteArray(pictureData, 0, pictureData.size)
                        if (bitmap != null) {
                            cacheFile.parentFile?.mkdirs()
                            FileOutputStream(cacheFile).use { out ->
                                bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)
                            }
                            val path = cacheFile.absolutePath
                            if (currentHistory?.uniqueKey == uniqueKey) {
                                _audioCoverPath.value = path
                                updateCoverPath(path)
                            }
                        }
                    } else {
                        // 无内嵌封面 → 尝试在线封面匹配
                        val onlinePath = resolveOnlineCover(history)
                        if (currentHistory?.uniqueKey != uniqueKey) return@launch
                        if (onlinePath != null) {
                            _hasMatchedCover.value = true
                            updateCoverPath(onlinePath)
                        } else {
                            _audioCoverPath.value = null
                            updateCoverPath(null)
                        }
                    }
                } finally {
                    retriever.release()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (currentHistory?.uniqueKey == uniqueKey) {
                    _audioCoverPath.value = null
                    updateCoverPath(null)
                }
            }
        }
    }

    // ---------- 桌面歌词小组件 ----------

    private var widgetLrcSource: String? = null
    private var widgetLrcLines: List<LrcLine> = emptyList()
    private var widgetLastLine: String? = null
    private var widgetLastTranslation: String? = null
    private var widgetLastTitle: String? = null
    private var widgetLastPlaying: Boolean? = null
    private var widgetLastLockEnabled: Boolean? = null

    /** 推送当前歌词行到桌面歌词小组件与锁屏歌词通知（仅在行/标题/播放态/开关变化时刷新）。 */
    private fun refreshLyricWidget(positionMs: Long, force: Boolean = false) {
        val lrc = _lrcText.value
        val word = _wordLrcText.value
        val sourceKey = (lrc ?: "") + "\u0000" + (word ?: "")
        if (sourceKey != widgetLrcSource) {
            widgetLrcSource = sourceKey
            widgetLrcLines = runCatching {
                if (lrc != null || word != null) LrcParser.parse(lrc, word) else emptyList()
            }.getOrNull().orEmpty()
        }
        val currentLine = widgetLrcLines.lastOrNull { it.timeMs <= positionMs }
        val line = currentLine?.text?.trim().orEmpty()
        val translation = currentLine?.translation?.trim()?.takeIf { it.isNotEmpty() }
        val title = _currentTitle.value
        val playing = _isPlaying.value
        val lockEnabled = PlayerSettings.lockScreenLyricEnabled
        if (!force &&
            line == widgetLastLine &&
            translation == widgetLastTranslation &&
            title == widgetLastTitle &&
            playing == widgetLastPlaying &&
            lockEnabled == widgetLastLockEnabled
        ) return
        widgetLastLine = line
        widgetLastTranslation = translation
        widgetLastTitle = title
        widgetLastPlaying = playing
        widgetLastLockEnabled = lockEnabled
        runCatching { LyricWidgetProvider.updateAll(context, title, line, playing) }
        runCatching { LockScreenLyricNotifier.update(context, title, line, translation, playing) }
    }

    /** 本会话内已尝试且未匹配到在线封面的曲目，避免反复请求。 */
    private val coverMissKeys = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    /**
     * 在线封面匹配：已缓存 → 直接返回路径；否则按查询词搜索并下载到应用目录。
     *
     * 仅在本地/内嵌/目录封面均缺失时调用；失败静默返回 null，不影响播放。
     */
    private suspend fun resolveOnlineCover(history: HistoryDescriptor): String? {
        val key = history.uniqueKey
        OnlineCoverStore.path(context, key)?.let { return it }
        if (OnlineCoverStore.isDismissed(context, key)) return null
        if (!coverMissKeys.add(key)) return null
        val query = buildLyricSearchQuery(
            title = history.url.substringAfterLast('/'),
            path = history.storagePath,
            durationMs = _durationMs.value,
        ).keyword
        if (query.isBlank()) return null
        val url = lyricsSearchService.searchCover(query) ?: return null
        val bytes = downloadCoverBytes(url) ?: return null
        // 下载期间自动动态封面可能已落地（其静态图带用户选择标记），不要用自动静态封面覆盖
        if (OnlineCoverStore.userSelectedPath(context, key) != null) {
            return OnlineCoverStore.path(context, key)
        }
        val path = OnlineCoverStore.save(context, key, bytes)
        if (path != null) {
            val sid = history.storageId
            val storagePath = history.storagePath
            if (sid != null && !storagePath.isNullOrBlank()) {
                thumbnailManager.setMatchedAudioCover(sid, storagePath, bytes)
            }
        } else {
            coverMissKeys.remove(key)
        }
        return path
    }

    /** 下载封面图片（限制大小，避免异常大图占内存/磁盘）。 */
    private fun downloadCoverBytes(url: String): ByteArray? = runCatching {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return null
        val request = Request.Builder()
            .url(url)
            .header(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36",
            )
            .build()
        okHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return@use null
            val body = response.body ?: return@use null
            if (body.contentLength() > MAX_ONLINE_COVER_BYTES) return@use null
            body.bytes().takeIf { it.isNotEmpty() && it.size <= MAX_ONLINE_COVER_BYTES }
        }
    }.getOrNull()

    /** 字符串 MD5 哈希，用于本地缓存文件名。 */
    private fun md5(input: String): String {
        try {
            val digest = java.security.MessageDigest.getInstance("MD5")
            val bytes = digest.digest(input.toByteArray())
            // Locale.ROOT：十六进制摘要必须与区域无关
            return bytes.joinToString("") { String.format(Locale.ROOT, "%02x", it) }
        } catch (_: Exception) {
            return input.hashCode().toUInt().toString(16)
        }
    }

    /** 睡眠定时剩余秒数，null = 未启用。音频退出页面后（MusicBar 后台播放）仍生效。 */
    private val _sleepTimerRemaining = MutableStateFlow<Int?>(null)
    val sleepTimerRemaining: StateFlow<Int?> = _sleepTimerRemaining.asStateFlow()

    private var sleepTimerJob: Job? = null

    /**
     * 启动睡眠定时：倒计时归零后自动暂停播放。
     *
     * 挂在 Manager 常驻协程上，不依赖 UI 层（PlayerViewModel / AudioPlayerScreen）存活，
     * 切到 MusicBar / 关闭页面后定时仍生效。
     */
    fun startSleepTimer(minutes: Int) {
        sleepTimerJob?.cancel()
        _sleepTimerRemaining.value = minutes * 60
        sleepTimerJob = scope.launch {
            val deadlineMs = System.currentTimeMillis() + minutes * 60_000L
            while (true) {
                val remainMs = deadlineMs - System.currentTimeMillis()
                if (remainMs <= 0) break
                _sleepTimerRemaining.value = ((remainMs + 999) / 1000).toInt()
                delay(1000)
            }
            pausePlayback()
            _sleepTimerRemaining.value = null
        }
    }

    /** 取消睡眠定时。 */
    fun cancelSleepTimer() {
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        _sleepTimerRemaining.value = null
    }

    fun pausePlayback() {
        AudioRhythmBus.reset()
        exoPlayer?.pause()
        refreshLyricWidget(_positionMs.value, force = true)
    }

    fun stopPlayback() {
        AudioRhythmBus.reset()
        volumeFadeJob?.cancel()
        volumeFadeJob = null
        exoPlayer?.volume = 1f
        exoPlayer?.stop()
        _pendingSeekMs = null
        _positionMs.value = 0L
        _durationMs.value = 0L
        _isPlaying.value = false
        _currentSource = null
        _isLocalSource.value = false
        _currentTitle.value = ""
        _currentArtist.value = ""
        _motionCoverUrl.value = null
        _audioCoverPath.value = null
        setCoverBitmap(null)
        _playlist.value = emptyList()
        _currentIndex.value = -1
        refreshUpcomingIndices()
        currentHistory = null
        currentUsbFileName = null
        usbBitPerfectController.updateSourceFormat(null)
        applyLoadedLyrics(null, null, null, null, onlineSelected = false, probed = true)
        refreshLyricWidget(0L, force = true)
        _playbackError.value = null
        // 播放停止后睡眠定时失去意义，一并清除，避免残留定时暂停后续会话
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        _sleepTimerRemaining.value = null
        closeStorageAsync()
        stopService()
    }

    fun release() {
        AudioRhythmBus.reset()
        LockScreenLyricNotifier.cancel(context)
        volumeFadeJob?.cancel()
        volumeFadeJob = null
        stopService()
        closeStorageAsync()
        usbBitPerfectController.release()
        exoPlayer?.removeListener(playerListener)
        exoPlayer?.release()
        exoPlayer = null
    }

    fun setCoverBitmap(bitmap: Bitmap?) {
        lastCoverBitmap = bitmap
    }

    fun getCoverBitmap(): Bitmap? = lastCoverBitmap

    fun updateCoverPath(path: String?) {
        val clean = path.asValidCoverPath()
        // 追加 `?t=` 版本号：同一缓存文件被**就地重算/覆盖**（源文件更新、匹配封面、动态封面）时，
        // 路径串必然变化，Coil、色板与网格才会重新加载；用递增序号而非毫秒时间戳，避免同毫秒碰撞。
        _audioCoverPath.value = clean?.let { "$it?t=${coverVersionSeq.incrementAndGet()}" }
        // 封面路径变化时在 IO 线程预解码并缓存，避免通知刷新在主线程解码
        decodeCoverAsync(clean)
    }

    /**
     * 封面路径有效化：文件不存在 / 为空一律视为**无封面**。
     *
     * 「路径非空但文件已失效」（缓存被清、文件被删/改名）这个模式已经咬过多处 UI：
     * 下游拿着失效路径去加载，图片库什么都不画，界面就只剩一块空底。
     * 在入口处收敛成 null，所有消费方自然落到「无封面」的兜底外观上。
     */
    private fun String?.asValidCoverPath(): String? = this?.stripCoverCacheBuster()?.takeIf { path ->
        path.isNotBlank() && java.io.File(path).let { it.isFile && it.length() > 0L }
    }

    /**
     * 在 IO 线程解码封面文件并缓存到 [lastCoverBitmap]。
     *
     * 通知每次刷新（状态变化）都需封面 Bitmap，原实现由 AudioPlaybackService 在主线程
     * BitmapFactory.decodeFile，远程文件较大时造成卡顿。改为切歌时预解码一次，后续刷新直接复用缓存。
     */
    private fun decodeCoverAsync(path: String?) {
        scope.launch(Dispatchers.IO) {
            val bitmap = if (path.isNullOrBlank()) {
                null
            } else {
                runCatching { BitmapFactory.decodeFile(path) }.getOrNull()
            }
            setCoverBitmap(bitmap)
        }
    }

    /** 重新播放当前源（播放失败后重试）。 */
    fun retry() {
        val source = _currentSource ?: return
        play(
            source = source,
            title = _currentTitle.value,
            coverPath = _audioCoverPath.value,
            artist = _currentArtist.value,
            startPositionMs = _currentPositionMs,
            playlist = _playlist.value,
            startIndex = _currentIndex.value,
            // 保留历史描述符：play() 内部 currentHistory = history，缺省会置 null，
            // 导致重试后切歌/周期保存全部失效
            history = currentHistory,
        )
    }

    private fun startService() {
        val intent = Intent(context, AudioPlaybackService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(intent)
        } else {
            context.startService(intent)
        }
    }

    private fun stopService() {
        AudioPlaybackService.stopService()
    }

    private fun closeStorageAsync() {
        val storage = currentStorage ?: return
        currentStorage = null
        closeScope.launch {
            try {
                storage.close()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    companion object {
        private const val TAG = "AudioPlaybackManager"

        /** 自动在线歌词每会话尝试记录上限。 */
        private const val MAX_AUTO_LYRIC_ATTEMPTED_KEYS = 200

        /** 在线封面图片大小上限（5 MB）。 */
        private const val MAX_ONLINE_COVER_BYTES = 5 * 1024 * 1024

        /** seek 生效静默期（ms）：seekTo 后此窗口内轮询协程不覆盖 UI 位置。 */
        private const val SEEK_SETTLE_MS = 250L

        /** 网络类错误自动重试最大次数。 */
        private const val MAX_AUTO_RETRY = 3

        /** 自动重试初始退避（ms），每次翻倍：1s、2s、4s。 */
        private const val AUTO_RETRY_BASE_MS = 1000L

        /** 周期保存：首次保存延迟（s），进入播放后尽快落盘初始进度快照。 */
        private const val PROGRESS_FIRST_SAVE_DELAY_S = 5

        /** 周期保存：后续保存间隔（s）。 */
        private const val PROGRESS_SAVE_INTERVAL_S = 30

        /**
         * 音频播放倍速档位（0.5x / 1.0x / 1.5x / 2.0x 四档）。
         *
         * 音频独立于视频的 8 档（SPEED_VALUES），并通过
         * PlayerSettings.audioSpeedIndex 单独持久化选择结果。
         */
        val AudioPlaybackSpeedValues = listOf(0.5f, 1.0f, 1.5f, 2.0f)

        /**
         * 从异常链中提取 HTTP 状态码。
         *
         * media3 的 [androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException]
         * 或其变体在抛出时携带 responseCode 字段，通过反射递归查找。
         */
        private fun extractHttpStatusCode(error: Throwable, depth: Int = 0): Int? {
            if (depth > 5) return null
            // 检查 media3 HttpDataSource 异常
            try {
                val cls = Class.forName("androidx.media3.datasource.HttpDataSource\$InvalidResponseCodeException")
                if (cls.isInstance(error)) {
                    val field = cls.getDeclaredField("responseCode")
                    field.isAccessible = true
                    return (field.get(error) as? Int)?.takeIf { it > 0 }
                }
            } catch (_: Exception) {}
            val cause = error.cause ?: return null
            return extractHttpStatusCode(cause, depth + 1)
        }
    }
}
