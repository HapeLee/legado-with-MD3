package io.legado.app.domain.model

/** WebDAV 失败的结构化原因；UI 按该枚举选取本地化文案，不依赖异常消息文本。 */
enum class WebDavFailureKind {
    INVALID_ADDRESS,
    CREDENTIALS_EMPTY,
    ACCOUNT_EMPTY,
    PASSWORD_EMPTY,
    AUTHENTICATION,
    NETWORK,
    REMOTE_SERVICE,
    CONFIG_CHANGED,
    UNKNOWN,
}

/**
 * 携带 [WebDavFailureKind] 的失败。[detailMessage] 只保留底层异常的诊断文本（可空），
 * 不再回退成枚举名，避免把 `NETWORK` 之类的内部标识展示给用户。
 */
class WebDavFailureException(
    val kind: WebDavFailureKind,
    cause: Throwable? = null,
    detailMessage: String? = cause?.message?.takeIf { it.isNotBlank() },
) : Exception(detailMessage, cause)
