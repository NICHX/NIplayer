package com.nichx.niplayer.feature.player

/**
 * 动态封面自动匹配尝试闸门（纯逻辑，便于单测）。
 *
 * - 同一曲目在本会话内只自动尝试一次，已尝试集合按 FIFO 淘汰，避免无上限增长；
 * - 连续失败后指数退避（1min → 2min → … → 30min 上限），退避期内不再发起请求；
 * - 成功后清零失败计数与冷却。
 */
class MotionCoverAttemptGate(
    private val maxAttemptedKeys: Int = 200,
    private val baseCooldownMs: Long = 60_000L,
    private val maxCooldownMs: Long = 30 * 60_000L,
) {
    private val attempted = LinkedHashSet<String>()
    private var failures = 0
    private var cooldownUntil = 0L

    /** 是否允许对 [key] 发起自动匹配。 */
    fun canAttempt(key: String, now: Long): Boolean =
        now >= cooldownUntil && key !in attempted

    /** 记录已尝试（即使失败也不在同一会话重复请求）。 */
    fun markAttempted(key: String) {
        attempted.add(key)
        while (attempted.size > maxAttemptedKeys) {
            val oldest = attempted.firstOrNull() ?: break
            attempted.remove(oldest)
        }
    }

    /** 当前已记录尝试的曲目数量。 */
    fun attemptedCount(): Int = attempted.size

    /** 本次搜索成功：清空全局退避计数。 */
    fun onSuccess() {
        failures = 0
        cooldownUntil = 0L
    }

    /**
     * 本次搜索失败：进入指数退避，返回新的冷却截止时间。
     */
    fun onFailure(now: Long): Long {
        failures++
        val shift = (failures - 1).coerceAtMost(10)
        val delay = (baseCooldownMs shl shift).coerceAtMost(maxCooldownMs)
        cooldownUntil = now + delay
        return cooldownUntil
    }

    /** 当前是否处于失败冷却中。 */
    fun isCoolingDown(now: Long): Boolean = now < cooldownUntil

    /** 移除某条尝试记录（网络异常时允许下次播放重试）。 */
    fun forget(key: String) {
        attempted.remove(key)
    }
}
