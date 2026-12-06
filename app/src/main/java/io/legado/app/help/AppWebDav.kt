package io.legado.app.help

import android.net.Uri
import io.legado.app.R
import io.legado.app.constant.AppLog
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookProgress
import io.legado.app.exception.NoStackTraceException
import io.legado.app.domain.gateway.BackupSettingsGateway
import io.legado.app.help.config.LocalConfig
import io.legado.app.help.storage.Backup
import io.legado.app.help.storage.BackupRestoreLock
import io.legado.app.help.storage.BackupRestoreProgressBus
import io.legado.app.help.storage.BackupZipExtractor
import io.legado.app.help.storage.Restore
import io.legado.app.domain.model.BackupRestoreProgress
import io.legado.app.domain.model.BackupRestoreStage
import io.legado.app.domain.model.RestoreMode
import io.legado.app.domain.model.RestoreOperationResult
import io.legado.app.domain.model.WebDavFailureException
import io.legado.app.domain.model.WebDavFailureKind
import io.legado.app.lib.webdav.Authorization
import io.legado.app.lib.webdav.WebDav
import io.legado.app.lib.webdav.WebDavException
import io.legado.app.lib.webdav.WebDavFile
import io.legado.app.model.remote.RemoteBookWebDav
import io.legado.app.utils.AlphanumComparator
import io.legado.app.utils.FileUtils
import io.legado.app.utils.GSON
import io.legado.app.utils.NetworkUtils
import io.legado.app.utils.UrlUtil
import io.legado.app.utils.fromJsonObject
import io.legado.app.utils.isJson
import io.legado.app.utils.normalizeFileName
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import splitties.init.appCtx
import org.koin.core.context.GlobalContext
import java.io.File
import java.io.IOException
import java.net.MalformedURLException
import java.net.URL
import java.util.UUID

/**
 * WebDAV 配置就绪状态（本地配置 + 本次进程的网络初始化结果）。
 *
 * UI 只消费这个状态来开关「拉取/覆盖云端进度」这类入口，
 * 不再直接读一次性的 [AppWebDav.authorization]。
 */
sealed interface WebDavConfigState {
    /** 尚未取得过状态（App 刚启动，[AppWebDav.upConfig] 还没跑）。 */
    data object Idle : WebDavConfigState

    /** 本地没有账号或密码。 */
    data object Unconfigured : WebDavConfigState

    /** 有配置，正在做网络初始化（校验授权 + 建目录）。 */
    data object Preparing : WebDavConfigState

    /** 本次进程内初始化成功，可真正读写云端。 */
    data object Ready : WebDavConfigState

    /** 网络初始化失败（账号密码错、服务不支持 MKCOL、无网络等）。 */
    data class Failed(val message: String?) : WebDavConfigState
}

/**
 * webDav初始化会访问网络,不要放到主线程
 */
object AppWebDav {
    /** 执行 WebDAV 网络操作时保留协程取消语义。 */
    private suspend inline fun <T> webDavRunCatching(
        crossinline action: suspend () -> T,
    ): Result<T> {
        return try {
            Result.success(action())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Result.failure(e)
        }
    }
    private val backupGateway by lazy { GlobalContext.get().get<BackupSettingsGateway>() }

    private const val defaultWebDavUrl = "https://dav.jianguoyun.com/dav/"
    private val bookProgressUrl get() = "${rootWebDavUrl}bookProgress/"
    private val exportsWebDavUrl get() = "${rootWebDavUrl}books/"
    private val bgWebDavUrl get() = "${rootWebDavUrl}background/"

    private val configMutex = Mutex()
    private var appliedConfig: AppliedWebDavConfig? = null
    @Volatile
    private var lastConfigError: Throwable? = null

    /**
     * 云端配置（本地账号密码）的就绪状态，供 UI 观测。
     *
     * [upConfig] 会访问网络，成功与否不能靠「读一次 [isOk]」来判断：UI 的取值是快照，
     * 初始化晚到或失败时菜单会永远消失。故把状态建模成 flow，由 UI 订阅。
     */
    private val _configState = MutableStateFlow<WebDavConfigState>(WebDavConfigState.Idle)
    val configState: StateFlow<WebDavConfigState> = _configState.asStateFlow()

