package io.legado.app.help.readaloud.playback

import java.net.SocketTimeoutException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TtsRetryPolicyTest {

    private val policy = TtsRetryPolicy(maxAttempts = 3, baseDelayMs = 500, maxDelayMs = 8_000)

    @Test
    fun `首次失败按 base 延迟重试`() {
        val decision = policy.decide(TtsFailure.Timeout(SocketTimeoutException()), 1)
        assertEquals(TtsRetryPolicy.Decision.Retry(500), decision)
    }

    @Test
    fun `退避按 2 的幂次增长`() {
        assertEquals(500L, (policy.decide(TtsFailure.Network(Throwable()), 1) as TtsRetryPolicy.Decision.Retry).delayMs)
        assertEquals(1000L, (policy.decide(TtsFailure.Network(Throwable()), 2) as TtsRetryPolicy.Decision.Retry).delayMs)
    }

    @Test
    fun `429 的 Retry-After 覆盖退避且不超过上限`() {
        val short = policy.decide(TtsFailure.HttpStatus(429, 2, ""), 1)
        assertEquals(2_000L, (short as TtsRetryPolicy.Decision.Retry).delayMs)
        val long = policy.decide(TtsFailure.HttpStatus(429, 600, ""), 1)
        assertEquals(8_000L, (long as TtsRetryPolicy.Decision.Retry).delayMs)
    }

    @Test
    fun `审核类直接放弃`() {
        val decision = policy.decide(TtsFailure.HttpStatus(400, null, "违规内容"), 1)
        assertTrue(decision is TtsRetryPolicy.Decision.Fallback)
        assertEquals("内容被审核拦截（HTTP 400）", (decision as TtsRetryPolicy.Decision.Fallback).reason)
    }

    @Test
    fun `内容异常只给一次机会`() {
        val first = policy.decide(TtsFailure.Content("text/html"), 1)
        assertEquals(500L, (first as TtsRetryPolicy.Decision.Retry).delayMs)
        val second = policy.decide(TtsFailure.Content("text/html"), 2)
        assertTrue(second is TtsRetryPolicy.Decision.Fallback)
    }

    @Test
    fun `超过次数上限转回落`() {
        val decision = policy.decide(TtsFailure.Timeout(SocketTimeoutException()), 3)
        assertTrue(decision is TtsRetryPolicy.Decision.Fallback)
        assertTrue((decision as TtsRetryPolicy.Decision.Fallback).reason.contains("已重试 3 次"))
    }

    @Test
    fun `配置问题不重试`() {
        val decision = policy.decide(TtsFailure.Config("引擎不存在"), 1)
        assertTrue(decision is TtsRetryPolicy.Decision.Fallback)
    }
}
