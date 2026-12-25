package com.nichx.niplayer.common.media

/**
 * 内嵌 ID3v2 标签解析（AIFF / DSF / DFF 等容器内的 `ID3 ` 块，以及普通 MP3 的 ID3v2）。
 *
 * 只实现当前播放器需要的两项：USLT 歌词与 APIC 封面；纯字节数组处理，便于 JVM 单测。
 */
object EmbeddedId3 {

    /** 识别 ID3v2 标签头并返回包含头在内的完整标签字节数；非法或不足返回 null。 */
    fun tagTotalSize(bytes: ByteArray, offset: Int = 0): Int? {
        if (offset < 0 || offset + 10 > bytes.size) return null
        if (!bytes.ascii(offset, 3).equals("ID3", ignoreCase = true)) return null
        val version = bytes[offset + 3].toInt() and 0xFF
        if (version !in 2..4) return null
        val flags = bytes[offset + 5].toInt() and 0xFF
        var size = 0L
        for (i in 0 until 4) {
            val b = bytes[offset + 6 + i].toInt() and 0xFF
            if ((b and 0x80) != 0) return null
            size = (size shl 7) or (b and 0x7F).toLong()
        }
        val footer = if (version == 4 && (flags and 0x10) != 0) 10L else 0L
        val total = 10L + size + footer
        if (total <= 10L || total > Int.MAX_VALUE) return null
        return total.toInt()
    }

    /** 从 ID3v2 标签字节中提取 USLT/ULT 非同步歌词文本。 */
    fun parseUslt(tag: ByteArray, tagOffset: Int = 0): String? {
        if (tag.size < tagOffset + 10) return null
        val version = tag[tagOffset + 3].toInt() and 0xFF
        val framesStart = tagOffset + 10 + extendedHeaderSize(tag, tagOffset, version)
        val tagEnd = tagTotalSize(tag, tagOffset)?.let { tagOffset + it } ?: tag.size

        var offset = framesStart
        val idLength = if (version == 2) 3 else 4
        val frameHeaderSize = if (version == 2) 6 else 10
        while (offset + frameHeaderSize <= tagEnd) {
            val frameId = tag.asciiOrNull(offset, idLength) ?: break
            if (frameId.isEmpty()) break
            val frameSize = when {
                version == 2 -> tag.readInt24(offset + 3)
                version == 4 -> tag.readSyncSafe(offset + 4)
                else -> tag.readInt32(offset + 4)
            } ?: break
            if (frameSize <= 0) break
            val dataStart = offset + frameHeaderSize
            val dataEnd = dataStart + frameSize
            if (dataEnd > tagEnd) break
            if (frameId == "USLT" || frameId == "ULT") {
                decodeUslt(tag, dataStart, dataEnd)?.let { return it }
            }
            offset = dataEnd
        }
        return null
    }

    /** 从 ID3v2 标签字节中提取首张 APIC/PIC 图片（优先封面类型 3）。 */
    fun parseFirstApic(tag: ByteArray, tagOffset: Int = 0): ByteArray? {
        if (tag.size < tagOffset + 10) return null
        if (!tag.ascii(tagOffset, 3).equals("ID3", ignoreCase = true)) return null
        val version = tag[tagOffset + 3].toInt() and 0xFF
        if (version !in 2..4) return null
        val framesStart = tagOffset + 10 + extendedHeaderSize(tag, tagOffset, version)
        val tagEnd = tagTotalSize(tag, tagOffset)?.let { tagOffset + it } ?: tag.size

        var firstAny: ByteArray? = null
        var offset = framesStart
        val idLength = if (version == 2) 3 else 4
        val frameHeaderSize = if (version == 2) 6 else 10
        while (offset + frameHeaderSize <= tagEnd) {
            val frameId = tag.asciiOrNull(offset, idLength) ?: break
            if (frameId.isEmpty()) break
            val frameSize = when {
                version == 2 -> tag.readInt24(offset + 3)
                version == 4 -> tag.readSyncSafe(offset + 4)
                else -> tag.readInt32(offset + 4)
            } ?: break
            if (frameSize <= 0) break
            val dataStart = offset + frameHeaderSize
            val dataEnd = dataStart + frameSize
            if (dataEnd > tagEnd) break
            if (frameId == "APIC" || frameId == "PIC") {
                val parsed = decodeApic(tag, dataStart, dataEnd, version == 2)
                if (parsed != null) {
                    if (parsed.first == 3) return parsed.second
                    if (firstAny == null) firstAny = parsed.second
                }
            }
            offset = dataEnd
        }
        return firstAny
    }