    @Volatile
    var authorization: Authorization? = null
        private set

    @Volatile
    var defaultBookWebDav: RemoteBookWebDav? = null

    /**
     * 是否已配置 WebDAV 账号（纯本地判断，不触发网络）。
     *
     * 与上游一致：菜单可见性只看「配置了没」，网络校验属于 [upConfig] 的职责。
     * 此前这里返回 `authorization != null`，等于要求本次进程内已经完成过一次
     * 成功的网络初始化 + 目录创建，初始化失败就会让整个进度同步入口永久消失。
     */
    val isConfigured: Boolean
        get() = with(backupGateway.currentSettings) {
            webDavAccount.trim().isNotEmpty() && webDavPassword.isNotEmpty()
        }

    /** 本次进程内初始化是否已成功（能真正读写云端）。 */
    val isOk get() = authorization != null

    val isJianGuoYun get() = rootWebDavUrl.startsWith(defaultWebDavUrl, true)

    private val rootWebDavUrl: String
        get() {
            val configUrl = backupGateway.currentSettings.webDavUrl.trim()
            var url = if (configUrl.isEmpty()) defaultWebDavUrl else configUrl
            if (!url.endsWith("/")) url = "${url}/"
            backupGateway.currentSettings.webDavDir.trim().let {
                if (it.isNotEmpty()) {
                    url = "${url}${it}/"
                }
            }
            return url
        }

    suspend fun upConfig() {
        configMutex.withLock {
            val config = AppliedWebDavConfig(
                url = backupGateway.currentSettings.webDavUrl.trim(),
                account = backupGateway.currentSettings.webDavAccount.trim(),
                password = backupGateway.currentSettings.webDavPassword,
                dir = backupGateway.currentSettings.webDavDir.trim(),
            )
            // 失败后 appliedConfig 可能仍保留上一次成功配置；即使配置改回原值，
            // 也必须重新初始化，不能因配置对象相同而直接返回空授权。
            if (appliedConfig == config && authorization != null) return

            if (config.account.isEmpty() || config.password.isEmpty()) {
                appliedConfig = config
                authorization = null
                defaultBookWebDav = null
                lastConfigError = null
                _configState.value = WebDavConfigState.Unconfigured
                return
            }

            _configState.value = WebDavConfigState.Preparing
            webDavRunCatching {
                if (!isLoopbackWebDavUrl(rootWebDavUrl) && !NetworkUtils.isAvailable()) {
                    throw WebDavFailureException(WebDavFailureKind.NETWORK)
                }
                val mAuthorization = Authorization(config.account, config.password)
                checkAuthorization(mAuthorization)
                if (!WebDav(rootWebDavUrl, mAuthorization).makeAsDir() ||
                    !WebDav(bookProgressUrl, mAuthorization).makeAsDir() ||
                    !WebDav(exportsWebDavUrl, mAuthorization).makeAsDir() ||
                    !WebDav(bgWebDavUrl, mAuthorization).makeAsDir()
                ) {
                    throw WebDavException("WebDAV 目录初始化失败")
                }
                val rootBooksUrl = "${rootWebDavUrl}books/"
                defaultBookWebDav = RemoteBookWebDav(rootBooksUrl, mAuthorization)
                authorization = mAuthorization
                lastConfigError = null
                _configState.value = WebDavConfigState.Ready
            }.onFailure { e ->
                // 不再静默：此前异常被吞掉，UI 上表现为进度同步入口无声消失。
                authorization = null
                defaultBookWebDav = null
                lastConfigError = e
                _configState.value = WebDavConfigState.Failed(e.localizedMessage)
                AppLog.put("webDav初始化失败\n${e.localizedMessage}", e)
            }
            // appliedConfig 只在成功时推进，失败留白以便下次设置变化或显式调用时重试。
            if (_configState.value == WebDavConfigState.Ready) appliedConfig = config
        }
    }

