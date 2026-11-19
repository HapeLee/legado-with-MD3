package io.legado.app.domain.model

enum class WebDavFailureKind {
    INVALID_ADDRESS,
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
) : Exception(null, cause)
