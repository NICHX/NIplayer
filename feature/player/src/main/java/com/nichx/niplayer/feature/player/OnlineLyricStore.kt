package com.nichx.niplayer.feature.player

import android.content.Context
import com.nichx.niplayer.datastore.OnlineLyricCache
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * 某首曲目已选用的在线歌词。
 *
 * @property lyrics 已合并译文的最终 LRC 文本
 * @property provider 来源标识（LRCLIB / NETEASE / QQ_MUSIC）
 * @property title 候选歌名
 * @property artist 候选歌手
 * @property selected 上次是否正在使用在线歌词（决定重启后是否优先选中 ONLINE）
 */
internal data class SavedOnlineLyric(
    val lyrics: String,
    val provider: String? = null,
    val title: String? = null,
    val artist: String? = null,
    val selected: Boolean = false,
)

/**
 * 在线歌词的本地持久化（按 `HistoryDescriptor.uniqueKey` 分文件）。
 *
 * 存放于 `filesDir/online_lyrics/<sha256(uniqueKey)>.json`，与音频源文件解耦：
 * 不向本地目录写侧车、也不向 SMB/WebDAV 写回任何内容。
 */
internal object OnlineLyricStore {

    private const val DIRECTORY = OnlineLyricCache.DIR_NAME

    fun read(context: Context, uniqueKey: String): SavedOnlineLyric? = runCatching {
        val file = fileFor(context, uniqueKey)
        if (!file.exists()) return null
        val json = JSONObject(file.readText())
        val lyrics = json.optString(KEY_LYRICS).takeIf { it.isNotBlank() } ?: return null
        SavedOnlineLyric(
            lyrics = lyrics,
            provider = json.optString(KEY_PROVIDER).takeIf { it.isNotBlank() },
            title = json.optString(KEY_TITLE).takeIf { it.isNotBlank() },
            artist = json.optString(KEY_ARTIST).takeIf { it.isNotBlank() },
            selected = json.optBoolean(KEY_SELECTED, false),
        )
    }.getOrNull()

    fun write(context: Context, uniqueKey: String, data: SavedOnlineLyric): Boolean = runCatching {
        val file = fileFor(context, uniqueKey)
        val payload = JSONObject()
            .put(KEY_LYRICS, data.lyrics)
            .put(KEY_PROVIDER, data.provider.orEmpty())
            .put(KEY_TITLE, data.title.orEmpty())
            .put(KEY_ARTIST, data.artist.orEmpty())
            .put(KEY_SELECTED, data.selected)
            .toString()
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeText(payload)
        if (!tmp.renameTo(file)) {
            file.writeText(payload)
            tmp.delete()
        }
        true
    }.getOrDefault(false)

    /** 更新「上次选中」标记；无已保存歌词时忽略。 */
    fun setSelected(context: Context, uniqueKey: String, selected: Boolean) {
        val current = read(context, uniqueKey) ?: return
        if (current.selected == selected) return
        write(context, uniqueKey, current.copy(selected = selected))
    }

    /** 删除某首曲目的在线歌词缓存。 */
    fun delete(context: Context, uniqueKey: String): Boolean = runCatching {
        val file = fileFor(context, uniqueKey)
        if (file.exists()) file.delete() else false
    }.getOrDefault(false)

    /** 清空全部在线歌词缓存（供设置页「清除全部在线歌词」使用）。 */
    fun clearAll(context: Context) {
        runCatching {
            val dir = File(context.filesDir, DIRECTORY)
            if (dir.exists()) dir.listFiles()?.forEach { it.delete() }
        }
    }

    private fun fileFor(context: Context, uniqueKey: String): File {
        val dir = File(context.filesDir, DIRECTORY)
        return File(dir, "${sha256(uniqueKey)}.json")
    }

    private fun sha256(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray())
        return digest.joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
    }

    private const val KEY_LYRICS = "lyrics"
    private const val KEY_PROVIDER = "provider"
    private const val KEY_TITLE = "title"
    private const val KEY_ARTIST = "artist"
    private const val KEY_SELECTED = "selected"
}
