package com.desknote.platform

/**
 * 事件合并器：把短时间内的多次“需要重新判定”合并成一次计算，同时保证最后一次事件不会被丢掉。
 *
 * 旧实现是「距上次计算不足 120ms 就直接 return」，限流窗口内最后一个事件会被丢弃，
 * 可能漏掉进入/退出全屏的最终状态。现在改成：
 *  - 事件只记录 pending（markDirty）；
 *  - 到允许计算的时间点（shouldRunNow）再真正执行，执行后 consumeRun 清掉 pending；
 *  - 计算期间/限流期间新到的事件会重新把 pending 置位，因此“最后一个事件”一定会在下一次补算。
 *
 * 纯逻辑，不依赖线程/时钟：所有时间由调用方传入，方便单元测试。
 */
class RefreshCoalescer(private val minIntervalMs: Long = 80L) {

    private var lastRunAt: Long? = null
    private var pending: Boolean = false

    val hasPending: Boolean get() = pending

    /** 记录一次事件；返回 true 表示当前已允许立刻计算 */
    fun markDirty(now: Long): Boolean {
        pending = true
        return shouldRunNow(now)
    }

    fun shouldRunNow(now: Long): Boolean {
        if (!pending) return false
        val last = lastRunAt ?: return true
        return now - last >= minIntervalMs
    }

    /** 一次计算完成：清掉 pending 并记录时间 */
    fun consumeRun(now: Long) {
        pending = false
        lastRunAt = now
    }

    /** 距离下一次允许计算还要等多久（毫秒）；没有待处理事件返回 -1 */
    fun remainingDelay(now: Long): Long {
        if (!pending) return -1L
        val last = lastRunAt ?: return 0L
        return (minIntervalMs - (now - last)).coerceAtLeast(0L)
    }
}
