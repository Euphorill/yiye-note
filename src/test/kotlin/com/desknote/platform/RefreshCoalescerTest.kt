package com.desknote.platform

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 事件合并 / 尾事件补算逻辑测试 */
class RefreshCoalescerTest {

    @Test
    fun firstEventRunsImmediately() {
        val coalescer = RefreshCoalescer(80L)
        assertTrue(coalescer.shouldRunNow(0L).not()) // 还没有事件
        assertTrue(coalescer.markDirty(1000L))
        assertTrue(coalescer.shouldRunNow(1000L))
        coalescer.consumeRun(1000L)
        assertFalse(coalescer.hasPending)
        assertFalse(coalescer.shouldRunNow(1000L))
        assertFalse(coalescer.shouldRunNow(999999L))
    }

    @Test
    fun eventsInsideWindowAreCoalesced_butTrailingEventIsNeverLost() {
        val coalescer = RefreshCoalescer(80L)
        coalescer.markDirty(0L)
        coalescer.consumeRun(0L)

        // 限流窗口内连续来很多事件：都不允许立刻算，但 pending 保持
        assertFalse(coalescer.markDirty(10L))
        assertFalse(coalescer.markDirty(20L))
        assertFalse(coalescer.markDirty(40L))
        assertFalse(coalescer.markDirty(79L))
        assertTrue(coalescer.hasPending)
        assertEquals(1L, coalescer.remainingDelay(79L))

        // 到窗口边界后一定补算一次（即使最后一个事件发生在 79ms）
        assertTrue(coalescer.shouldRunNow(80L))
        coalescer.consumeRun(80L)
        assertFalse(coalescer.hasPending)
        assertFalse(coalescer.shouldRunNow(80L))

        // 计算后没有新事件：再过很久也不会重复计算
        assertFalse(coalescer.shouldRunNow(10000L))
    }

    @Test
    fun trailingEventAfterThrottle_isHandled() {
        val coalescer = RefreshCoalescer(80L)
        coalescer.markDirty(0L)
        coalescer.consumeRun(0L)

        // 一次事件发生在窗口中间，之后没有任何事件
        assertFalse(coalescer.markDirty(30L))
        // 还没到时间
        assertFalse(coalescer.shouldRunNow(60L))
        assertEquals(20L, coalescer.remainingDelay(60L))
        // 到时间后补算，尾事件没有丢
        assertTrue(coalescer.shouldRunNow(80L))
        coalescer.consumeRun(80L)
        assertFalse(coalescer.shouldRunNow(80L))
    }

    @Test
    fun simulatedPump_alwaysEndsWithFinalState() {
        val coalescer = RefreshCoalescer(80L)
        // 模拟事件发生时间与每 5ms 一次的泵循环（仅测试用，实际运行由 WinEvent 驱动）
        val eventTimes = listOf(0L, 10L, 20L, 35L, 50L, 70L, 95L, 100L, 160L, 161L)
        val pendingEvents = ArrayDeque(eventTimes)
        var now = 0L
        var runs = 0
        var lastRunAt = -1L
        while (now <= 400L) {
            while (pendingEvents.isNotEmpty() && pendingEvents.first() <= now) {
                pendingEvents.removeFirst()
                coalescer.markDirty(now)
            }
            if (coalescer.shouldRunNow(now)) {
                coalescer.consumeRun(now)
                runs++
                lastRunAt = now
            }
            now += 5L
        }
        // 第一次立即算 + 后续合并后补算
        assertTrue("应至少计算 2 次，实际 $runs", runs >= 2)
        assertTrue("最后一次事件后 300ms 内必须完成补算，最后计算在 $lastRunAt", lastRunAt >= 160L && lastRunAt <= 460L)
        // 空闲后不再计算
        assertFalse(coalescer.hasPending)
        assertFalse(coalescer.shouldRunNow(10_000L))
    }
}
