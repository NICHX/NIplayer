package com.nichx.niplayer.player.kernel.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class AudioRhythmDetectorTest {

    private fun feedTone(detector: AudioRhythmDetector, amplitude: Float, buffers: Int): AudioRhythmLevel {
        var level = AudioRhythmLevel()
        repeat(buffers) {
            detector.beginBuffer(44_100)
            for (i in 0 until 1024) {
                val sample = (sin(2.0 * PI * 100.0 * i / 44_100.0) * amplitude).toFloat()
                detector.accumulate(sample)
            }
            level = detector.finishBuffer()
        }
        return level
    }

    @Test
    fun `静音时能量与节拍为 0`() {
        val detector = AudioRhythmDetector()
        detector.beginBuffer(44_100)
        repeat(1024) { detector.accumulate(0f) }
        val level = detector.finishBuffer()
        assertEquals(0f, level.energy, 1e-4f)
        assertEquals(0f, level.beat, 1e-4f)
    }

    @Test
    fun `强低频信号触发节拍并提升能量`() {
        val detector = AudioRhythmDetector()
        val level = feedTone(detector, amplitude = 0.6f, buffers = 3)
        assertTrue(level.energy > 0.1f)
        assertTrue(level.beat > 0.1f)
    }

    @Test
    fun `静音后节拍与能量平滑回落`() {
        val detector = AudioRhythmDetector()
        var peakBeat = 0f
        var loud = AudioRhythmLevel()
        repeat(3) {
            detector.beginBuffer(44_100)
            for (i in 0 until 1024) {
                detector.accumulate((sin(2.0 * PI * 100.0 * i / 44_100.0) * 0.6).toFloat())
            }
            loud = detector.finishBuffer()
            peakBeat = maxOf(peakBeat, loud.beat)
        }
        assertTrue(loud.energy > 0.1f)
        var level = loud
        repeat(20) {
            detector.beginBuffer(44_100)
            repeat(1024) { detector.accumulate(0f) }
            level = detector.finishBuffer()
        }
        assertTrue("energy should decay, was ${level.energy}", level.energy < loud.energy * 0.6f)
        assertTrue("beat should decay smoothly, was ${level.beat}", level.beat < peakBeat * 0.6f)
    }

    @Test
    fun `reset 清空全部状态`() {
        val detector = AudioRhythmDetector()
        feedTone(detector, amplitude = 0.5f, buffers = 2)
        detector.reset()
        detector.beginBuffer(44_100)
        repeat(1024) { detector.accumulate(0f) }
        val level = detector.finishBuffer()
        assertEquals(0f, level.energy, 1e-4f)
        assertEquals(0f, level.beat, 1e-4f)
    }
}
