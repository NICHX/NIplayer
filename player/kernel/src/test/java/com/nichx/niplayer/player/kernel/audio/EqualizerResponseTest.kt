package com.nichx.niplayer.player.kernel.audio

import org.junit.Assert.assertTrue
import org.junit.Test

class EqualizerResponseTest {

    @Test
    fun `零增益与零前级响应为 0dB`() {
        val curve = EqualizerResponse.computeCurveDb(IntArray(10), 0)
        assertTrue(curve.isNotEmpty())
        assertTrue(curve.all { kotlin.math.abs(it) < 0.01f })
    }

    @Test
    fun `前级增益叠加到整条曲线`() {
        val curve = EqualizerResponse.computeCurveDb(IntArray(10), -300)
        assertTrue(curve.all { kotlin.math.abs(it - (-3f)) < 0.01f })
    }

    @Test
    fun `中心频率附近提升明显`() {
        val levels = IntArray(10)
        levels[4] = 600 // 500Hz +6dB
        val atCenter = EqualizerResponse.peakingGainDb(500.0, 500.0, 6.0).toFloat()
        assertTrue("expected ~6dB but was $atCenter", kotlin.math.abs(atCenter - 6f) < 0.2f)
        val far = EqualizerResponse.peakingGainDb(50.0, 500.0, 6.0).toFloat()
        assertTrue("expected small gain at 50Hz but was $far", kotlin.math.abs(far) < 0.5f)
    }
}
