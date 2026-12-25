package com.nichx.niplayer.feature.player.audioformat

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.SeekPoint
import androidx.media3.extractor.TrackOutput
import androidx.media3.common.ParserException
import kotlin.math.min
import kotlin.math.roundToInt

/** 自定义音频 Extractor 工厂：在默认 Media3 提取器之前加入 AIFF / DSF / DFF / APE。 */
@OptIn(UnstableApi::class)
class LosslessAudioExtractorsFactory : ExtractorsFactory {
    private val defaults = DefaultExtractorsFactory()
    override fun createExtractors(): Array<Extractor> =
        arrayOf(AiffExtractor(), DsdExtractor(), ApeExtractor(), UnsupportedLosslessExtractor()) +
            defaults.createExtractors()
}

/**
 * APE（Monkey's Audio）提取器：解析 APE 3.98+ 文件头与帧表，按帧输出给 FFmpeg `ape` 解码器。
 *
 * 帧数据格式需与 FFmpeg 的 APE 解封装保持一致：每个包前加 8 字节头
 * （LE32 本帧块数 + LE32 对齐跳过字节数），随后是帧压缩数据。解码器负责实际熵解码。
 */
@OptIn(UnstableApi::class)
class ApeExtractor : Extractor {

    private lateinit var output: ExtractorOutput
    private lateinit var trackOutput: TrackOutput
    private var state = STATE_HEADER
    private var fileVersion = 0
    private var compressionLevel = 0
    private var formatFlags = 0
    private var blocksPerFrame = 0
    private var finalFrameBlocks = 0
    private var totalFrames = 0
    private var bitsPerSample = 0
    private var channels = 0
    private var sampleRate = 0
    private var framePositions = LongArray(0)
    private var frameSizes = LongArray(0)
    private var currentFrame = 0

    override fun init(output: ExtractorOutput) {
        this.output = output
        state = STATE_HEADER
        currentFrame = 0
    }

    override fun sniff(input: ExtractorInput): Boolean {
        val header = ByteArray(4)
        if (!input.peekFully(header, 0, 4, true)) return false
        return ExtractorBytes.ascii(header, 0, 4) == "MAC "
    }

    override fun read(input: ExtractorInput, seekPosition: PositionHolder): Int {
        if (state == STATE_HEADER) parseHeader(input)
        if (state != STATE_DATA) return Extractor.RESULT_END_OF_INPUT
        if (currentFrame >= totalFrames) return Extractor.RESULT_END_OF_INPUT
        val frameIndex = currentFrame
        val framePos = framePositions[frameIndex]
        val frameSize = frameSizes[frameIndex]
        if (frameSize <= 0L || frameSize > MAX_FRAME_BYTES) {
            currentFrame++
            return Extractor.RESULT_CONTINUE
        }
        if (input.position < framePos) {
            input.skipFully((framePos - input.position).toInt())
        }
        val skip = ((framePos - framePositions[0]) and 3L).toInt()
        val nblocks = if (frameIndex == totalFrames - 1) finalFrameBlocks else blocksPerFrame
        val payloadSize = frameSize.toInt()
        val bodySize = ((payloadSize + skip + 3) / 4) * 4
        val packet = ByteArray(8 + bodySize)
        writeLe32(packet, 0, nblocks)
        writeLe32(packet, 4, skip)
        var readRemaining = payloadSize
        var cursor = 8 + skip
        // 读取本帧原始字节（按顺序读取；帧表位置通常连续，若存在空洞已在上方跳过）
        while (readRemaining > 0) {
            val read = input.read(packet, cursor, readRemaining)
            if (read == -1) {
                currentFrame = totalFrames
                return Extractor.RESULT_END_OF_INPUT
            }
            cursor += read
            readRemaining -= read
        }
        // 尾部补齐到 4 字节倍数（FFmpeg 解码器按 32 位字反转）
        val timeUs = frameStartTimeUs(frameIndex)
        val data = ParsableByteArray(packet)
        trackOutput.sampleData(data, packet.size)
        trackOutput.sampleMetadata(timeUs, C.BUFFER_FLAG_KEY_FRAME, packet.size, 0, null)
        currentFrame++
        return Extractor.RESULT_CONTINUE
    }

