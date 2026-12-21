package io.legado.app.lib.webdav

open class WebDavException(msg: String, cause: Throwable? = null) : Exception(msg, cause) {

    override fun fillInStackTrace(): Throwable {
        return this
    }

}

class ObjectNotFoundException(msg: String) : WebDavException(msg)

/** 服务端返回非成功状态码；[code] 供上层按 401/403/404 等区分认证、不存在与服务问题。 */
class WebDavHttpException(val code: Int, msg: String, cause: Throwable? = null) : WebDavException(msg, cause)

/** 地址无法解析为合法的 HTTP(S) 地址。 */
class WebDavInvalidUrlException(msg: String, cause: Throwable? = null) : WebDavException(msg, cause)
