package io.legado.app.help

import androidx.annotation.StringRes
import io.legado.app.R
import io.legado.app.domain.model.WebDavFailureException
import io.legado.app.domain.model.WebDavFailureKind
import io.legado.app.lib.webdav.WebDavException
import io.legado.app.lib.webdav.WebDavHttpException
import io.legado.app.lib.webdav.WebDavInvalidUrlException
import java.io.IOException
import java.net.MalformedURLException

/**
 * 按异常类型与 HTTP 状态码归类 WebDAV 失败，不匹配消息文本（中英文消息都可能变）。
 *
 * 调用方需先放行 `CancellationException`，这里不会处理取消。
 */
fun classifyWebDavFailure(error: Throwable): WebDavFailureException = when (error) {
    is WebDavFailureException -> error
    is WebDavHttpException -> WebDavFailureException(
        kind = if (error.code == 401 || error.code == 403) {
            WebDavFailureKind.AUTHENTICATION
        } else {
            WebDavFailureKind.REMOTE_SERVICE
        },
        cause = error,
    )
    is WebDavInvalidUrlException, is MalformedURLException ->
        WebDavFailureException(WebDavFailureKind.INVALID_ADDRESS, error)
    is WebDavException -> WebDavFailureException(WebDavFailureKind.REMOTE_SERVICE, error)
    is IOException -> WebDavFailureException(WebDavFailureKind.NETWORK, error)
    else -> WebDavFailureException(WebDavFailureKind.UNKNOWN, error)
}

@StringRes
fun WebDavFailureKind.messageRes(): Int = when (this) {
    WebDavFailureKind.INVALID_ADDRESS -> R.string.webdav_failure_invalid_url
    WebDavFailureKind.CREDENTIALS_EMPTY -> R.string.webdav_failure_credentials_empty
    WebDavFailureKind.ACCOUNT_EMPTY -> R.string.webdav_failure_account_empty
    WebDavFailureKind.PASSWORD_EMPTY -> R.string.webdav_failure_password_empty
    WebDavFailureKind.AUTHENTICATION -> R.string.webdav_failure_authentication
    WebDavFailureKind.NETWORK -> R.string.webdav_failure_network
    WebDavFailureKind.REMOTE_SERVICE -> R.string.webdav_failure_remote
    WebDavFailureKind.UNKNOWN -> R.string.webdav_failure_unknown
}
