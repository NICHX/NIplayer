package com.nichx.niplayer.player.kernel.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 均衡器频响曲线计算（与 [SoftwareAudioEffects] 的 peaking biquad 参数保持一致），
 * 供设置页可视化使用。
 */
object EqualizerResponse {

    /** 与 SoftwareAudioEffects 保持一致的采样率假设（仅用于可视化，不影响实际输出）。 */
    private const val SAMPLE_RATE = 48_000.0

    /** 与 SoftwareAudioEffects.Q_FACTOR 保持一致。 */
    private const val Q = 1.41

    /** 计算 20Hz ~ 20kHz 对数分布的 [points] 个频点上的叠加增益（dB，含前级）。 */
    fun computeCurveDb(
        bandLevelsMb: IntArray,
        preampMb: Int,
        points: Int = 128,
    ): FloatArray {
        val result = FloatArray(points)
        val preampDb = preampMb / 100.0
        for (i in 0 until points) {
            val t = if (points <= 1) 0.0 else i.toDouble() / (points - 1)
            val freq = 20.0 * (20000.0 / 20.0).pow(t)
            var db = preampDb
            for (band in bandLevelsMb.indices) {
                val gainMb = bandLevelsMb[band]
                if (gainMb == 0) continue
                val center = AudioEffectConfig.BAND_FREQUENCIES_HZ.getOrNull(band) ?: continue
                db += peakingGainDb(freq, center.toDouble(), gainMb / 100.0)
            }
            result[i] = db.toFloat().coerceIn(-24f, 24f)
        }
        return result
    }

    /** 单段 peaking biquad 在指定频率处的幅频增益（dB）。 */
    fun peakingGainDb(freqHz: Double, centerHz: Double, gainDb: Double): Double {
        if (gainDb == 0.0 || freqHz <= 0.0 || centerHz <= 0.0) return 0.0
        val a = 10.0.pow(gainDb / 40.0)
        val w0 = 2.0 * PI * centerHz / SAMPLE_RATE
        val alpha = sin(w0) / (2.0 * Q)
        val b0 = 1.0 + alpha * a
        val b1 = -2.0 * cos(w0)
        val b2 = 1.0 - alpha * a
        val a0 = 1.0 + alpha / a
        val a1 = -2.0 * cos(w0)
        val a2 = 1.0 - alpha / a
        val w = 2.0 * PI * freqHz / SAMPLE_RATE
        val cosW = cos(w)
        val sinW = sin(w)
        val cos2W = cos(2.0 * w)
        val sin2W = sin(2.0 * w)
        val numRe = b0 + b1 * cosW + b2 * cos2W
        val numIm = -(b1 * sinW + b2 * sin2W)
        val denRe = a0 + a1 * cosW + a2 * cos2W
        val denIm = -(a1 * sinW + a2 * sin2W)
        val numMag = sqrt(numRe * numRe + numIm * numIm)
        val denMag = sqrt(denRe * denRe + denIm * denIm)
        if (denMag == 0.0) return 0.0
        return 20.0 * log10(numMag / denMag)
    }
}
