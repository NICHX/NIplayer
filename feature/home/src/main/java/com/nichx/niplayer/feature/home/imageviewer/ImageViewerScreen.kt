package com.nichx.niplayer.feature.home.imageviewer

import com.nichx.niplayer.feature.home.R
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.view.SurfaceHolder
import android.view.SurfaceView
import coil3.compose.AsyncImage
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.request.ImageRequest
import com.nichx.niplayer.common.media.MediaFileTypes
import com.nichx.niplayer.player.kernel.PlaybackState
import com.nichx.niplayer.storage.StorageFile
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 媒体查看页：全屏浏览同一目录下的图片与视频，支持双指缩放、双击缩放、左右滑动。
 *
 * 图片基于 Compose [HorizontalPager] + 自定义 [pointerInput] 缩放手势 + Coil AsyncImage 渲染；
 * 当 [com.nichx.niplayer.datastore.ExperimentalSettings.viewerVideoEnabled] 开启时，
 * 同目录的视频会与图片按名称混排，滑到视频页即用内嵌 [com.nichx.niplayer.player.kernel.NxPlayer]
 * 自动静音播放，并提供浮层控件（播放/暂停、进度、静音；轻点画面显隐、播放中自动隐藏）。
 *
 * 缩放方案：不引入 PhotoView / telephoto 等第三方库，用 Compose 原生
 * [awaitEachGesture] + [calculateZoom] / [calculatePan] + [graphicsLayer] 实现：
 * - 双指缩放（1x ~ 5x）
 * - 双击在 1x / 3x 间切换
 * - 缩放 > 1x 时单指拖拽平移（消费事件阻止 Pager 切页）
 * - 缩放回 1x 时自动重置偏移
 *
 * 图片加载由 [ImageViewerViewModel.loadImage] 按存储协议分流：
 * - Local / DocumentFile / WebDAV → URL（Coil 直接加载，WebDAV 带认证头）
 * - SMB → ByteArray（ViewModel 内 LruCache 缓存）
 *
 * @param onBack 返回回调
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImageViewerScreen(
    onBack: () -> Unit = {},
    viewModel: ImageViewerViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    // 浏览界面浮层（顶栏 + 页码）：轻点图片切换显隐
    var chromeVisible by rememberSaveable { mutableStateOf(true) }
    var pageTitle by remember { mutableStateOf("") }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        val error = uiState.error
        when {
            uiState.isLoading -> LoadingIndicator()
            error != null -> ErrorText(error)
            uiState.media.isNotEmpty() -> MediaPager(
                media = uiState.media,
                initialPosition = uiState.initialPosition,
                viewModel = viewModel,
                chromeVisible = chromeVisible,
                onToggleChrome = { chromeVisible = !chromeVisible },
                onShowChrome = { chromeVisible = true },
                onPageTitleChange = { pageTitle = it },
            )
        }

        // 顶栏：渐变遮罩 + 返回 + 当前文件名，随 chrome 一起显隐
        AnimatedVisibility(
            visible = chromeVisible,
            enter = fadeIn(tween(CHROME_FADE_MS)),
            exit = fadeOut(tween(CHROME_FADE_MS)),
            modifier = Modifier.align(Alignment.TopStart),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Black.copy(alpha = 0.6f), Color.Transparent),
                        ),
                    )
                    .statusBarsPadding()
                    .padding(start = 4.dp, end = 12.dp, top = 4.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.back),
                        tint = Color.White,
                    )
                }
                if (pageTitle.isNotEmpty()) {
                    Text(
                        text = pageTitle,
                        color = Color.White.copy(alpha = 0.92f),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 4.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun LoadingIndicator() {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        CircularProgressIndicator(color = Color.White)
    }
}

@Composable
private fun ErrorText(message: String) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = message,
            color = Color.White.copy(alpha = 0.7f),
        )
    }
}

/**
 * 图片/视频混合 Pager。
 *
 * 当前页为视频时，该页渲染 [VideoPlayerLayer]（含渲染表面 + 简易控件）；
 * 其余视频页只渲染 [VideoThumbnailPage] 占位图（不挂载表面，避免多表面互相顶替）。
 * 因此任一时刻最多只有一个渲染表面，天然规避表面竞态。
 */