    private fun parseHeader(input: ExtractorInput) {
        val descriptor = ByteArray(52)
        input.readFully(descriptor, 0, 52, true)
        if (ExtractorBytes.ascii(descriptor, 0, 4) != "MAC ") {
            throw ParserException.createForMalformedContainer("不是有效的 APE 文件", null)
        }
        fileVersion = ExtractorBytes.u16(descriptor, 4)
        if (fileVersion < 3980) {
            throw ParserException.createForMalformedContainer(
                "旧版 APE（版本 $fileVersion）暂不支持，请使用 3.98+ 编码的文件",
                null,
            )
        }
        val descriptorLength = ExtractorBytes.le32(descriptor, 8)
        val headerLength = ExtractorBytes.le32(descriptor, 12)
        val seekTableLength = ExtractorBytes.le32(descriptor, 16)
        val wavHeaderLength = ExtractorBytes.le32(descriptor, 20)
        val wavTailLength = ExtractorBytes.le32(descriptor, 32)
        val extraDescriptor = (descriptorLength - 52L).coerceAtLeast(0L)
        if (extraDescriptor > MAX_SKIP_BYTES) {
            throw ParserException.createForMalformedContainer("APE 头部信息异常", null)
        }
        if (extraDescriptor > 0) input.skipFully(extraDescriptor.toInt())

        val header = ByteArray(24)
        input.readFully(header, 0, 24, true)
        compressionLevel = ExtractorBytes.u16(header, 0)
        formatFlags = ExtractorBytes.u16(header, 2)
        blocksPerFrame = ExtractorBytes.le32(header, 4).toInt()
        finalFrameBlocks = ExtractorBytes.le32(header, 8).toInt()
        totalFrames = ExtractorBytes.le32(header, 12).toInt()
        bitsPerSample = ExtractorBytes.u16(header, 16)
        channels = ExtractorBytes.u16(header, 18)
        sampleRate = ExtractorBytes.le32(header, 20).toInt()

        if (compressionLevel <= 0 || compressionLevel % 1000 != 0 ||
            blocksPerFrame <= 0 || finalFrameBlocks <= 0 || totalFrames <= 0 ||
            channels !in 1..2 || bitsPerSample !in intArrayOf(8, 16, 24) || sampleRate <= 0
        ) {
            throw ParserException.createForMalformedContainer("APE 头信息不完整", null)
        }
        if (seekTableLength < totalFrames.toLong() * 4L) {
            throw ParserException.createForMalformedContainer("APE 帧表不完整", null)
        }
        if (totalFrames > MAX_FRAMES) {
            throw ParserException.createForMalformedContainer("APE 帧数异常: $totalFrames", null)
        }

        val firstFramePos = descriptorLength + headerLength + seekTableLength + wavHeaderLength
        val seekTableBytes = totalFrames * 4
        val seekBytes = ByteArray(seekTableBytes)
        input.readFully(seekBytes, 0, seekTableBytes, true)
        val restSeek = seekTableLength - seekTableBytes
        if (restSeek > MAX_SKIP_BYTES) {
            throw ParserException.createForMalformedContainer("APE 帧表异常", null)
        }
        if (restSeek > 0) input.skipFully(restSeek.toInt())
        if (wavHeaderLength > MAX_SKIP_BYTES) {
            throw ParserException.createForMalformedContainer("APE 头部信息异常", null)
        }
        if (wavHeaderLength > 0) input.skipFully(wavHeaderLength.toInt())
        if (input.position < firstFramePos) {
            input.skipFully((firstFramePos - input.position).toInt())
        }

        framePositions = LongArray(totalFrames)
        frameSizes = LongArray(totalFrames)
        // 以实际读取到的数据起点为准（与 firstFramePos 理论值一致）
        val actualFirstFrame = input.position
        framePositions[0] = actualFirstFrame
        for (i in 1 until totalFrames) {
            framePositions[i] = ExtractorBytes.le32(seekBytes, i * 4)
            if (framePositions[i] <= framePositions[i - 1]) {
                throw ParserException.createForMalformedContainer("APE 帧表顺序异常", null)
            }
        }
        for (i in 0 until totalFrames - 1) {
            frameSizes[i] = framePositions[i + 1] - framePositions[i]
        }
        val fileLength = input.length
        var lastSize = if (fileLength > 0) {
            var size = fileLength - framePositions[totalFrames - 1] - wavTailLength
            size -= size and 3L
            size
        } else {
            0L
        }
        if (lastSize <= 0L) lastSize = finalFrameBlocks.toLong() * 8L
        frameSizes[totalFrames - 1] = lastSize

        val extra = ByteArray(6)
        writeLe16(extra, 0, fileVersion)
        writeLe16(extra, 2, compressionLevel)
        writeLe16(extra, 4, formatFlags)
        val pcmEncoding = when (bitsPerSample) {
            8 -> C.ENCODING_PCM_8BIT
            16 -> C.ENCODING_PCM_16BIT
            24 -> C.ENCODING_PCM_24BIT
            else -> C.ENCODING_PCM_32BIT
        }
        val format = Format.Builder()
            .setContainerMimeType("audio/ape")
            .setSampleMimeType(MIME_TYPE_APE)
            .setPcmEncoding(pcmEncoding)
            .setChannelCount(channels)
            .setSampleRate(sampleRate)
            .setInitializationData(listOf(extra))
            .setMaxInputSize(MAX_FRAME_BYTES)
            .build()
        trackOutput = output.track(0, C.TRACK_TYPE_AUDIO)
        trackOutput.format(format)
        val totalSamples = (totalFrames - 1).toLong() * blocksPerFrame + finalFrameBlocks
        val durationUs = totalSamples * 1_000_000L / sampleRate
        output.seekMap(ApeSeekMap(durationUs))
        trackOutput.durationUs(durationUs)
        output.endTracks()
        state = STATE_DATA
        currentFrame = 0
    }

