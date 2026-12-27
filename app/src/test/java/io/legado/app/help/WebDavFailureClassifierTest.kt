package io.legado.app.help

import com.google.gson.JsonSyntaxException
import io.legado.app.R
import io.legado.app.domain.model.WebDavFailureException
import io.legado.app.domain.model.WebDavFailureKind
import io.legado.app.lib.webdav.ObjectNotFoundException
import io.legado.app.lib.webdav.WebDavException
import io.legado.app.lib.webdav.WebDavHttpException
import io.legado.app.lib.webdav.WebDavInvalidUrlException
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.MalformedURLException
import java.net.SocketTimeoutException

class WebDavFailureClassifierTest {

    @Test
    fun `WebDavFailureException passthrough and blank detailMessage does not fall back to enum name`() {
        val noCause = WebDavFailureException(WebDavFailureKind.NETWORK)
        assertNull(noCause.message)
        assertSame(noCause, classifyWebDavFailure(noCause))

        val blankCause = WebDavFailureException(
            kind = WebDavFailureKind.AUTHENTICATION,
            cause = RuntimeException("   "),
        )
        assertNull(blankCause.message)

        val withCause = WebDavFailureException(
            kind = WebDavFailureKind.REMOTE_SERVICE,
            cause = RuntimeException("503 Service Unavailable"),
        )
        assertEquals("503 Service Unavailable", withCause.message)
    }

    @Test
    fun `HTTP status codes map 401 and 403 to AUTHENTICATION and others to REMOTE_SERVICE`() {
        assertEquals(
            WebDavFailureKind.AUTHENTICATION,
            classifyWebDavFailure(WebDavHttpException(401, "Unauthorized")).kind,
        )
        assertEquals(
            WebDavFailureKind.AUTHENTICATION,
            classifyWebDavFailure(WebDavHttpException(403, "Forbidden")).kind,
        )
        listOf(400, 404, 405, 500, 502, 503).forEach { code ->
            val failure = classifyWebDavFailure(WebDavHttpException(code, "HTTP $code"))
            assertEquals("code=$code", WebDavFailureKind.REMOTE_SERVICE, failure.kind)
        }
    }

    @Test
    fun `invalid URL exceptions map to INVALID_ADDRESS`() {
        assertEquals(
            WebDavFailureKind.INVALID_ADDRESS,
            classifyWebDavFailure(WebDavInvalidUrlException("invalid")).kind,
        )
        assertEquals(
            WebDavFailureKind.INVALID_ADDRESS,
            classifyWebDavFailure(MalformedURLException("no protocol")).kind,
        )
    }

    @Test
    fun `generic WebDavException maps to REMOTE_SERVICE and IOException maps to NETWORK`() {
        assertEquals(
            WebDavFailureKind.REMOTE_SERVICE,
            classifyWebDavFailure(WebDavException("MKCOL failed")).kind,
        )
        assertEquals(
            WebDavFailureKind.REMOTE_SERVICE,
            classifyWebDavFailure(ObjectNotFoundException("missing")).kind,
        )
        assertEquals(
            WebDavFailureKind.NETWORK,
            classifyWebDavFailure(IOException("broken pipe")).kind,
        )
        assertEquals(
            WebDavFailureKind.NETWORK,
            classifyWebDavFailure(SocketTimeoutException("timeout")).kind,
        )
        assertEquals(
            WebDavFailureKind.NETWORK,
            classifyWebDavFailure(ConnectException("refused")).kind,
        )
    }

    @Test
    fun `unknown exception types are not misclassified by message text`() {
        val failure = classifyWebDavFailure(
            IllegalStateException("401 unauthorized network timeout 500"),
        )
        assertEquals(WebDavFailureKind.UNKNOWN, failure.kind)
    }

    @Test
    fun `every WebDavFailureKind maps to its dedicated string resource`() {
        val expected = mapOf(
            WebDavFailureKind.INVALID_ADDRESS to R.string.webdav_failure_invalid_url,
            WebDavFailureKind.CREDENTIALS_EMPTY to R.string.webdav_failure_credentials_empty,
            WebDavFailureKind.ACCOUNT_EMPTY to R.string.webdav_failure_account_empty,
            WebDavFailureKind.PASSWORD_EMPTY to R.string.webdav_failure_password_empty,
            WebDavFailureKind.AUTHENTICATION to R.string.webdav_failure_authentication,
            WebDavFailureKind.NETWORK to R.string.webdav_failure_network,
            WebDavFailureKind.REMOTE_SERVICE to R.string.webdav_failure_remote,
            WebDavFailureKind.CONFIG_CHANGED to R.string.webdav_config_changed,
            WebDavFailureKind.UNKNOWN to R.string.webdav_failure_unknown,
        )
        assertEquals(WebDavFailureKind.entries.toSet(), expected.keys)
        expected.forEach { (kind, resId) ->
            assertEquals(resId, kind.messageRes())
        }
    }

    @Test
    fun `rethrows CancellationException unwraps wrapped causes and maps JsonParseException`() {
        assertThrows(CancellationException::class.java) {
            classifyWebDavFailure(CancellationException("cancelled"))
        }
        assertEquals(
            WebDavFailureKind.REMOTE_SERVICE,
            classifyWebDavFailure(JsonSyntaxException("corrupt")).kind,
        )
        assertEquals(
            WebDavFailureKind.AUTHENTICATION,
            classifyWebDavFailure(RuntimeException("outer", WebDavHttpException(401, "Unauthorized"))).kind,
        )
        assertEquals(
            WebDavFailureKind.NETWORK,
            classifyWebDavFailure(IllegalStateException("outer", IOException("reset"))).kind,
        )
        assertEquals(
            WebDavFailureKind.CONFIG_CHANGED,
            classifyWebDavFailure(WebDavFailureException(WebDavFailureKind.CONFIG_CHANGED)).kind,
        )
    }
}
