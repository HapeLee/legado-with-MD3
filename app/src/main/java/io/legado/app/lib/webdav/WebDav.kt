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
import io.legado.app.utils.findNS
import io.legado.app.utils.findNSPrefix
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
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.MalformedURLException
import java.net.URL
import java.net.URLEncoder
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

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
            parseBody(it).firstOrNull()
        }
    }

    /**
     * 列出当前路径下的文件
     * @return 文件列表
     */
    @Throws(WebDavException::class)
    suspend fun listFiles(): List<WebDavFile> {
        propFindResponse()?.let { body ->
            return parseBody(body).filter {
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
     * 解析webDav返回的xml
     */
    private fun parseBody(s: String): List<WebDavFile> {
        val list = ArrayList<WebDavFile>()
        val document = kotlin.runCatching {
            Jsoup.parse(s, Parser.xmlParser())
        }.getOrElse {
            Jsoup.parse(s)
        }
        val ns = document.findNSPrefix("DAV:")
        val elements = document.findNS("response", ns)
        val urlStr = httpUrl ?: return list
        val baseUrl = NetworkUtils.getBaseUrl(urlStr)
        for (element in elements) {
            //依然是优化支持 caddy 自建的 WebDav ，其目录后缀都为“/”, 所以删除“/”的判定，不然无法获取该目录项
            val href = element.findNS("href", ns)[0].text()
            val hrefDecode = decodeForPath(href)
            val fileName = hrefDecode.removeSuffix("/").substringAfterLast("/")
            val webDavFile: WebDav
            try {
                val urlName = hrefDecode.ifEmpty {
                    url.file.replace("/", "")
                }
                val displayName = element
                    .findNS("displayname", ns)
                    .firstOrNull()?.text()?.takeIf { it.isNotEmpty() }
                    ?.let { decodeForPath(it) } ?: fileName
                val contentType = element
                    .findNS("getcontenttype", ns)
                    .firstOrNull()?.text().orEmpty()
                val resourceType = element
                    .findNS("resourcetype", ns)
                    .firstOrNull()?.html()?.trim().orEmpty()
                val size = kotlin.runCatching {
                    element.findNS("getcontentlength", ns)
                        .firstOrNull()?.text()?.toLong() ?: 0
                }.getOrDefault(0)
                val lastModify: Long = kotlin.runCatching {
                    element.findNS("getlastmodified", ns)
                        .firstOrNull()?.text()?.let {
                            ZonedDateTime.parse(it, dateTimeFormatter)
                                .toInstant().toEpochMilli()
                        }
                }.getOrNull() ?: 0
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
        if (!isWebDavCollection(response.body.string())) {
            throw WebDavException("未收到有效的 WebDAV 目录响应")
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

/** 兼容默认命名空间、带前缀或混用前缀的 DAV 响应，排除登录页和仅包含失败属性的多状态响应。 */
internal fun isWebDavCollection(xml: String): Boolean {
    val root = Jsoup.parse(xml, Parser.xmlParser()).children().first() ?: return false
    if (root.davLocalName() != "multistatus") return false
    val declaresDavNamespace = root.attributes().any { attr ->
        val key = attr.key.lowercase()
        (key == "xmlns" || key.startsWith("xmlns:")) && attr.value == "DAV:"
    }
    if (!declaresDavNamespace) return false
    return root.children()
        .filter { it.davLocalName() == "response" }
        .any { response ->
            val href = response.children().firstOrNull { it.davLocalName() == "href" }?.text()
            if (href.isNullOrBlank()) return@any false
            response.children()
                .filter { it.davLocalName() == "propstat" }
                .any { propstat ->
                    isOkPropstatStatus(propstat) && isCollectionResourceType(propstat)
                }
        }
}

private fun Element.davLocalName(): String = tagName().substringAfterLast(':').lowercase()

private fun isOkPropstatStatus(propstat: Element): Boolean {
    val status = propstat.children()
        .firstOrNull { it.davLocalName() == "status" }
        ?.text()
        ?: return false
    val code = status.split(Regex("\\s+"))
        .firstOrNull { token -> token.isNotEmpty() && token.all { it.isDigit() } }
    return code == "200"
}

private fun isCollectionResourceType(propstat: Element): Boolean {
    val resourceType = propstat.children()
        .firstOrNull { it.davLocalName() == "prop" }
        ?.children()
        ?.firstOrNull { it.davLocalName() == "resourcetype" }
        ?: return false
    if (resourceType.children().any { it.davLocalName() == "collection" }) return true
    return resourceType.text().contains("collection", ignoreCase = true)
}