@Composable
private fun MediaPager(
    media: List<StorageFile>,
    initialPosition: Int,
    viewModel: ImageViewerViewModel,
    chromeVisible: Boolean,
    onToggleChrome: () -> Unit,
    onShowChrome: () -> Unit,
    onPageTitleChange: (String) -> Unit,
) {
    // key 包裹：media 加载完成后重建 PagerState，使 initialPage 生效
    key(media.size, initialPosition) {
        val pagerState = rememberPagerState(initialPage = initialPosition) { media.size }
        val currentFile = media.getOrNull(pagerState.currentPage)
        val currentIsVideo = currentFile != null && MediaFileTypes.isVideoFile(currentFile.name)

        LaunchedEffect(pagerState.currentPage, media) {
            onPageTitleChange(media.getOrNull(pagerState.currentPage)?.name.orEmpty())
        }
        LaunchedEffect(pagerState.currentPage, currentIsVideo) {
            // 视频页需要顶栏返回按钮与底部控制面板同时可见
            if (currentIsVideo) onShowChrome()
        }

        Box(modifier = Modifier.fillMaxSize()) {
            HorizontalPager(
                state = pagerState,
                // 预组合相邻页：提前发起图片加载，滑动时不再停在加载指示器上
                beyondViewportPageCount = 1,
            ) { page ->
                val file = media[page]
                if (MediaFileTypes.isVideoFile(file.name)) {
                    if (page == pagerState.currentPage) {
                        VideoPlayerLayer(
                            file = file,
                            viewModel = viewModel,
                            onShowChrome = onShowChrome,
                        )
                    } else {
                        VideoThumbnailPage(
                            file = file,
                            loadThumbnail = viewModel::loadVideoThumbnail,
                        )
                    }
                } else {
                    ZoomableImagePage(
                        file = file,
                        loadImage = viewModel::loadImage,
                        onTap = onToggleChrome,
                    )
                }
            }

            // 底部页码指示器（多项且非视频页时显示；视频页底部由控制面板承载，避免遮挡）
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.BottomCenter,
            ) {
                AnimatedVisibility(
                    visible = chromeVisible && media.size > 1 && !currentIsVideo,
                    enter = fadeIn(tween(CHROME_FADE_MS)),
                    exit = fadeOut(tween(CHROME_FADE_MS)),
                ) {
                    Text(
                        text = "${pagerState.currentPage + 1} / ${media.size}",
                        color = Color.White,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier
                            .padding(bottom = 20.dp)
                            .clip(RoundedCornerShape(50))
                            .background(Color.Black.copy(alpha = 0.45f))
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
        }
    }
}

/**
 * 非当前页的视频占位：显示缓存缩略图（若有）与居中播放徽标，不挂载渲染表面。
 */
@Composable
private fun VideoThumbnailPage(
    file: StorageFile,
    loadThumbnail: suspend (StorageFile) -> String?,
) {
    var thumbPath by remember(file.path) { mutableStateOf<String?>(null) }

    LaunchedEffect(file.path) {
        thumbPath = loadThumbnail(file)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
        contentAlignment = Alignment.Center,
    ) {
        thumbPath?.let { path ->
            AsyncImage(
                model = path,
                contentDescription = file.name,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Icon(
            imageVector = Icons.Filled.PlayArrow,
            contentDescription = stringResource(R.string.image_viewer_video_badge),
            tint = Color.White.copy(alpha = 0.85f),
            modifier = Modifier.size(56.dp),
        )
    }
}

/**
 * 当前视频页的播放层：渲染表面（按视频比例适配）+ 浮层控件。
 *
 * 进入本页自动静音播放，离开本页暂停并由表面销毁回调解绑。
 * 浮层控件交互：
 * - 轻点画面：切换控件显隐
 * - 播放中静置 [CONTROLS_AUTO_HIDE_MS] 后自动隐藏；暂停/出错时保持显示
 */
@Composable
private fun VideoPlayerLayer(
    file: StorageFile,
    viewModel: ImageViewerViewModel,
    onShowChrome: () -> Unit,
) {
    val state by viewModel.playbackState.collectAsStateWithLifecycle()
    val durationMs by viewModel.durationMs.collectAsStateWithLifecycle()
    val videoSize by viewModel.videoSize.collectAsStateWithLifecycle()
    val muted by viewModel.muted.collectAsStateWithLifecycle()

    // 控件显隐：进入该视频页默认显示；轻点画面切换
    var controlsVisible by remember(file.path) { mutableStateOf(true) }

    DisposableEffect(file.path) {
        viewModel.onEnterVideo(file)
        onDispose { viewModel.onLeaveVideo() }
    }

    // 播放中且控件可见时空转计时，超时自动隐藏；一旦暂停/缓冲/出错即取消
    LaunchedEffect(controlsVisible, state) {
        if (controlsVisible && state is PlaybackState.Playing) {
            delay(CONTROLS_AUTO_HIDE_MS)
            controlsVisible = false
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            // 轻点画面切换控件显隐（不消费拖拽，左右滑动仍可翻页）
            .pointerInput(file.path) {
                detectTapGestures {
                    controlsVisible = !controlsVisible
                    if (controlsVisible) onShowChrome()
                }
            },
    ) {
        BoxWithConstraints(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            val containerAspect = if (maxHeight.value > 0f) maxWidth.value / maxHeight.value else 16f / 9f
            val videoAspect = if (videoSize.isValid) videoSize.aspectRatio else 16f / 9f
            val surfaceModifier = if (videoAspect >= containerAspect) {
                Modifier.fillMaxWidth().aspectRatio(videoAspect)
            } else {
                Modifier.fillMaxHeight().aspectRatio(videoAspect)
            }
            AndroidView(
                modifier = surfaceModifier,
                factory = { ctx ->
                    SurfaceView(ctx).apply {
                        keepScreenOn = true
                        holder.addCallback(object : SurfaceHolder.Callback {
                            override fun surfaceCreated(holder: SurfaceHolder) {
                                viewModel.onSurfaceAvailable(file.path, holder.surface)
                            }

                            override fun surfaceChanged(
                                holder: SurfaceHolder,
                                format: Int,
                                width: Int,
                                height: Int,
                            ) = Unit

                            override fun surfaceDestroyed(holder: SurfaceHolder) {
                                viewModel.onSurfaceDestroyed(file.path)
                            }
                        })
                    }
                },
            )
        }

        when (state) {
            is PlaybackState.Buffering ->
                CircularProgressIndicator(color = Color.White, modifier = Modifier.align(Alignment.Center))
            is PlaybackState.Error -> Text(
                text = stringResource(R.string.image_viewer_video_error),
                color = Color.White.copy(alpha = 0.8f),
                modifier = Modifier.align(Alignment.Center),
            )
            // 枚举穷尽化：其余状态无需额外覆盖层
            is PlaybackState.Idle,
            is PlaybackState.Ready,
            is PlaybackState.Playing,
            is PlaybackState.Paused,
            is PlaybackState.Ended -> Unit
        }

        AnimatedVisibility(
            visible = controlsVisible,
            enter = fadeIn(tween(CONTROLS_FADE_MS)),
            exit = fadeOut(tween(CONTROLS_FADE_MS)),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                // 底部渐变遮罩：提升控件在亮画面上的可读性
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(240.dp)
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Transparent, Color.Black.copy(alpha = 0.55f)),
                            ),
                        ),
                )

                // 顶部右侧：静音开关
                FrostIconButton(
                    icon = if (muted) {
                        Icons.AutoMirrored.Filled.VolumeOff
                    } else {
                        Icons.AutoMirrored.Filled.VolumeUp
                    },
                    contentDescription = stringResource(
                        if (muted) R.string.image_viewer_unmute else R.string.image_viewer_mute,
                    ),
                    onClick = viewModel::toggleMute,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .statusBarsPadding()
                        .padding(8.dp),
                )

                VideoControls(
                    state = state,
                    positionMsFlow = viewModel.positionMs,
                    durationMs = durationMs,
                    onTogglePlay = viewModel::togglePlayPause,
                    onSeek = viewModel::seekTo,
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
        }
    }
}

/**
 * 视频浮层控件：圆角磨砂面板内单行「播放/暂停 · 当前时间 · 进度条 · 总时长」。
 *
 * 进度条样式与交互对齐完整播放器：拖动中放大轨道/拇指并只更新本地预览与时间显示，
 * 松手才落点 seek，避免拖动中反复 seek 触发缓冲。
 */
@Composable
private fun VideoControls(
    state: PlaybackState,
    positionMsFlow: StateFlow<Long>,
    durationMs: Long,
    onTogglePlay: () -> Unit,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val positionMs by positionMsFlow.collectAsStateWithLifecycle()
    val duration = durationMs.coerceAtLeast(1L)
    val positionFraction = (positionMs.toFloat() / duration).coerceIn(0f, 1f)
    val isPlaying = state is PlaybackState.Playing

    // 拖动中及松手后短暂保留目标进度：避免 seek 落地前进度条先弹回旧位置
    var dragPreviewFraction by remember { mutableStateOf<Float?>(null) }
    var releaseHold by remember { mutableIntStateOf(0) }
    LaunchedEffect(releaseHold) {
        if (releaseHold > 0) {
            delay(VIEWER_SEEK_HOLD_MS)
            dragPreviewFraction = null
        }
    }
    val shownFraction = dragPreviewFraction ?: positionFraction
    val shownMs = if (dragPreviewFraction != null) {
        (shownFraction * duration).toLong()
    } else {
        positionMs
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(bottom = 28.dp)
            .frostPanel(RoundedCornerShape(24.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FilledIconButton(
            onClick = onTogglePlay,
            modifier = Modifier.size(44.dp),
            colors = IconButtonDefaults.filledIconButtonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            ),
        ) {
            Icon(
                imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                contentDescription = stringResource(
                    if (isPlaying) R.string.image_viewer_pause else R.string.image_viewer_play,
                ),
                modifier = Modifier.size(24.dp),
            )
        }
        Spacer(Modifier.width(12.dp))
        Text(
            text = formatDuration(shownMs),
            color = Color.White.copy(alpha = 0.92f),
            style = MaterialTheme.typography.labelMedium,
        )
        Spacer(Modifier.width(8.dp))
        ViewerProgressBar(
            positionFraction = shownFraction,
            onSeek = { fraction -> onSeek((fraction * duration).toLong()) },
            onDragFractionChange = { fraction ->
                if (fraction != null) {
                    dragPreviewFraction = fraction
                    releaseHold = 0
                } else {
                    releaseHold++
                }
            },
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = formatDuration(durationMs),
            color = Color.White.copy(alpha = 0.92f),
            style = MaterialTheme.typography.labelMedium,
        )
    }
}

/**
 * 查看器内的视频进度条，视觉与交互对齐完整播放器的 `PlayerProgressBar`：
 * 两端留白 + 4dp 轨道（按住加粗到 6dp）+ 三层圆点拇指（按住放大 1.25 倍并带光晕）；
 * 拖动中只做本地预览，松手才回调一次 [onSeek]。
 */
@Composable
private fun ViewerProgressBar(
    positionFraction: Float,
    onSeek: (Float) -> Unit,
    onDragFractionChange: (Float?) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val isDragging = remember { mutableStateOf(false) }
    var dragFraction by remember { mutableStateOf(0f) }
    val primary = MaterialTheme.colorScheme.primary
    val displayFraction = if (isDragging.value) dragFraction else positionFraction
    val pressProgress by animateFloatAsState(
        targetValue = if (isDragging.value) 1f else 0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow,
        ),
        label = "viewerProgressPress",
    )
    // pointerInput(Unit) 不会随重组更新闭包：回调必须取最新值
    val currentOnSeek by rememberUpdatedState(onSeek)
    val currentOnDragFractionChange by rememberUpdatedState(onDragFractionChange)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(ViewerProgressBarHeight)
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val padding = ViewerThumbPadding.toPx()
                    fun fractionOf(x: Float): Float {
                        val trackWidth = size.width - padding * 2f
                        if (trackWidth <= 0f) return 0f
                        return ((x - padding) / trackWidth).coerceIn(0f, 1f)
                    }
                    isDragging.value = true
                    dragFraction = fractionOf(down.position.x)
                    currentOnDragFractionChange(dragFraction)
                    down.consume()

                    var released = false
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) {
                            released = true
                            break
                        }
                        if (change.positionChanged()) {
                            dragFraction = fractionOf(change.position.x)
                            currentOnDragFractionChange(dragFraction)
                            change.consume()
                        }
                    }
                    isDragging.value = false
                    currentOnDragFractionChange(null)
                    if (released) currentOnSeek(dragFraction)
                }
            },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val paddingPx = ViewerThumbPadding.toPx()
            val trackWidth = (size.width - paddingPx * 2f).coerceAtLeast(0f)
            val centerY = size.height / 2f
            val trackHeight = lerp(
                ViewerTrackHeight.toPx(),
                ViewerTrackHeight.toPx() * 1.5f,
                pressProgress.coerceIn(0f, 1f),
            )
            val corner = trackHeight / 2f
            val trackTop = centerY - trackHeight / 2f

            drawRoundRect(
                color = Color.White.copy(alpha = 0.12f),
                topLeft = Offset(paddingPx, trackTop),
                size = Size(trackWidth, trackHeight),
                cornerRadius = CornerRadius(corner, corner),
            )

            val display = displayFraction.coerceIn(0f, 1f)
            if (display > 0f) {
                drawRoundRect(
                    brush = Brush.horizontalGradient(
                        colors = listOf(primary, primary),
                        startX = paddingPx,
                        endX = paddingPx + trackWidth * display,
                    ),
                    topLeft = Offset(paddingPx, trackTop),
                    size = Size(trackWidth * display, trackHeight),
                    cornerRadius = CornerRadius(corner, corner),
                )
            }

            val thumbCenter = Offset(paddingPx + trackWidth * display, centerY)
            val thumbScale = 1f + 0.25f * pressProgress
            if (pressProgress > 0f) {
                drawCircle(
                    color = primary.copy(alpha = 0.18f * pressProgress.coerceIn(0f, 1f)),
                    radius = 8.dp.toPx() * thumbScale * 1.8f,
                    center = thumbCenter,
                )
            }
            drawCircle(
                color = Color.White,
                radius = 7.dp.toPx() * thumbScale,
                center = thumbCenter,
            )
            drawCircle(
                color = primary,
                radius = 6.dp.toPx() * thumbScale,
                center = thumbCenter,
            )
            drawCircle(
                color = Color.White,
                radius = 5.dp.toPx() * thumbScale,
                center = thumbCenter,
            )
        }
    }
}

