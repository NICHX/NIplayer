package com.nichx.niplayer.player.kernel.audio.format

import kotlin.math.roundToLong

/** 音频容器类型。 */
enum class LosslessContainer { AIFF, DSF, DFF }

/** AIFF/AIFC 头信息。 */
data class AiffInfo(
    val container: LosslessContainer = LosslessContainer.AIFF,
    val compressedFormat: String = "NONE",
    val channels: Int,
    val sampleRateHz: Int,
    val bitsPerSample: Int,
    val frameCount: Long,
    val dataOffset: Int,
    val dataLength: Long,
    /** AIFC `sowt` 为小端；其余 PCM 为大端。 */
    val littleEndian: Boolean = false,
)

/** DSD 容器头信息。 */
data class DsdInfo(
    val container: LosslessContainer,
    val channels: Int,
    val sampleRateHz: Int,
    val sampleCount: Long,
    val dataOffset: Int,
    val dataLength: Long,
    val blockSizePerChannel: Int,
    val lsbFirst: Boolean,
)

/** CUE 轨道信息。 */
data class CueTrack(
    val number: Int,
    val title: String?,
    val performer: String?,
    val file: String,
    val startMs: Long,
    val endMs: Long?,
)

/** CUE 分轨表。 */
data class CueSheet(
    val title: String?,
    val performer: String?,
    val tracks: List<CueTrack>,
)

/** 解析 AIFF/AIFC 头信息（纯字节数组，便于 JVM 单测）。 */
object AiffParser {
    fun parse(bytes: ByteArray): AiffInfo? {
        if (bytes.size < 12) return null
        if (!bytes.ascii(0, 4).equals("FORM", ignoreCase = true)) return null
        val formType = bytes.ascii(8, 4).uppercase()
        if (formType != "AIFF" && formType != "AIFC") return null
        var channels = 0
        var frameCount = 0L
        var bits = 0
        var rate = 0
        var compression = "NONE"
        var dataOffset = 0
        var dataLength = 0L
        var cursor = 12
        while (cursor + 8 <= bytes.size) {
            val id = bytes.ascii(cursor, 4).uppercase()
            val size = bytes.u32(cursor + 4)
            val payload = cursor + 8
            if (payload + size > bytes.size.toLong()) {
                // 头部截断时接受已经读到的 COMM/SSND 起始信息
                if (id == "SSND" && channels > 0) {
                    dataOffset = payload + 8
                    dataLength = (bytes.size - dataOffset).toLong().coerceAtLeast(0)
                }
                break
            }
            when (id) {
                "COMM" -> {
                    if (size >= 18) {
                        channels = bytes.u16(payload)
                        frameCount = bytes.u32(payload + 2)
                        bits = bytes.u16(payload + 6)
                        rate = bytes.extended80ToInt(payload + 8)
                        if (formType == "AIFC" && size >= 22) {
                            compression = bytes.ascii(payload + 18, 4).uppercase()
                        }
                    }
                }
                "SSND" -> {
                    if (size >= 8) {
                        val offset = bytes.u32(payload)
                        dataOffset = (payload + 8 + offset).toInt()
                        if (dataOffset > bytes.size) return null
                        dataLength = (size - 8 - offset).coerceAtLeast(0)
                    } else {
                        dataOffset = payload + 8
                        dataLength = (size - 8).coerceAtLeast(0)
                    }
                }
            }
            if (id == "SSND" && channels > 0) break
            cursor = payload + size.toInt() + (size.toInt() and 1)
        }
        if (channels <= 0 || rate <= 0 || bits <= 0 || dataLength <= 0) return null
        val littleEndian = formType == "AIFC" && compression == "SOWT"
        return AiffInfo(
            container = LosslessContainer.AIFF,
            compressedFormat = if (formType == "AIFC") compression else "NONE",
            channels = channels,
            sampleRateHz = rate,
            bitsPerSample = bits,
            frameCount = frameCount,
            dataOffset = dataOffset,
            dataLength = dataLength,
            littleEndian = littleEndian,
        )
    }
}

