package io.legado.app.help.readaloud.playback

import kotlin.math.min
import kotlin.math.pow

/**
 * 单引擎重试策略。
 *
 * 只回答一个问题：这次失败之后，是等一会儿在同一引擎上再来一次，还是这个引擎到此为止。
 * 换哪个引擎由 [SpeechFallbackChain] 决定，这里不碰网络、不碰 Android，可以纯单测。
 */
class TtsRetryPolicy(
    private val maxAttempts: Int = DEFAULT_MAX_ATTEMPTS,
    private val baseDelayMs: Long = DEFAULT_BASE_DELAY_MS,
    private val maxDelayMs: Long = DEFAULT_MAX_DELAY_MS,
) {

    sealed interface Decision {
        data class Retry(val delayMs: Long) : Decision

        /** 这个引擎不必再试了：要么重试额度用尽，要么失败类型重试也没用。 */
        data class Fallback(val reason: String) : Decision
    }

    /**
     * @param attempt 已经失败过的次数，从 1 开始。
     */
    fun decide(failure: TtsFailure, attempt: Int): Decision {
        if (!failure.retryable) {
            return Decision.Fallback(describe(failure))
        }
        // 内容异常（网关错误页/JSON 报错）多半是瞬时转发错误，给一次机会就够；
        // 同一句连续两次拿回非音频内容，基本可以认定这个引擎当前不可用。
        // attempt 是「已失败次数」，所以第二次失败才放弃。
        if (failure is TtsFailure.Content && attempt >= 2) {
            return Decision.Fallback(describe(failure))
        }
        if (attempt >= maxAttempts) {
            return Decision.Fallback(describe(failure) + "，已重试 $attempt 次")
        }
        return Decision.Retry(delayMs(failure, attempt))
    }

    private fun delayMs(failure: TtsFailure, attempt: Int): Long {
        val backoff = min(
            maxDelayMs,
            (baseDelayMs * 2.0.pow((attempt - 1).coerceAtLeast(0))).toLong(),
        )
        val retryAfter = (failure as? TtsFailure.HttpStatus)?.retryAfterSeconds
            ?.let { min(it * 1000L, maxDelayMs) }
        return maxOf(backoff, retryAfter ?: 0L)
    }

    fun describe(failure: TtsFailure): String = when (failure) {
        is TtsFailure.HttpStatus -> when {
            failure.moderation -> "内容被审核拦截（HTTP ${failure.code}）"
            failure.code == 429 -> "请求过于频繁（HTTP 429）"
            failure.code >= 500 -> "服务器错误（HTTP ${failure.code}）"
            else -> "请求被拒绝（HTTP ${failure.code}）"
        }

        is TtsFailure.Timeout -> "请求超时"
        is TtsFailure.Network -> "网络不可用"
        is TtsFailure.Content -> "返回内容不是音频：${failure.reason.take(60)}"
        is TtsFailure.Config -> "配置问题：${failure.reason.take(60)}"
        is TtsFailure.NonRetryable -> "不再重试：${failure.userReason.take(60)}"
    }

    companion object {
        /** 同一引擎上最多试几次（含首次）。原先散在 service 里的 3 与 5 收敛到这里。 */
        const val DEFAULT_MAX_ATTEMPTS = 3
        const val DEFAULT_BASE_DELAY_MS = 500L
        const val DEFAULT_MAX_DELAY_MS = 8_000L

        /** 下载连续错误上限（原 `downloadErrorNo > 5`）。 */
        const val MAX_CONSECUTIVE_DOWNLOAD_ERRORS = 5

        /** 预合成连续失败章数上限（原 `consecutiveFailures >= 3`）。 */
        const val MAX_CONSECUTIVE_FAILED_CHAPTERS = 3
    }
}
