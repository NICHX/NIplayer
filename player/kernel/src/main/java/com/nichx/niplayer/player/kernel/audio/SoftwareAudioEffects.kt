package com.nichx.niplayer.player.kernel.audio

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioOutput
import androidx.media3.exoplayer.audio.AudioOutputProvider
import androidx.media3.exoplayer.audio.ForwardingAudioOutput
import androidx.media3.exoplayer.audio.ForwardingAudioOutputProvider
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin

/**
 * 软件音频效果链（Media3 [AudioOutputProvider] 包装）。
 *
 * 在 PCM 送入 AudioTrack 之前完成：10 段 peaking 均衡器、前级增益（含自动余量）、
 * 声道平衡、单声道下混。相比 `android.media.audiofx.Equalizer`：
 * - 不插入 AudioFlinger 效果链，不存在效果链重建爆音；
 * - 频段固定 10 段、支持前级 / 平衡 / 单声道，跨机型行为一致；
 * - offload / tunneling 等无法拿到 PCM 的路径自动旁路。
 *
 * 配置通过 [config] 每次写缓冲时读取，修改设置后下一块音频即生效，无需重建输出。
 */
@OptIn(UnstableApi::class)
class SoftwareAudioEffectsProvider(
    delegate: AudioOutputProvider,
    private val config: () -> AudioEffectConfig,
    /** 是否向 [AudioRhythmBus] 输出节奏分析数据（仅音频播放器需要）。 */
    private val rhythmEnabled: () -> Boolean = { false },
) : ForwardingAudioOutputProvider(delegate) {

    override fun getAudioOutput(config: AudioOutputProvider.OutputConfig): AudioOutput {
        val delegateOutput = super.getAudioOutput(config)
        return SoftwareEffectsAudioOutput(delegateOutput, config, this.config, rhythmEnabled)
    }

    /**
     * 效果链开启时禁用 offload 支持：offload 由硬件直接输出压缩码流，不会经过 [AudioOutput.write]，
     * 软件效果无法生效。禁用 offload 后 Chromium/ExoPlayer 会改走 PCM 路径，效果才会真正听到。
     */
    override fun getFormatSupport(
        formatConfig: AudioOutputProvider.FormatConfig,
    ): AudioOutputProvider.FormatSupport {
        val support = super.getFormatSupport(formatConfig)
        if (!config().chainActive || !support.isFormatSupportedForOffload) return support
        return support.buildUpon()
            .setIsFormatSupportedForOffload(false)
            .setIsGaplessSupportedForOffload(false)
            .setIsSpeedChangeSupportedForOffload(false)
            .build()
    }
}