/** 解析 DSF/DFF 头信息。 */
object DsdParser {
    fun parseDsf(bytes: ByteArray): DsdInfo? {
        if (bytes.size < 28 + 52) return null
        if (!bytes.ascii(0, 4).equals("DSD ", ignoreCase = false)) return null
        val fileSize = bytes.le64(12)
        val metadataPtr = bytes.le64(20)
        val dataLengthHeader = if (fileSize >= 28) fileSize - metadataPtr else bytes.size.toLong()
        var cursor = 28
        var channels = 0
        var sampleRate = 0
        var sampleCount = 0L
        var blockSize = 0
        var dataOffset = 0
        var dataLength = dataLengthHeader
        while (cursor + 12 <= bytes.size) {
            val id = bytes.ascii(cursor, 4)
            val size = bytes.le64(cursor + 4)
            val payload = cursor + 12
            if (id == "fmt " && payload + 40 <= bytes.size) {
                val channelType = bytes.le32(payload + 8)
                channels = when (channelType) {
                    1L -> 1
                    2L -> 2
                    3L -> 3
                    4L -> 4
                    5L -> 5
                    6L -> 6
                    7L -> 2
                    else -> bytes.le32(payload + 12).toInt()
                }
                if (channels == 0) channels = bytes.le32(payload + 12).toInt()
                sampleRate = bytes.le32(payload + 16).toInt()
                val bits = bytes.le32(payload + 20)
                sampleCount = bytes.le64(payload + 24)
                blockSize = bytes.le32(payload + 32).toInt()
                if (bits != 1L && bits != 8L) return null
            } else if (id == "data" && payload <= bytes.size) {
                dataOffset = payload
                dataLength = (size - 12).coerceAtMost((bytes.size - payload).toLong().coerceAtLeast(0))
                break
            }
            if (size <= 0 || size > Int.MAX_VALUE) break
            // DSF 的 size 字段包含 12 字节块头
            cursor = payload + size.toInt() - 12
        }
        if (channels <= 0 || sampleRate <= 0 || blockSize <= 0) return null
        return DsdInfo(
            container = LosslessContainer.DSF,
            channels = channels,
            sampleRateHz = sampleRate,
            sampleCount = sampleCount,
            dataOffset = dataOffset,
            dataLength = dataLength,
            blockSizePerChannel = blockSize,
            lsbFirst = true,
        )
    }

    fun parseDff(bytes: ByteArray): DsdInfo? {
        if (bytes.size < 16) return null
        if (!bytes.ascii(0, 4).equals("FRM8", ignoreCase = true)) return null
        if (!bytes.ascii(12, 4).equals("DSD ", ignoreCase = false)) return null
        var channels = 0
        var sampleRate = 0
        var dataOffset = 0
        var dataLength = 0L
        var bitsPerSample = 1
        var cursor = 16
        while (cursor + 12 <= bytes.size) {
            val id = bytes.ascii(cursor, 4)
            val size = bytes.u64(cursor + 4)
            val payload = cursor + 12
            when (id) {
                "PROP" -> {
                    var sub = payload + 4 // skip "SND "
                    while (sub + 12 <= bytes.size && sub < payload + size) {
                        val sid = bytes.ascii(sub, 4)
                        val ssize = bytes.u64(sub + 4)
                        val sp = sub + 12
                        if (sid == "FS  " && sp + 4 <= bytes.size) {
                            sampleRate = bytes.u32(sp).toInt()
                        } else if (sid == "CHNL" && sp + 2 <= bytes.size) {
                            channels = bytes.u16(sp)
                        } else if (sid == "CMPR" && sp + 5 <= bytes.size) {
                            val name = bytes.ascii(sp + 4, 4).uppercase()
                            bitsPerSample = when (name) {
                                "DSD " -> 1
                                "DST " -> return null
                                else -> 1
                            }
                        }
                        if (ssize <= 0 || ssize > Int.MAX_VALUE) break
                        sub = sp + ssize.toInt() + (ssize.toInt() and 1)
                    }
                }
                "DSD " -> {
                    dataOffset = payload
                    dataLength = size.coerceAtMost((bytes.size - payload).toLong().coerceAtLeast(0))
                    break
                }
            }
            if (size <= 0 || size > Int.MAX_VALUE) break
            cursor = payload + size.toInt() + (size.toInt() and 1)
        }
        if (channels <= 0 || sampleRate <= 0 || dataLength <= 0) return null
        val sampleCount = (dataLength * 8L * channels / bitsPerSample) / channels.coerceAtLeast(1)
        return DsdInfo(
            container = LosslessContainer.DFF,
            channels = channels,
            sampleRateHz = sampleRate,
            sampleCount = sampleCount,
            dataOffset = dataOffset,
            dataLength = dataLength,
            blockSizePerChannel = 4096,
            lsbFirst = false,
        )
    }
}