    /**
     * 进度同步等入口在打开菜单时调用：配置齐备但本次进程尚未初始化成功时补一次。
     *
     * 等价于上游 `onPrepareOptionsMenu` 每次开菜单都重算 `AppWebDav.isOk` 的效果，
     * 但把网络动作留在 IO，UI 只读 [configState]。
     */
    suspend fun ensureConfigured() {
        if (!isConfigured) {
            clearAuthorizationState(WebDavConfigState.Unconfigured)
            return
        }
        upConfig()
    }

    /** 确保备份相关操作不会把未配置、网络失败或认证失败静默吞掉。 */
    private suspend fun ensureReadyForBackup() {
        val settings = backupGateway.currentSettings
        if (settings.webDavAccount.trim().isEmpty() && settings.webDavPassword.isEmpty()) {
            clearAuthorizationState(WebDavConfigState.Unconfigured)
            throw WebDavFailureException(WebDavFailureKind.CREDENTIALS_EMPTY)
        }
        if (settings.webDavAccount.trim().isEmpty()) {
            clearAuthorizationState(WebDavConfigState.Unconfigured)
            throw WebDavFailureException(WebDavFailureKind.ACCOUNT_EMPTY)
        }
        if (settings.webDavPassword.isEmpty()) {
            clearAuthorizationState(WebDavConfigState.Unconfigured)
            throw WebDavFailureException(WebDavFailureKind.PASSWORD_EMPTY)
        }
        if (!isLoopbackWebDavUrl(rootWebDavUrl) && !NetworkUtils.isAvailable()) {
            val error = WebDavFailureException(WebDavFailureKind.NETWORK)
            clearAuthorizationState(
                WebDavConfigState.Failed(appCtx.getString(R.string.webdav_test_network_failed)),
                error,
            )
            throw error
        }
        ensureConfigured()
        if (authorization != null) return
        val cause = lastConfigError
        val kind = when {
            cause != null -> classifyWebDavFailure(cause)
            _configState.value is WebDavConfigState.Failed -> {
                val message = (_configState.value as WebDavConfigState.Failed).message.orEmpty()
                classifyWebDavFailure(NoStackTraceException(message))
            }
            else -> WebDavFailureKind.UNKNOWN
        }
        throw WebDavFailureException(kind, cause)
    }

    private data class AppliedWebDavConfig(
        val url: String,
        val account: String,
        val password: String,
        val dir: String,
    )

    @Throws(Exception::class)
    private suspend fun checkAuthorization(authorization: Authorization) {
        WebDav(rootWebDavUrl, authorization).checkOrThrow()
    }

    @Throws(Exception::class)
    suspend fun getBackupNames(): ArrayList<String> {
        ensureReadyForBackup()
        val names = arrayListOf<String>()
        authorization?.let {
            var files = WebDav(rootWebDavUrl, it).listFiles()
            files = files.sortedWith { o1, o2 ->
                AlphanumComparator.compare(o1.displayName, o2.displayName)
            }.reversed()
            files.forEach { webDav ->
                val name = webDav.displayName
                if (name.startsWith("backup")) {
                    names.add(name)
                }
            }
        } ?: throw NoStackTraceException("webDav没有配置")
        return names
    }

    @Throws(WebDavException::class)
    suspend fun restoreWebDav(name: String): RestoreOperationResult {
        return restoreWebDav(name, RestoreMode.USE_BACKUP, emptySet())
    }

