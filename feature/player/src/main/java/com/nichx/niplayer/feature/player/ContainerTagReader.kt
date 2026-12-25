package com.nichx.niplayer.feature.player

import com.nichx.niplayer.common.media.EmbeddedAudioContainers
import com.nichx.niplayer.common.media.EmbeddedId3
import com.nichx.niplayer.storage.Storage
import com.nichx.niplayer.storage.StorageFile
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * AIFF / DSF / DFF 容器内嵌 ID3 标签读取。
 *
 * 这些格式的 ID3 标签不在文件开头（AIFF 在 `ID3 ` 块、DSF 在文件末尾 metadata 指针、DFF 在 `ID3 ` 块），
 * 因此不能只靠「读文件头部」；这里通过随机定位找到标签偏移后读取完整标签字节，
 * 再交给 [EmbeddedId3] 解析歌词 / 封面。
 */
internal object ContainerTagReader {

    /** 内嵌 ID3 标签允许读取的最大字节数。 */
    private const val MAX_TAG_BYTES = 8 * 1024 * 1024

    /** 块扫描最大轮数，防止异常文件导致死循环。 */
    private const val MAX_CHUNKS = 128

    /** 从本地文件读取容器内嵌 ID3 标签；非 AIFF/DSF/DFF 或不存在返回 null。 */
    suspend fun readLocalTag(file: File): ByteArray? = withContext(Dispatchers.IO) {
        val raf = try {
            RandomAccessFile(file, "r")
        } catch (e: Exception) {
            return@withContext null
        }
        try {
            val length = raf.length()
            if (length < 16) return@withContext null
            val head = ByteArray(16)
            raf.readFully(head)
            val kind = EmbeddedAudioContainers.detect(head) ?: return@withContext null
            val tagOffset = locateLocal(raf, kind, length) ?: return@withContext null
            readTagLocal(raf, tagOffset)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } finally {
            runCatching { raf.close() }
        }
    }

