package com.nichx.niplayer.feature.player

import android.content.Context
import java.io.File
import java.security.MessageDigest

/**
 * 在线匹配封面的本地缓存，按曲目 `uniqueKey` 存放于 `filesDir/online_covers/<sha256>.img`。
 *
 * 与音频源文件解耦：不写入用户目录，也不修改音频内嵌标签。
 */
internal object OnlineCoverStore {

    private const val DIRECTORY = "online_covers"

    /** 是否已有匹配封面文件（手动或自动）。 */
    fun hasSavedCover(context: Context, uniqueKey: String): Boolean = path(context, uniqueKey) != null

    /** 用户请求「恢复默认封面」后记录标记，避免自动匹配再次立即拉回在线封面。 */
    fun markDismissed(context: Context, uniqueKey: String) {
        runCatching {
            val marker = dismissedMarkerFor(context, uniqueKey)
            marker.parentFile?.mkdirs()
            marker.writeText("")
        }
    }

    fun isDismissed(context: Context, uniqueKey: String): Boolean = runCatching {
        dismissedMarkerFor(context, uniqueKey).exists()
    }.getOrDefault(false)

    private fun dismissedMarkerFor(context: Context, uniqueKey: String): File {
        val file = fileFor(context, uniqueKey)
        return File(file.parentFile, "${file.name}.dismissed")
    }

    /** 已缓存的封面文件路径（不存在或为空返回 null）。 */
    fun path(context: Context, uniqueKey: String): String? = runCatching {
        val file = fileFor(context, uniqueKey)
        if (file.isFile && file.length() > 0L) file.absolutePath else null
    }.getOrNull()

    /**
     * 用户手动「匹配封面」选中的封面路径。
     *
     * 带用户选中标记的文件优先级高于内嵌 / 目录封面：下次播放仍展示用户指定的封面。
     */
    fun userSelectedPath(context: Context, uniqueKey: String): String? = runCatching {
        val file = fileFor(context, uniqueKey)
        val marker = userMarkerFor(context, uniqueKey)
        if (file.isFile && file.length() > 0L && marker.exists()) file.absolutePath else null
    }.getOrNull()

    /**
     * 保存封面字节并返回文件路径；写入失败返回 null。
     *
     * @param userSelected 是否为用户手动选择的封面（true 时写入标记，后续播放优先于内嵌/目录封面）
     */
    fun save(
        context: Context,
        uniqueKey: String,
        bytes: ByteArray,
        userSelected: Boolean = false,
    ): String? = runCatching {
        if (bytes.isEmpty()) return null
        val file = fileFor(context, uniqueKey)
        val marker = userMarkerFor(context, uniqueKey)
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(file)) {
            file.writeBytes(bytes)
            tmp.delete()
        }
        if (userSelected) {
            runCatching { marker.writeText("") }
        } else {
            runCatching { marker.delete() }
        }
        // 重新保存封面即取消「恢复默认」抑制
        runCatching { dismissedMarkerFor(context, uniqueKey).delete() }
        file.absolutePath
    }.getOrNull()

    fun delete(context: Context, uniqueKey: String) {
        runCatching { fileFor(context, uniqueKey).delete() }
        runCatching { userMarkerFor(context, uniqueKey).delete() }
    }

    private fun userMarkerFor(context: Context, uniqueKey: String): File {
        val file = fileFor(context, uniqueKey)
        return File(file.parentFile, "${file.name}.user")
    }

    private fun fileFor(context: Context, uniqueKey: String): File {
        val dir = File(context.filesDir, DIRECTORY)
        return File(dir, "${sha256(uniqueKey)}.img")
    }

    private fun sha256(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray())
        return digest.joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
    }
}
