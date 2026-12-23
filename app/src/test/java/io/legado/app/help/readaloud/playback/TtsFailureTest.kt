package io.legado.app.help.readaloud.playback

import io.legado.app.exception.NoStackTraceException
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TtsFailureTest {

    @Test
    fun `引擎显式标记不可重试时覆盖按状态码的默认判断`() {
        val failure = TtsFailure.of(TtsHttpStatusException(503, null, "", retryable = false))
        assertTrue(failure is TtsFailure.HttpStatus)
        assertFalse(failure.retryable)
    }

    @Test
    fun `引擎明确不重发的异常归类为 NonRetryable 并保留原因`() {
        val failure = TtsFailure.of(TtsNonRetryableException("超时", "连接超时"))
        assertTrue(failure is TtsFailure.NonRetryable)
        assertFalse(failure.retryable)
        assertEquals("连接超时", failure.userReason)
    }

    @Test
    fun `429 可重试并保留 Retry-After`() {
        val failure = TtsFailure.of(TtsHttpStatusException(429, 12, "too many"))
        assertTrue(failure is TtsFailure.HttpStatus)
        assertTrue(failure.retryable)
        assertEquals(12L, (failure as TtsFailure.HttpStatus).retryAfterSeconds)
    }

    @Test
    fun `5xx 可重试`() {
        assertTrue(TtsFailure.of(TtsHttpStatusException(503, null, "")).retryable)
        assertTrue(TtsFailure.of(TtsHttpStatusException(500, null, "")).retryable)
    }

    @Test
    fun `审核类 400 不可重试`() {
        val failure = TtsFailure.of(TtsHttpStatusException(400, null, "内容审核未通过"))
        assertFalse(failure.retryable)
        assertTrue((failure as TtsFailure.HttpStatus).moderation)
    }

    @Test
    fun `普通 404 不可重试`() {
        assertFalse(TtsFailure.of(TtsHttpStatusException(404, null, "not found")).retryable)
    }

    @Test
    fun `超时与网络错误可重试`() {
        assertTrue(TtsFailure.of(SocketTimeoutException("timeout")) is TtsFailure.Timeout)
        assertTrue(TtsFailure.of(ConnectException("refused")).retryable)
        assertTrue(TtsFailure.of(UnknownHostException("dns")).retryable)
    }

    @Test
    fun `内容异常与配置问题分别归类`() {
        assertTrue(TtsFailure.of(TtsContentException("text/html")) is TtsFailure.Content)
        val config = TtsFailure.of(NoStackTraceException("HTTP TTS 引擎不存在：3"))
        assertTrue(config is TtsFailure.Config)
        assertFalse(config.retryable)
    }

    @Test
    fun `未识别的 IOException 按网络处理`() {
        assertTrue(TtsFailure.of(IOException("boom")) is TtsFailure.Network)
    }

    @Test
    fun `Retry-After 只认秒数`() {
        assertEquals(5L, parseRetryAfterSeconds("5"))
        assertEquals(0L, parseRetryAfterSeconds("0"))
        assertEquals(null, parseRetryAfterSeconds(null))
        assertEquals(null, parseRetryAfterSeconds("Wed, 21 Oct 2015 07:28:00 GMT"))
        assertEquals(null, parseRetryAfterSeconds("-3"))
    }

    @Test
    fun `用户可见原因按分类区分而不是一律合成失败`() {
        assertEquals(
            "请求过于频繁（429）",
            TtsFailure.of(TtsHttpStatusException(429, null, "too many")).userReason,
        )
        assertEquals(
            "内容未通过审核",
            TtsFailure.of(TtsHttpStatusException(400, null, "内容审核未通过")).userReason,
        )
        assertEquals(
            "服务器错误（503）",
            TtsFailure.of(TtsHttpStatusException(503, null, "")).userReason,
        )
        assertEquals(
            "访问被拒绝（403）",
            TtsFailure.of(TtsHttpStatusException(403, null, "forbidden")).userReason,
        )
        assertEquals(
            "请求超时（408）",
            TtsFailure.of(TtsHttpStatusException(408, null, "")).userReason,
        )
        assertEquals(
            "服务器返回 HTTP 404",
            TtsFailure.of(TtsHttpStatusException(404, null, "not found")).userReason,
        )
        assertEquals("连接超时", TtsFailure.of(SocketTimeoutException("timeout")).userReason)
        assertEquals("网络连接失败", TtsFailure.of(ConnectException("refused")).userReason)
        assertEquals("返回内容不是音频", TtsFailure.of(TtsContentException("text/html")).userReason)
        assertEquals(
            "引擎或音色配置问题",
            TtsFailure.of(NoStackTraceException("HTTP TTS 引擎不存在：3")).userReason,
        )
    }
}
