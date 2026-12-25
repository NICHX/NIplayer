package com.nichx.niplayer.feature.player

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.app.PendingIntent
import androidx.core.app.NotificationCompat
import com.nichx.niplayer.datastore.PlayerSettings

/**
 * 锁屏歌词通知。
 *
 * Android 的 MediaSession / MediaStyle 通知没有公开的歌词字段，因此单独发一条
 * 低优先级、锁屏公开可见的常驻通知展示当前歌词行（有译文时在展开态一并显示）。
 * 使用系统原生 BigTextStyle，由系统/ROM 按自身通知样式渲染，避免自定义布局在
 * MIUI 等系统上出现「系统卡片里再套一层黑底卡片」的违和感。
 */
internal object LockScreenLyricNotifier {

    private const val CHANNEL_ID = "lock_screen_lyrics"
    private const val NOTIFICATION_ID = 1002
    private const val EXTRA_OPEN_AUDIO_PLAYER = "com.nichx.niplayer.extra.OPEN_AUDIO_PLAYER"

    /** 更新锁屏歌词；关闭或非播放状态时撤销通知。 */
    fun update(
        context: Context,
        title: String,
        line: String,
        translation: String?,
        isPlaying: Boolean,
    ) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (!PlayerSettings.lockScreenLyricEnabled || !isPlaying || title.isBlank()) {
            manager.cancel(NOTIFICATION_ID)
            return
        }
        if (!manager.areNotificationsEnabled()) {
            manager.cancel(NOTIFICATION_ID)
            return
        }
        ensureChannel(context, manager)

        val displayLine = line.ifBlank { context.getString(R.string.lock_screen_lyric_waiting) }
        val bigText = buildString {
            append(displayLine)
            if (!translation.isNullOrBlank()) {
                append('\n')
                append(translation)
            }
        }

        val launchIntent = context.packageManager.getLaunchIntentForPackage(context.packageName)
        val contentIntent = launchIntent?.apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(EXTRA_OPEN_AUDIO_PLAYER, true)
        }?.let {
            PendingIntent.getActivity(
                context,
                0,
                it,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_music)
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .setBigContentTitle(title)
                    .bigText(bigText),
            )
            .setContentTitle(title)
            .setContentText(displayLine)
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .apply { if (contentIntent != null) setContentIntent(contentIntent) }
            .build()
        manager.notify(NOTIFICATION_ID, notification)
    }

    /** 撤销锁屏歌词通知。 */
    fun cancel(context: Context) {
        context.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID)
    }

    private fun ensureChannel(context: Context, manager: NotificationManager) {
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.lock_screen_lyric_channel),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = context.getString(R.string.lock_screen_lyric_channel_desc)
            setShowBadge(false)
            lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
        }
        manager.createNotificationChannel(channel)
    }
}