@OptIn(UnstableApi::class)
private class SoftwareEffectsAudioOutput(
    delegate: AudioOutput,
    outputConfig: AudioOutputProvider.OutputConfig,
    private val config: () -> AudioEffectConfig,
    private val rhythmEnabled: () -> Boolean,
) : ForwardingAudioOutput(delegate) {

    private val sampleRate: Int = outputConfig.sampleRate
    private val channels: Int = Integer.bitCount(outputConfig.channelMask).coerceIn(1, 8)
    private val encoding: Int = outputConfig.encoding
    private val bytesPerSample: Int = when (encoding) {
        C.ENCODING_PCM_16BIT -> 2
        C.ENCODING_PCM_24BIT -> 3
        C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> 4
        else -> 0
    }
    private val supported: Boolean = !outputConfig.isOffload &&
        !outputConfig.isTunneling &&
        bytesPerSample > 0 &&
        sampleRate > 0

    private val frame = DoubleArray(channels)
    private var filters: Array<PeakingFilter> = emptyArray()
    private var applied: AudioEffectConfig? = null
    private var gain: Double = 1.0
    /** 上一次未写完的缓冲：同一 buffer 再次进入 write 时已整体处理过，避免重复处理。 */
    private var pending: ByteBuffer? = null

    override fun write(buffer: ByteBuffer, encodedAccessUnitCount: Int, presentationTimeUs: Long): Boolean {
        val effects = config()
        if (supported && buffer !== pending) {
            // 节奏分析旁路读取原始 PCM（不改样本，bit-perfect 可共存）
            if (rhythmEnabled()) {
                runCatching { feedRhythm(buffer, buffer.position(), buffer.limit()) }
            }
            if (effects.chainActive) {
                prepare(effects)
                runCatching { process(buffer, buffer.position(), buffer.limit(), effects) }
            }
        }
        val result = super.write(buffer, encodedAccessUnitCount, presentationTimeUs)
        pending = if (buffer.hasRemaining()) buffer else null
        return result
    }

    /** 把当前缓冲按帧混合成单声道样本送入节奏检测器。 */
    private fun feedRhythm(buffer: ByteBuffer, start: Int, end: Int) {
        val frameBytes = bytesPerSample * channels
        if (frameBytes <= 0) return
        AudioRhythmBus.beginBuffer(sampleRate)
        var index = start
        while (index + frameBytes <= end) {
            var mono = 0.0
            for (channel in 0 until channels) {
                mono += readSample(buffer, index + channel * bytesPerSample)
            }
            AudioRhythmBus.accumulate((mono / channels).toFloat().coerceIn(-1f, 1f))
            index += frameBytes
        }
        AudioRhythmBus.finishBuffer()
    }

    override fun flush() {
        super.flush()
        pending = null
        filters.forEach { it.reset() }
    }

    private fun prepare(effects: AudioEffectConfig) {
        if (effects == applied) return
        val wanted = if (effects.equalizerActive) {
            AudioEffectConfig.BAND_FREQUENCIES_HZ.indices.filter { index ->
                abs(effects.bandLevelMb(index)) >= MIN_BAND_MB &&
                    AudioEffectConfig.BAND_FREQUENCIES_HZ[index] < sampleRate * 0.45f
            }
        } else {
            emptyList()
        }
        // 频率固定有序：同频率旧滤波器可直接复用状态、只换系数，拖动滑块时不产生状态重置
        val previous = filters.associateBy { it.centerFreqHz }
        filters = Array(wanted.size) { i ->
            val band = wanted[i]
            val freq = AudioEffectConfig.BAND_FREQUENCIES_HZ[band]
            val fresh = PeakingFilter(
                centerFreqHz = freq,
                sampleRate = sampleRate.toDouble(),
                q = Q_FACTOR,
                gainDb = effects.bandLevelMb(band) / 100.0,
                channels = channels,
            )
            val reusable = previous[freq]?.takeIf { it.channels == channels }
            if (reusable != null) {
                reusable.adoptCoefficients(fresh)
                reusable
            } else {
                fresh
            }
        }
        // 若多个频段同时提升，按最大提升量的一半自动回退，防止叠加削波；用户前级增益叠加其上
        val maxBoostDb = if (effects.equalizerActive) {
            wanted.maxOfOrNull { effects.bandLevelMb(it) / 100.0 }?.coerceAtLeast(0.0) ?: 0.0
        } else {
            0.0
        }
        val effectivePreampDb = if (effects.equalizerActive) effects.preampDb - maxBoostDb * 0.5 else 0.0
        gain = 10.0.pow(effectivePreampDb / 20.0)
        applied = effects
    }

    private fun process(buffer: ByteBuffer, start: Int, end: Int, effects: AudioEffectConfig) {
        val frameBytes = bytesPerSample * channels
        val stereo = channels == 2
        val leftGain = if (stereo && effects.balance > 0f) (1.0f - effects.balance).toDouble() else 1.0
        val rightGain = if (stereo && effects.balance < 0f) (1.0f + effects.balance).toDouble() else 1.0
        val activeFilters = filters
        val currentGain = gain
        val mono = effects.mono

        var index = start
        while (index + frameBytes <= end) {
            for (channel in 0 until channels) {
                frame[channel] = readSample(buffer, index + channel * bytesPerSample)
            }
            if (mono && channels >= 2) {
                var sum = 0.0
                for (channel in 0 until channels) sum += frame[channel]
                val average = sum / channels
                for (channel in 0 until channels) frame[channel] = average
            }
            for (channel in 0 until channels) {
                var value = frame[channel] * currentGain
                for (filter in activeFilters) value = filter.process(channel, value)
                if (stereo) value *= if (channel == 0) leftGain else rightGain
                writeSample(buffer, index + channel * bytesPerSample, value)
            }
            index += frameBytes
        }
    }

    private fun readSample(buffer: ByteBuffer, at: Int): Double = when (encoding) {
        C.ENCODING_PCM_16BIT -> buffer.getShort(at) / 32768.0
        C.ENCODING_PCM_24BIT -> {
            val b0 = buffer.get(at).toInt() and 0xFF
            val b1 = buffer.get(at + 1).toInt() and 0xFF
            val b2 = buffer.get(at + 2).toInt()
            ((b2 shl 16) or (b1 shl 8) or b0) / 8388608.0
        }
        C.ENCODING_PCM_32BIT -> buffer.getInt(at) / 2147483648.0
        else -> buffer.getFloat(at).toDouble()
    }

    private fun writeSample(buffer: ByteBuffer, at: Int, value: Double) {
        when (encoding) {
            C.ENCODING_PCM_16BIT -> {
                buffer.putShort(at, (value * 32768.0).roundToInt().coerceIn(-32768, 32767).toShort())
            }
            C.ENCODING_PCM_24BIT -> {
                val sample = (value * 8388608.0).roundToInt().coerceIn(-8388608, 8388607)
                buffer.put(at, sample.toByte())
                buffer.put(at + 1, (sample shr 8).toByte())
                buffer.put(at + 2, (sample shr 16).toByte())
            }
            C.ENCODING_PCM_32BIT -> {
                val sample = (value * 2147483648.0).roundToLong()
                    .coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong())
                    .toInt()
                buffer.putInt(at, sample)
            }
            else -> buffer.putFloat(at, value.coerceIn(-1.0, 1.0).toFloat())
        }
    }

    private companion object {
        /** |增益| 小于 0.05 dB 的频段不建滤波器。 */
        const val MIN_BAND_MB = 5
        /** 10 段（约 1 倍频程间距）对应的 peaking 滤波器 Q 值。 */
        const val Q_FACTOR = 1.41
    }
}