    @Throws(WebDavException::class)
    suspend fun restoreWebDav(
        name: String,
        mode: RestoreMode,
        selectedCategories: Set<String> = emptySet(),
        categoryModes: Map<String, RestoreMode> = emptyMap(),
    ): RestoreOperationResult {
        ensureReadyForBackup()
        return authorization?.let {
            val webDav = WebDav(rootWebDavUrl + name, it)
            BackupRestoreLock.withLock {
                val operationId = UUID.randomUUID().toString()
                var completeEmitted = false
                BackupRestoreProgressBus.emit(
                    BackupRestoreProgress(
                        operationId = operationId,
                        stage = BackupRestoreStage.PREPARE,
                    )
                )
                try {
                    webDav.downloadTo(Backup.zipFilePath, true)
                    FileUtils.delete(Backup.backupPath)
                    File(Backup.zipFilePath).inputStream().use { input ->
                        BackupZipExtractor.extract(input, File(Backup.backupPath))
                    }
                    BackupRestoreProgressBus.emit(
                        BackupRestoreProgress(
                            operationId = operationId,
                            stage = BackupRestoreStage.READ_BACKUP,
                        )
                    )
                    if (!File(Backup.backupPath, "manifest.json").isFile) {
                        downloadLegacyBackgrounds(File(Backup.backupPath, Backup.backgroundDirName))
                    }
                    val result = Restore.restoreUnzipped(
                        Backup.backupPath,
                        mode,
                        selectedCategories,
                        categoryModes,
                        operationId = operationId,
                    )
                    completeEmitted = true
                    if (result.success) {
                        LocalConfig.lastBackup = System.currentTimeMillis()
                    }
                    result
                } finally {
                    if (!completeEmitted) {
                        BackupRestoreProgressBus.emit(
                            BackupRestoreProgress(
                                operationId = operationId,
                                stage = BackupRestoreStage.COMPLETE,
                            )
                        )
                    }
                    FileUtils.delete(Backup.zipFilePath)
                    FileUtils.delete(Backup.backupPath)
                }
            }
        } ?: throw NoStackTraceException("webDav未配置")
    }

    suspend fun previewWebDav(name: String) = BackupRestoreLock.withLock {
        ensureReadyForBackup()
        val authorization = authorization ?: throw WebDavFailureException(WebDavFailureKind.UNKNOWN)
        try {
            WebDav(rootWebDavUrl + name, authorization).downloadTo(Backup.zipFilePath, true)
            FileUtils.delete(Backup.backupPath)
            File(Backup.zipFilePath).inputStream().use { input ->
                BackupZipExtractor.extract(input, File(Backup.backupPath))
            }
            if (!File(Backup.backupPath, "manifest.json").isFile) {
                downloadLegacyBackgrounds(File(Backup.backupPath, Backup.backgroundDirName))
            }
            Restore.previewUnzipped(Backup.backupPath)
        } finally {
            FileUtils.delete(Backup.zipFilePath)
            FileUtils.delete(Backup.backupPath)
        }
    }

    suspend fun hasBackUp(backUpName: String): Boolean {
        authorization?.let {
            val url = "$rootWebDavUrl${backUpName}"
            return WebDav(url, it).exists()
        }
        return false
    }

    suspend fun lastBackUp(): Result<WebDavFile?> {
        return webDavRunCatching {
            if (!isConfigured) {
                clearAuthorizationState(WebDavConfigState.Unconfigured)
                return@webDavRunCatching null
            }
            if (!isLoopbackWebDavUrl(rootWebDavUrl) && !NetworkUtils.isAvailable()) {
                val error = WebDavFailureException(WebDavFailureKind.NETWORK)
                clearAuthorizationState(
                    WebDavConfigState.Failed(appCtx.getString(R.string.webdav_test_network_failed)),
                    error,
                )
                throw error
            }
            ensureConfigured()
            val auth = authorization ?: run {
                val cause = lastConfigError
                    ?: (_configState.value as? WebDavConfigState.Failed)?.message?.let(::NoStackTraceException)
                    ?: NoStackTraceException("WebDAV 初始化失败")
                throw WebDavFailureException(classifyWebDavFailure(cause), cause)
            }
            var lastBackupFile: WebDavFile? = null
            WebDav(rootWebDavUrl, auth).listFiles().reversed().forEach { webDavFile ->
                if (webDavFile.displayName.startsWith("backup")) {
                    if (lastBackupFile == null
                        || webDavFile.lastModify > lastBackupFile.lastModify
                    ) {
                        lastBackupFile = webDavFile
                    }
                }
            }
            lastBackupFile
        }
    }