/** 圆形磨砂图标按钮：暗色半透明底 + 发丝描边，用于视频浮层。 */
@Composable
private fun FrostIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    containerSize: Dp = 44.dp,
    iconSize: Dp = 24.dp,
) {
    Box(
        modifier = modifier
            .size(containerSize)
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.45f))
            .border(1.dp, Color.White.copy(alpha = 0.14f), CircleShape)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = Color.White.copy(alpha = if (enabled) 0.95f else 0.32f),
            modifier = Modifier.size(iconSize),
        )
    }
}

/** 视频浮层的磨砂面板：暗色半透明底 + 发丝描边（沿用应用玻璃语言）。 */
private fun Modifier.frostPanel(shape: RoundedCornerShape): Modifier = this
    .clip(shape)
    .background(Color.Black.copy(alpha = 0.45f), shape)
    .border(1.dp, Color.White.copy(alpha = 0.14f), shape)

/**
 * 单页可缩放图片。
 *
 * 手势优先级：
 * 1. [detectTapGestures]：单击切换浏览浮层（[onTap]），双击在 1x / [DOUBLE_TAP_SCALE] 间以双击点为锚点缩放
 * 2. [awaitEachGesture]：双指缩放以两指中心为锚点，缩放 > 1x 时单指平移，平移/缩放均限制在图片边界内
 *
 * 缩放/平移状态在 [graphicsLayer] 的 lambda 中延迟读取，避免每一帧手势都触发整页重组。
 * Coil 请求按 [imageModel] remember，避免重组时反复重建请求打断加载。
 */
