package com.nichx.niplayer.feature.player

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppleAuroraPaletteTest {

    @Test
    fun `浅色粉彩封面判定为浅底`() {
        val samples = listOf(
            floatArrayOf(0.96f, 0.94f, 0.86f),
            floatArrayOf(0.81f, 0.89f, 0.95f),
            floatArrayOf(0.95f, 0.88f, 0.55f),
        )
        assertTrue(analyzeCoverIsLight(samples))
    }

    @Test
    fun `纯深色封面不算浅色`() {
        val samples = listOf(
            floatArrayOf(0.08f, 0.08f, 0.10f),
            floatArrayOf(0.20f, 0.15f, 0.25f),
            floatArrayOf(0.12f, 0.10f, 0.16f),
        )
        assertFalse(analyzeCoverIsLight(samples))
    }

    @Test
    fun `黑白拼贴大暗部不算浅色`() {
        val samples = listOf(
            floatArrayOf(1f, 1f, 1f),
            floatArrayOf(0f, 0f, 0f),
            floatArrayOf(0.05f, 0.05f, 0.05f),
        )
        assertFalse(analyzeCoverIsLight(samples))
    }

    @Test
    fun `浅色封面生成浅色色板且阴影不压黑`() {
        val colors = listOf(Color(0xFFF7F1DB), Color(0xFFCFE4F2), Color(0xFFF2E28A))
        val palette = buildApplePaletteForColors(colors)
        assertTrue(palette.isLight)
        assertTrue(palette.dominant.flowLuminance() > 0.5f)
        assertTrue(palette.shadow.flowLuminance() >= 0.3f)
    }

    @Test
    fun `浅色封面在强制深色设置下回落深色色板`() {
        val colors = listOf(Color(0xFFF7F1DB), Color(0xFFCFE4F2), Color(0xFFF2E28A))
        val light = buildApplePaletteForColors(colors)
        val forcedDark = buildApplePaletteForColors(colors, forceDark = true)
        assertFalse(forcedDark.isLight)
        assertTrue(forcedDark.dominant.flowLuminance() < 0.5f)
        assertTrue(forcedDark.dominant.flowLuminance() < light.dominant.flowLuminance())
    }

    @Test
    fun `深色封面保持深色色板`() {
        val colors = listOf(Color(0xFF1A2238), Color(0xFF3A1F3D), Color(0xFF0C0C10))
        val palette = buildApplePaletteForColors(colors)
        assertFalse(palette.isLight)
        assertTrue(palette.dominant.flowLuminance() < 0.4f)
    }

    @Test
    fun `低彩浅色封面走浅色中性兜底而不是深色`() {
        val colors = listOf(Color(0xFFF2F2F2), Color(0xFFE8E8E8), Color(0xFFDCDCDC))
        val palette = buildApplePaletteForColors(colors)
        assertEquals(true, palette.isLight)
        assertTrue(palette.dominant.flowLuminance() > 0.5f)
    }
}