    private fun decodeApic(bytes: ByteArray, start: Int, end: Int, v22: Boolean): Pair<Int, ByteArray>? {
        var cursor = start
        if (cursor >= end) return null
        val encoding = bytes[cursor].toInt() and 0xFF
        cursor++
        if (v22) {
            if (cursor + 3 > end) return null
            cursor += 3 // 3 字节图片格式（JPG/PNG）
        } else {
            val mimeEnd = indexOfZero(bytes, cursor, end) ?: return null
            cursor = mimeEnd + 1
        }
        if (cursor >= end) return null
        val pictureType = bytes[cursor].toInt() and 0xFF
        cursor++
        val descEnd = if (encoding == 1 || encoding == 2) {
            indexOfDoubleZero(bytes, cursor, end)?.plus(2)
        } else {
            indexOfZero(bytes, cursor, end)?.plus(1)
        } ?: return null
        if (descEnd > end) return null
        val dataStart = descEnd
        if (dataStart >= end) return null
        return pictureType to bytes.copyOfRange(dataStart, end)
    }

    private fun decodeUslt(bytes: ByteArray, start: Int, end: Int): String? {
        if (start + 4 > end) return null
        val encoding = bytes[start].toInt() and 0xFF
        val utf16 = encoding == 1 || encoding == 2
        val descriptorEnd = if (utf16) {
            indexOfDoubleZero(bytes, start + 4, end)?.plus(2)
        } else {
            indexOfZero(bytes, start + 4, end)?.plus(1)
        } ?: return null
        if (descriptorEnd >= end) return null
        val charset = when (encoding) {
            0 -> Charsets.ISO_8859_1
            1 -> Charsets.UTF_16
            2 -> Charsets.UTF_16BE
            3 -> Charsets.UTF_8
            else -> return null
        }
        return String(bytes, descriptorEnd, end - descriptorEnd, charset)
            .trim('\u0000', ' ', '\uFEFF')
            .takeIf { it.isNotBlank() }
    }

    private fun extendedHeaderSize(bytes: ByteArray, tagOffset: Int, version: Int): Int {
        val flags = bytes[tagOffset + 5].toInt() and 0xFF
        if ((flags and 0x40) == 0) return 0
        val base = tagOffset + 10
        return when (version) {
            4 -> bytes.readSyncSafe(base) ?: 0
            3 -> (bytes.readInt32(base) ?: 0) + 4
            else -> 0
        }
    }

    private fun indexOfZero(bytes: ByteArray, start: Int, end: Int): Int? {
        var i = start
        while (i < end) {
            if (bytes[i].toInt() == 0) return i
            i++
        }
        return null
    }

    private fun indexOfDoubleZero(bytes: ByteArray, start: Int, end: Int): Int? {
        var i = start
        while (i + 1 < end) {
            if (bytes[i].toInt() == 0 && bytes[i + 1].toInt() == 0) return i
            i += 2
        }
        return null
    }

    private fun ByteArray.ascii(offset: Int, length: Int): String =
        String(this, offset, length, Charsets.US_ASCII)

    private fun ByteArray.asciiOrNull(offset: Int, length: Int): String? {
        if (offset + length > size) return null
        val sb = StringBuilder(length)
        for (i in 0 until length) {
            val b = this[offset + i].toInt() and 0xFF
            if (b == 0) return ""
            if (b < 0x20 || b > 0x7E) return null
            sb.append(b.toChar())
        }
        return sb.toString()
    }

    private fun ByteArray.readInt32(offset: Int): Int? {
        if (offset + 4 > size) return null
        return ((this[offset].toInt() and 0xFF) shl 24) or
            ((this[offset + 1].toInt() and 0xFF) shl 16) or
            ((this[offset + 2].toInt() and 0xFF) shl 8) or
            (this[offset + 3].toInt() and 0xFF)
    }

