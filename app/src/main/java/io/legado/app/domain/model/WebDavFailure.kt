package io.legado.app.domain.model

enum class WebDavFailureKind {
    INVALID_ADDRESS,
    CREDENTIALS_EMPTY,
    ACCOUNT_EMPTY,
    PASSWORD_EMPTY,
    AUTHENTICATION,
    NETWORK,
    REMOTE_SERVICE,
    UNKNOWN,
}

class WebDavFailureException(
    val kind: WebDavFailureKind,
    cause: Throwable? = null,
    detailMessage: String? = cause?.localizedMessage?.takeIf { it.isNotBlank() } ?: kind.name,
) : Exception(detailMessage, cause)