    /** 从存储源读取容器内嵌 ID3 标签；非 AIFF/DSF/DFF 或不存在返回 null。 */
    suspend fun readStorageTag(storage: Storage, file: StorageFile): ByteArray? {
        return try {
            val head = readRange(storage, file, 0L, 16) ?: return null
            val kind = EmbeddedAudioContainers.detect(head) ?: return null
            val tagOffset = locateStorage(storage, file, kind) ?: return null
            readTagStorage(storage, file, tagOffset)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    private fun locateLocal(raf: RandomAccessFile, kind: EmbeddedAudioContainers.Kind, length: Long): Long? =
        when (kind) {
            EmbeddedAudioContainers.Kind.DSF -> {
                val header = ByteArray(28)
                if (length < 28) return null
                raf.seek(0)
                raf.readFully(header)
                val meta = EmbeddedAudioContainers.dsfMetadataOffset(header)
                meta.takeIf { it in 1 until length }
            }
            EmbeddedAudioContainers.Kind.AIFF -> scanLocal(raf, length, start = 12L, headerSize = 8, dff = false)
            EmbeddedAudioContainers.Kind.DFF -> scanLocal(raf, length, start = 16L, headerSize = 12, dff = true)
        }

    private fun scanLocal(
        raf: RandomAccessFile,
        length: Long,
        start: Long,
        headerSize: Int,
        dff: Boolean,
    ): Long? {
        var cursor = start
        var rounds = 0
        val header = ByteArray(headerSize)
        while (cursor + headerSize <= length && rounds++ < MAX_CHUNKS) {
            raf.seek(cursor)
            raf.readFully(header)
            val chunk = if (dff) {
                EmbeddedAudioContainers.dffChunk(header, 0)
            } else {
                EmbeddedAudioContainers.aiffChunk(header, 0)
            } ?: return null
            if (chunk.id == "ID3 ") return cursor + headerSize
            val padded = chunk.size + (chunk.size and 1L)
            if (padded < 0) return null
            val next = cursor + headerSize + padded
            if (next <= cursor) return null
            cursor = next
        }
        return null
    }

    private suspend fun locateStorage(
        storage: Storage,
        file: StorageFile,
        kind: EmbeddedAudioContainers.Kind,
    ): Long? = when (kind) {
        EmbeddedAudioContainers.Kind.DSF -> {
            val header = readRange(storage, file, 0L, 28) ?: return null
            val meta = EmbeddedAudioContainers.dsfMetadataOffset(header)
            val fileSize = EmbeddedAudioContainers.dsfFileSize(header)
            meta.takeIf { it > 0L && (fileSize <= 0L || it < fileSize) }
        }
        EmbeddedAudioContainers.Kind.AIFF ->
            scanStorage(storage, file, start = 12L, headerSize = 8, dff = false)
        EmbeddedAudioContainers.Kind.DFF ->
            scanStorage(storage, file, start = 16L, headerSize = 12, dff = true)
    }

    private suspend fun scanStorage(
        storage: Storage,
        file: StorageFile,
        start: Long,
        headerSize: Int,
        dff: Boolean,
    ): Long? {
        var cursor = start
        var rounds = 0
        val fileLength = file.length
        while (rounds++ < MAX_CHUNKS) {
            if (fileLength > 0 && cursor + headerSize > fileLength) return null
            val header = readRange(storage, file, cursor, headerSize) ?: return null
            if (header.size < headerSize) return null
            val chunk = if (dff) {
                EmbeddedAudioContainers.dffChunk(header, 0)
            } else {
                EmbeddedAudioContainers.aiffChunk(header, 0)
            } ?: return null
            if (chunk.id == "ID3 ") return cursor + headerSize
            val padded = chunk.size + (chunk.size and 1L)
            if (padded < 0) return null
            val next = cursor + headerSize + padded
            if (next <= cursor) return null
            cursor = next
        }
        return null
    }

    private fun readTagLocal(raf: RandomAccessFile, tagOffset: Long): ByteArray? {
        if (tagOffset < 0 || tagOffset + 10 > raf.length()) return null
        raf.seek(tagOffset)
        val header = ByteArray(10)
        raf.readFully(header)
        val total = EmbeddedId3.tagTotalSize(header) ?: return null
        if (total <= 10 || total > MAX_TAG_BYTES) return null
        if (tagOffset + total > raf.length()) return null
        val tag = ByteArray(total)
        raf.seek(tagOffset)
        raf.readFully(tag)
        return tag
    }

    private suspend fun readTagStorage(storage: Storage, file: StorageFile, tagOffset: Long): ByteArray? {
        val header = readRange(storage, file, tagOffset, 10) ?: return null
        val total = EmbeddedId3.tagTotalSize(header) ?: return null
        if (total <= 10 || total > MAX_TAG_BYTES) return null
        return readRange(storage, file, tagOffset, total)
    }

    /** 从存储源指定偏移读取最多 [maxBytes] 字节；不支持随机定位时回退顺序跳过。 */
    private suspend fun readRange(storage: Storage, file: StorageFile, offset: Long, maxBytes: Int): ByteArray? {
        val input: InputStream = try {
            storage.openInputStream(file, offset) ?: run {
                val raw = storage.openInputStream(file)
                skipFully(raw, offset)
                raw
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return null
        }
        return try {
            input.use { stream ->
                val out = ByteArray(maxBytes)
                var read = 0
                while (read < maxBytes) {
                    val n = stream.read(out, read, maxBytes - read)
                    if (n == -1) break
                    read += n
                }
                if (read <= 0) ByteArray(0) else out.copyOf(read)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    private fun skipFully(input: InputStream, count: Long) {
        var remaining = count
        val buffer = ByteArray(8 * 1024)
        while (remaining > 0) {
            val skipped = input.skip(remaining)
            if (skipped > 0) {
                remaining -= skipped
                continue
            }
            val n = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
            if (n == -1) return
            remaining -= n
        }
    }
}
