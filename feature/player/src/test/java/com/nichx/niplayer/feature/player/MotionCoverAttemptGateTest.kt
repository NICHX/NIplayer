package com.nichx.niplayer.feature.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MotionCoverAttemptGateTest {

    @Test
    fun `同曲只尝试一次且重复被拒绝`() {
        val gate = MotionCoverAttemptGate()
        assertTrue(gate.canAttempt("k1", 0L))
        gate.markAttempted("k1")
        assertFalse(gate.canAttempt("k1", 1L))
        assertTrue(gate.canAttempt("k2", 1L))
    }

    @Test
    fun `失败后指数退避并在到期后恢复`() {
        val gate = MotionCoverAttemptGate(baseCooldownMs = 60_000L, maxCooldownMs = 120_000L)
        val until1 = gate.onFailure(1_000L)
        assertEquals(61_000L, until1)
        assertFalse(gate.canAttempt("k", 60_000L))
        val until2 = gate.onFailure(61_000L)
        assertEquals(181_000L, until2)
        val until3 = gate.onFailure(181_000L)
        assertEquals(301_000L, until3)
        assertTrue(gate.canAttempt("k", 301_000L))
    }

    @Test
    fun `成功后清空失败冷却`() {
        val gate = MotionCoverAttemptGate()
        gate.onFailure(1_000L)
        assertTrue(gate.isCoolingDown(2_000L))
        gate.onSuccess()
        assertFalse(gate.isCoolingDown(2_000L))
    }

    @Test
    fun `尝试集合按上限淘汰最旧记录`() {
        val gate = MotionCoverAttemptGate(maxAttemptedKeys = 2)
        gate.markAttempted("a")
        gate.markAttempted("b")
        gate.markAttempted("c")
        assertEquals(2, gate.attemptedCount())
        assertTrue(gate.canAttempt("a", 0L))
        assertFalse(gate.canAttempt("b", 0L))
        assertFalse(gate.canAttempt("c", 0L))
    }

    @Test
    fun `forget 后可重新尝试`() {
        val gate = MotionCoverAttemptGate()
        gate.markAttempted("k")
        assertFalse(gate.canAttempt("k", 0L))
        gate.forget("k")
        assertTrue(gate.canAttempt("k", 0L))
    }
}
