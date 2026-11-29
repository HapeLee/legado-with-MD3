package io.legado.app.model

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * F13 阅读时长空闲钳制的纯计算测试。
 *
 * 验收口径（§4.9）：挂机 40 分钟后翻一页，阅读记录只 +3 分钟。
 */
class ReadTimeAccountingTest {

    private val maxIdleGapMs = 3 * 60 * 1000L
    private val maxSessionMs = 2 * 60 * 60 * 1000L

    @Test
    fun `gap within tolerance is accounted to now`() {
        // 挂机 2 分钟（< 3 分钟容差）：走神属于阅读节奏，整段记账
        val last = 1_000_000L
        val now = last + 2 * 60 * 1000L
        assertEquals(now, idleAdjustedEndTime(last, now, maxIdleGapMs))
    }

    @Test
    fun `gap at tolerance boundary is accounted to now`() {
        val last = 1_000_000L
        val now = last + maxIdleGapMs
        assertEquals(now, idleAdjustedEndTime(last, now, maxIdleGapMs))
    }

    @Test
    fun `long idle only counts tolerance`() {
        // 挂机 40 分钟后翻一页：只记到上次活动 + 3 分钟，多出来的 37 分钟丢弃
        val last = 1_000_000L
        val now = last + 40 * 60 * 1000L
        assertEquals(last + maxIdleGapMs, idleAdjustedEndTime(last, now, maxIdleGapMs))
    }

    @Test
    fun `session within cap is untouched`() {
        val start = 5_000L
        assertEquals(start + 30 * 60 * 1000L,
            clampSessionEndTime(start, start + 30 * 60 * 1000L, maxSessionMs))
    }

    @Test
    fun `session over cap is clamped`() {
        // 时钟前跳/超长连读：一条记录最多记 2 小时
        val start = 5_000L
        assertEquals(start + maxSessionMs,
            clampSessionEndTime(start, start + 5 * 60 * 60 * 1000L, maxSessionMs))
    }
}