/**
 * 双二阶 peaking 滤波器（RBJ Audio EQ Cookbook），按声道保存状态。
 */
private class PeakingFilter(
    val centerFreqHz: Float,
    sampleRate: Double,
    q: Double,
    gainDb: Double,
    val channels: Int,
) {
    private var b0 = 1.0
    private var b1 = 0.0
    private var b2 = 0.0
    private var a1 = 0.0
    private var a2 = 0.0

    private val x1 = DoubleArray(channels)
    private val x2 = DoubleArray(channels)
    private val y1 = DoubleArray(channels)
    private val y2 = DoubleArray(channels)

    init {
        compute(sampleRate, q, gainDb)
    }

    private fun compute(sampleRate: Double, q: Double, gainDb: Double) {
        val a = 10.0.pow(gainDb / 40.0)
        val w0 = 2.0 * PI * centerFreqHz / sampleRate
        val cosW0 = cos(w0)
        val alpha = sin(w0) / (2.0 * q)
        val a0 = 1.0 + alpha / a
        b0 = (1.0 + alpha * a) / a0
        b1 = (-2.0 * cosW0) / a0
        b2 = (1.0 - alpha * a) / a0
        a1 = (-2.0 * cosW0) / a0
        a2 = (1.0 - alpha / a) / a0
    }

    /** 复用滤波器状态，仅替换系数（配置变化时避免清零历史采样造成爆音）。 */
    fun adoptCoefficients(other: PeakingFilter) {
        b0 = other.b0
        b1 = other.b1
        b2 = other.b2
        a1 = other.a1
        a2 = other.a2
    }

    fun reset() {
        x1.fill(0.0)
        x2.fill(0.0)
        y1.fill(0.0)
        y2.fill(0.0)
    }

    fun process(channel: Int, x: Double): Double {
        val y = b0 * x + b1 * x1[channel] + b2 * x2[channel] - a1 * y1[channel] - a2 * y2[channel]
        x2[channel] = x1[channel]
        x1[channel] = x
        y2[channel] = y1[channel]
        y1[channel] = y
        return y
    }
}
