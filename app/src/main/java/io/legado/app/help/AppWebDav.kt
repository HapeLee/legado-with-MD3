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
import io.legado.app.lib.webdav.ObjectNotFoundException
import io.legado.app.lib.webdav.WebDav
import io.legado.app.lib.webdav.WebDavException
import io.legado.app.lib.webdav.WebDavFile
import io.legado.app.lib.webdav.WebDavHttpException
import io.legado.app.model.remote.RemoteBookWebDav
import io.legado.app.utils.AlphanumComparator
import io.legado.app.utils.FileUtils
import io.legado.app.utils.GSON
import io.legado.app.utils.NetworkUtils
import io.legado.app.utils.UrlUtil
import io.legado.app.utils.fromJsonObject
import io.legado.app.utils.isJson
import io.legado.app.utils.normalizeFileName
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.koin.core.context.GlobalContext
import splitties.init.appCtx
import java.io.File
import java.net.InetAddress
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
    /** 执行 WebDAV 网络操作并保留协程取消语义：取消不会被当成失败吞掉。 */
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

    private val backupGateway: BackupSettingsGateway
        get() = GlobalContext.get().get()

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
        get() = with(backupGateway.currentSettings) {
            buildRootWebDavUrl(webDavUrl, webDavDir)
        }

    private fun buildRootWebDavUrl(rawUrl: String, rawDir: String): String {
        val trimmedUrl = rawUrl.trim()
        var url = if (trimmedUrl.isEmpty()) defaultWebDavUrl else trimmedUrl
        if (!url.endsWith("/")) url = "${url}/"
        val trimmedDir = rawDir.trim { it.isWhitespace() || it == '/' }
        if (trimmedDir.isNotEmpty()) {
            url = "${url}${trimmedDir}/"
        }
        return url
    }

    suspend fun upConfig(force: Boolean = false) {
        configMutex.withLock {
            val settings = backupGateway.currentSettings
            val config = AppliedWebDavConfig(
                url = settings.webDavUrl.trim(),
                account = settings.webDavAccount.trim(),
                password = settings.webDavPassword,
                dir = settings.webDavDir.trim { it.isWhitespace() || it == '/' },
            )
            // 失败后 appliedConfig 可能仍保留上一次成功配置；即使配置改回原值，
            // 也必须重新初始化，不能因配置对象相同而直接返回空授权。
            if (!force && appliedConfig == config && authorization != null) return

            if (config.account.isEmpty() || config.password.isEmpty()) {
                clearAuthorizationStateLocked(
                    state = WebDavConfigState.Unconfigured,
                    applied = config,
                )
                return
            }

            val previousState = _configState.value
            val configRootUrl = buildRootWebDavUrl(config.url, config.dir)
            val configProgressUrl = "${configRootUrl}bookProgress/"
            val configExportsUrl = "${configRootUrl}books/"
            val configBgUrl = "${configRootUrl}background/"
            _configState.value = WebDavConfigState.Preparing
            try {
                webDavRunCatching {
                    if (config.url.isNotEmpty() && !isValidHttpUrl(config.url)) {
                        throw WebDavFailureException(WebDavFailureKind.INVALID_ADDRESS)
                    }
                    // 断网时不再等待超时，直接按网络失败处理；回环地址（自建本机服务）不受影响。
                    if (!isLoopbackWebDavUrl(configRootUrl) && !NetworkUtils.isAvailable()) {
                        throw WebDavFailureException(WebDavFailureKind.NETWORK)
                    }
                    val mAuthorization = Authorization(config.account, config.password)
                    WebDav(configRootUrl, mAuthorization).checkOrThrow()
                    WebDav(configRootUrl, mAuthorization).makeAsDirOrThrow()
                    WebDav(configProgressUrl, mAuthorization).makeAsDirOrThrow()
                    WebDav(configExportsUrl, mAuthorization).makeAsDirOrThrow()
                    WebDav(configBgUrl, mAuthorization).makeAsDirOrThrow()
                    val rootBooksUrl = "${configRootUrl}books/"
                    defaultBookWebDav = RemoteBookWebDav(rootBooksUrl, mAuthorization)
                    authorization = mAuthorization
                    lastConfigError = null
                    _configState.value = WebDavConfigState.Ready
                }.onFailure { e ->
                    // 不再静默：此前异常被吞掉，UI 上表现为进度同步入口无声消失。
                    val failure = classifyWebDavFailure(e)
                    authorization = null
                    defaultBookWebDav = null
                    lastConfigError = failure
                    _configState.value = WebDavConfigState.Failed(failure.message)
                    AppLog.put("webDav初始化失败\n${e.localizedMessage}", e)
                }
            } catch (e: CancellationException) {
                if (_configState.value == WebDavConfigState.Preparing) {
                    _configState.value = previousState
                }
                throw e
            }
            // appliedConfig 只在成功时推进，失败留白以便下次设置变化或显式调用时重试。
            appliedConfig = if (_configState.value == WebDavConfigState.Ready) config else null
        }
    }

    private fun isValidHttpUrl(url: String): Boolean {
        val parsedUrl = runCatching { URL(url) }.getOrNull() ?: return false
        val isHttp = parsedUrl.protocol.equals("http", ignoreCase = true) ||
            parsedUrl.protocol.equals("https", ignoreCase = true)
        return isHttp && parsedUrl.host.isNotBlank()
    }

    private val ipv4LiteralRegex = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""")

    private fun isLoopbackWebDavUrl(url: String): Boolean {
        val rawHost = runCatching { URL(url).host }.getOrNull().orEmpty().trim()
        if (rawHost.equals("localhost", ignoreCase = true)) return true
        val ipv4Match = ipv4LiteralRegex.matchEntire(rawHost)
        if (ipv4Match != null) {
            val octets = ipv4Match.groupValues.drop(1).mapNotNull { it.toIntOrNull() }
            return octets.size == 4 && octets.all { it in 0..255 } && octets[0] == 127
        }
        val unbracketed = if (rawHost.startsWith("[") && rawHost.endsWith("]")) {
            rawHost.substring(1, rawHost.length - 1)
        } else {
            rawHost
        }
        if (':' !in unbracketed) return false
        return runCatching { InetAddress.getByName(unbracketed).isLoopbackAddress }
            .getOrDefault(false)
    }

    private suspend fun clearAuthorizationState(
        state: WebDavConfigState,
        error: Throwable? = null,
    ) {
        configMutex.withLock {
            clearAuthorizationStateLocked(state = state, error = error)
        }
    }

    private fun clearAuthorizationStateLocked(
        state: WebDavConfigState,
        error: Throwable? = null,
        applied: AppliedWebDavConfig? = null,
    ) {
        appliedConfig = applied
        authorization = null
        defaultBookWebDav = null
        lastConfigError = error
        _configState.value = state
    }

    internal suspend fun resetStateForTest() {
        clearAuthorizationState(WebDavConfigState.Idle)
    }

    /**
     * 进度同步等入口在打开菜单或真正读写前调用：配置齐备但未初始化或配置已变更时补一次。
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

    /**
     * 需要真正读写云端时使用：先做配置与连通性预检，仍不可用则抛出带 [WebDavFailureKind] 的失败，
     * 而不是像以前那样按「没有授权」静默跳过、让调用方误以为成功或无数据。
     */
    @Throws(WebDavFailureException::class)
    private suspend fun requireAuthorization(): Authorization {
        val settings = backupGateway.currentSettings
        val account = settings.webDavAccount.trim()
        val password = settings.webDavPassword
        if (account.isEmpty() || password.isEmpty()) {
            clearAuthorizationState(WebDavConfigState.Unconfigured)
            throw WebDavFailureException(missingConfigKind(account, password))
        }
        val configuredUrl = settings.webDavUrl.trim()
        if (configuredUrl.isNotEmpty() && !isValidHttpUrl(configuredUrl)) {
            val error = WebDavFailureException(WebDavFailureKind.INVALID_ADDRESS)
            clearAuthorizationState(WebDavConfigState.Failed(error.message), error)
            throw error
        }
        if (!isLoopbackWebDavUrl(rootWebDavUrl) && !NetworkUtils.isAvailable()) {
            val error = WebDavFailureException(WebDavFailureKind.NETWORK)
            clearAuthorizationState(WebDavConfigState.Failed(error.message), error)
            throw error
        }
        ensureConfigured()
        configMutex.withLock {
            authorization?.let { return it }
            throw lastConfigError?.let(::classifyWebDavFailure)
                ?: WebDavFailureException(WebDavFailureKind.UNKNOWN)
        }
    }

    private fun missingConfigKind(account: String, password: String): WebDavFailureKind {
        val accountEmpty = account.isEmpty()
        val passwordEmpty = password.isEmpty()
        return when {
            accountEmpty && passwordEmpty -> WebDavFailureKind.CREDENTIALS_EMPTY
            accountEmpty -> WebDavFailureKind.ACCOUNT_EMPTY
            passwordEmpty -> WebDavFailureKind.PASSWORD_EMPTY
            else -> WebDavFailureKind.UNKNOWN
        }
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
        val auth = requireAuthorization()
        val names = arrayListOf<String>()
        var files = WebDav(rootWebDavUrl, auth).listFiles()
        files = files.sortedWith { o1, o2 ->
            AlphanumComparator.compare(o1.displayName, o2.displayName)
        }.reversed()
        files.forEach { webDav ->
            val name = webDav.displayName
            if (name.startsWith("backup")) {
                names.add(name)
            }
        }
        return names
    }

    @Throws(Exception::class)
    suspend fun restoreWebDav(name: String): RestoreOperationResult {
        return restoreWebDav(name, RestoreMode.USE_BACKUP, emptySet())
    }

    @Throws(Exception::class)
    suspend fun restoreWebDav(
        name: String,
        mode: RestoreMode,
        selectedCategories: Set<String> = emptySet(),
        categoryModes: Map<String, RestoreMode> = emptyMap(),
        operationId: String? = null,
    ): RestoreOperationResult {
        val auth = requireAuthorization()
        val resolvedOperationId = operationId ?: UUID.randomUUID().toString()
        val webDav = WebDav(rootWebDavUrl + name, auth)
        val restoreDir = File(appCtx.cacheDir, "webdav-restore-$resolvedOperationId")
        val zipFile = File(restoreDir, "restore.zip")
        val extractDir = File(restoreDir, "extracted")
        var completeEmitted = false
        var cancelled = false
        BackupRestoreProgressBus.emit(
            BackupRestoreProgress(
                operationId = resolvedOperationId,
                stage = BackupRestoreStage.PREPARE,
            )
        )
        try {
            val scopeContext = currentCoroutineContext()
            restoreDir.mkdirs()
            // 慢速网络下载与 ZIP 解压在独立目录完成，不再在网络 I/O 期间长期占用全局 BackupRestoreLock。
            webDav.downloadTo(zipFile.absolutePath, true)
            scopeContext.ensureActive()
            zipFile.inputStream().use { input ->
                BackupZipExtractor.extract(input, extractDir) {
                    scopeContext.ensureActive()
                }
            }
            BackupRestoreProgressBus.emit(
                BackupRestoreProgress(
                    operationId = resolvedOperationId,
                    stage = BackupRestoreStage.READ_BACKUP,
                )
            )
            val normalizedRoot = Restore.normalizeBackupRoot(extractDir)
            if (!File(normalizedRoot, "manifest.json").isFile) {
                downloadLegacyBackgrounds(File(normalizedRoot, Backup.backgroundDirName))
            }
            return BackupRestoreLock.withLock {
                val result = Restore.restoreUnzipped(
                    normalizedRoot.absolutePath,
                    mode,
                    selectedCategories,
                    categoryModes,
                    operationId = resolvedOperationId,
                )
                completeEmitted = true
                if (result.success) {
                    LocalConfig.lastBackup = System.currentTimeMillis()
                }
                result
            }
        } catch (e: CancellationException) {
            cancelled = true
            throw e
        } finally {
            if (!completeEmitted && !cancelled) {
                BackupRestoreProgressBus.emit(
                    BackupRestoreProgress(
                        operationId = resolvedOperationId,
                        stage = BackupRestoreStage.COMPLETE,
                    )
                )
            }
            FileUtils.delete(restoreDir)
        }
    }

    suspend fun previewWebDav(
        name: String,
        operationId: String? = null,
    ): io.legado.app.domain.model.RestorePreview {
        val auth = requireAuthorization()
        val resolvedOperationId = operationId ?: UUID.randomUUID().toString()
        val previewDir = File(appCtx.cacheDir, "webdav-preview-$resolvedOperationId")
        val zipFile = File(previewDir, "preview.zip")
        val extractDir = File(previewDir, "extracted")
        try {
            val scopeContext = currentCoroutineContext()
            BackupRestoreProgressBus.emit(
                BackupRestoreProgress(
                    operationId = resolvedOperationId,
                    stage = BackupRestoreStage.PREPARE,
                    current = 1,
                    total = 3,
                )
            )
            previewDir.mkdirs()
            WebDav(rootWebDavUrl + name, auth).downloadTo(zipFile.absolutePath, true)
            scopeContext.ensureActive()
            BackupRestoreProgressBus.emit(
                BackupRestoreProgress(
                    operationId = resolvedOperationId,
                    stage = BackupRestoreStage.READ_BACKUP,
                    current = 2,
                    total = 3,
                )
            )
            zipFile.inputStream().use { input ->
                BackupZipExtractor.extract(input, extractDir) {
                    scopeContext.ensureActive()
                }
            }
            val normalizedRoot = Restore.normalizeBackupRoot(extractDir)
            if (!File(normalizedRoot, "manifest.json").isFile) {
                downloadLegacyBackgrounds(File(normalizedRoot, Backup.backgroundDirName))
            }
            return Restore.previewUnzipped(normalizedRoot.absolutePath)
        } finally {
            FileUtils.delete(previewDir)
        }
    }

    suspend fun hasBackUp(backUpName: String): Boolean {
        // 冷启动后台自动备份先走这里：未初始化时补一次，否则恒返回 false，当日同名备份的跳过判断失效。
        ensureConfigured()
        authorization?.let {
            val url = "$rootWebDavUrl${backUpName}"
            return WebDav(url, it).exists()
        }
        return false
    }

    suspend fun lastBackUp(): Result<WebDavFile?> {
        // 从未配置账号的用户仍按「暂无备份」处理；已配置但断网/认证失败/服务异常则以失败返回，
        // 不再被当成「没有备份」，也不会被客户端缓存的旧列表掩盖。
        if (!isConfigured) {
            clearAuthorizationState(WebDavConfigState.Unconfigured)
            return Result.success(null)
        }
        return webDavRunCatching {
            val auth = requireAuthorization()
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
        }.fold(
            onSuccess = { Result.success(it) },
            onFailure = { Result.failure(classifyWebDavFailure(it)) },
        )
    }

    @Throws(WebDavFailureException::class)
    suspend fun testWebDav(): Boolean {
        val settings = backupGateway.currentSettings
        val account = settings.webDavAccount.trim()
        val password = settings.webDavPassword
        val configuredUrl = settings.webDavUrl.trim()
        if (account.isEmpty() || password.isEmpty()) {
            clearAuthorizationState(WebDavConfigState.Unconfigured)
            throw WebDavFailureException(missingConfigKind(account, password))
        }
        if (configuredUrl.isNotEmpty() && !isValidHttpUrl(configuredUrl)) {
            val error = WebDavFailureException(WebDavFailureKind.INVALID_ADDRESS)
            clearAuthorizationState(WebDavConfigState.Failed(error.message), error)
            throw error
        }
        val testRootUrl = buildRootWebDavUrl(configuredUrl, settings.webDavDir)
        if (!isLoopbackWebDavUrl(testRootUrl) && !NetworkUtils.isAvailable()) {
            val error = WebDavFailureException(WebDavFailureKind.NETWORK)
            clearAuthorizationState(WebDavConfigState.Failed(error.message), error)
            throw error
        }

        return try {
            // 直接按 force = true 走单次完整初始化，避免冷启动执行两轮 PROPFIND 与互斥外 TOCTOU。
            upConfig(force = true)
            val failure = configMutex.withLock {
                if (authorization != null) return@withLock null
                if (_configState.value == WebDavConfigState.Unconfigured) {
                    val latest = backupGateway.currentSettings
                    return@withLock WebDavFailureException(
                        missingConfigKind(latest.webDavAccount.trim(), latest.webDavPassword)
                    )
                }
                lastConfigError?.let(::classifyWebDavFailure)
                    ?: WebDavFailureException(WebDavFailureKind.REMOTE_SERVICE)
            }
            if (failure != null) throw failure
            true
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            val failure = classifyWebDavFailure(error)
            if (failure.kind != WebDavFailureKind.CREDENTIALS_EMPTY &&
                failure.kind != WebDavFailureKind.ACCOUNT_EMPTY &&
                failure.kind != WebDavFailureKind.PASSWORD_EMPTY
            ) {
                configMutex.withLock {
                    if (_configState.value != WebDavConfigState.Unconfigured && authorization == null) {
                        clearAuthorizationStateLocked(WebDavConfigState.Failed(failure.message), failure)
                    }
                }
            }
            AppLog.put("WebDAV 测试失败\n${error.localizedMessage}", error)
            throw failure
        }
    }

    /**
     * webDav备份
     * @param fileName 备份文件名
     */
    @Throws(Exception::class)
    suspend fun backUpWebDav(fileName: String) {
        val auth = requireAuthorization()
        val putUrl = "$rootWebDavUrl$fileName"
        WebDav(putUrl, auth).upload(Backup.zipFilePath)
    }

    /** 下载旧版 WebDAV 独立背景目录，转换为当前恢复流程使用的 background 目录。 */
    private suspend fun downloadLegacyBackgrounds(targetDir: File) {
        val auth = authorization ?: return
        if (!isLoopbackWebDavUrl(rootWebDavUrl) && !NetworkUtils.isAvailable()) return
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
            if (!isLoopbackWebDavUrl(rootWebDavUrl) && !NetworkUtils.isAvailable()) {
                throw NoStackTraceException("网络未连接")
            }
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
        if (!backupGateway.currentSettings.syncBookProgress) {
            if (toast) {
                appCtx.toastOnUi(R.string.sync_book_progress_disabled)
            }
            return
        }
        if (!isLoopbackWebDavUrl(rootWebDavUrl) && !NetworkUtils.isAvailable()) {
            if (toast) {
                appCtx.toastOnUi(R.string.webdav_failure_network)
            }
            return
        }
        ensureConfigured()
        val authorization = authorization
        if (authorization == null) {
            if (toast) {
                val failure = if (!isConfigured) {
                    val current = backupGateway.currentSettings
                    WebDavFailureException(
                        missingConfigKind(current.webDavAccount.trim(), current.webDavPassword)
                    )
                } else {
                    lastConfigError?.let(::classifyWebDavFailure)
                        ?: WebDavFailureException(WebDavFailureKind.UNKNOWN)
                }
                appCtx.toastOnUi(failure.kind.messageRes())
            }
            return
        }
        try {
            val bookProgress = BookProgress(book)
            val json = GSON.toJson(bookProgress)
            val url = getProgressUrl(book.name, book.author)
            WebDav(url, authorization).upload(json.toByteArray(), "application/json")
            book.syncTime = System.currentTimeMillis()
            onSuccess?.invoke()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.put("上传进度失败\n${e.localizedMessage}", e, toast)
        }
    }

    suspend fun uploadBookProgress(
        bookProgress: BookProgress,
        onSuccess: (() -> Unit)? = null
    ): Boolean {
        try {
            if (!backupGateway.currentSettings.syncBookProgress) return false
            if (!isLoopbackWebDavUrl(rootWebDavUrl) && !NetworkUtils.isAvailable()) return false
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
     * 获取书籍进度（静默调用方兼容接口；未配置或失败时返回 null）。
     */
    suspend fun getBookProgress(book: Book): BookProgress? {
        return getBookProgress(book.name, book.author)
    }

    /**
     * 获取书籍进度（静默调用方兼容接口；未配置或失败时返回 null）。
     */
    suspend fun getBookProgress(name: String, author: String): BookProgress? {
        if (!isConfigured) return null
        return getBookProgressResult(name, author).getOrNull()
    }

    /**
     * 拉取云端书籍进度，显式区分「云端尚无此书进度（HTTP 404 → Result.success(null)）」与
     * 「未配置 / 断网 / 401/403 认证失败 / 5xx 服务端错误 / 损坏 JSON（Result.failure）」。
     */
    suspend fun getBookProgressResult(name: String, author: String): Result<BookProgress?> {
        return webDavRunCatching {
            val auth = requireAuthorization()
            val url = getProgressUrl(name, author)
            val byteArray = try {
                WebDav(url, auth).download()
            } catch (e: CancellationException) {
                throw e
            } catch (_: ObjectNotFoundException) {
                return@webDavRunCatching null
            } catch (e: WebDavHttpException) {
                if (e.code == 404) return@webDavRunCatching null
                throw e
            }
            val json = String(byteArray)
            if (!json.isJson()) {
                throw WebDavException("云端阅读进度格式无效")
            }
            GSON.fromJsonObject<BookProgress>(json).getOrThrow()
        }.fold(
            onSuccess = { Result.success(it) },
            onFailure = { error ->
                val failure = classifyWebDavFailure(error)
                AppLog.put("获取书籍进度失败\n${error.localizedMessage}", error)
                Result.failure(failure)
            },
        )
    }

    suspend fun downloadAllBookProgress() {
        val authorization = authorization ?: return
        if (!isLoopbackWebDavUrl(rootWebDavUrl) && !NetworkUtils.isAvailable()) return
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
