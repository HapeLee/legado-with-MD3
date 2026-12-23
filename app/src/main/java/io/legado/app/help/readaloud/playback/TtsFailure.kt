package io.legado.app.help.readaloud.playback

import io.legado.app.exception.NoStackTraceException
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/**
 * 朗读合成失败的分类。
 *
 * 分类的目的只有一个：决定「这句还值不值得在同一引擎上再试一次」。原先所有失败都是一句
 * 字符串，于是 429、超时、鉴权失败、服务器返回 HTML 错误页共用同一个计数，瞬时抖动会把
 * 额度吃光，而配置错误又在无意义地重试。
 */
sealed interface TtsFailure {

    /** 同一引擎上再试一次是否有意义。 */
    val retryable: Boolean

    /** 给用户看的失败原因：逐句提示要能区分网络/限流/审核/配置，而不是一律「合成失败」。 */
    val userReason: String

    /** 服务器返回了非 2xx，状态码与 `Retry-After` 都被保留下来。 */
    data class HttpStatus(
        val code: Int,
        val retryAfterSeconds: Long?,
        val bodyHead: String,
        val providerRetryable: Boolean? = null,
    ) : TtsFailure {
        /** 审核/内容合规类：重试必然同样失败，只能换引擎或告知用户。 */
        val moderation: Boolean
            get() = code in MODERATION_CODES && MODERATION_KEYWORDS.any { bodyHead.contains(it, true) }

        override val retryable: Boolean
            get() = providerRetryable ?: (!moderation && (code == 403 || code == 408 || code == 429 || code >= 500))

        override val userReason: String
            get() = when {
                moderation -> "内容未通过审核"
                code == 429 -> "请求过于频繁（429）"
                code >= 500 -> "服务器错误（$code）"
                code == 403 -> "访问被拒绝（403）"
                code == 408 -> "请求超时（408）"
                else -> "服务器返回 HTTP $code"
            }
    }

    data class Timeout(val cause: Throwable) : TtsFailure {
        override val retryable: Boolean get() = true
        override val userReason: String get() = "连接超时"
    }

    data class Network(val cause: Throwable) : TtsFailure {
        override val retryable: Boolean get() = true
        override val userReason: String get() = "网络连接失败"
    }

    /** 拿到了 2xx，但内容不是音频（网关错误页、JSON 报错、空体）。 */
    data class Content(val reason: String) : TtsFailure {
        override val retryable: Boolean get() = true
        override val userReason: String get() = "返回内容不是音频"
    }

    /** 配置问题：源不存在、音色不匹配、缺密钥。 */
    data class Config(val reason: String) : TtsFailure {
        override val retryable: Boolean get() = false
        override val userReason: String get() = "引擎或音色配置问题"
    }

    /** 引擎明确要求不要重发（例如超时、TLS/DNS、客户端错误）。 */
    data class NonRetryable(
        val userReasonOverride: String,
        val cause: Throwable? = null,
    ) : TtsFailure {
        override val retryable: Boolean get() = false
        override val userReason: String get() = userReasonOverride
    }

    companion object {
        private val MODERATION_CODES = setOf(400, 403, 422)
        private val MODERATION_KEYWORDS = listOf(
            "审核", "违规", "敏感", "不合规", "内容安全", "moderation", "sensitive", "policy violation",
        )

        /** 把任意异常归一成分类；未识别的按内容异常处理，宁可多试一次。 */
        fun of(error: Throwable): TtsFailure = when (error) {
            is TtsNonRetryableException -> NonRetryable(error.userReason, error)
            is TtsHttpStatusException ->
                HttpStatus(error.code, error.retryAfterSeconds, error.bodyHead, error.retryable)
            is TtsContentException -> Content(error.message.orEmpty())
            is SocketTimeoutException -> Timeout(error)
            is ConnectException, is UnknownHostException -> Network(error)
            is NoStackTraceException, is IllegalArgumentException -> Config(error.message.orEmpty())
            is IOException -> Network(error)
            else -> Content(error.message ?: error::class.java.simpleName)
        }
    }
}

/** 非 2xx 响应。状态码在此之前会被压成一句「TTS服务器返回错误：…」，无法再分流。 */
class TtsHttpStatusException(
    val code: Int,
    val retryAfterSeconds: Long?,
    val bodyHead: String,
    val retryable: Boolean? = null,
) : IOException("TTS服务器返回 HTTP $code${if (bodyHead.isBlank()) "" else "：$bodyHead"}")

/** 2xx 但内容不是音频。 */
class TtsContentException(reason: String) : IOException("TTS服务器返回的内容不是音频：$reason")

/** 引擎侧已确认不该再重发的失败。 */
class TtsNonRetryableException(
    message: String,
    val userReason: String = message,
    cause: Throwable? = null,
) : IOException(message, cause)