@Composable
private fun ZoomableImagePage(
    file: StorageFile,
    loadImage: suspend (StorageFile) -> ImageModel?,
    onTap: () -> Unit,
) {
    var imageModel by remember(file.path) { mutableStateOf<ImageModel?>(null) }
    var isLoading by remember(file.path) { mutableStateOf(true) }
    var loadError by remember(file.path) { mutableStateOf(false) }
    // Coil 解码/取图失败与重试（与 loadImage 失败区分：前者 imageModel 非空）
    var decodeFailed by remember(file.path) { mutableStateOf(false) }
    var retryKey by remember(file.path) { mutableIntStateOf(0) }

    LaunchedEffect(file.path, retryKey) {
        isLoading = true
        loadError = false
        decodeFailed = false
        imageModel = loadImage(file)
        isLoading = false
        if (imageModel == null) loadError = true
    }

    var scale by remember(file.path) { mutableFloatStateOf(1f) }
    var offset by remember(file.path) { mutableStateOf(Offset.Zero) }
    // 图片内容尺寸（px）与视口尺寸（px），用于计算缩放后的平移边界
    var contentSize by remember(file.path) { mutableStateOf(IntSize.Zero) }
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    val scope = rememberCoroutineScope()
    var zoomAnimJob by remember(file.path) { mutableStateOf<Job?>(null) }
    val currentOnTap by rememberUpdatedState(onTap)

    // 将平移限制在图片边界内：图片放大后允许拖到边缘，但不露出空白
    fun clampOffset(newScale: Float, target: Offset): Offset {
        val vw = viewportSize.width.toFloat()
        val vh = viewportSize.height.toFloat()
        if (vw <= 0f || vh <= 0f) return Offset.Zero
        val iw = contentSize.width.toFloat()
        val ih = contentSize.height.toFloat()
        val (dispW, dispH) = if (iw > 0f && ih > 0f) {
            val fit = min(vw / iw, vh / ih)
            iw * fit to ih * fit
        } else {
            vw to vh
        }
        val maxX = ((dispW * newScale - vw) / 2f).coerceAtLeast(0f)
        val maxY = ((dispH * newScale - vh) / 2f).coerceAtLeast(0f)
        return Offset(
            target.x.coerceIn(-maxX, maxX),
            target.y.coerceIn(-maxY, maxY),
        )
    }

    // 以 focal（视口坐标）为锚点缩放：锚点下的画面内容保持不动
    fun zoomAround(focal: Offset, targetScale: Float): Pair<Float, Offset> {
        val newScale = targetScale.coerceIn(1f, MAX_SCALE)
        val ratio = newScale / scale
        val f = Offset(focal.x - viewportSize.width / 2f, focal.y - viewportSize.height / 2f)
        val newOffset = Offset(
            f.x * (1f - ratio) + offset.x * ratio,
            f.y * (1f - ratio) + offset.y * ratio,
        )
        return newScale to clampOffset(newScale, newOffset)
    }

    // 视口/图片尺寸变化（旋转、窗口调整）时重新约束平移，避免露白
    LaunchedEffect(viewportSize, contentSize) {
        offset = clampOffset(scale, offset)
    }

    val context = LocalContext.current
    // 只随数据源变化重建 Coil 请求：重组（如缩放状态）不再反复 new ImageRequest
    val coilModel = remember(imageModel, context) {
        when (val m = imageModel) {
            null -> null
            is ImageModel.Url -> {
                if (m.headers.isEmpty()) {
                    m.url
                } else {
                    val headers = NetworkHeaders.Builder()
                        .apply { m.headers.forEach { (k, v) -> set(k, v) } }
                        .build()
                    ImageRequest.Builder(context)
                        .data(m.url)
                        .httpHeaders(headers)
                        .build()
                }
            }
            is ImageModel.Bytes -> m.bytes
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onSizeChanged { viewportSize = it }
            .pointerInput(file.path) {
                detectTapGestures(
                    onTap = { currentOnTap() },
                    onDoubleTap = { tapOffset ->
                        zoomAnimJob?.cancel()
                        val targetScale = if (scale > 1.05f) 1f else DOUBLE_TAP_SCALE
                        val (endScale, endOffset) = zoomAround(tapOffset, targetScale)
                        val startScale = scale
                        val startOffset = offset
                        zoomAnimJob = scope.launch {
                            animate(
                                initialValue = 0f,
                                targetValue = 1f,
                                animationSpec = tween(DOUBLE_TAP_ANIM_MS),
                            ) { t, _ ->
                                val s = lerp(startScale, endScale, t)
                                scale = s
                                offset = clampOffset(s, Offset(lerp(startOffset.x, endOffset.x, t), lerp(startOffset.y, endOffset.y, t)))
                            }
                        }
                    },
                )
            }
            // 双指缩放（以两指中心为锚点）+ 单指平移（scale > 1 时消费事件阻止 Pager 切页）
            .pointerInput(file.path) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    zoomAnimJob?.cancel()
                    do {
                        val event = awaitPointerEvent()
                        val zoom = event.calculateZoom()
                        val pan = event.calculatePan()
                        val pressedCount = event.changes.count { it.pressed }

                        if (zoom != 1f) {
                            val focal = event.calculateCentroid(useCurrent = false)
                            val (newScale, newOffset) = zoomAround(focal, scale * zoom)
                            scale = newScale
                            offset = clampOffset(newScale, newOffset + pan)
                            event.changes.forEach { it.consume() }
                        } else if (scale > 1f && pan != Offset.Zero) {
                            offset = clampOffset(scale, offset + pan)
                            event.changes.forEach { it.consume() }
                        } else if (pressedCount >= 2) {
                            // 双指同向平移：消费事件，避免误触发 Pager 翻页
                            event.changes.forEach { it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val showError = loadError || decodeFailed
        when {
            isLoading -> CircularProgressIndicator(color = Color.White)
            showError -> Column(
                modifier = Modifier
                    .clickable {
                        decodeFailed = false
                        retryKey++
                    }
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = stringResource(R.string.image_viewer_load_error),
                    color = Color.White.copy(alpha = 0.7f),
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.retry),
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.labelLarge,
                )
            }
            coilModel != null -> {
                key(retryKey) {
                    AsyncImage(
                        model = coilModel,
                        contentDescription = file.name,
                        contentScale = ContentScale.Fit,
                        onSuccess = { state ->
                            val intrinsic = state.painter.intrinsicSize
                            if (intrinsic.width > 0f && intrinsic.height > 0f) {
                                contentSize = IntSize(
                                    intrinsic.width.roundToInt(),
                                    intrinsic.height.roundToInt(),
                                )
                            }
                        },
                        onError = { decodeFailed = true },
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                scaleX = scale
                                scaleY = scale
                                translationX = offset.x
                                translationY = offset.y
                            },
                    )
                }
            }
        }
    }
}

/** 把毫秒格式化为 `mm:ss`（超过 1 小时为 `h:mm:ss`）。 */
private fun formatDuration(ms: Long): String {
    if (ms <= 0L) return "00:00"
    val totalSeconds = ms / 1000
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }
}

/** 最大缩放倍数。 */
private const val MAX_SCALE = 5f

/** 双击放大的目标倍数。 */
private const val DOUBLE_TAP_SCALE = 3f

/** 双击缩放动画时长（ms）。 */
private const val DOUBLE_TAP_ANIM_MS = 220

/** 视频浮层控件淡入淡出时长（ms）。 */
private const val CONTROLS_FADE_MS = 200

/** 浏览浮层（顶栏/页码）淡入淡出时长（ms）。 */
private const val CHROME_FADE_MS = 180

/** 播放中视频浮层控件自动隐藏的静置时长（ms）。 */
private const val CONTROLS_AUTO_HIDE_MS = 3_500L

/** 查看器视频进度条：触摸区高度 / 两端留白 / 静置轨道高度。 */
private val ViewerProgressBarHeight = 24.dp
private val ViewerThumbPadding = 10.dp
private val ViewerTrackHeight = 4.dp

/** 松手后保留拖动预览位置的时长（ms），避免 seek 落地前进度条先弹回旧位置。 */
private const val VIEWER_SEEK_HOLD_MS = 450L
