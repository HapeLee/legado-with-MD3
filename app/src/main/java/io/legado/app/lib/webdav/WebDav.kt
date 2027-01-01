package io.legado.app.lib.webdav

import android.annotation.SuppressLint
import android.net.Uri
import io.legado.app.constant.AppLog
import io.legado.app.help.http.newCallResponse
import io.legado.app.help.http.okHttpClient
import io.legado.app.help.http.text
import io.legado.app.model.analyzeRule.AnalyzeUrl
import io.legado.app.model.analyzeRule.CustomUrl
import io.legado.app.utils.NetworkUtils
import io.legado.app.utils.printOnDebug
import io.legado.app.utils.toRequestBody
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import okhttp3.CacheControl
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.intellij.lang.annotations.Language
import org.jsoup.Jsoup
import org.w3c.dom.Element
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.StringReader
import java.net.MalformedURLException
import java.net.URL
import java.net.URLEncoder
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory

@Suppress("unused", "MemberVisibilityCanBePrivate")
open class WebDav(
    val path: String,
    val authorization: Authorization
) {
    companion object {

        fun fromPath(path: String): WebDav {
            val id = AnalyzeUrl(path).serverID ?: throw WebDavException("没有serverID")
            val authorization = Authorization(id)
            return WebDav(path, authorization)
        }

        @SuppressLint("DateTimeFormatter")
        private val dateTimeFormatter = DateTimeFormatter.RFC_1123_DATE_TIME

        // 指定返回哪些属性
        @Language("xml")
        private const val DIR =
            """<?xml version="1.0"?>
            <a:propfind xmlns:a="DAV:">
                <a:prop>
                    <a:displayname/>
                    <a:resourcetype/>
                    <a:getcontentlength/>
                    <a:creationdate/>
                    <a:getlastmodified/>
                    %s
                </a:prop>
            </a:propfind>"""

        @Language("xml")
        private const val EXISTS =
            """<?xml version="1.0"?>
            <propfind xmlns="DAV:">
               <prop>
                  <resourcetype />
               </prop>
            </propfind>"""

        private const val DEFAULT_CONTENT_TYPE = "application/octet-stream"
    }


    private val url: URL = URL(CustomUrl(path).getUrl())
    private val httpUrl: String? by lazy {
        val raw = url.toString()
            .replace("davs://", "https://")
            .replace("dav://", "http://")
        return@lazy kotlin.runCatching {
            URLEncoder.encode(raw, "UTF-8")
                .replace("+", "%20")
                .replace("%3A", ":")
                .replace("%2F", "/")
            raw.toHttpUrl().toString()
        }.getOrNull()
    }
    private val webDavClient by lazy {
        val authInterceptor = Interceptor { chain ->
            var request = chain.request()
            if (request.url.host.equals(host, true)) {
                request = request
                    .newBuilder()
                    .header(authorization.name, authorization.data)
                    .build()
            }
            chain.proceed(request)
        }
        okHttpClient.newBuilder().run {
            // 备份清单、存在性检查与认证校验不能被缓存：缓存命中会在断网或改密码后仍返回旧的成功结果。
            cache(null)
            callTimeout(0, TimeUnit.SECONDS)
            interceptors().add(0, authInterceptor)
            addNetworkInterceptor(authInterceptor)
            build()
        }
    }
    private val host: String?
        get() = url.host?.let {
            if (it.startsWith("[")) {
                it.substring(1, it.lastIndex)
            } else {
                it
            }
        }

    private fun decodeForPath(str: String): String {
        if (str.isEmpty()) return ""
        val result = StringBuilder(str.length / 3)
        var begin = 0
        var i = 0
        while (i < str.length) {
            val c = str[i]
            if (c == '%' || c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F') {
                i++
                continue
            }
            if (i > begin) result.append(decodeSub(str, begin, i))
            result.append(c)
            begin = i + 1
            i++
        }
        if (begin < str.length) result.append(decodeSub(str, begin, str.length))
        return result.toString()
    }

    private fun decodeSub(str: String, begin: Int, end: Int): String =
        String(decodePercent(str.substring(begin, end).toByteArray(Charsets.ISO_8859_1)), Charsets.UTF_8)

    private fun decodePercent(bytes: ByteArray): ByteArray {
        val buffer = ByteArrayOutputStream(bytes.size)
        var i = 0
        while (i < bytes.size) {
            val b = bytes[i].toInt() and 0xFF
            if (b == '%'.code) {
                if (i + 1 < bytes.size) {
                    val u = Character.digit((bytes[i + 1].toInt() and 0xFF).toChar(), 16)
                    if (u >= 0 && i + 2 < bytes.size) {
                        val l = Character.digit((bytes[i + 2].toInt() and 0xFF).toChar(), 16)
                        if (l >= 0) {
                            buffer.write((u shl 4) + l)
                            i += 3
                            continue
                        }
                    }
                }
                buffer.write(b)
            } else {
                buffer.write(b)
            }
            i++
        }
        return buffer.toByteArray()
    }

    /**
     * 获取当前url文件信息
     */
    @Throws(WebDavException::class)
    suspend fun getWebDavFile(): WebDavFile? {
        return propFindResponse(depth = 0)?.let {
            parseFiles(davResponseElements(it).take(1)).firstOrNull()
        }
    }

    /**
     * 列出当前路径下的文件
     * @return 文件列表
     */
    @Throws(WebDavException::class)
    suspend fun listFiles(): List<WebDavFile> {
        propFindResponse()?.let { body ->
            return parseFiles(davResponseElements(body)).filter {
                it.path != path
            }
        }
        return emptyList()
    }

    /**
     * @param propsList 指定列出文件的哪些属性
     */
    @Throws(WebDavException::class)
    private suspend fun propFindResponse(
        propsList: List<String> = emptyList(),
        depth: Int = 1
    ): String? {
        val requestProps = StringBuilder()
        for (p in propsList) {
            requestProps.append("<a:").append(p).append("/>\n")
        }
        val requestPropsStr: String = if (requestProps.toString().isEmpty()) {
            DIR.replace("%s", "")
        } else {
            String.format(DIR, requestProps.toString() + "\n")
        }
        val url = httpUrl ?: throw WebDavInvalidUrlException("WebDav地址无效")
        return webDavClient.newCallResponse {
            url(url)
            cacheControl(CacheControl.FORCE_NETWORK)
            header("Cache-Control", "no-cache, no-store")
            addHeader("Depth", depth.toString())
            // 添加RequestBody对象，可以只返回的属性。如果设为null，则会返回全部属性
            // 注意：尽量手动指定需要返回的属性。若返回全部属性，可能后由于Prop.java里没有该属性名，而崩溃。
            val requestBody = requestPropsStr.toRequestBody("text/plain".toMediaType())
            method("PROPFIND", requestBody)
        }.apply {
            checkResult(this)
        }.body.text()
    }

    /**
     * 按 WebDAV 响应中的实际路径和成功属性生成文件列表。
     */
    private fun parseFiles(responses: Sequence<Element>): List<WebDavFile> {
        val list = ArrayList<WebDavFile>()
        val urlStr = httpUrl ?: return list
        val baseUrl = NetworkUtils.getBaseUrl(urlStr)
        for (entry in responses.mapNotNull { it.toDavResponse() }) {
            val href = entry.href
            val hrefDecode = decodeForPath(href)
            val fileName = hrefDecode.removeSuffix("/").substringAfterLast("/")
            val webDavFile: WebDav
            try {
                val urlName = hrefDecode.ifEmpty {
                    url.file.replace("/", "")
                }
                val displayName = entry.property("displayname")?.let { decodeForPath(it) } ?: fileName
                val contentType = entry.property("getcontenttype").orEmpty()
                val resourceType = if (entry.isCollection) "collection" else ""
                val size = entry.property("getcontentlength")?.toLongOrNull() ?: 0L
                val lastModify = entry.property("getlastmodified")?.let {
                    runCatching { ZonedDateTime.parse(it, dateTimeFormatter).toInstant().toEpochMilli() }
                        .getOrNull()
                } ?: 0L
                var fullURL = NetworkUtils.getAbsoluteURL(baseUrl, hrefDecode)
                if (WebDavFile.isDir(contentType, resourceType) && !fullURL.endsWith("/")) {
                    fullURL += "/"
                }
                webDavFile = WebDavFile(
                    fullURL,
                    authorization,
                    displayName = displayName,
                    urlName = urlName,
                    size = size,
                    contentType = contentType,
                    resourceType = resourceType,
                    lastModify = lastModify
                )
                list.add(webDavFile)
            } catch (e: MalformedURLException) {
                e.printOnDebug()
            }
        }
        return list
    }

    private suspend fun probe(): Response {
        val target = httpUrl ?: throw WebDavInvalidUrlException("WebDAV 地址无效")
        return webDavClient.newCallResponse {
            url(target)
            cacheControl(CacheControl.FORCE_NETWORK)
            header("Cache-Control", "no-cache, no-store")
            addHeader("Depth", "0")
            val requestBody = EXISTS.toRequestBody("application/xml".toMediaType())
            method("PROPFIND", requestBody)
        }
    }

    /**
     * 文件是否存在
     */
    suspend fun exists(): Boolean {
        return kotlin.runCatching {
            existsOrThrow()
        }.onFailure {
            if (it is CancellationException) throw it
        }.getOrDefault(false)
    }

    /**
     * 校验远端文件/目录是否存在：2xx 返回 true，404 返回 false，其他 HTTP/网络异常原样抛出。
     */
    @Throws(Exception::class)
    private suspend fun existsOrThrow(): Boolean {
        return probe().use { response ->
            when {
                response.isSuccessful -> true
                response.code == 404 -> false
                else -> throw WebDavHttpException(
                    response.code,
                    "${response.code}:${response.message}".trimEnd(':', ' '),
                )
            }
        }
    }

    /** 只有明确的 404 才允许创建目录，鉴权失败、断网和非 WebDAV 响应都要中止。 */
    private suspend fun directoryExists(): Boolean = probe().use { response ->
        if (response.code == 404) return@use false
        if (!response.isSuccessful) {
            throw WebDavHttpException(
                response.code,
                "${response.code}:${response.message}".trimEnd(':', ' '),
            )
        }
        val xml = response.body.string()
        if (!isWebDavCollection(xml)) {
            // 日志仅保留状态码和原因，避免泄露响应中的账户或文件信息。
            val reason = when {
                xml.isBlank() -> "响应为空"
                response.body.contentType()?.subtype == "html" ||
                    xml.trimStart().startsWith("<html", ignoreCase = true) -> "返回了 HTML 页面"
                else -> "未识别到有效的 DAV 目录属性"
            }
            throw WebDavException("未收到有效的 WebDAV 目录响应（HTTP ${response.code}，$reason）")
        }
        true
    }

    /**
     * 检查用户名密码与服务目录是否可用；网络错误、认证失败、服务拒绝、404 或非 WebDAV 响应均返回 false。
     */
    suspend fun check(): Boolean = try {
        directoryExists()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        currentCoroutineContext().ensureActive()
        false
    }

    /**
     * 校验认证、连通性与 WebDAV 目录响应，失败时保留原始网络异常或 HTTP 状态码供上层精确分类。
     *
     * 404 视为通过：配置的目录可能尚未创建，随后由 [ensureDirectory] 创建；
     * 401/403 与其他非成功状态一律抛 [WebDavHttpException]，非 WebDAV XML 响应抛 [WebDavException]。
     */
    @Throws(Exception::class)
    internal suspend fun checkOrThrow() {
        directoryExists()
    }

    /** 确认或创建远端目录，并再次探测确保目录真实可访问。 */
    internal suspend fun ensureDirectory() {
        if (directoryExists()) return
        webDavClient.newCallResponse {
            url(httpUrl ?: throw WebDavInvalidUrlException("WebDAV 地址无效"))
            method("MKCOL", null)
        }.use { response ->
            // 并发创建时服务器可能返回 405，最终仍以再次查询到目录为准。
            if (response.code != 405) checkResult(response)
        }
        if (!directoryExists()) throw WebDavException("WebDAV 目录创建后仍不可访问")
    }

    /**
     * 根据自己的URL，在远程处创建对应的文件夹
     * @return 是否创建成功
     */
    suspend fun makeAsDir(): Boolean = try {
        ensureDirectory()
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        currentCoroutineContext().ensureActive()
        AppLog.put("WebDav创建目录失败\n${e.localizedMessage}", e)
        false
    }

    /** 创建远端目录并保留原始 HTTP/网络异常，避免 401/断网被吞后误判为服务端故障。 */
    @Throws(Exception::class)
    internal suspend fun makeAsDirOrThrow() {
        ensureDirectory()
    }

    /**
     * 下载到本地
     * @param savedPath       本地的完整路径，包括最后的文件名
     * @param replaceExisting 是否替换本地的同名文件
     */
    @Throws(WebDavException::class)
    suspend fun downloadTo(savedPath: String, replaceExisting: Boolean) {
        val file = File(savedPath)
        if (file.exists() && !replaceExisting) {
            return
        }
        val url = httpUrl ?: throw WebDavInvalidUrlException("WebDav下载出错\nurl为空")
        var activeCall: Call? = null
        val response = webDavClient.newCallResponse(onCall = { activeCall = it }) {
            url(url)
            cacheControl(CacheControl.FORCE_NETWORK)
            header("Cache-Control", "no-cache, no-store")
        }
        // 流读阶段若协程取消，必须立即 cancel OkHttp Call 并关流打断阻塞 read()。
        val cancelHandle = currentCoroutineContext().job.invokeOnCompletion { cause ->
            if (cause != null) {
                activeCall?.cancel()
                runCatching { response.close() }
            }
        }
        var completed = false
        try {
            response.use { res ->
                checkResult(res)
                withContext(IO) {
                    res.body.byteStream().use { byteStream ->
                        FileOutputStream(file).use { output ->
                            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val read = byteStream.read(buffer)
                                if (read < 0) break
                                output.write(buffer, 0, read)
                            }
                        }
                    }
                    completed = true
                }
            }
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive()
            throw e
        } finally {
            cancelHandle.dispose()
            if (!completed) {
                runCatching { file.delete() }
            }
        }
    }

    /**
     * 下载文件,返回ByteArray
     */
    @Throws(WebDavException::class)
    suspend fun download(): ByteArray {
        return downloadInputStream().use {
            it.readBytes()
        }
    }

    /**
     * 上传文件
     */
    @Throws(WebDavException::class)
    suspend fun upload(localPath: String, contentType: String = DEFAULT_CONTENT_TYPE) {
        upload(File(localPath), contentType)
    }

    private fun rethrowUploadFailure(error: Throwable): Nothing {
        AppLog.put("WebDav上传失败\n${error.localizedMessage}", error)
        when (error) {
            is CancellationException -> throw error
            is WebDavHttpException,
            is WebDavInvalidUrlException,
            is IOException,
            is WebDavException -> throw error
            else -> throw WebDavException("WebDav上传失败\n${error.localizedMessage}", error)
        }
    }

    @Throws(WebDavException::class)
    suspend fun upload(file: File, contentType: String = DEFAULT_CONTENT_TYPE) {
        try {
            withContext(IO) {
                if (!file.exists()) throw WebDavException("文件不存在")
                // 务必注意RequestBody不要嵌套，不然上传时内容可能会被追加多余的文件信息
                val fileBody = file.asRequestBody(contentType.toMediaType())
                val url = httpUrl ?: throw WebDavInvalidUrlException("url不能为空")
                webDavClient.newCallResponse {
                    url(url)
                    put(fileBody)
                }.use {
                    checkResult(it)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            rethrowUploadFailure(e)
        }
    }

    @Throws(WebDavException::class)
    suspend fun upload(byteArray: ByteArray, contentType: String = DEFAULT_CONTENT_TYPE) {
        // 务必注意RequestBody不要嵌套，不然上传时内容可能会被追加多余的文件信息
        try {
            withContext(IO) {
                val fileBody = byteArray.toRequestBody(contentType.toMediaType())
                val url = httpUrl ?: throw WebDavInvalidUrlException("url不能为空")
                webDavClient.newCallResponse {
                    url(url)
                    put(fileBody)
                }.use {
                    checkResult(it)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            rethrowUploadFailure(e)
        }
    }

    @Throws(WebDavException::class)
    suspend fun upload(uri: Uri, contentType: String = DEFAULT_CONTENT_TYPE) {
        // 务必注意RequestBody不要嵌套，不然上传时内容可能会被追加多余的文件信息
        try {
            withContext(IO) {
                val fileBody = uri.toRequestBody(contentType.toMediaType())
                val url = httpUrl ?: throw WebDavInvalidUrlException("url不能为空")
                webDavClient.newCallResponse {
                    url(url)
                    put(fileBody)
                }.use {
                    checkResult(it)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            rethrowUploadFailure(e)
        }
    }

    @Throws(WebDavException::class)
    suspend fun downloadInputStream(): InputStream {
        val url = httpUrl ?: throw WebDavInvalidUrlException("WebDav下载出错\nurl为空")
        val byteStream = webDavClient.newCallResponse {
            url(url)
            cacheControl(CacheControl.FORCE_NETWORK)
            header("Cache-Control", "no-cache, no-store")
        }.apply {
            checkResult(this)
        }.body.byteStream()
        return byteStream
    }

    /**
     * 移除文件/文件夹
     */
    suspend fun delete(): Boolean {
        val url = httpUrl ?: return false
        //防止报错
        return kotlin.runCatching {
            webDavClient.newCallResponse {
                url(url)
                method("DELETE", null)
            }.use {
                checkResult(it)
            }
        }.onFailure {
            currentCoroutineContext().ensureActive()
            AppLog.put("WebDav删除失败\n${it.localizedMessage}", it)
        }.isSuccess
    }

    /**
     * 检测返回结果是否正确
     */
    private fun checkResult(response: Response) {
        if (!response.isSuccessful) {
            val body = response.body.string()
            if (response.code == 401) {
                val headers = response.headers("WWW-Authenticate")
                val supportBasicAuth = headers.any {
                    it.startsWith("Basic", ignoreCase = true)
                }
                if (headers.isNotEmpty() && !supportBasicAuth) {
                    AppLog.put("服务器不支持BasicAuth认证")
                }
            }

            if (response.message.isNotBlank() || body.isBlank()) {
                throw WebDavHttpException(
                    response.code,
                    "${url}\n${response.code}:${response.message}",
                )
            }
            val document = Jsoup.parse(body)
            val exception = document.getElementsByTag("s:exception").firstOrNull()?.text()
            val message = document.getElementsByTag("s:message").firstOrNull()?.text()
            if (exception == "ObjectNotFound") {
                throw ObjectNotFoundException(
                    message ?: "$path doesn't exist. code:${response.code}"
                )
            }
            throw WebDavHttpException(response.code, message ?: "未知错误 code:${response.code}")
        }
    }

}

private const val DAV_NAMESPACE = "DAV:"
private val okStatus = Regex("""HTTP/\d+(?:\.\d+)?\s+200(?:\s.*)?""")

/** 由 XML 解析器按每个节点的实际作用域解析前缀，避免默认命名空间或局部重绑造成误判。 */
private fun Element.davChildren(name: String): Sequence<Element> =
    generateSequence(firstChild) { it.nextSibling }
        .filterIsInstance<Element>()
        .filter { it.namespaceURI == DAV_NAMESPACE && it.localName == name }

private class DavResponse(val href: String, private val props: List<Element>) {
    fun property(name: String): String? = props.firstNotNullOfOrNull { prop ->
        prop.davChildren(name).firstOrNull()?.textContent?.trim()?.takeIf { it.isNotEmpty() }
    }

    val isCollection: Boolean
        get() = props.any { prop ->
            prop.davChildren("resourcetype").any { it.davChildren("collection").any() }
        }
}

private fun davResponseElements(xml: String): Sequence<Element> {
    // 响应来自远端，解析前排除 DTD，避免读取外部实体。
    if (xml.isBlank() || "<!DOCTYPE" in xml) return emptySequence()
    val root = try {
        val parser = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            isExpandEntityReferences = false
        }.newDocumentBuilder()
        parser.setEntityResolver { _, _ -> throw SAXException("WebDAV 响应不允许外部实体") }
        parser.setErrorHandler(DefaultHandler())
        parser.parse(InputSource(StringReader(xml.trimStart('\uFEFF')))).documentElement
    } catch (_: SAXException) {
        return emptySequence()
    }
    if (root == null || root.namespaceURI != DAV_NAMESPACE || root.localName != "multistatus") {
        return emptySequence()
    }
    return root.davChildren("response")
}

private fun Element.toDavResponse(): DavResponse? {
    val href = davChildren("href").firstOrNull()?.textContent?.trim()
    if (href.isNullOrEmpty()) return null
    // 同一资源可同时包含成功和失败的属性组，只读取成功组内的属性。
    val props = davChildren("propstat")
        .filter { group ->
            val status = group.davChildren("status").firstOrNull()?.textContent?.trim()
            status != null && okStatus.matches(status)
        }
        .flatMap { it.davChildren("prop") }
        .toList()
    return if (props.isEmpty()) null else DavResponse(href, props)
}

// Depth 为 0 时先选择目标响应，不能用后续子目录的成功状态代替目标目录的失败。
internal fun isWebDavCollection(xml: String): Boolean =
    davResponseElements(xml).firstOrNull()?.toDavResponse()?.isCollection == true