    suspend fun testWebDav(): Boolean {
        val settings = backupGateway.currentSettings
        val account = settings.webDavAccount.trim()
        val password = settings.webDavPassword
        val configuredUrl = settings.webDavUrl.trim()
        if (account.isEmpty() && password.isEmpty()) {
            clearAuthorizationState(WebDavConfigState.Unconfigured)
            throw WebDavFailureException(WebDavFailureKind.CREDENTIALS_EMPTY)
        }
        if (account.isEmpty()) {
            clearAuthorizationState(WebDavConfigState.Unconfigured)
            throw WebDavFailureException(WebDavFailureKind.ACCOUNT_EMPTY)
        }
        if (password.isEmpty()) {
            clearAuthorizationState(WebDavConfigState.Unconfigured)
            throw WebDavFailureException(WebDavFailureKind.PASSWORD_EMPTY)
        }
        if (configuredUrl.isNotEmpty()) {
            val parsedUrl = runCatching { URL(configuredUrl) }.getOrNull()
            val validHttpUrl = parsedUrl != null &&
                (parsedUrl.protocol.equals("http", true) || parsedUrl.protocol.equals("https", true)) &&
                parsedUrl.host.isNotBlank()
            if (!validHttpUrl) {
                clearAuthorizationState(WebDavConfigState.Failed(appCtx.getString(R.string.webdav_test_invalid_address)))
                throw WebDavFailureException(WebDavFailureKind.INVALID_ADDRESS)
            }
        }

        if (!isLoopbackWebDavUrl(rootWebDavUrl) && !NetworkUtils.isAvailable()) {
            val error = WebDavFailureException(WebDavFailureKind.NETWORK)
            clearAuthorizationState(WebDavConfigState.Failed(appCtx.getString(R.string.webdav_test_network_failed)), error)
            throw error
        }

        return try {
            val auth = Authorization(account, password)
            checkAuthorization(auth)
            // testWebDav 成功后落一次配置，确保当前进程立即拥有最新授权。
            upConfig()
            if (!isOk) {
                val cause = lastConfigError
                throw WebDavFailureException(
                    cause?.let(::classifyWebDavFailure) ?: WebDavFailureKind.REMOTE_SERVICE,
                    cause,
                )
            }
            true
        } catch (error: CancellationException) {
            throw error
        } catch (error: WebDavFailureException) {
            clearAuthorizationState(WebDavConfigState.Failed(error.localizedMessage), error)
            throw error
        } catch (error: Throwable) {
            clearAuthorizationState(WebDavConfigState.Failed(error.localizedMessage), error)
            throw WebDavFailureException(classifyWebDavFailure(error), error)
        }
    }

    private fun isLoopbackWebDavUrl(url: String): Boolean {
        val host = runCatching { URL(url).host.lowercase() }.getOrNull() ?: return false
        return host == "localhost" || host == "127.0.0.1" || host == "::1" || host == "[::1]"
    }

    private fun clearAuthorizationState(state: WebDavConfigState, error: Throwable? = null) {
        appliedConfig = null
        authorization = null
        defaultBookWebDav = null
        lastConfigError = error
        _configState.value = state
    }

    internal fun classifyWebDavFailure(error: Throwable): WebDavFailureKind {
        if (error is WebDavFailureException) return error.kind
        val message = error.localizedMessage.orEmpty().lowercase()
        return when {
            error is MalformedURLException ||
                (error is IllegalArgumentException && (
                    "url" in message || "scheme" in message || "host" in message
                )) ||
                "expected url scheme" in message || "unexpected host" in message ||
                "invalid url" in message || "地址无效" in message ->
                WebDavFailureKind.INVALID_ADDRESS
            "401" in message || "认证" in message || "授权" in message ||
                "authentication" in message || "unauthorized" in message ->
                WebDavFailureKind.AUTHENTICATION
            error is IOException ||
                "unknownhost" in message || "timeout" in message || "timed out" in message ||
                "连接" in message || "network" in message || "failed to connect" in message ||
                "unable to resolve host" in message || "网络" in message ->
                WebDavFailureKind.NETWORK
            "400" in message || "403" in message || "404" in message ||
                "405" in message || "500" in message || "501" in message ||
                "502" in message || "503" in message || "504" in message ||
                "不支持" in message || "not implemented" in message ||
                "forbidden" in message || "目录初始化失败" in message ->
                WebDavFailureKind.REMOTE_SERVICE
            else -> WebDavFailureKind.UNKNOWN
        }
    }