    override fun seek(position: Long, timeUs: Long) {
        if (state != STATE_DATA) return
        val targetSample = timeUs.coerceAtLeast(0L) * sampleRate / 1_000_000L
        currentFrame = (targetSample / blocksPerFrame).toInt().coerceIn(0, totalFrames - 1)
    }

    override fun release() = Unit

    private fun frameStartTimeUs(frameIndex: Int): Long =
        frameIndex.toLong() * blocksPerFrame * 1_000_000L / sampleRate

    private inner class ApeSeekMap(private val durationUs: Long) : SeekMap {
        override fun isSeekable(): Boolean = true
        override fun getDurationUs(): Long = durationUs
        override fun getSeekPoints(timeUs: Long): SeekMap.SeekPoints {
            val clamped = timeUs.coerceIn(0L, durationUs.coerceAtLeast(0L))
            val targetSample = clamped * sampleRate / 1_000_000L
            val frame = (targetSample / blocksPerFrame).toInt().coerceIn(0, totalFrames - 1)
            val frameTimeUs = frameStartTimeUs(frame)
            val pos = framePositions[frame]
            return SeekMap.SeekPoints(SeekPoint(pos, frameTimeUs))
        }
    }

    private fun writeLe16(target: ByteArray, offset: Int, value: Int) {
        target[offset] = (value and 0xFF).toByte()
        target[offset + 1] = ((value ushr 8) and 0xFF).toByte()
    }

    private fun writeLe32(target: ByteArray, offset: Int, value: Int) {
        target[offset] = (value and 0xFF).toByte()
        target[offset + 1] = ((value ushr 8) and 0xFF).toByte()
        target[offset + 2] = ((value ushr 16) and 0xFF).toByte()
        target[offset + 3] = ((value ushr 24) and 0xFF).toByte()
    }

    companion object {
        const val MIME_TYPE_APE = "audio/x-ape"
        private const val STATE_HEADER = 0
        private const val STATE_DATA = 1
        private const val MAX_FRAME_BYTES = 8 * 1024 * 1024
        private const val MAX_SKIP_BYTES = 16 * 1024 * 1024
        private const val MAX_FRAMES = 200_000
    }
}

/** 识别 CUE / ISO 等暂不支持的封装，给出明确错误而非模糊的“未识别格式”。 */
@OptIn(UnstableApi::class)
class UnsupportedLosslessExtractor : Extractor {
    private var reason: String? = null

    override fun sniff(input: ExtractorInput): Boolean {
        val header = ByteArray(16)
        if (!input.peekFully(header, 0, 16, true)) return false
        val text = ExtractorBytes.ascii(header, 0, 16).trimStart('\uFEFF', ' ', '\t', '\r', '\n')
        reason = when {
            text.startsWith("MAC ") -> "APE（Monkey's Audio）暂不支持解码：当前 FFmpeg 构建未包含 APE 解码器"
            text.startsWith("REM ") || text.startsWith("FILE ") || text.startsWith("TITLE ") ||
                text.startsWith("PERFORMER ") -> "CUE 分轨文件需通过 CUE 播放列表展开后播放，暂不支持直接解码"
            else -> null
        }
        return reason != null
    }

    override fun init(output: ExtractorOutput) = Unit

    override fun read(input: ExtractorInput, seekPosition: PositionHolder): Int {
        throw ParserException.createForMalformedContainer(reason ?: "不支持的音频格式", null)
    }

    override fun seek(position: Long, timeUs: Long) = Unit
    override fun release() = Unit
}

@OptIn(UnstableApi::class)
private object ExtractorBytes {
    fun ascii(bytes: ByteArray, offset: Int, length: Int): String =
        String(bytes, offset, length, Charsets.US_ASCII)

