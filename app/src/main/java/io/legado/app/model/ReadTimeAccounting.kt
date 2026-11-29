package io.legado.app.model

/**
 * 阅读时长记账的纯计算，抽出来便于单测（业务接线在 [ReadBook.upReadTime]）。
 *
 * 背景：会话的 endTime 是绝对时间戳，用户挂机后回来翻一页，直接 `endTime = now` 会把整段
 * 挂机算成阅读时长。钳制规则：
 * - 挂机不超过 [maxIdleGapMs]：正常记账（短暂走神属于阅读节奏，容忍）。
 * - 超过：旧会话只记账到「上次活动 + 容差」，多出来的时间直接丢弃。
 */

/** 旧会话应记账到的结束时刻：挂机超时则只记到上次活动 + 容差，否则记到现在。 */
internal fun idleAdjustedEndTime(
    lastActivityMs: Long,
    nowMs: Long,
    maxIdleGapMs: Long,
): Long {
    return if (nowMs - lastActivityMs > maxIdleGapMs) {
        lastActivityMs + maxIdleGapMs
    } else {
        nowMs
    }
}

/** 单条会话的记账上限：时钟异常、超长连读的兜底，超出部分不入账。 */
internal fun clampSessionEndTime(
    startMs: Long,
    endMs: Long,
    maxDurationMs: Long,
): Long {
    return minOf(endMs, startMs + maxDurationMs)
}
