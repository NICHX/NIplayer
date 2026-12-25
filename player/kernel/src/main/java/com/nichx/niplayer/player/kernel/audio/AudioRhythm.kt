package com.nichx.niplayer.player.kernel.audio

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sqrt

/** 音频节奏电平：energy 为平滑后的整体能量（0..1），beat 为节拍脉冲（0..1，逐渐衰减）。 */
data class AudioRhythmLevel(
    val energy: Float = 0f,
    val beat: Float = 0f,
)

/**
 * 轻量 PCM 节奏检测器（纯逻辑，便于单测）。
 *
 * 在音频输出链中累计 RMS 与约 120Hz 低通低频能量：
 * - energy 平滑跟随整体响度；
 * - 低频能量相对慢速基线突增且超过冷却时间时触发一次 beat 脉冲，随后按时间衰减。
 */
class AudioRhythmDetector {

    private var sampleRate = 44_100
    private var lowAlpha = 0f
    private var lowState = 0f
    private var sumSquares = 0f
    private var lowSquares = 0f
    private var frames = 0
    private var totalFrames = 0L
    private var energy = 0f
    private var lowBaseline = 0f
    private var beatPulse = 0f
    private var beatHoldMs = 0f
    private var lastBeatMs = -10_000L

    /** 开始一个音频缓冲的统计。 */
    fun beginBuffer(rate: Int) {
        if (rate > 0) sampleRate = rate
        lowAlpha = (1.0 - exp(-2.0 * PI * LOW_PASS_HZ / sampleRate)).toFloat()
        sumSquares = 0f
        lowSquares = 0f
        frames = 0
    }

    /** 累计一帧单声道样本（-1..1）。 */
    fun accumulate(sample: Float) {
        lowState += (sample - lowState) * lowAlpha
        sumSquares += sample * sample
        lowSquares += lowState * lowState
        frames++
    }

    /** 完成当前缓冲并返回更新后的电平。 */
    fun finishBuffer(): AudioRhythmLevel {
        if (frames <= 0) return AudioRhythmLevel(energy, beatPulse)
        val invFrames = 1f / frames
        val rms = sqrt(sumSquares * invFrames).coerceIn(0f, 1f)
        val lowRms = sqrt(lowSquares * invFrames).coerceIn(0f, 1f)
        val deltaMs = frames * 1000f / sampleRate
        totalFrames += frames
        val nowMs = totalFrames * 1000L / sampleRate

        // 整体能量：按时间做指数平滑（起音稍快、释放更慢），避免缓冲边界跳变
        val targetEnergy = (rms * ENERGY_GAIN).coerceIn(0f, 1f)
        val energyTau = if (targetEnergy > energy) ENERGY_ATTACK_MS else ENERGY_RELEASE_MS
        energy += (targetEnergy - energy) * smoothingFactor(deltaMs, energyTau)

        // 低频基线慢速跟随，用于相对阈值检测鼓点/重拍
        lowBaseline += (lowRms - lowBaseline) * smoothingFactor(deltaMs, BASELINE_TAU_MS)
        val threshold = max(BEAT_ABS_MIN, lowBaseline * BEAT_RELATIVE_RATIO)
        if (lowRms > threshold && nowMs - lastBeatMs >= BEAT_COOLDOWN_MS) {
            beatHoldMs = BEAT_HOLD_MS
            lastBeatMs = nowMs
        }
        // 节拍包络：平滑起音 + 慢释放，不再瞬间拉满形成闪烁
        val beatTarget = if (beatHoldMs > 0f) 1f else 0f
        beatHoldMs = (beatHoldMs - deltaMs).coerceAtLeast(0f)
        val beatTau = if (beatTarget > beatPulse) BEAT_ATTACK_MS else BEAT_RELEASE_MS
        beatPulse += (beatTarget - beatPulse) * smoothingFactor(deltaMs, beatTau)
        if (beatPulse < 0.002f) beatPulse = 0f

        frames = 0
        sumSquares = 0f
        lowSquares = 0f
        return AudioRhythmLevel(energy = energy, beat = beatPulse)
    }

    /** 停止 / 关闭时清零。 */
    fun reset() {
        sampleRate = 44_100
        lowAlpha = 0f
        lowState = 0f
        sumSquares = 0f
        lowSquares = 0f
        frames = 0
        totalFrames = 0L
        energy = 0f
        lowBaseline = 0f
        beatPulse = 0f
        beatHoldMs = 0f
        lastBeatMs = -10_000L
    }

    private fun smoothingFactor(deltaMs: Float, tauMs: Float): Float =
        (1f - exp(-deltaMs / tauMs.coerceAtLeast(1f))).coerceIn(0f, 1f)

    private companion object {
        const val LOW_PASS_HZ = 120.0
        const val ENERGY_GAIN = 2.2f
        const val ENERGY_ATTACK_MS = 180f
        const val ENERGY_RELEASE_MS = 560f
        const val BASELINE_TAU_MS = 420f
        const val BEAT_ABS_MIN = 0.012f
        const val BEAT_RELATIVE_RATIO = 1.45f
        const val BEAT_COOLDOWN_MS = 160L
        const val BEAT_HOLD_MS = 85f
        const val BEAT_ATTACK_MS = 90f
        const val BEAT_RELEASE_MS = 420f
    }
}

/** 全局音频节奏总线：音频输出线程写入，界面读取。 */
object AudioRhythmBus {
    private val detector = AudioRhythmDetector()
    private val _level = MutableStateFlow(AudioRhythmLevel())
    val level: StateFlow<AudioRhythmLevel> = _level.asStateFlow()

    fun beginBuffer(sampleRate: Int) {
        detector.beginBuffer(sampleRate)
    }

    fun accumulate(sample: Float) {
        detector.accumulate(sample)
    }

    fun finishBuffer() {
        _level.value = detector.finishBuffer()
    }

    fun reset() {
        detector.reset()
        _level.value = AudioRhythmLevel()
    }
}