    fun u16(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0xFF) shl 8) or (bytes[offset + 1].toInt() and 0xFF)

    fun u32(bytes: ByteArray, offset: Int): Long =
        ((bytes[offset].toLong() and 0xFF) shl 24) or
            ((bytes[offset + 1].toLong() and 0xFF) shl 16) or
            ((bytes[offset + 2].toLong() and 0xFF) shl 8) or
            (bytes[offset + 3].toLong() and 0xFF)

    fun u64(bytes: ByteArray, offset: Int): Long = (u32(bytes, offset) shl 32) or u32(bytes, offset + 4)

    fun le32(bytes: ByteArray, offset: Int): Long =
        (bytes[offset].toLong() and 0xFF) or
            ((bytes[offset + 1].toLong() and 0xFF) shl 8) or
            ((bytes[offset + 2].toLong() and 0xFF) shl 16) or
            ((bytes[offset + 3].toLong() and 0xFF) shl 24)

    fun le64(bytes: ByteArray, offset: Int): Long =
        le32(bytes, offset) or (le32(bytes, offset + 4) shl 32)

    fun extended80ToInt(bytes: ByteArray, offset: Int): Int {
        val exponent = u16(bytes, offset) and 0x7FFF
        val hi = u32(bytes, offset + 2)
        val lo = u32(bytes, offset + 6)
        if (exponent == 0 && hi == 0L && lo == 0L) return 0
        val sign = if ((bytes[offset].toInt() and 0x80) != 0) -1.0 else 1.0
        val mantissa = hi.toDouble() / 2147483648.0 + lo.toDouble() / 9223372036854775808.0
        return (sign * mantissa * Math.pow(2.0, (exponent - 16383).toDouble())).roundToInt().coerceAtLeast(0)
    }
}

/** 线性字节位置 ↔ 时间映射（固定码率原始 PCM）。 */
@OptIn(UnstableApi::class)
private class LinearSeekMap(
    private val durationUs: Long,
    private val dataStart: Long,
    private val dataEnd: Long,
    private val bytesPerSecond: Long,
) : SeekMap {
    override fun isSeekable(): Boolean = true
    override fun getDurationUs(): Long = durationUs
    override fun getSeekPoints(timeUs: Long): SeekMap.SeekPoints {
        val clamped = timeUs.coerceIn(0L, durationUs.coerceAtLeast(0L))
        val bytes = dataStart + (clamped * bytesPerSecond / 1_000_000L)
        val pos = bytes.coerceIn(dataStart, dataEnd)
        return SeekMap.SeekPoints(SeekPoint(pos, clamped))
    }
}

/**
 * AIFF / AIFC 提取器：输出原始 PCM 样本（大端 / AIFC `sowt` 小端由编码枚举声明）。
 */
@OptIn(UnstableApi::class)
class AiffExtractor : Extractor {

    private lateinit var output: ExtractorOutput
    private lateinit var trackOutput: TrackOutput
    private var state = STATE_READING_HEADER
    private var dataStart = 0L
    private var dataEnd = 0L
    private var channelCount = 0
    private var sampleRate = 0
    private var bitsPerSample = 0
    private var bytesPerFrame = 0
    private var frameCount = 0L
    private var pcmEncoding = C.ENCODING_INVALID
    private val scratch = ByteArray(64 * 1024)

    override fun init(output: ExtractorOutput) {
        this.output = output
        state = STATE_READING_HEADER
    }

    override fun sniff(input: ExtractorInput): Boolean {
        val header = ByteArray(12)
        if (!input.peekFully(header, 0, 12, true)) return false
        if (!ExtractorBytes.ascii(header, 0, 4).equals("FORM", ignoreCase = true)) return false
        val form = ExtractorBytes.ascii(header, 8, 4).uppercase()
        return form == "AIFF" || form == "AIFC"
    }

    override fun read(input: ExtractorInput, seekPosition: PositionHolder): Int {
        if (state == STATE_READING_HEADER) {
            parseHeader(input)
        }
        if (state == STATE_READING_DATA) {
            return readAudio(input)
        }
        return Extractor.RESULT_END_OF_INPUT
    }

