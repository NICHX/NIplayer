package com.nichx.niplayer.common.request

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.reflect.KClass

/**
 * 跨页面请求的统一持有者（类型安全路由参数）。
 *
 * 用于无法经 Compose Navigation 路由参数传递的页间载荷（含 Storage / NxMediaSource
 * 等不可序列化对象）：生产者 [put] 后立即导航，消费者按请求类型 [consume] / [peek] /
 * [observe] 读取。取代原先每类请求一个 @Singleton Holder 类的做法。
 *
 * 设计要点：
 * - 以请求类型的 [KClass] 作为槽位键，一个单例承载全部跨页请求
 * - reified 扩展函数提供类型安全 API，槽位与数据类型一一对应
 * - 每个槽位是一个 StateFlow：既支持一次性消费（[consume]），也支持延迟到达的异步
 *   数据（[observe]，如 SMB/WebDAV 列目录耗时导致晚于播放页就绪的播放列表）
 *
 * 语义约定：
 * - 一次性载荷（播放请求、播放列表）→ 生产者 [put]，消费者 [consume]（取即清空）
 * - 可重建载荷（图片查看请求，ViewModel 重建后需再次读取）→ 生产者 [put]，消费者 [peek]
 *
 * 线程安全：槽位表为 [ConcurrentHashMap]，槽位值为线程安全发布的 [MutableStateFlow]。
 */
@Singleton
class ScreenRequestStore @Inject constructor() {

    private val slots = ConcurrentHashMap<KClass<*>, MutableStateFlow<Any?>>()

    private fun slotOf(key: KClass<*>): MutableStateFlow<Any?> =
        slots.computeIfAbsent(key) { MutableStateFlow(null) }

    /** 写入（覆盖旧值），并通知该类型的 [observe] 订阅者。 */
    fun <T : Any> put(key: KClass<T>, value: T) {
        slotOf(key).value = value
    }

    /** 读取最近一次值，不清空。 */
    @Suppress("UNCHECKED_CAST")
    fun <T : Any> peek(key: KClass<T>): T? = slotOf(key).value as T?

    /** 取出并清空；无值返回 null。 */
    @Suppress("UNCHECKED_CAST")
    fun <T : Any> consume(key: KClass<T>): T? {
        val slot = slotOf(key)
        while (true) {
            val current = slot.value ?: return null
            if (slot.compareAndSet(current, null)) return current as T
        }
    }

    /** 清空该类型的槽位（观察流同时收到 null）。 */
    fun <T : Any> clear(key: KClass<T>) {
        slotOf(key).value = null
    }

    /**
     * 观察该类型的槽位：订阅时重放当前值，之后每次 [put] / [consume] / [clear] 都会收到更新。
     */
    @Suppress("UNCHECKED_CAST")
    fun <T : Any> observe(key: KClass<T>): StateFlow<T?> =
        slotOf(key).asStateFlow() as StateFlow<T?>
}

/** 写入 [T] 类型槽位。 */
inline fun <reified T : Any> ScreenRequestStore.put(value: T) = put(T::class, value)

/** 读取 [T] 类型槽位的最近一次值，不清空。 */
inline fun <reified T : Any> ScreenRequestStore.peek(): T? = peek(T::class)

/** 取出并清空 [T] 类型槽位；无值返回 null。 */
inline fun <reified T : Any> ScreenRequestStore.consume(): T? = consume(T::class)

/** 清空 [T] 类型槽位。 */
inline fun <reified T : Any> ScreenRequestStore.clear() = clear(T::class)

/** 观察 [T] 类型槽位。 */
inline fun <reified T : Any> ScreenRequestStore.observe(): StateFlow<T?> = observe(T::class)
