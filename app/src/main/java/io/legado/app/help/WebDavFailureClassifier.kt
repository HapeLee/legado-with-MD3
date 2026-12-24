package io.legado.app.help

import androidx.annotation.StringRes
import com.google.gson.JsonParseException
import io.legado.app.R
import io.legado.app.domain.model.WebDavFailureException
import io.legado.app.domain.model.WebDavFailureKind
import io.legado.app.lib.webdav.WebDavException
import io.legado.app.lib.webdav.WebDavHttpException
import io.legado.app.lib.webdav.WebDavInvalidUrlException
import kotlinx.coroutines.CancellationException
import java.io.IOException
import java.net.MalformedURLException

/**
 * 按异常类型与 HTTP 状态码归类 WebDAV 失败，不匹配消息文本（中英文消息都可能变）。
 */
fun classifyWebDavFailure(error: Throwable): WebDavFailureException {
    if (error is CancellationException) throw error
    return classifyWebDavFailureRecursive(error, visited = hashSetOf())
}

private fun classifyWebDavFailureRecursive(
    error: Throwable,
    visited: MutableSet<Throwable>,
): WebDavFailureException {
    if (!visited.add(error)) {
        return WebDavFailureException(WebDavFailureKind.UNKNOWN, error)
    }
    return when (error) {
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
        is WebDavException, is JsonParseException ->
            WebDavFailureException(WebDavFailureKind.REMOTE_SERVICE, error)
        is IOException -> WebDavFailureException(WebDavFailureKind.NETWORK, error)
        else -> {
            val nested = error.cause?.let { classifyWebDavFailureRecursive(it, visited) }
            if (nested != null && nested.kind != WebDavFailureKind.UNKNOWN) {
                WebDavFailureException(nested.kind, error)
            } else {
                WebDavFailureException(WebDavFailureKind.UNKNOWN, error)
            }
        }
    }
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
    WebDavFailureKind.CONFIG_CHANGED -> R.string.webdav_config_changed
    WebDavFailureKind.UNKNOWN -> R.string.webdav_failure_unknown
}
