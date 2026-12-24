package com.nichx.niplayer.di

import com.nichx.niplayer.datastore.AudioSettings
import com.nichx.niplayer.player.kernel.audio.AudioEffectConfig
import com.nichx.niplayer.player.kernel.audio.AudioEffectConfigProvider
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/**
 * 应用级音频装配（组合根）。
 *
 * **A1 架构修复（2026-09-21）**：:player:kernel 不直接读取 :core:datastore 的全局
 * `AudioSettings`，而是依赖自身定义的 [AudioEffectConfigProvider] 抽象；
 * 具体实现（读 MMKV）在组合根装配 —— 内核与设置层互不相识。
 */
@Module
@InstallIn(SingletonComponent::class)
object AudioWiringModule {

    /** 把 MMKV 里的 10 段均衡器 / 前级 / 平衡 / 单声道设置适配为内核所需的 [AudioEffectConfig]。 */
    @Provides
    fun provideAudioEffectConfigProvider(): AudioEffectConfigProvider = AudioEffectConfigProvider {
        AudioEffectConfig(
            enabled = AudioSettings.equalizerEnabled,
            bandLevelsMb = List(AudioSettings.BAND_COUNT) { AudioSettings.getBandLevel(it) },
            preampMb = AudioSettings.equalizerPreampMb,
            balance = AudioSettings.balance,
            mono = AudioSettings.mono,
        )
    }
}
