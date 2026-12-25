package com.nichx.niplayer.feature.player

import android.content.Context
import android.view.LayoutInflater
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import java.io.File

/** 动态封面 HLS 的本地缓存上限（字节）。 */
private const val MOTION_COVER_CACHE_MAX_BYTES = 80L * 1024 * 1024

/**
 * 动态封面 HLS 落盘缓存的进程单例。
 *
 * `SimpleCache` 同一目录在一个进程内只能创建一个实例；缓存过小会自动按 LRU 淘汰。
 */
@OptIn(UnstableApi::class)
private object MotionCoverVideoCache {
    @Volatile
    private var instance: SimpleCache? = null

    fun get(context: Context): SimpleCache {
        instance?.let { return it }
        return synchronized(this) {
            instance ?: SimpleCache(
                File(context.applicationContext.cacheDir, "motion_cover_hls"),
                LeastRecentlyUsedCacheEvictor(MOTION_COVER_CACHE_MAX_BYTES),
                StandaloneDatabaseProvider(context.applicationContext),
            ).also { instance = it }
        }
    }
}

/** 创建动态封面播放器：命中缓存优先，网络失败时回退直连（不阻塞播放）。 */
@OptIn(UnstableApi::class)
private fun createMotionCoverPlayer(context: Context): ExoPlayer {
    val builder = ExoPlayer.Builder(context)
    val cache = runCatching { MotionCoverVideoCache.get(context) }.getOrNull()
    if (cache != null) {
        val cacheFactory = CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(DefaultDataSource.Factory(context))
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        builder.setMediaSourceFactory(DefaultMediaSourceFactory(cacheFactory))
    }
    return builder.build()
}

/** 当前播放器的 Apple Music 动态封面 HLS 地址；null 表示未应用或使用静态封面。 */
val LocalMotionCoverUrl = compositionLocalOf<String?> { null }

/**
 * Apple Music 动态封面播放层：静音循环播放 HLS 方形视频，使用 TextureView 以支持 Compose 圆角裁剪。
 *
 * - 播放失败自动隐藏，露出底层静态封面（由 [AudioPlaybackManager] 预先写入静态兜底图）；
 * - 跟随宿主生命周期暂停/恢复，离屏即释放 ExoPlayer。
 */
@Composable
internal fun MotionCoverVideo(
    url: String?,
    modifier: Modifier = Modifier,
) {
    if (url.isNullOrBlank()) return
    val context = LocalContext.current
    var failed by remember(url) { mutableStateOf(false) }
    if (failed) return
    // 复用同一 ExoPlayer：预览切换候选时只换 MediaItem，不重复创建/释放播放器
    val player = remember { createMotionCoverPlayer(context) }
    LaunchedEffect(url) {
        runCatching {
            player.setMediaItem(MediaItem.fromUri(url))
            player.repeatMode = Player.REPEAT_MODE_ALL
            player.volume = 0f
            player.playWhenReady = true
            player.prepare()
        }.onFailure { failed = true }
    }
    DisposableEffect(Unit) {
        onDispose { runCatching { player.release() } }
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, player) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> player.playWhenReady = true
                Lifecycle.Event.ON_STOP -> player.playWhenReady = false
                Lifecycle.Event.ON_CREATE,
                Lifecycle.Event.ON_RESUME,
                Lifecycle.Event.ON_PAUSE,
                Lifecycle.Event.ON_DESTROY,
                Lifecycle.Event.ON_ANY,
                -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                runCatching { player.stop() }
                failed = true
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            val view = LayoutInflater.from(ctx)
                .inflate(R.layout.view_motion_cover, FrameLayout(ctx), false) as PlayerView
            view.player = player
            view
        },
        update = { view ->
            if (view.player !== player) view.player = player
        },
    )
}
