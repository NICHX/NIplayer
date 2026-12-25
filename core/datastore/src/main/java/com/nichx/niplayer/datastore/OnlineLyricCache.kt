package com.nichx.niplayer.datastore

import android.content.Context
import java.io.File

/**
 * 全局在线歌词缓存（`filesDir/online_lyrics`）的统计与清理入口。
 *
 * 供缓存管理页与歌词持久化共用，避免目录名在两处漂移。
 */
object OnlineLyricCache {

    const val DIR_NAME = "online_lyrics"

    data class Stats(
        val fileCount: Int,
        val totalBytes: Long,
    )

    fun dir(context: Context): File = File(context.filesDir, DIR_NAME)

    fun stats(context: Context): Stats = runCatching {
        val files = dir(context).listFiles()?.filter { it.isFile && it.name.endsWith(".json") }.orEmpty()
        Stats(fileCount = files.size, totalBytes = files.sumOf { it.length() })
    }.getOrDefault(Stats(0, 0L))

    /** 删除全部已保存在线歌词，返回删除的条目数。 */
    fun clear(context: Context): Int = runCatching {
        val files = dir(context).listFiles()?.filter { it.isFile }.orEmpty()
        var deleted = 0
        files.forEach { if (it.delete()) deleted++ }
        deleted
    }.getOrDefault(0)
}
