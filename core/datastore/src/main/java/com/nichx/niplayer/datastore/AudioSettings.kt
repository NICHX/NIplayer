package com.nichx.niplayer.datastore

import com.tencent.mmkv.MMKV

/**
 * 音频效果偏好设置（软件 10 段均衡器 + 前级 + 声道平衡 + 单声道）。
 *
 * - [equalizerEnabled]：效果总开关，默认 false（关闭时输出链完全旁路）
 * - [equalizerPresetIndex]：预设索引；`-1` 表示自定义频段增益
 * - 频段增益通过 [getBandLevel] / [setBandLevel] 按 band 索引存储（单位 mB，1 dB = 100 mB）
 * - [equalizerPreampMb]：前级增益（单位 mB）
 * - [balance]：声道平衡（-1 全左 ~ 0 居中 ~ 1 全右）
 * - [mono]：多声道下混为单声道
 *
 * 频段频率与 :player:kernel 的 `AudioEffectConfig.BAND_FREQUENCIES_HZ` 保持一致；
 * 新键统一使用 `audio_eq10_` 前缀，避免与旧版 5 段系统均衡器的 `audio_eq_band_` 键冲突。
 */
object AudioSettings {

    private val mmkv: MMKV by lazy { MMKV.defaultMMKV() }

    private const val KEY_EQ_ENABLED = "audio_eq_enabled"
    private const val KEY_EQ_PRESET = "audio_eq_preset"
    private const val KEY_EQ_BAND_PREFIX = "audio_eq10_band_"
    private const val KEY_EQ_PREAMP = "audio_eq10_preamp_mb"
    private const val KEY_EQ_BALANCE = "audio_eq10_balance"
    private const val KEY_EQ_MONO = "audio_eq10_mono"

    /** 均衡器频段数量（10 段，与设置页滑块及内核滤波器保持一致）。 */
    const val BAND_COUNT = 10

    /** 10 段中心频率（Hz），顺序与内核 [AudioEffectConfig] 一致。 */
    val BAND_FREQUENCIES_HZ: IntArray = intArrayOf(
        31, 62, 125, 250, 500, 1_000, 2_000, 4_000, 8_000, 16_000,
    )

    /** 单频段增益范围（mB，±15 dB）。 */
    const val MIN_BAND_MB = -1500
    const val MAX_BAND_MB = 1500

    /** 前级增益范围（mB，±12 dB）。 */
    const val MIN_PREAMP_MB = -1200
    const val MAX_PREAMP_MB = 1200

    /** 效果总开关。默认 false。 */
    var equalizerEnabled: Boolean
        get() = mmkv.decodeBool(KEY_EQ_ENABLED, false)
        set(value) { mmkv.encode(KEY_EQ_ENABLED, value) }

    /**
     * 预设索引。`>= 0` 表示当前增益匹配某个内置预设；`-1` 表示自定义。默认 0（平坦）。
     */
    var equalizerPresetIndex: Int
        get() = mmkv.decodeInt(KEY_EQ_PRESET, 0)
        set(value) { mmkv.encode(KEY_EQ_PRESET, value) }

    /** 获取指定频段增益（mB）；越界返回 0。 */
    fun getBandLevel(band: Int): Int =
        if (band !in 0 until BAND_COUNT) 0 else mmkv.decodeInt(KEY_EQ_BAND_PREFIX + band, 0)

    /** 设置指定频段增益（mB），并标记为自定义模式。 */
    fun setBandLevel(band: Int, level: Int) {
        if (band !in 0 until BAND_COUNT) return
        mmkv.encode(KEY_EQ_BAND_PREFIX + band, level.coerceIn(MIN_BAND_MB, MAX_BAND_MB))
        equalizerPresetIndex = -1
    }

    /** 前级增益（mB）。默认 0。 */
    var equalizerPreampMb: Int
        get() = mmkv.decodeInt(KEY_EQ_PREAMP, 0).coerceIn(MIN_PREAMP_MB, MAX_PREAMP_MB)
        set(value) { mmkv.encode(KEY_EQ_PREAMP, value.coerceIn(MIN_PREAMP_MB, MAX_PREAMP_MB)) }

    /** 声道平衡：-1 全左 ~ 0 居中 ~ 1 全右。默认 0。 */
    var balance: Float
        get() = mmkv.decodeFloat(KEY_EQ_BALANCE, 0f).coerceIn(-1f, 1f)
        set(value) { mmkv.encode(KEY_EQ_BALANCE, value.coerceIn(-1f, 1f)) }

    /** 是否将多声道下混为单声道。默认 false。 */
    var mono: Boolean
        get() = mmkv.decodeBool(KEY_EQ_MONO, false)
        set(value) { mmkv.encode(KEY_EQ_MONO, value) }

    /** 导出当前频段增益快照（仅包含非 0 频段，供备份）。 */
    fun snapshotBandLevels(): Map<Int, Int> = buildMap {
        for (band in 0 until BAND_COUNT) {
            val level = getBandLevel(band)
            if (level != 0) put(band, level)
        }
    }

    /** 恢复频段增益（绕过 [setBandLevel] 的预设索引副作用，供备份恢复）。 */
    fun restoreBandLevels(levels: Map<Int, Int>) {
        levels.forEach { (band, level) ->
            if (band in 0 until BAND_COUNT) {
                mmkv.encode(KEY_EQ_BAND_PREFIX + band, level.coerceIn(MIN_BAND_MB, MAX_BAND_MB))
            }
        }
    }
}
