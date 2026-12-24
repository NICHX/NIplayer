package com.nichx.niplayer.common.request

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScreenRequestStoreTest {

    private data class Alpha(val value: Int)

    private data class Beta(val text: String)

    @Test
    fun `put 后 peek 返回最近一次值`() {
        val store = ScreenRequestStore()
        store.put(Alpha(1))
        assertEquals(Alpha(1), store.peek<Alpha>())
    }

    @Test
    fun `consume 取出后清空`() {
        val store = ScreenRequestStore()
        store.put(Alpha(1))

        assertEquals(Alpha(1), store.consume<Alpha>())
        assertNull(store.consume<Alpha>())
    }

    @Test
    fun `不同请求类型槽位互不干扰`() {
        val store = ScreenRequestStore()
        store.put(Alpha(1))
        store.put(Beta("b"))

        assertEquals(Beta("b"), store.consume<Beta>())
        assertEquals(Alpha(1), store.peek<Alpha>())
    }

    @Test
    fun `clear 清空槽位并通知观察者`() {
        val store = ScreenRequestStore()
        val observed = store.observe<Alpha>()
        assertNull(observed.value)

        store.put(Alpha(1))
        assertEquals(Alpha(1), observed.value)

        store.clear<Alpha>()
        assertNull(observed.value)
        assertNull(store.peek<Alpha>())
    }

    @Test
    fun `未写入时 peek 返回 null`() {
        val store = ScreenRequestStore()
        assertNull(store.peek<Beta>())
    }
}
