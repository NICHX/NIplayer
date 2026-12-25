package com.nichx.niplayer

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.WindowCompat
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.nichx.niplayer.common.message.AppMessageController
import com.nichx.niplayer.common.permission.LocalNetworkPermission
import com.nichx.niplayer.common.startup.StartupTrace
import kotlinx.coroutines.delay
import com.nichx.niplayer.datastore.BackgroundSettings
import com.nichx.niplayer.datastore.LanguageSettings
import com.nichx.niplayer.datastore.ThemeSettings
import com.nichx.niplayer.datastore.GlassSettings
import com.nichx.niplayer.designsystem.components.AppMessageHost
import com.nichx.niplayer.designsystem.components.LocalGeneratedCoverFont
import com.nichx.niplayer.designsystem.components.LocalNiBackdrop
import com.nichx.niplayer.designsystem.components.LocalNiCustomBackground
import com.nichx.niplayer.designsystem.components.LocalNiGlassOpacity
import com.nichx.niplayer.designsystem.motion.LocalNiReduceMotion
import com.nichx.niplayer.designsystem.motion.rememberNiReduceMotion
import com.nichx.niplayer.designsystem.components.LocalNiGlassPanelOpacity
import com.nichx.niplayer.designsystem.components.LocalNiGlassTopBarOpacity
import com.nichx.niplayer.designsystem.components.LocalAppMessageController
import com.nichx.niplayer.designsystem.components.NiBackgroundImage
import com.nichx.niplayer.designsystem.components.NiCustomBackground
import com.nichx.niplayer.designsystem.components.NiGlassOverlayHost
import com.nichx.niplayer.designsystem.components.NiSnackbarDefaults
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.CompositionLocalProvider
import com.nichx.niplayer.designsystem.components.NiInfoDialog
import com.nichx.niplayer.designsystem.theme.NiScheme
import com.nichx.niplayer.designsystem.theme.NiTheme
import com.nichx.niplayer.feature.home.homeNavGraph
import com.nichx.niplayer.feature.home.rememberHomeNavGraphState
import com.nichx.niplayer.feature.home.update.UpdateHost
import com.nichx.niplayer.feature.player.playerNavGraph
import com.nichx.niplayer.common.request.ScreenRequestStore
import com.nichx.niplayer.common.request.put
import com.nichx.niplayer.feature.player.AudioPlaybackManager
import com.nichx.niplayer.feature.player.MusicBar
import com.nichx.niplayer.feature.player.LyricWidgetProvider
import com.nichx.niplayer.feature.player.PlayerActivity
import com.nichx.niplayer.navigation.NiNavHost
import com.nichx.niplayer.navigation.Routes
import com.nichx.niplayer.player.kernel.NxMediaSource
import com.nichx.niplayer.player.kernel.PlaybackRequest
import com.nichx.niplayer.player.kernel.isAudioFile
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject lateinit var audioPlaybackManager: AudioPlaybackManager

    @Inject lateinit var appMessageController: AppMessageController

    @Inject lateinit var requestStore: ScreenRequestStore

    /**
     * 被其他软件调用时暂存的待播放媒体。
     *
     * onCreate（冷启动）/ onNewIntent（已在前台）解析外部 Intent 后写入此状态，
     * 由 Compose 内的 LaunchedEffect 消费——此刻导航控制器已就绪，可安全路由到
     * 视频播放器（PlayerActivity）或音频播放页（AUDIO_PLAYER）。
     */
    private var pendingExternalMedia by mutableStateOf<ExternalMediaRequest?>(null)

    /** 桌面歌词小组件点击后请求打开音频播放页。 */
    private var pendingOpenAudioPlayer by mutableStateOf(false)

    /**
     * 启动权限请求器（Activity Result API）。
     *
     * 用 [ActivityResultContracts.RequestMultiplePermissions] 取代已废弃的
     * [onRequestPermissionsResult]：媒体读取与本地网络权限必须**一次提交**——
     * `requestPermissions` 同一时刻只接受一个请求，分两次时后者会被静默丢弃。
     */
    private val startupPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { result ->
        // 本地网络权限被拒：局域网 TCP 只会表现为超时，明确告知用户而非静默失败。
        if (result[Manifest.permission.ACCESS_LOCAL_NETWORK] == false) {
            appMessageController.postInfo(getString(R.string.access_local_network_permission_denied))
        }
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LanguageSettings.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        StartupTrace.mark("activity.onCreate")
        // 被其他软件调用（冷启动）：解析外部 Intent，待 UI 就绪后路由到播放器。
        // 仅在首次创建时处理，避免配置变更重建时重复触发播放。
        if (savedInstanceState == null) {
            handleExternalIntent(intent)
            if (intent?.getBooleanExtra(LyricWidgetProvider.EXTRA_OPEN_AUDIO_PLAYER, false) == true) {
                pendingOpenAudioPlayer = true
            }
        }
        enableEdgeToEdge()
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window?.isNavigationBarContrastEnforced = false
        }
        requestStartupPermissions()
        setContent {
            val themeConfig by ThemeSettings.themeFlow.collectAsStateWithLifecycle()
            // 液态玻璃不透明度：收集设置改动，经 LocalNiGlassOpacity 下发到全部底部玻璃浮层（导航栏等）
            val glassOpacity by GlassSettings.opacityFlow.collectAsStateWithLifecycle()
            // 顶栏不透明度：与导航栏分开设置，经 LocalNiGlassTopBarOpacity 下发
            val glassTopBarOpacity by GlassSettings.topBarOpacityFlow.collectAsStateWithLifecycle()
            // 面板（对话框/菜单）不透明度：与薄浮层分开设置，经 LocalNiGlassPanelOpacity 下发
            val glassPanelOpacity by GlassSettings.panelOpacityFlow.collectAsStateWithLifecycle()
            // 减少动态效果：应用内设置 ∪ 系统动画倍率（无障碍/开发者选项把动画关掉时同样生效）
            val reduceMotionSetting by GlassSettings.reduceMotionFlow.collectAsStateWithLifecycle()
            val reduceMotion = rememberNiReduceMotion(reduceMotionSetting)
            // 自定义背景图：路径 + 不透明度，绘制在内容层最底部，经 LocalNiCustomBackground 下发
            // （视频播放器为独立 PlayerActivity，天然不受此处影响，符合"不含播放器"的生效范围）
            val backgroundImagePath by BackgroundSettings.imagePathFlow.collectAsStateWithLifecycle()
            val backgroundOpacity by BackgroundSettings.opacityFlow.collectAsStateWithLifecycle()
            val backgroundCardOpacity by BackgroundSettings.cardOpacityFlow.collectAsStateWithLifecycle()
            val darkTheme = when (themeConfig.mode) {
                ThemeSettings.Mode.LIGHT -> false
                ThemeSettings.Mode.DARK -> true
                ThemeSettings.Mode.SYSTEM -> isSystemInDarkTheme()
            }
            // 自定义背景需在 NiTheme 之上提供：NiTheme 依此决定卡片表面是否半透明，
            // 各页面骨架（NiScaffold）也依此绘制背景图并透出
            val customBackground = backgroundImagePath?.let {
                NiCustomBackground(
                    imagePath = it,
                    opacity = backgroundOpacity,
                    cardOpacity = backgroundCardOpacity,
                )
            }
            CompositionLocalProvider(
                LocalNiCustomBackground provides customBackground,
                // 生成封面的字体：用户自选字体（设置 → 音频播放器设置 → 外观）在此解析一次并下发，
                // 设计系统组件只读 LocalGeneratedCoverFont，不必依赖数据层
                LocalGeneratedCoverFont provides rememberGeneratedCoverFont(),
            ) {
            NiTheme(
                darkTheme = darkTheme,
                // A1 修复：datastore 只存序号，在 UI 边界还原为配色方案枚举
                scheme = NiScheme.fromKey(themeConfig.schemeKey),
            ) {
                // O-12：上次崩溃日志提示。日志在 Application 后台线程读取（不阻塞冷启动），
                // 这里订阅；取到即弹窗，用户忽略后本会话不再重复弹（rememberSaveable 跨旋转保留）。
                val startupCrashLog by (application as NiApplication)
                    .previousCrashLog.collectAsStateWithLifecycle()
                var crashLogDismissed by rememberSaveable { mutableStateOf(false) }
                val crashLog = startupCrashLog.takeIf { !crashLogDismissed }
                crashLog?.let { log ->
                    val crashDialogTitle = stringResource(R.string.crash_dialog_title)
                    val crashDialogIgnore = stringResource(R.string.crash_dialog_ignore)
                    val crashLogCopied = stringResource(R.string.crash_log_copied)
                    val crashLogSaved = stringResource(R.string.crash_log_saved)
                    val crashDialogCopy = stringResource(R.string.crash_dialog_copy)
                    val crashDialogSaveAsTxt = stringResource(R.string.crash_dialog_save_as_txt)
                    // 日志查看区最大高度：窗口的 50%，日志过长时在弹窗内滚动，避免弹窗撑满全屏
                    val maxLogHeight = with(LocalDensity.current) {
                        (LocalWindowInfo.current.containerSize.height * 0.5f).toDp()
                    }
                    // SAF 保存崩溃日志为 txt 文件
                    val saveCrashLauncher = rememberLauncherForActivityResult(
                        ActivityResultContracts.CreateDocument("text/plain")
                    ) { uri: Uri? ->
                        if (uri != null) {
                            val saved = runCatching {
                                contentResolver.openOutputStream(uri)?.use {
                                    it.write(log.toByteArray(Charsets.UTF_8))
                                } != null
                            }.getOrDefault(false)
                            if (saved) Toast.makeText(this, crashLogSaved, Toast.LENGTH_SHORT).show()
                        }
                    }
                    NiInfoDialog(
                        title = crashDialogTitle,
                        onDismiss = { crashLogDismissed = true },
                        actions = {
                            TextButton(onClick = { crashLogDismissed = true }) { Text(crashDialogIgnore) }
                            TextButton(onClick = {
                                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE)
                                    as ClipboardManager
                                clipboard.setPrimaryClip(ClipData.newPlainText("crash_log", log))
                                Toast.makeText(this, crashLogCopied, Toast.LENGTH_SHORT).show()
                            }) { Text(crashDialogCopy) }
                            TextButton(onClick = {
                                val name = "niplayer_crash_${
                                    SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(Date())
                                }.txt"
                                saveCrashLauncher.launch(name)
                            }) { Text(crashDialogSaveAsTxt) }
                        },
                    ) {
                        Text(
                            text = log,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier
                                .heightIn(max = maxLogHeight)
                                .verticalScroll(rememberScrollState()),
                        )
                    }
                }
                // UX-1 修复（2026-09-22）：POST_NOTIFICATIONS 此前**只在 manifest 声明、
                // 从未在运行时请求** —— Android 13+ 上用户从未被询问，系统默认视为拒绝，
                // 于是后台音频播放时通知栏与锁屏**不显示媒体控制卡**。
                // 前台服务本身能跑（不会崩），但「后台可控」这一核心能力对用户是隐形的。
                //
                // 请求时机刻意**不放在启动时**：用户刚打开 App 就被要权限、且无理由说明，
                // 正是本报告批评的反模式。改为**首次真正开始播放音频时**请求 ——
                // 此刻「后台播放控制」的需求对用户是自明的。
                // 被拒后不再反复弹（系统在两次拒绝后也会自动静默），改为提示可去系统设置开启。
                val isAudioPlaying by audioPlaybackManager.isPlaying.collectAsStateWithLifecycle()
                var notificationPermissionAsked by rememberSaveable { mutableStateOf(false) }
                val notificationPermissionLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestPermission(),
                ) { granted ->
                    if (!granted) {
                        appMessageController.postInfo(
                            getString(R.string.audio_notification_permission_denied),
                        )
                    }
                }
                LaunchedEffect(isAudioPlaying) {
                    if (!isAudioPlaying || notificationPermissionAsked) return@LaunchedEffect
                    // 仅 Android 13（API 33）起需要运行时请求该权限
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return@LaunchedEffect
                    notificationPermissionAsked = true
                    val granted = ContextCompat.checkSelfPermission(
                        this@MainActivity,
                        Manifest.permission.POST_NOTIFICATIONS,
                    ) == PackageManager.PERMISSION_GRANTED
                    if (!granted) {
                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }

                // 版本检测：启动自动检查（24h 节流，静默失败），有更新时弹窗提示。
                // A2 修复：宿主逻辑自持于 :feature:home，:app 不再 import UpdateViewModel / UpdateDialogHost
                UpdateHost()

                val bgColor = MaterialTheme.colorScheme.background.toArgb()
                val activityWindow = window
                SideEffect {
                    activityWindow?.setBackgroundDrawable(ColorDrawable(bgColor))
                    val insetsController = activityWindow?.let {
                        WindowCompat.getInsetsController(it, it.decorView)
                    }
                    insetsController?.isAppearanceLightStatusBars = !darkTheme
                    insetsController?.isAppearanceLightNavigationBars = !darkTheme
                }
                val navController = rememberNavController()
                // 视频播放器已迁移为独立 Activity（PlayerActivity），经 startActivity 窗口级滑入；
                // 音频播放器保持导航内（AUDIO_PLAYER 路由 + 音乐条/均衡器整套 UX 不变）
                val navigateToPlayer: (Boolean) -> Unit = { isAudio ->
                    if (isAudio) {
                        navController.navigate(Routes.Player.AUDIO_PLAYER)
                    } else {
                        startActivity(Intent(this, PlayerActivity::class.java))
                    }
                }

                // 被其他软件调用：外部 Intent 解析结果（pendingExternalMedia）在此——导航
                // 控制器已就绪时——投递播放请求并路由到视频/音频播放器。
                LaunchedEffect(pendingExternalMedia) {
                    val media = pendingExternalMedia ?: return@LaunchedEffect
                    pendingExternalMedia = null
                    requestStore.put(
                        PlaybackRequest(
                            source = NxMediaSource.Local(
                                uri = media.uri,
                                mediaId = media.uri.toString(),
                            ),
                            title = media.title,
                            isAudio = media.isAudio,
                        )
                    )
                    navigateToPlayer(media.isAudio)
                }
                LaunchedEffect(pendingOpenAudioPlayer) {
                    if (!pendingOpenAudioPlayer) return@LaunchedEffect
                    pendingOpenAudioPlayer = false
                    if (navController.currentBackStackEntry?.destination?.route != Routes.Player.AUDIO_PLAYER) {
                        navController.navigate(Routes.Player.AUDIO_PLAYER)
                    }
                }
                // A2 修复：外部页（搜索/快速访问）请求在媒体库 tab 打开文件浏览的待办状态，
                // 已下沉到 :feature:home 的 HomeNavGraphState（跨路由存活）
                val homeNavState = rememberHomeNavGraphState()
                val currentBackStackEntry by navController.currentBackStackEntryAsState()
                val isPlayerScreen =
                    currentBackStackEntry?.destination?.route == Routes.Player.AUDIO_PLAYER ||
                            // 均衡器是播放器的子页：从全屏播放器进入时不显示 musicbar，
                            // 否则用户会误点 musicbar 再次进播放器，导致返回栈错乱
                            currentBackStackEntry?.destination?.route == Routes.Settings.EQUALIZER

                // 文件浏览多选态：由 HomeScreen 上抛，多选时隐藏音乐条，避免与多选操作栏堆叠
                var fileBrowserMultiSelect by remember { mutableStateOf(false) }

                CompositionLocalProvider(
                    LocalNiGlassOpacity provides glassOpacity,
                    LocalNiGlassTopBarOpacity provides glassTopBarOpacity,
                    LocalNiGlassPanelOpacity provides glassPanelOpacity,
                    LocalNiReduceMotion provides reduceMotion,
                    LocalAppMessageController provides appMessageController,
                ) {
                    // 液态玻璃 backdrop 源：捕获全部页面内容，供同窗口玻璃面板（NiGlassBottomSheet）真模糊
                    val windowBackground = MaterialTheme.colorScheme.background
                    val glassBackdrop = rememberLayerBackdrop {
                        drawRect(windowBackground)
                        drawContent()
                    }
                    CompositionLocalProvider(LocalNiBackdrop provides glassBackdrop) {
                    // 冷启动预热：首帧稳定后触发一次主内容重绘，提前完成 glass backdrop 捕获与
                    // 渲染管道 / shader 编译，减少用户头几次切换 tab 时的掉帧
                    var prewarmStep by remember { mutableStateOf(0) }
                    LaunchedEffect(Unit) {
                        withFrameNanos { }  // 等首帧
                        // 首帧已上屏：记录 TTFD 节点，并通知系统移除启动窗口（结束搜索上报）
                        StartupTrace.mark("first frame")
                        this@MainActivity.reportFullyDrawn()
                        delay(220)          // 等启动初始化稳定
                        prewarmStep = 1     // 触发一次主内容 / glass backdrop 重绘
                    }
                    Box(modifier = Modifier.fillMaxSize()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            // 订阅 prewarmStep 以触发一次性重绘（冷启动预热 glass backdrop）
                            .drawBehind { if (prewarmStep != 0) {} }
                            .layerBackdrop(glassBackdrop),
                    ) {
                    // 自定义背景图：绘制在内容层底部（页面容器透明处透出），并作为 glass backdrop
                    // 的一部分被玻璃浮层模糊采样。置于 NavHost 之外——不参与 Tab 切换的透明度动画，
                    // 避免切换时背景图随之淡入淡出导致闪白
                    customBackground?.let { bg ->
                        NiBackgroundImage(
                            imagePath = bg.imagePath,
                            opacity = bg.opacity,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    // A2 架构修复：路由由各 feature 自己注册（homeNavGraph / playerNavGraph），
                    // :app 只负责装配与提供宿主侧能力，不再逐个 import feature 的屏幕
                    NiNavHost(
                        navController = navController,
                    ) {
                        homeNavGraph(
                            navController = navController,
                            state = homeNavState,
                            onFileBrowserMultiSelectChanged = { fileBrowserMultiSelect = it },
                            onPlayMedia = navigateToPlayer,
                            onApplyEqualizerToPlayer = { audioPlaybackManager.applyEqualizerSettings() },
                            onApplyEqualizerLive = { audioPlaybackManager.applyEqualizerLive() },
                            onApplyUsbBitPerfectSettings = { audioPlaybackManager.applyUsbBitPerfectSettings() },
                            usbBitPerfectState = audioPlaybackManager.usbBitPerfectStatus,
                        )
                        playerNavGraph(
                            navController = navController,
                            audioPlaybackManager = audioPlaybackManager,
                            onOpenEqualizer = { navController.navigate(Routes.Settings.EQUALIZER) },
                        )
                    }

                    MusicBar(
                        playbackManager = audioPlaybackManager,
                        onNavigateToPlayer = {
                            navController.navigate(Routes.Player.AUDIO_PLAYER)
                        },
                        // 播放器页或文件浏览多选态下隐藏音乐条
                        visible = !isPlayerScreen && !fileBrowserMultiSelect,
                    )
                    }

                    // 全局统一 Snackbar 宿主：跨导航存活，消息从 AppMessageController 全局总线收集，
                    // 播放器全屏页音乐条隐藏时取消底部抬升，避免通知上浮。
                    // 置于 backdrop 捕获层之外（与弹窗/底栏一致），使 snackbar 能 drawBackdrop 真磨砂。
                    AppMessageHost(
                        controller = appMessageController,
                        bottomObstruction =
                            if (isPlayerScreen) 0.dp
                            else NiSnackbarDefaults.MINI_PLAYER_OBSTRUCTION,
                    )

                    // 玻璃浮层宿主：渲染 NiGlassOverlay 栈（位于 backdrop 捕获层之外，避免循环采样）
                    NiGlassOverlayHost()
                    }
                    }
                }
            }
            }
        }
    }

    /**
     * 被其他软件调用（已在前台/后台）：接收新的外部 Intent 并路由到播放器。
     *
     * 仅当此 Activity 为 singleTask 且已存在实例时才会回调（见 AndroidManifest）。
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleExternalIntent(intent)
        if (intent.getBooleanExtra(LyricWidgetProvider.EXTRA_OPEN_AUDIO_PLAYER, false)) {
            pendingOpenAudioPlayer = true
        }
    }

    /**
     * 解析外部 Intent（[Intent.ACTION_VIEW] / [Intent.ACTION_SEND]），暂存待播放媒体。
     *
     * 读取 `EXTRA_STREAM`（分享）或 `data`（打开）中的单个媒体 Uri，结合 MIME / 扩展名
     * 预判音视频类型，交由 Compose 内的 LaunchedEffect 完成实际播放路由。
     */
    private fun handleExternalIntent(intent: Intent?) {
        val uri = extractExternalMediaUri(intent) ?: return
        val title = queryDisplayName(uri) ?: uri.lastPathSegment ?: "media"
        val mime = intent?.type?.takeIf { it.isNotBlank() } ?: contentResolver.getType(uri)
        val isAudio = when {
            mime?.startsWith("audio/") == true -> true
            mime?.startsWith("video/") == true -> false
            else -> isAudioFile(title)
        }
        pendingExternalMedia = ExternalMediaRequest(uri = uri, title = title, isAudio = isAudio)
    }

    /** 从外部 Intent 中取出单个媒体 Uri；ACTION_VIEW 取 data，ACTION_SEND 取 EXTRA_STREAM。 */
    private fun extractExternalMediaUri(intent: Intent?): Uri? = when (intent?.action) {
        Intent.ACTION_VIEW -> intent.data
        Intent.ACTION_SEND ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri
            }
        else -> null
    }

    /** 查询 content:// Uri 的显示名（DISPLAY_NAME 列），用于播放标题。 */
    private fun queryDisplayName(uri: Uri): String? = runCatching {
        if (uri.scheme != "content") return@runCatching null
        contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME),
            null,
            null,
            null,
        )?.use { cursor ->
            val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
        }
    }.getOrNull()

    /**
     * 启动时一次性申请媒体读取 + 本地网络访问权限。
     *
     * 关键：两者必须在**同一次**请求中提交（[startupPermissionLauncher] 的
     * [ActivityResultContracts.RequestMultiplePermissions]）。分两次提交时，第二组权限
     * 会被系统静默丢弃（不弹窗、回调为空），新装首启时本地网络权限请求正好被媒体权限
     * 请求挤掉，导致用户直接恢复含 SMB/WebDAV 媒体库的备份后无法连接局域网。
     *
     * 本地网络权限只在 Android 17+ 需要（见 [LocalNetworkPermission]）；用户在启动时拒绝后，
     * 仍可在添加/编辑 SMB、WebDAV 存储时按需再次申请（见 StoragePlusScreen）。
     */
    private fun requestStartupPermissions() {
        val permissions = buildList {
            add(
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    Manifest.permission.READ_MEDIA_VIDEO
                } else {
                    Manifest.permission.READ_EXTERNAL_STORAGE
                }
            )
            // Android 17 (API 37+)：本地网络访问（SMB/FTP/WebDAV 等局域网设备）
            LocalNetworkPermission.requiredPermission()?.let { add(it) }
        }.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (permissions.isNotEmpty()) {
            startupPermissionLauncher.launch(permissions.toTypedArray())
        }
    }
}

/**
 * 由其他软件调用（打开 / 分享）传入、待播放的单个媒体。
 *
 * `nonce` 保证多次相同内容的请求也能触发新的播放（Compose 状态按结构相等去重）。
 */
private data class ExternalMediaRequest(
    val uri: Uri,
    val title: String,
    val isAudio: Boolean,
    val nonce: Long = System.nanoTime(),
)