    /**
     * webDav备份
     * @param fileName 备份文件名
     */
    @Throws(Exception::class)
    suspend fun backUpWebDav(fileName: String) {
        ensureReadyForBackup()
        if (!NetworkUtils.isAvailable()) {
            throw WebDavFailureException(WebDavFailureKind.NETWORK)
        }
        authorization?.let {
            val putUrl = "$rootWebDavUrl$fileName"
            WebDav(putUrl, it).upload(Backup.zipFilePath)
        } ?: throw WebDavFailureException(WebDavFailureKind.UNKNOWN)
    }

    /** 下载旧版 WebDAV 独立背景目录，转换为当前恢复流程使用的 background 目录。 */
    private suspend fun downloadLegacyBackgrounds(targetDir: File) {
        val auth = authorization ?: return
        if (!NetworkUtils.isAvailable()) return
        targetDir.mkdirs()
        val canonicalRoot = targetDir.canonicalFile
        getAllBgWebDavFiles().getOrNull()?.forEach { remote ->
            val name = remote.displayName
            if (name.isBlank() || '/' in name || '\\' in name || name == "." || name == "..") {
                AppLog.put("跳过非法旧版背景文件名：$name")
                return@forEach
            }
            val targetFile = File(canonicalRoot, name).canonicalFile
            if (!targetFile.path.startsWith(canonicalRoot.path + File.separator)) {
                AppLog.put("跳过越界旧版背景文件名：$name")
                return@forEach
            }
            webDavRunCatching {
                WebDav("$bgWebDavUrl$name", auth).downloadTo(
                    targetFile.absolutePath,
                    true,
                )
            }.onFailure { error ->
                AppLog.put("下载旧版背景失败：$name\n${error.localizedMessage}", error)
            }
        }
    }

    /**
     * 获取云端所有背景名称
     */
    private suspend fun getAllBgWebDavFiles(): Result<List<WebDavFile>> {
        return webDavRunCatching {
            if (!NetworkUtils.isAvailable())
                throw NoStackTraceException("网络未连接")
            authorization.let {
                it ?: throw NoStackTraceException("webDav未配置")
                WebDav(bgWebDavUrl, it).listFiles()
            }
        }
    }

    /**
     * 上传背景图片
     */
    suspend fun upBgs(files: Array<File>) {
        val authorization = authorization ?: return
        if (!NetworkUtils.isAvailable()) return
        val bgWebDavFiles = getAllBgWebDavFiles().getOrThrow()
            .map { it.displayName }
            .toSet()
        files.forEach {
            if (!bgWebDavFiles.contains(it.name) && it.exists()) {
                WebDav("$bgWebDavUrl${it.name}", authorization)
                    .upload(it)
            }
        }
    }

    /**
     * 下载背景图片
     */
    suspend fun downBgs() {
        val authorization = authorization ?: return
        if (!NetworkUtils.isAvailable()) return
        val bgWebDavFiles = getAllBgWebDavFiles().getOrThrow()
            .map { it.displayName }
            .toSet()
    }

    @Suppress("unused")
    suspend fun exportWebDav(byteArray: ByteArray, fileName: String) {
        if (!NetworkUtils.isAvailable()) return
        try {
            authorization?.let {
                // 如果导出的本地文件存在,开始上传
                val putUrl = exportsWebDavUrl + fileName
                WebDav(putUrl, it).upload(byteArray, "text/plain")
            }
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            AppLog.put("WebDav导出失败\n${e.localizedMessage}", e, true)
        }
    }

    suspend fun exportWebDav(uri: Uri, fileName: String) {
        if (!NetworkUtils.isAvailable()) return
        try {
            authorization?.let {
                // 如果导出的本地文件存在,开始上传
                val putUrl = exportsWebDavUrl + fileName
                WebDav(putUrl, it).upload(uri, "text/plain")
            }
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            AppLog.put("WebDav导出失败\n${e.localizedMessage}", e, true)
        }
    }