    private fun ByteArray.readInt24(offset: Int): Int? {
        if (offset + 3 > size) return null
        return ((this[offset].toInt() and 0xFF) shl 16) or
            ((this[offset + 1].toInt() and 0xFF) shl 8) or
            (this[offset + 2].toInt() and 0xFF)
    }

    private fun ByteArray.readSyncSafe(offset: Int): Int? {
        if (offset + 4 > size) return null
        var value = 0
        for (i in 0 until 4) {
            val b = this[offset + i].toInt() and 0xFF
            if ((b and 0x80) != 0) return null
            value = (value shl 7) or (b and 0x7F)
        }
        return value
    }
}

/** 冷门音频容器块定位工具（AIFF / DSDIFF）与字节序读取。 */
object EmbeddedAudioContainers {

    enum class Kind { AIFF, DSF, DFF }

    data class Chunk(val id: String, val size: Long)

    /** 根据文件头判断是否为 AIFF/DSF/DFF 容器（需至少 12~16 字节文件头）。 */
    fun detect(head: ByteArray): Kind? {
        if (head.size >= 12) {
            val magic = head.ascii(0, 4).uppercase()
            if (magic == "FORM") {
                val type = head.ascii(8, 4).uppercase()
                if (type == "AIFF" || type == "AIFC") return Kind.AIFF
            }
            if (head.ascii(0, 4) == "DSD ") return Kind.DSF
            if (head.size >= 16 && magic == "FRM8" && head.ascii(12, 4) == "DSD ") return Kind.DFF
        }
        return null
    }

    /** 解析 AIFF 块头（8 字节：4cc + 大端 u32 size）。 */
    fun aiffChunk(bytes: ByteArray, offset: Int): Chunk? {
        if (offset + 8 > bytes.size) return null
        val id = bytes.ascii(offset, 4).uppercase()
        val size = bytes.u32(offset + 4)
        return Chunk(id, size)
    }

    /** 解析 DSDIFF 块头（12 字节：4cc + 大端 u64 size）。 */
    fun dffChunk(bytes: ByteArray, offset: Int): Chunk? {
        if (offset + 12 > bytes.size) return null
        val id = bytes.ascii(offset, 4).uppercase()
        val size = bytes.u64(offset + 4)
        if (size < 0) return null
        return Chunk(id, size)
    }

    /** DSF 文件头中的 metadata 指针（位于文件头第 20 字节，LE64）；无效返回 0。 */
    fun dsfMetadataOffset(header: ByteArray): Long {
        if (header.size < 28) return 0L
        return header.le64(20).takeIf { it > 28L } ?: 0L
    }

    /** DSF 文件头中的 fileSize（位于第 12 字节，LE64）。 */
    fun dsfFileSize(header: ByteArray): Long {
        if (header.size < 20) return 0L
        return header.le64(12)
    }

    private fun ByteArray.ascii(offset: Int, length: Int): String =
        String(this, offset, length, Charsets.US_ASCII)

    private fun ByteArray.u32(offset: Int): Long =
        ((this[offset].toLong() and 0xFF) shl 24) or
            ((this[offset + 1].toLong() and 0xFF) shl 16) or
            ((this[offset + 2].toLong() and 0xFF) shl 8) or
            (this[offset + 3].toLong() and 0xFF)

    private fun ByteArray.u64(offset: Int): Long = (u32(offset) shl 32) or u32(offset + 4)

    private fun ByteArray.le64(offset: Int): Long =
        (this[offset].toLong() and 0xFF) or
            ((this[offset + 1].toLong() and 0xFF) shl 8) or
            ((this[offset + 2].toLong() and 0xFF) shl 16) or
            ((this[offset + 3].toLong() and 0xFF) shl 24) or
            ((this[offset + 4].toLong() and 0xFF) shl 32) or
            ((this[offset + 5].toLong() and 0xFF) shl 40) or
            ((this[offset + 6].toLong() and 0xFF) shl 48) or
            ((this[offset + 7].toLong() and 0xFF) shl 56)
}
