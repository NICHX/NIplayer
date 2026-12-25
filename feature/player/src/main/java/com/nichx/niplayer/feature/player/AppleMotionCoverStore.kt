package com.nichx.niplayer.feature.player

import android.content.Context
import com.nichx.niplayer.network.apple.AppleMotionCandidate
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/** 已应用到某首曲目的 Apple Music 动态封面记录。 */
internal data class SavedMotionCover(
    val albumId: String,
    val storefront: String,
    val title: String,
    val artist: String,
    val artworkUrl: String,
    val motionUrl: String,
)

/**
 * 动态封面的本地持久化：按曲目 `uniqueKey` 存 `filesDir/motion_covers/<sha256>.json`。
 *
 * HLS 视频本身不落盘（由 ExoPlayer 流式播放）；静态兜底图保存在 [OnlineCoverStore]。
 */
internal object AppleMotionCoverStore {

    private const val DIRECTORY = "motion_covers"

    fun read(context: Context, uniqueKey: String): SavedMotionCover? = runCatching {
        val file = fileFor(context, uniqueKey)
        if (!file.exists()) return null
        val json = JSONObject(file.readText())
        val motionUrl = json.optString(KEY_MOTION_URL).takeIf { it.isNotBlank() } ?: return null
        SavedMotionCover(
            albumId = json.optString(KEY_ALBUM_ID),
            storefront = json.optString(KEY_STOREFRONT),
            title = json.optString(KEY_TITLE),
            artist = json.optString(KEY_ARTIST),
            artworkUrl = json.optString(KEY_ARTWORK_URL),
            motionUrl = motionUrl,
        )
    }.getOrNull()

    fun write(context: Context, uniqueKey: String, candidate: AppleMotionCandidate): Boolean = runCatching {
        val file = fileFor(context, uniqueKey)
        val payload = JSONObject()
            .put(KEY_ALBUM_ID, candidate.albumId)
            .put(KEY_STOREFRONT, candidate.storefront)
            .put(KEY_TITLE, candidate.title)
            .put(KEY_ARTIST, candidate.artist)
            .put(KEY_ARTWORK_URL, candidate.artworkUrl)
            .put(KEY_MOTION_URL, candidate.motionUrl)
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

    fun delete(context: Context, uniqueKey: String) {
        runCatching { fileFor(context, uniqueKey).delete() }
    }

    private fun fileFor(context: Context, uniqueKey: String): File {
        val dir = File(context.filesDir, DIRECTORY)
        return File(dir, "${sha256(uniqueKey)}.json")
    }

    private fun sha256(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray())
        return digest.joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
    }

    private const val KEY_ALBUM_ID = "albumId"
    private const val KEY_STOREFRONT = "storefront"
    private const val KEY_TITLE = "title"
    private const val KEY_ARTIST = "artist"
    private const val KEY_ARTWORK_URL = "artworkUrl"
    private const val KEY_MOTION_URL = "motionUrl"
}