    private fun parseHeader(input: ExtractorInput) {
        val header = ByteArray(12)
        input.readFully(header, 0, 12, true)
        val formType = ExtractorBytes.ascii(header, 8, 4).uppercase()
        if (formType != "AIFF" && formType != "AIFC") {
            throw ParserException.createForMalformedContainer("不是有效的 AIFF 文件", null)
        }
        var compression = "NONE"
        var ssndSize = 0L
        var ssndOffset = 0L
        val chunkHeader = ByteArray(8)
        while (true) {
            if (!input.readFully(chunkHeader, 0, 8, true)) break
            val id = ExtractorBytes.ascii(chunkHeader, 0, 4).uppercase()
            val size = ExtractorBytes.u32(chunkHeader, 4)
            when (id) {
                "COMM" -> {
                    val payload = ByteArray(size.toInt().coerceAtMost(64))
                    input.readFully(payload, 0, payload.size, true)
                    if (payload.size >= 18) {
                        channelCount = ExtractorBytes.u16(payload, 0)
                        frameCount = ExtractorBytes.u32(payload, 2)
                        bitsPerSample = ExtractorBytes.u16(payload, 6)
                        sampleRate = ExtractorBytes.extended80ToInt(payload, 8)
                        if (formType == "AIFC" && payload.size >= 22) {
                            compression = ExtractorBytes.ascii(payload, 18, 4).uppercase()
                        }
                    }
                    val skip = size.toInt() - payload.size
                    if (skip > 0) input.skipFully(skip)
                }
                "SSND" -> {
                    val ssnd = ByteArray(8)
                    input.readFully(ssnd, 0, 8, true)
                    val offset = ExtractorBytes.u32(ssnd, 0)
                    ssndOffset = offset
                    ssndSize = size
                    if (offset > 0L) input.skipFully(offset.toInt())
                    dataStart = input.position
                    break
                }
                else -> {
                    if (size > Int.MAX_VALUE) input.skipFully(Int.MAX_VALUE)
                    else input.skipFully(size.toInt())
                }
            }
            if ((size and 1L) != 0L) input.skipFully(1)
        }
        if (channelCount <= 0 || sampleRate <= 0 || bitsPerSample <= 0 || ssndSize <= 0) {
            throw ParserException.createForMalformedContainer("AIFF 头信息不完整", null)
        }
        val supported = compression.isEmpty() || compression == "NONE" || compression == "TWOS" ||
            compression == "SOWT"
        if (!supported) {
            throw ParserException.createForMalformedContainer(
                "不支持的 AIFF 压缩格式: $compression（仅支持未压缩 PCM / sowt）",
                null,
            )
        }
        pcmEncoding = when (bitsPerSample) {
            8 -> C.ENCODING_PCM_8BIT
            16 -> if (compression == "SOWT") C.ENCODING_PCM_16BIT else C.ENCODING_PCM_16BIT_BIG_ENDIAN
            24 -> if (compression == "SOWT") C.ENCODING_PCM_24BIT else C.ENCODING_PCM_24BIT_BIG_ENDIAN
            32 -> if (compression == "SOWT") C.ENCODING_PCM_32BIT else C.ENCODING_PCM_32BIT_BIG_ENDIAN
            else -> throw ParserException.createForMalformedContainer(
                "不支持的 AIFF 位深: $bitsPerSample bit",
                null,
            )
        }
        bytesPerFrame = channelCount * bitsPerSample / 8
        val declaredEnd = dataStart + (ssndSize - 8 - ssndOffset).coerceAtLeast(0)
        val length = input.length
        dataEnd = if (length > 0) min(declaredEnd, length) else declaredEnd
        val bytesPerSecond = sampleRate.toLong() * bytesPerFrame
        val durationUs = if (frameCount > 0) frameCount * 1_000_000L / sampleRate
        else (dataEnd - dataStart).coerceAtLeast(0) * 1_000_000L / bytesPerSecond.coerceAtLeast(1)
        val bitrate = (bytesPerSecond * 8).toInt()
        trackOutput = output.track(0, C.TRACK_TYPE_AUDIO)
        trackOutput.format(
            Format.Builder()
                .setContainerMimeType("audio/aiff")
                .setSampleMimeType(MimeTypes.AUDIO_RAW)
                .setPcmEncoding(pcmEncoding)
                .setChannelCount(channelCount)
                .setSampleRate(sampleRate)
                .setAverageBitrate(bitrate)
                .setPeakBitrate(bitrate)
                .setMaxInputSize(65_536)
                .build(),
        )
        val seekMap = LinearSeekMap(durationUs, dataStart, dataEnd, bytesPerSecond)
        output.seekMap(seekMap)
        trackOutput.durationUs(durationUs)
        output.endTracks()
        state = STATE_READING_DATA
    }

    private fun readAudio(input: ExtractorInput): Int {
        val pos = input.position
        if (pos >= dataEnd) return Extractor.RESULT_END_OF_INPUT
        val remaining = dataEnd - pos
        val alignedMax = (min(remaining, 65_536L) / bytesPerFrame) * bytesPerFrame
        if (alignedMax <= 0) return Extractor.RESULT_END_OF_INPUT
        val timeUs = (pos - dataStart) * 1_000_000L /
            (sampleRate.toLong() * bytesPerFrame).coerceAtLeast(1L)
        val read = trackOutput.sampleData(input, alignedMax.toInt(), true)
        if (read == Extractor.RESULT_END_OF_INPUT) return Extractor.RESULT_END_OF_INPUT
        if (read <= 0) return Extractor.RESULT_CONTINUE
        val frames = read / bytesPerFrame
        val size = frames * bytesPerFrame
        if (size > 0) {
            trackOutput.sampleMetadata(timeUs, C.BUFFER_FLAG_KEY_FRAME, size, 0, null)
        }
        return Extractor.RESULT_CONTINUE
    }

