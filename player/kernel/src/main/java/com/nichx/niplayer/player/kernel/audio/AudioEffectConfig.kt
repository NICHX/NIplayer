package com.nichx.niplayer.player.kernel.audio

/**
 * 音频效果链配置快照（纯数据，不含任何持久化依赖）。
 *
 * 由上层（依赖 :core:datastore 的模块）读取 MMKV 设置后组装并注入，
 * :player:kernel 只负责 DSP 处理，不感知设置存储。
 *
 * @property enabled 音频效果总开关。关闭时输出链完全旁路（零额外处理）
 * @property bandLevelsMb 各频段增益（毫贝，1 dB = 100 mB），下标对应 [BAND_FREQUENCIES_HZ]
 * @property preampMb 前级增益（毫贝）
 * @property balance 声道平衡：-1.0 全左 ~ 0.0 居中 ~ 1.0 全右
 * @property mono 是否将多声道下混为单声道
 */
data class AudioEffectConfig(
    val enabled: Boolean = false,
    val bandLevelsMb: List<Int> = emptyList(),
    val preampMb: Int = 0,
    val balance: Float = 0f,
    val mono: Boolean = false,
) {

    /** 取指定频段增益（mB）；越界返回 0。 */
    fun bandLevelMb(band: Int): Int = bandLevelsMb.getOrElse(band) { 0 }

    /** 前级增益（dB）。 */
    val preampDb: Float get() = preampMb / 100f

    /** 均衡器（频段 / 前级）是否处于有效状态。 */
    val equalizerActive: Boolean
        get() = enabled && (bandLevelsMb.any { it != 0 } || preampMb != 0)

    /** 整条效果链是否有任何需要处理的项目。 */
    val chainActive: Boolean
        get() = enabled && (bandLevelsMb.any { it != 0 } || preampMb != 0 || balance != 0f || mono)

    companion object {
        /** 频段数量（与 UI / AudioSettings.BAND_FREQUENCIES_HZ 保持一致）。 */
        const val BAND_COUNT = 10

        /** 10 段中心频率（Hz）。 */
        val BAND_FREQUENCIES_HZ: FloatArray = floatArrayOf(
            31f, 62f, 125f, 250f, 500f, 1_000f, 2_000f, 4_000f, 8_000f, 16_000f,
        )

        /** 默认配置：关闭、无任何增益 / 平衡 / 单声道处理。 */
        val DEFAULT = AudioEffectConfig()
    }
}

/**
 * 音频效果配置来源。
 *
 * 由上层实现（读取 MMKV）并在组合根装配，内核只消费抽象。
 */
fun interface AudioEffectConfigProvider {

    /** 读取当前生效的音频效果配置。 */
    fun current(): AudioEffectConfig
}