    suspend fun uploadBookProgress(
        book: Book,
        toast: Boolean = false,
        onSuccess: (() -> Unit)? = null
    ) {
        if (!backupGateway.currentSettings.syncBookProgress) return
        if (!NetworkUtils.isAvailable()) return
        ensureConfigured()
        val authorization = authorization ?: return
        try {
            val bookProgress = BookProgress(book)
            val json = GSON.toJson(bookProgress)
            val url = getProgressUrl(book.name, book.author)
            WebDav(url, authorization).upload(json.toByteArray(), "application/json")
            book.syncTime = System.currentTimeMillis()
            onSuccess?.invoke()
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            AppLog.put("上传进度失败\n${e.localizedMessage}", e, toast)
        }
    }

    suspend fun uploadBookProgress(
        bookProgress: BookProgress,
        onSuccess: (() -> Unit)? = null
    ): Boolean {
        try {
            if (!backupGateway.currentSettings.syncBookProgress) return false
            if (!NetworkUtils.isAvailable()) return false
            ensureConfigured()
            val authorization = authorization ?: return false
            val json = GSON.toJson(bookProgress)
            val url = getProgressUrl(bookProgress.name, bookProgress.author)
            WebDav(url, authorization).upload(json.toByteArray(), "application/json")
            onSuccess?.invoke()
            return true
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            AppLog.put("上传进度失败\n${e.localizedMessage}", e)
            return false
        }
    }

    private fun getProgressUrl(name: String, author: String): String {
        return bookProgressUrl + getProgressFileName(name, author)
    }

    private fun getProgressFileName(name: String, author: String): String {
        return UrlUtil.replaceReservedChar("${name}_${author}".normalizeFileName()) + ".json"
    }

    /**
     * 获取书籍进度
     */
    suspend fun getBookProgress(book: Book): BookProgress? {
        return getBookProgress(book.name, book.author)
    }

    /**
     * 获取书籍进度
     */
    suspend fun getBookProgress(name: String, author: String): BookProgress? {
        val url = getProgressUrl(name, author)
        return webDavRunCatching {
            ensureConfigured()
            val auth = authorization ?: return@webDavRunCatching null
            WebDav(url, auth).download().let { byteArray ->
                val json = String(byteArray)
                if (json.isJson()) {
                    GSON.fromJsonObject<BookProgress>(json).getOrNull()
                } else {
                    null
                }
            }
        }.onFailure {
            currentCoroutineContext().ensureActive()
            AppLog.put("获取书籍进度失败\n${it.localizedMessage}", it)
        }.getOrNull()
    }

    suspend fun downloadAllBookProgress() {
        val authorization = authorization ?: return
        if (!NetworkUtils.isAvailable()) return
        val bookProgressFiles = WebDav(bookProgressUrl, authorization).listFiles()
        val map = hashMapOf<String, WebDavFile>()
        bookProgressFiles.forEach {
            map[it.displayName] = it
        }
        appDb.bookDao.all.forEach { book ->
            val progressFileName = getProgressFileName(book.name, book.author)
            val webDavFile = map[progressFileName]
            webDavFile ?: return@forEach
            if (webDavFile.lastModify <= book.syncTime) {
                //本地同步时间大于上传时间不用同步
                return@forEach
            }
            getBookProgress(book)?.let { bookProgress ->
                if (bookProgress.durChapterIndex > book.durChapterIndex
                    || (bookProgress.durChapterIndex == book.durChapterIndex
                            && bookProgress.durChapterPos > book.durChapterPos)
                ) {
                    book.durChapterIndex = bookProgress.durChapterIndex
                    book.durChapterPos = bookProgress.durChapterPos
                    book.durChapterTitle = bookProgress.durChapterTitle
                    book.durChapterTime = bookProgress.durChapterTime
                    book.syncTime = System.currentTimeMillis()
                    appDb.bookDao.update(book)
                }
            }
        }
    }

}