    override fun seek(position: Long, timeUs: Long) {
        // 输入位置由 ProgressiveMediaSource 按 SeekMap 重定位；这里无需缓存
    }

    override fun release() = Unit

    companion object {
        private const val STATE_READING_HEADER = 0
        private const val STATE_READING_DATA = 1
    }
}

/**
 * DSF / DFF 提取器：将 1-bit DSD 流做盒式平均抽取转成 16-bit PCM（44100Hz 级别）输出。
 *
 * 说明：Android AudioTrack 与 Media3 均不支持 DSD 直通原始输出，故在提取器内做低通 +
 * 抽取转换；保证可播放、可 seek、显示时长。音质受简单盒式滤波限制。
 */
@OptIn(UnstableApi::class)
class DsdExtractor : Extractor {

    private lateinit var output: ExtractorOutput
    private lateinit var trackOutput: TrackOutput
    private var state = STATE_HEADER
    private var containerDsf = false
    private var channels = 0
    private var dsdRate = 0
    private var sampleCountPerChannel = 0L
    private var dataStart = 0L
    private var dataEnd = 0L
    private var blockSizePerChannel = 4096
    private var lsbFirst = false
    private var decimation = 64
    private var outputRate = 44100
    private var outputFrames = 0L
    private var baseTimeUs = 0L
    private lateinit var decoders: Array<ChannelDecoder>
    private val rawBlocks = arrayOfNulls<ByteArray>(8)
    private val pcmSamples = arrayOfNulls<ShortArray>(8)

    override fun init(output: ExtractorOutput) {
        this.output = output
        state = STATE_HEADER
    }

    override fun sniff(input: ExtractorInput): Boolean {
        val header = ByteArray(16)
        if (!input.peekFully(header, 0, 16, true)) return false
        val id = ExtractorBytes.ascii(header, 0, 4)
        if (id == "DSD ") return true
        if (id.equals("FRM8", ignoreCase = true)) {
            return ExtractorBytes.ascii(header, 12, 4).equals("DSD ", ignoreCase = false)
        }
        return false
    }

    override fun read(input: ExtractorInput, seekPosition: PositionHolder): Int {
        if (state == STATE_HEADER) {
            parseHeader(input)
        }
        if (state != STATE_DATA) return Extractor.RESULT_END_OF_INPUT
        if (input.position >= dataEnd) return Extractor.RESULT_END_OF_INPUT
        return readAndConvert(input)
    }

