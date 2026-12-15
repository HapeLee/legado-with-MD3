package io.legado.app.help

import io.legado.app.constant.AppLog
import java.net.URI
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Shared Xiaomi MiMo endpoint routing helper used across AI handlers (OpenAI / Anthropic) and
 * MiMo Cloud TTS so key-prefix detection and official gateway rewriting stay 100% consistent.
 *
 * Only official Xiaomi MiMo hosts (`api.xiaomimimo.com` <-> `token-plan-cn.xiaomimimo.com`) are
 * rewritten when the API key prefix points to the other official gateway; custom third-party
 * proxies are never hijacked.
 */
internal object MimoEndpoints {
    const val PAYG_HOST = "api.xiaomimimo.com"
    const val TOKEN_PLAN_HOST = "token-plan-cn.xiaomimimo.com"

    const val PAYG_OPENAI_BASE_URL = "https://$PAYG_HOST/v1"
    const val TOKEN_PLAN_OPENAI_BASE_URL = "https://$TOKEN_PLAN_HOST/v1"

    const val PAYG_ANTHROPIC_BASE_URL = "https://$PAYG_HOST/anthropic"
    const val TOKEN_PLAN_ANTHROPIC_BASE_URL = "https://$TOKEN_PLAN_HOST/anthropic"

    private val loggedNotices: MutableSet<String> = ConcurrentHashMap.newKeySet()

    fun isTokenPlanKey(apiKey: String): Boolean {
        val lower = apiKey.trim().lowercase(Locale.ROOT)
        return lower.startsWith("tp-") || lower.startsWith("ttp-")
    }

    fun isPaygKey(apiKey: String): Boolean =
        apiKey.trim().lowercase(Locale.ROOT).startsWith("sk-")

    fun defaultOpenAiBaseUrl(apiKey: String): String =
        if (isTokenPlanKey(apiKey)) TOKEN_PLAN_OPENAI_BASE_URL else PAYG_OPENAI_BASE_URL

    fun normalizeBaseUrl(raw: String, endpointSuffix: String = ""): String {
        val trimmed = raw.trim().trimEnd('/')
        return if (endpointSuffix.isNotEmpty() && trimmed.endsWith(endpointSuffix, ignoreCase = true)) {
            trimmed.dropLast(endpointSuffix.length).trimEnd('/')
        } else {
            trimmed
        }
    }

    /**
     * Rewrites only official Xiaomi MiMo hosts when the key prefix (`tp-`/`ttp-` vs `sk-`)
     * mismatches the configured official host, preserving raw path, port, query, and fragment.
     * Custom third-party proxy hosts are always returned untouched.
     */
    fun rewriteOfficialUrlIfMismatched(
        url: String,
        apiKey: String,
        defaultPathIfMissing: String = "",
        onNotice: (String) -> Unit = ::logNoticeOnce,
    ): String {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return trimmed
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return trimmed
        val host = uri.host ?: return trimmed
        val targetHost = when {
            isTokenPlanKey(apiKey) && host.equals(PAYG_HOST, ignoreCase = true) -> TOKEN_PLAN_HOST
            isPaygKey(apiKey) && host.equals(TOKEN_PLAN_HOST, ignoreCase = true) -> PAYG_HOST
            else -> return trimmed
        }
        val userInfoPrefix = uri.rawUserInfo?.let { "$it@" }.orEmpty()
        val portSuffix = if (uri.port != -1) ":${uri.port}" else ""
        val rawPath = uri.rawPath.orEmpty().ifEmpty { defaultPathIfMissing }
        val querySuffix = uri.rawQuery?.let { "?$it" }.orEmpty()
        val fragmentSuffix = uri.rawFragment?.let { "#$it" }.orEmpty()
        val rewritten = "https://$userInfoPrefix$targetHost$portSuffix$rawPath$querySuffix$fragmentSuffix"
        val keyKind = if (targetHost == TOKEN_PLAN_HOST) "Token Plan（tp-/ttp-）" else "按量计费（sk-）"
        onNotice("MiMo $keyKind Key 检测到官方域名 $host，已自动改写为 $targetHost（如需避免提示请留空或改配为 $targetHost）")
        return rewritten
    }

    internal fun logNoticeOnce(message: String) {
        if (loggedNotices.add(message)) {
            runCatching { AppLog.put(message) }
        }
    }
}
