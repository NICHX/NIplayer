package com.nichx.niplayer.player.kernel.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UsbBitPerfectCompatibilityTest {

    @Test
    fun `源格式与设备严格一致时无告警`() {
        val result = evaluateUsbBitPerfectCompatibility(
            UsbSourceFormat(sampleRateHz = 44_100, bitDepth = 16, container = "flac"),
            UsbMixerFormat(sampleRateHz = 44_100, bitDepth = 16),
        )
        assertEquals(true, result.formatMatched)
        assertTrue(result.warnings.isEmpty())
    }

    @Test
    fun `采样率不一致提示重采样`() {
        val result = evaluateUsbBitPerfectCompatibility(
            UsbSourceFormat(sampleRateHz = 96_000, bitDepth = 24),
            UsbMixerFormat(sampleRateHz = 48_000, bitDepth = 24),
        )
        assertEquals(false, result.formatMatched)
        assertTrue(UsbBitPerfectWarning.SAMPLE_RATE_MISMATCH in result.warnings)
        assertFalse(UsbBitPerfectWarning.BIT_DEPTH_MISMATCH in result.warnings)
    }

    @Test
    fun `位深不一致提示转换`() {
        val result = evaluateUsbBitPerfectCompatibility(
            UsbSourceFormat(sampleRateHz = 44_100, bitDepth = 24),
            UsbMixerFormat(sampleRateHz = 44_100, bitDepth = 16),
        )
        assertEquals(false, result.formatMatched)
        assertTrue(UsbBitPerfectWarning.BIT_DEPTH_MISMATCH in result.warnings)
    }

    @Test
    fun `位深未知时匹配结果无法判定并给出提示`() {
        val result = evaluateUsbBitPerfectCompatibility(
            UsbSourceFormat(sampleRateHz = 44_100, bitDepth = null),
            UsbMixerFormat(sampleRateHz = 44_100, bitDepth = 16),
        )
        assertNull(result.formatMatched)
        assertTrue(UsbBitPerfectWarning.SOURCE_BIT_DEPTH_UNKNOWN in result.warnings)
    }

    @Test
    fun `DSD 明确标记无法 bit-perfect 直通`() {
        val result = evaluateUsbBitPerfectCompatibility(
            UsbSourceFormat(isDsd = true, sampleRateHz = null, bitDepth = null),
            UsbMixerFormat(sampleRateHz = 44_100, bitDepth = 16),
        )
        assertEquals(false, result.formatMatched)
        assertTrue(UsbBitPerfectWarning.DSD_NOT_BIT_PERFECT in result.warnings)
        assertFalse(UsbBitPerfectWarning.SOURCE_BIT_DEPTH_UNKNOWN in result.warnings)
    }

    @Test
    fun `MQA 保留 PCM 匹配结果但提示不可展开`() {
        val result = evaluateUsbBitPerfectCompatibility(
            UsbSourceFormat(sampleRateHz = 48_000, bitDepth = 24, isMqa = true),
            UsbMixerFormat(sampleRateHz = 48_000, bitDepth = 24),
        )
        assertEquals(true, result.formatMatched)
        assertTrue(UsbBitPerfectWarning.MQA_NOT_SUPPORTED in result.warnings)
    }

    @Test
    fun `缺少源或设备信息时不做判定`() {
        val noSource = evaluateUsbBitPerfectCompatibility(null, UsbMixerFormat(44_100, 16))
        assertNull(noSource.formatMatched)
        assertTrue(noSource.warnings.isEmpty())
        val noDevice = evaluateUsbBitPerfectCompatibility(UsbSourceFormat(44_100, 16), null)
        assertNull(noDevice.formatMatched)
        assertTrue(noDevice.warnings.isEmpty())
    }

    @Test
    fun `状态判定按优先级覆盖六种状态`() {
        assertEquals(
            UsbBitPerfectStatus.DISABLED,
            resolveUsbBitPerfectStatus(
                apiSupported = false,
                enabled = false,
                hasUsbDevice = true,
                hasBitPerfectFormat = true,
                requestSucceeded = true,
            ),
        )
        assertEquals(
            UsbBitPerfectStatus.UNSUPPORTED_API,
            resolveUsbBitPerfectStatus(
                apiSupported = false,
                enabled = true,
                hasUsbDevice = true,
                hasBitPerfectFormat = true,
                requestSucceeded = true,
            ),
        )
        assertEquals(
            UsbBitPerfectStatus.NO_USB_DEVICE,
            resolveUsbBitPerfectStatus(
                apiSupported = true,
                enabled = true,
                hasUsbDevice = false,
                hasBitPerfectFormat = false,
                requestSucceeded = false,
            ),
        )
        assertEquals(
            UsbBitPerfectStatus.NO_BIT_PERFECT,
            resolveUsbBitPerfectStatus(
                apiSupported = true,
                enabled = true,
                hasUsbDevice = true,
                hasBitPerfectFormat = false,
                requestSucceeded = false,
            ),
        )
        assertEquals(
            UsbBitPerfectStatus.ACTIVE,
            resolveUsbBitPerfectStatus(
                apiSupported = true,
                enabled = true,
                hasUsbDevice = true,
                hasBitPerfectFormat = true,
                requestSucceeded = true,
            ),
        )
        assertEquals(
            UsbBitPerfectStatus.FAILED,
            resolveUsbBitPerfectStatus(
                apiSupported = true,
                enabled = true,
                hasUsbDevice = true,
                hasBitPerfectFormat = true,
                requestSucceeded = false,
            ),
        )
    }

    @Test
    fun `按文件名识别 DSD 与 MQA 特征`() {
        val dsd = UsbSourceFormat.forFile("symphony.dsf", sampleRateHz = 2_822_400)
        assertTrue(dsd.isDsd)
        assertTrue(dsd.displayLabel.startsWith("DSD"))
        assertEquals("DSF", dsd.container)

        val mqa = UsbSourceFormat.forFile("Album (MQA).flac", 48_000, 24)
        assertTrue(mqa.isMqa)
        assertFalse(mqa.isDsd)
        assertEquals("FLAC", mqa.container)
        assertEquals("48000 Hz · 24 bit · FLAC", mqa.displayLabel)

        val unknown = UsbSourceFormat.forFile(null)
        assertEquals("未知格式", unknown.displayLabel)
        assertFalse(unknown.isMqa)
        assertFalse(unknown.isDsd)
    }
}