    private fun parseHeader(input: ExtractorInput) {
        val head = ByteArray(16)
        input.readFully(head, 0, 12, true)
        val magic = ExtractorBytes.ascii(head, 0, 4)
        containerDsf = magic == "DSD "
        if (containerDsf) {
            // 前 12 字节已读：DSD chunk 剩余 16 字节（fileSize + metadataPtr）
            input.readFully(head, 0, 16, true)
            val fileSize = ExtractorBytes.le64(head, 0)
            val metadataPtr = ExtractorBytes.le64(head, 8)
            val chunkHeader = ByteArray(12)
            while (true) {
                if (!input.readFully(chunkHeader, 0, 12, true)) break
                val id = ExtractorBytes.ascii(chunkHeader, 0, 4)
                val size = ExtractorBytes.le64(chunkHeader, 4)
                if (id == "fmt ") {
                    val fmt = ByteArray(40)
                    input.readFully(fmt, 0, 40, true)
                    val channelType = ExtractorBytes.le32(fmt, 8).toInt()
                    channels = when (channelType) {
                        1 -> 1
                        2 -> 2
                        3 -> 3
                        4 -> 4
                        5 -> 5
                        6 -> 6
                        7 -> 2
                        else -> ExtractorBytes.le32(fmt, 12).toInt().coerceAtLeast(1)
                    }
                    if (ExtractorBytes.le32(fmt, 12).toInt() > 0 && channelType == 0) {
                        channels = ExtractorBytes.le32(fmt, 12).toInt()
                    }
                    dsdRate = ExtractorBytes.le32(fmt, 16).toInt()
                    sampleCountPerChannel = ExtractorBytes.le64(fmt, 24)
                    blockSizePerChannel = ExtractorBytes.le32(fmt, 32).toInt().coerceAtLeast(1)
                    lsbFirst = true
                    val extra = size - 12 - 40
                    if (extra > 0) input.skipFully(extra.toInt())
                } else if (id == "data") {
                    dataStart = input.position
                    val tail = if (metadataPtr in (dataStart + 1)..fileSize) metadataPtr else fileSize
                    dataEnd = if (tail > dataStart) tail else dataStart + (size - 12).coerceAtLeast(0)
                    break
                } else {
                    val payloadSize = size - 12
                    if (payloadSize in 1..Int.MAX_VALUE) input.skipFully(payloadSize.toInt()) else break
                }
            }
        } else if (magic.equals("FRM8", ignoreCase = true)) {
            // 已读前 12 字节：再读 4 字节 form type（应为 "DSD "），随后从第 16 字节开始解析 chunk
            val formTypeBytes = ByteArray(4)
            input.readFully(formTypeBytes, 0, 4, true)
            val formType = ExtractorBytes.ascii(formTypeBytes, 0, 4)
            if (!formType.equals("DSD ", ignoreCase = false)) {
                throw ParserException.createForMalformedContainer("不是有效的 DSDIFF 文件", null)
            }
            val chunkHeader = ByteArray(12)
            while (true) {
                if (!input.readFully(chunkHeader, 0, 12, true)) break
                val id = ExtractorBytes.ascii(chunkHeader, 0, 4)
                val size = ExtractorBytes.u64(chunkHeader, 4)
                if (id == "PROP") {
                    val propEnd = input.position + size
                    // 跳过 "SND " 标识
                    input.readFully(ByteArray(4), 0, 4, true)
                    while (input.position + 12 <= propEnd) {
                        val subHeader = ByteArray(12)
                        if (!input.readFully(subHeader, 0, 12, true)) break
                        val sid = ExtractorBytes.ascii(subHeader, 0, 4)
                        val ssize = ExtractorBytes.u64(subHeader, 4)
                        when (sid) {
                            "FS  " -> {
                                val fs = ByteArray(4)
                                input.readFully(fs, 0, 4, true)
                                dsdRate = ExtractorBytes.u32(fs, 0).toInt()
                                if (ssize > 4) input.skipFully((ssize - 4).toInt())
                            }
                            "CHNL" -> {
                                val ch = ByteArray(2 + ssize.toInt().coerceAtMost(32))
                                input.readFully(ch, 0, ch.size, true)
                                channels = ExtractorBytes.u16(ch, 0).coerceAtLeast(1)
                                val rest = ssize.toInt() - (ch.size - 2)
                                if (rest > 0) input.skipFully(rest)
                            }
                            "CMPR" -> {
                                val cm = ByteArray(ssize.toInt().coerceAtMost(64))
                                input.readFully(cm, 0, cm.size, true)
                                val rest = ssize.toInt() - cm.size
                                if (rest > 0) input.skipFully(rest)
                            }
                            else -> if (ssize in 1..Int.MAX_VALUE) input.skipFully(ssize.toInt())
                        }
                        if ((ssize and 1L) != 0L && input.position < propEnd) input.skipFully(1)
                    }
                    val toPropEnd = propEnd - input.position
                    if (toPropEnd > 0) input.skipFully(toPropEnd.toInt())
                } else if (id == "DSD ") {
                    dataStart = input.position
                    dataEnd = dataStart + size
                    break
                } else {
                    if (size in 1..Int.MAX_VALUE) input.skipFully(size.toInt()) else break
                }
                if ((size and 1L) != 0L) input.skipFully(1)
            }
            lsbFirst = false
            blockSizePerChannel = 4096
        } else {
            throw ParserException.createForMalformedContainer("不支持的 DSD 封装", null)
        }
        if (channels <= 0 || dsdRate <= 0 || dataEnd <= dataStart) {
            throw ParserException.createForMalformedContainer("DSD 头信息不完整", null)
        }
        if (channels > rawBlocks.size) {
            throw ParserException.createForMalformedContainer("DSD 声道数过多: $channels", null)
        }
        decimation = chooseDecimation(dsdRate)
        outputRate = dsdRate / decimation
        val totalFrames = if (sampleCountPerChannel > 0) sampleCountPerChannel
        else ((dataEnd - dataStart) / channels) * 8L
        val durationUs = totalFrames.coerceAtLeast(1) * 1_000_000L / dsdRate
        val format = Format.Builder()
            .setContainerMimeType(if (containerDsf) "audio/dsf" else "audio/dff")
            .setSampleMimeType(MimeTypes.AUDIO_RAW)
            .setPcmEncoding(C.ENCODING_PCM_16BIT)
            .setChannelCount(channels)
            .setSampleRate(outputRate)
            .setMaxInputSize(65_536)
            .build()
        trackOutput = output.track(0, C.TRACK_TYPE_AUDIO)
        trackOutput.format(format)
        output.seekMap(DsdSeekMap(durationUs, this))
        trackOutput.durationUs(durationUs)
        output.endTracks()
        decoders = Array(channels) { ChannelDecoder(decimation) }
        for (i in 0 until channels) {
            rawBlocks[i] = ByteArray(blockSizePerChannel)
            pcmSamples[i] = ShortArray(blockSizePerChannel * 8 / decimation + 8)
        }
        outputFrames = 0L
        baseTimeUs = 0L
        state = STATE_DATA
    }