/** 解析 CUE 文本，展开为可按时间定位的轨道列表。 */
object CueParser {
    private val AUDIO_FILE_EXT = Regex(
        "\\.(flac|wav|ape|wv|tta|mp3|aiff|aif|m4a|opus|ogg|dsf|dff)$",
        RegexOption.IGNORE_CASE,
    )

    fun parse(text: String, fileDurationMs: Long? = null): CueSheet {
        val lines = text.replace("\r", "").removePrefix("\uFEFF").lineSequence()
        var albumTitle: String? = null
        var albumPerformer: String? = null
        var currentFile: String? = null
        val rawTracks = mutableListOf<RawTrack>()
        var current: RawTrack? = null
        for (rawLine in lines) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            val keyword = line.substringBefore(' ').uppercase()
            val value = line.substringAfter(' ', "").trim()
            when (keyword) {
                "TITLE" -> {
                    val t = value.unquote()
                    if (current != null) current.title = t else albumTitle = t
                }
                "PERFORMER" -> {
                    val p = value.unquote()
                    if (current != null) current.performer = p else albumPerformer = p
                }
                "FILE" -> {
                    currentFile = parseFileName(value)
                }
                "TRACK" -> {
                    val number = value.trim().split(Regex("\\s+")).firstOrNull()?.toIntOrNull() ?: 0
                    val track = RawTrack(number, currentFile.orEmpty())
                    current = track
                    rawTracks += track
                }
                "INDEX" -> {
                    val track = current ?: continue
                    val parts = value.trim().split(Regex("\\s+"))
                    if (parts.size < 2) continue
                    val indexNumber = parts[0].toIntOrNull() ?: continue
                    val timeMs = parseTimeMs(parts[1]) ?: continue
                    if (indexNumber == 1 || track.startMs == null) {
                        if (indexNumber == 1 || track.startMs == null) track.startMs = timeMs
                    }
                }
            }
        }
        val tracks = rawTracks.mapIndexed { index, track ->
            val nextStart = rawTracks.getOrNull(index + 1)
                ?.takeIf { it.file == track.file }
                ?.startMs
            CueTrack(
                number = track.number,
                title = track.title,
                performer = track.performer ?: albumPerformer,
                file = track.file,
                startMs = track.startMs ?: 0L,
                endMs = nextStart ?: fileDurationMs.takeIf { it != null && it > 0L },
            )
        }
        return CueSheet(
            title = albumTitle,
            performer = albumPerformer,
            tracks = tracks,
        )
    }

    fun parseTimeMs(value: String): Long? {
        val parts = value.trim().split(':')
        if (parts.isEmpty() || parts.size > 3) return null
        val nums = parts.map { it.trim().toLongOrNull() ?: return null }
        val frames = when (nums.size) {
            3 -> nums[2]
            2 -> 0L
            else -> return null
        }
        val minutes = if (nums.size == 3) nums[0] else 0L
        val seconds = if (nums.size == 3) nums[1] else nums[0]
        return minutes * 60_000L + seconds * 1_000L + (frames * 1000L / 75L)
    }

    /** 从文件列表里选择 CUE 引用的音频文件（同目录优先，忽略大小写与增补扩展）。 */
    fun chooseAudioFile(cueFileName: String, referenced: String, candidates: List<String>): String? {
        val cleaned = referenced.substringAfterLast('\\').substringAfterLast('/').trim()
        val sorted = candidates.filter { AUDIO_FILE_EXT.containsMatchIn(it) || it.substringAfterLast('.', "") == cueFileName.substringAfterLast('.', "") }
        return sorted.firstOrNull { it.equals(cleaned, ignoreCase = true) }
            ?: sorted.firstOrNull { it.substringAfterLast('.').equals(cleaned.substringAfterLast('.'), ignoreCase = true) }
            ?: sorted.firstOrNull { it.contains(cleaned.substringBeforeLast('.'), ignoreCase = true) }
            ?: sorted.firstOrNull()
    }

    private fun parseFileName(value: String): String {
        if (value.startsWith("\"")) {
            val end = value.indexOf('"', 1)
            if (end > 0) return value.substring(1, end)
        }
        // 去掉文件名后面的 WAVE/MP3/BINARY 类型标记
        return value.replace(Regex("\\s+(WAVE|MP3|AIFF|BINARY|MOTOROLA)$", RegexOption.IGNORE_CASE), "")
            .trim()
    }

    private fun String.unquote(): String = trim().removeSurrounding("\"").trim()

    private class RawTrack(val number: Int, val file: String) {
        var title: String? = null
        var performer: String? = null
        var startMs: Long? = null
    }
}

