package com.nichx.niplayer.feature.player

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import com.nichx.niplayer.datastore.PlayerSettings

/**
 * 桌面歌词小组件：在桌面展示当前播放曲目与正在唱的一句歌词。
 *
 * 无需额外权限，由 [AudioPlaybackManager] 在播放推进时通过 [updateAll] 推送刷新；
 * 点击组件会尝试回到应用主界面。
 */
class LyricWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        val views = buildViews(context, title = "", lyric = "", isPlaying = false)
        appWidgetIds.forEach { id -> appWidgetManager.updateAppWidget(id, views) }
    }

    companion object {
        /** 点击小组件时请求应用打开音频播放页。 */
        const val EXTRA_OPEN_AUDIO_PLAYER = "com.nichx.niplayer.extra.OPEN_AUDIO_PLAYER"

        fun updateAll(context: Context, title: String, lyric: String, isPlaying: Boolean) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val ids = manager.getAppWidgetIds(ComponentName(context, LyricWidgetProvider::class.java))
            if (ids.isEmpty()) return
            val views = buildViews(context, title, lyric, isPlaying)
            ids.forEach { id -> manager.updateAppWidget(id, views) }
        }

        private fun buildViews(
            context: Context,
            title: String,
            lyric: String,
            isPlaying: Boolean,
        ): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_lyric)
            val displayTitle = title.ifBlank { context.getString(R.string.widget_lyric_title_empty) }
            val displayLyric = lyric.ifBlank {
                if (isPlaying) context.getString(R.string.widget_lyric_waiting) else context.getString(R.string.widget_lyric_empty)
            }
            views.setTextViewText(R.id.widget_lyric_title, displayTitle)
            views.setTextViewText(R.id.widget_lyric_line, displayLyric)
            views.setTextViewTextSize(
                R.id.widget_lyric_line,
                TypedValue.COMPLEX_UNIT_SP,
                PlayerSettings.lyricWidgetTextSizeSp.toFloat(),
            )
            views.setViewVisibility(R.id.widget_lyric_line, View.VISIBLE)
            val launchIntent = context.packageManager.getLaunchIntentForPackage(context.packageName)
            if (launchIntent != null) {
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                launchIntent.putExtra(EXTRA_OPEN_AUDIO_PLAYER, true)
                val pending = PendingIntent.getActivity(
                    context,
                    0,
                    launchIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                views.setOnClickPendingIntent(R.id.widget_lyric_root, pending)
            }
            return views
        }
    }
}