    private fun chooseDecimation(rate: Int): Int {
        val target = 44_100
        val raw = (rate / target).coerceAtLeast(1)
        // 取最接近的 16 倍数，保证 4096 字节块（32768 bit）可整除
        var best = 64
        for (candidate in intArrayOf(16, 32, 64, 128, 256, 512)) {
            if (candidate >= raw * 0.75f) {
                best = candidate
                break
            }
        }
        return best
    }

    private fun readAndConvert(input: ExtractorInput): Int {
        val groupBytes = blockSizePerChannel.toLong() * channels
        if (input.position + groupBytes > dataEnd) {
            // 尾部不足一个块：尽量读完剩余整通道？直接结束避免越界
            return Extractor.RESULT_END_OF_INPUT
        }
        val counts = IntArray(channels)
        for (ch in 0 until channels) {
            val buf = rawBlocks[ch]!!
            input.readFully(buf, 0, blockSizePerChannel, true)
            counts[ch] = decoders[ch].feed(buf, blockSizePerChannel, lsbFirst, pcmSamples[ch]!!)
        }
        val frames = counts.minOrNull() ?: 0
        if (frames <= 0) return Extractor.RESULT_CONTINUE
        val out = ByteArray(frames * channels * 2)
        var offset = 0
        for (frame in 0 until frames) {
            for (ch in 0 until channels) {
                val sample = pcmSamples[ch]!![frame].toInt()
                out[offset++] = (sample and 0xFF).toByte()
                out[offset++] = ((sample shr 8) and 0xFF).toByte()
            }
        }
        val timeUs = baseTimeUs + outputFrames * 1_000_000L / outputRate
        val data = ParsableByteArray(out)
        trackOutput.sampleData(data, out.size)
        trackOutput.sampleMetadata(timeUs, C.BUFFER_FLAG_KEY_FRAME, out.size, 0, null)
        outputFrames += frames
        return Extractor.RESULT_CONTINUE
    }

    override fun seek(position: Long, timeUs: Long) {
        state = if (state == STATE_DATA) STATE_DATA else state
        baseTimeUs = timeUs.coerceAtLeast(0L)
        outputFrames = 0L
        if (::decoders.isInitialized) {
            decoders = Array(channels) { ChannelDecoder(decimation) }
        }
    }

    override fun release() = Unit

    /** DSF/DFF seek：按块边界粗略映射（DSD 1bit，每通道每块固定字节数）。 */
    private class DsdSeekMap(
        private val durationUs: Long,
        private val owner: DsdExtractor,
    ) : SeekMap {
        override fun isSeekable(): Boolean = true
        override fun getDurationUs(): Long = durationUs
        override fun getSeekPoints(timeUs: Long): SeekMap.SeekPoints {
            val clamped = timeUs.coerceIn(0L, durationUs.coerceAtLeast(0L))
            val pos = owner.seekPositionForTime(clamped)
            return SeekMap.SeekPoints(SeekPoint(pos, clamped))
        }
    }

    private fun seekPositionForTime(timeUs: Long): Long {
        val totalBytesPerChannel = (dataEnd - dataStart) / channels.coerceAtLeast(1)
        val totalFrames = sampleCountPerChannel.takeIf { it > 0 }
            ?: (totalBytesPerChannel * 8L)
        val framesPerSec = dsdRate.coerceAtLeast(1)
        val targetBits = (timeUs * framesPerSec / 1_000_000L).coerceIn(0L, totalFrames)
        val targetBytes = targetBits / 8L
        val blockIndex = targetBytes / blockSizePerChannel
        val pos = dataStart + blockIndex * blockSizePerChannel * channels
        return pos.coerceIn(dataStart, dataEnd)
    }

    private class ChannelDecoder(private val decimation: Int) {
        private var accumulator = 0
        private var count = 0

        fun feed(bytes: ByteArray, length: Int, lsbFirst: Boolean, out: ShortArray): Int {
            var written = 0
            for (i in 0 until length) {
                val b = bytes[i].toInt() and 0xFF
                for (bitIndex in 0 until 8) {
                    val bit = if (lsbFirst) (b shr bitIndex) and 1 else (b shr (7 - bitIndex)) and 1
                    accumulator += if (bit == 1) 1 else -1
                    count++
                    if (count == decimation) {
                        val avg = accumulator.toFloat() / decimation
                        val sample = (avg * 32767f).roundToInt().coerceIn(-32768, 32767)
                        if (written < out.size) out[written++] = sample.toShort()
                        accumulator = 0
                        count = 0
                    }
                }
            }
            return written
        }
    }

    companion object {
        private const val STATE_HEADER = 0
        private const val STATE_DATA = 1
    }
}