private fun ByteArray.ascii(offset: Int, length: Int): String =
    String(this, offset, length, Charsets.US_ASCII)

private fun ByteArray.u16(offset: Int): Int =
    ((this[offset].toInt() and 0xFF) shl 8) or (this[offset + 1].toInt() and 0xFF)

private fun ByteArray.u32(offset: Int): Long =
    ((this[offset].toLong() and 0xFF) shl 24) or
        ((this[offset + 1].toLong() and 0xFF) shl 16) or
        ((this[offset + 2].toLong() and 0xFF) shl 8) or
        (this[offset + 3].toLong() and 0xFF)

private fun ByteArray.u64(offset: Int): Long =
    (u32(offset) shl 32) or u32(offset + 4)

private fun ByteArray.le32(offset: Int): Long =
    (this[offset].toLong() and 0xFF) or
        ((this[offset + 1].toLong() and 0xFF) shl 8) or
        ((this[offset + 2].toLong() and 0xFF) shl 16) or
        ((this[offset + 3].toLong() and 0xFF) shl 24)

private fun ByteArray.le64(offset: Int): Long =
    le32(offset) or (le32(offset + 4) shl 32)

/** 80 位 IEEE 754 扩展精度浮点（AIFF 采样率）。 */
private fun ByteArray.extended80ToInt(offset: Int): Int {
    val exponent = u16(offset) and 0x7FFF
    val hiMantissa = u32(offset + 2)
    val loMantissa = u32(offset + 6)
    if (exponent == 0 && hiMantissa == 0L && loMantissa == 0L) return 0
    val sign = if ((this[offset].toInt() and 0x80) != 0) -1.0 else 1.0
    val expValue = exponent - 16383
    val mantissa = (hiMantissa.toDouble() / 2147483648.0) + (loMantissa.toDouble() / 9223372036854775808.0)
    val value = sign * mantissa * Math.pow(2.0, expValue.toDouble())
    return value.roundToLong().toInt().coerceAtLeast(0)
}
