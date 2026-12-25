package io.legado.app.help

import android.net.Uri
import io.legado.app.R
import io.legado.app.constant.AppLog
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookProgress
import io.legado.app.domain.gateway.BackupSettingsGateway
import io.legado.app.domain.model.BackupRestoreProgress
import io.legado.app.domain.model.BackupRestoreStage
import io.legado.app.domain.model.RestoreMode
import io.legado.app.domain.model.RestoreOperationResult
import io.legado.app.domain.model.WebDavFailureException
import io.legado.app.domain.model.WebDavFailureKind
import io.legado.app.help.config.LocalConfig
import io.legado.app.help.storage.Backup
import io.legado.app.help.storage.BackupRestoreLock
import io.legado.app.help.storage.BackupRestoreProgressBus
import io.legado.app.help.storage.BackupZipExtractor
import io.legado.app.help.storage.Restore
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
    /** 尚未初始化，或初始化已被取消。 */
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

internal data class WebDavBackupEntry(
    val name: String,
    val lastModify: Long,
)

/**
 * 云备份列表展示范围：配置子文件夹内所有可见文件都可列出并恢复，不再要求文件名带
 * “backup” 前缀或 .zip 后缀，也不按当前设备名后缀过滤；跳过子目录和系统隐藏文件。
 * 这样同一文件夹里其他设备、旧版本或手动改名保存的备份记录也能全部看到。
 */
internal fun isWebDavRestorableBackupName(name: String, isDir: Boolean = false): Boolean {
    if (isDir) return false
    val trimmed = name.trim()
    return trimmed.isNotEmpty() && !trimmed.startsWith(".")
}

/** 自动检查只认应用自己生成的备份压缩包，不能用它去碰说明文件或任意上传物。 */
internal fun isWebDavBackupArchiveName(name: String, isDir: Boolean = false): Boolean {
    if (isDir) return false
    val trimmed = name.trim()
    return trimmed.startsWith("backup", ignoreCase = true) &&
        trimmed.endsWith(".zip", ignoreCase = true)
}

/**
 * 自动备份文件名中的设备归属后缀（`backup2026-12-23-设备A.zip` → `-设备A`，
 * 无设备名后缀的 `backup2026-12-23.zip` → 空串）；不是标准备份命名时返回 null。
 * 自动清理只处理与本次上传同归属的备份，避免删掉同目录里其他设备的记录。
 */
internal fun webDavBackupDeviceScope(name: String): String? {
    val trimmed = name.trim()
    if (!isWebDavBackupArchiveName(trimmed)) return null
    val stem = trimmed.dropLast(4)
    if (!stem.startsWith("backup", ignoreCase = true)) return null
    val rest = stem.substring(6)
    // 标准命名：backup + yyyy-MM-dd + 可选 -设备名；「backup.zip」不参与自动清理。
    if (rest.length < 10 || rest[4] != '-' || rest[7] != '-') return null
    return rest.substring(10)
}

/**
 * 计算上传成功后需要清理的旧备份文件名。
 * 始终保留 [keepName]，再按修改时间从新到旧保留到 [limit] 个；[limit] <= 0 表示不清理。
 */
internal fun selectWebDavBackupDeleteNames(
    backups: List<WebDavBackupEntry>,
    keepName: String,
    limit: Int,
): List<String> {
    if (limit <= 0) return emptyList()
    val sorted = backups.sortedWith { a, b ->
        val byTime = b.lastModify.compareTo(a.lastModify)
        if (byTime != 0) byTime
        else AlphanumComparator.compare(b.name, a.name)
    }
    val keepNames = linkedSetOf(keepName)
    for (entry in sorted) {
        if (keepNames.size >= limit) break
        keepNames.add(entry.name)
    }
    return sorted.map { it.name }.filter { it !in keepNames }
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

    private val configMutex = Mutex()

    // 授权、目录和默认书库一起发布，读写过程中即使修改设置也不会串用不同账号。
    private class Session(val config: AppliedWebDavConfig, val books: RemoteBookWebDav)

    @Volatile
    private var session: Session? = null
    private val appliedConfig get() = session?.config

    @Volatile
    private var lastConfigError: Throwable? = null

    /**
     * 云端配置（本地账号密码）的就绪状态，供 UI 观测。
     */
    private val _configState = MutableStateFlow<WebDavConfigState>(WebDavConfigState.Idle)
    val configState: StateFlow<WebDavConfigState> = _configState.asStateFlow()

    val authorization: Authorization? get() = appliedConfig?.authorization
    val defaultBookWebDav: RemoteBookWebDav? get() = session?.books

    /**
     * 是否已配置 WebDAV 账号（纯本地判断，不触发网络）。
     */
    val isConfigured: Boolean get() = currentConfig().isConfigured

    /** 本次进程内初始化是否已成功（能真正读写云端）。 */
    val isOk get() = authorization != null

    val isJianGuoYun get() = (appliedConfig ?: currentConfig()).rootUrl.startsWith(defaultWebDavUrl, true)

    private fun currentConfig(): AppliedWebDavConfig = with(backupGateway.currentSettings) {
        AppliedWebDavConfig(webDavUrl, webDavAccount, webDavPassword, webDavDir)
    }

    suspend fun upConfig(force: Boolean = false) {
        applyConfig(force = force)
    }

    private suspend fun applyConfig(force: Boolean = false): AppliedWebDavConfig? = configMutex.withLock {
        val config = currentConfig()
        if (!force) {
            appliedConfig?.let { if (it == config) return@withLock it }
        }

        session = null
        if (!config.isConfigured) {
            lastConfigError = null
            _configState.value = WebDavConfigState.Unconfigured
            return@withLock null
        }

        _configState.value = WebDavConfigState.Preparing
        try {
            if (!config.hasValidUrl()) {
                throw WebDavFailureException(WebDavFailureKind.INVALID_ADDRESS)
            }
            // 断网时不再等待超时，直接按网络失败处理；回环地址（自建本机服务）不受影响。
            if (!isLoopbackWebDavUrl(config.rootUrl) && !NetworkUtils.isAvailable()) {
                throw WebDavFailureException(WebDavFailureKind.NETWORK)
            }
            config.root().ensureDirectory()
            config.progress().ensureDirectory()
            val books = config.books()
            books.ensureDirectory()
            config.background().ensureDirectory()
            val remoteBooks = RemoteBookWebDav(books.path, books.authorization)
            currentCoroutineContext().ensureActive()
            // 初始化耗时较长，期间已改过配置时，交给设置监听重新初始化。
            if (config != currentConfig()) {
                lastConfigError = WebDavFailureException(WebDavFailureKind.CONFIG_CHANGED)
                _configState.value = WebDavConfigState.Idle
                return@withLock null
            }
            session = Session(config, remoteBooks)
            lastConfigError = null
            _configState.value = WebDavConfigState.Ready
            config
        } catch (e: CancellationException) {
            if (_configState.value == WebDavConfigState.Preparing) {
                _configState.value = WebDavConfigState.Idle
            }
            throw e
        } catch (e: Exception) {
            val failure = classifyWebDavFailure(e)
            lastConfigError = failure
            _configState.value = WebDavConfigState.Failed(failure.message)
            currentCoroutineContext().ensureActive()
            AppLog.put("webDav初始化失败\n${e.localizedMessage}", e)
            null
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
    ) {
        session = null
        lastConfigError = error
        _configState.value = state
    }

    internal suspend fun resetStateForTest() {
        clearAuthorizationState(WebDavConfigState.Idle)
    }

    /**
     * 进度同步等入口在打开菜单或真正读写前调用：配置齐备但未初始化或配置已变更时补一次。
     */
    suspend fun ensureConfigured() {
        if (!isConfigured) {
            clearAuthorizationState(WebDavConfigState.Unconfigured)
            return
        }
        upConfig()
    }

    /**
     * 需要真正读写云端时使用：先做配置与连通性预检，仍不可用则抛出带 [WebDavFailureKind] 的失败。
     */
    @Throws(WebDavFailureException::class)
    private suspend fun requireConfig(): AppliedWebDavConfig {
        val config = currentConfig()
        if (!config.isConfigured) {
            clearAuthorizationState(WebDavConfigState.Unconfigured)
            throw WebDavFailureException(config.missingConfigKind())
        }
        if (!config.hasValidUrl()) {
            val error = WebDavFailureException(WebDavFailureKind.INVALID_ADDRESS)
            clearAuthorizationState(WebDavConfigState.Failed(error.message), error)
            throw error
        }
        if (!isLoopbackWebDavUrl(config.rootUrl) && !NetworkUtils.isAvailable()) {
            val error = WebDavFailureException(WebDavFailureKind.NETWORK)
            clearAuthorizationState(WebDavConfigState.Failed(error.message), error)
            throw error
        }
        applyConfig()?.let { return it }
        configMutex.withLock {
            val latest = currentConfig()
            if (!latest.isConfigured) {
                throw WebDavFailureException(latest.missingConfigKind())
            }
            throw lastConfigError?.let(::classifyWebDavFailure)
                ?: if (latest != config) {
                    WebDavFailureException(WebDavFailureKind.CONFIG_CHANGED)
                } else {
                    WebDavFailureException(WebDavFailureKind.UNKNOWN)
                }
        }
    }

    internal data class AppliedWebDavConfig(
        private val url: String,
        private val account: String,
        private val password: String,
        private val dir: String,
    ) {
        val isConfigured = account.isNotBlank() && password.isNotEmpty()
        private val validUrl: Boolean = url.trim().let { it.isEmpty() || isValidHttpUrl(it) }
        val rootUrl: String
        val authorization by lazy { Authorization(account, password) }

        init {
            val base = url.trim().ifEmpty { defaultWebDavUrl }.trimEnd('/') + "/"
            val folder = dir.trim { it.isWhitespace() || it == '/' }
            rootUrl = if (folder.isEmpty()) base else "$base$folder/"
        }

        fun hasValidUrl(): Boolean = validUrl

        fun missingConfigKind(): WebDavFailureKind {
            val accountEmpty = account.isBlank()
            val passwordEmpty = password.isEmpty()
            return when {
                accountEmpty && passwordEmpty -> WebDavFailureKind.CREDENTIALS_EMPTY
                accountEmpty -> WebDavFailureKind.ACCOUNT_EMPTY
                passwordEmpty -> WebDavFailureKind.PASSWORD_EMPTY
                else -> WebDavFailureKind.UNKNOWN
            }
        }

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is AppliedWebDavConfig) return false
            return validUrl == other.validUrl &&
                rootUrl == other.rootUrl &&
                account == other.account &&
                password == other.password
        }

        override fun hashCode(): Int {
            var result = validUrl.hashCode()
            result = 31 * result + rootUrl.hashCode()
            result = 31 * result + account.hashCode()
            result = 31 * result + password.hashCode()
            return result
        }

        override fun toString() = "AppliedWebDavConfig(isConfigured=$isConfigured)"

        fun root(name: String = "") = WebDav(rootUrl + name, authorization)
        fun books(name: String = "") = root("books/$name")
        fun progress(name: String = "") = root("bookProgress/$name")
        fun background(name: String = "") = root("background/$name")
    }

    @Throws(Exception::class)
    suspend fun getBackupNames(): ArrayList<String> {
        val config = requireConfig()
        val names = arrayListOf<String>()
        var files = config.root().listFiles()
        files = files.sortedWith { o1, o2 ->
            AlphanumComparator.compare(o1.displayName, o2.displayName)
        }.reversed()
        files.forEach { webDav ->
            val name = webDav.displayName
            if (isWebDavRestorableBackupName(name, webDav.isDir)) {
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
        val config = requireConfig()
        val resolvedOperationId = operationId ?: UUID.randomUUID().toString()
        val webDav = config.root(name)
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
                downloadLegacyBackgrounds(config, File(normalizedRoot, Backup.backgroundDirName))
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
        val config = requireConfig()
        val resolvedOperationId = operationId ?: UUID.randomUUID().toString()
        val previewDir = File(appCtx.cacheDir, "webdav-preview-$resolvedOperationId")
        val zipFile = File(previewDir, "preview.zip")
        val extractDir = File(previewDir, "extracted")
        var completeEmitted = false
        var cancelled = false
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
            config.root(name).downloadTo(zipFile.absolutePath, true)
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
                downloadLegacyBackgrounds(config, File(normalizedRoot, Backup.backgroundDirName))
            }
            return Restore.previewUnzipped(normalizedRoot.absolutePath).also {
                completeEmitted = true
                BackupRestoreProgressBus.emit(
                    BackupRestoreProgress(
                        operationId = resolvedOperationId,
                        stage = BackupRestoreStage.COMPLETE,
                        current = 3,
                        total = 3,
                    )
                )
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
                        current = 3,
                        total = 3,
                        failures = 1,
                    )
                )
            }
            FileUtils.delete(previewDir)
        }
    }

    suspend fun hasBackUp(backUpName: String): Boolean {
        val config = applyConfig() ?: return false
        // 查询途中切换了账号时，旧目录中有同名备份也不能跳过新账号的备份。
        return config.root(backUpName).exists() && config == currentConfig()
    }

    suspend fun lastBackUp(): Result<WebDavFile?> {
        if (!isConfigured) {
            clearAuthorizationState(WebDavConfigState.Unconfigured)
            return Result.success(null)
        }
        return webDavRunCatching {
            val config = requireConfig()
            var lastBackupFile: WebDavFile? = null
            config.root().listFiles().reversed().forEach { webDavFile ->
                // 自动恢复只认真正的备份压缩包；列表页可以展示全部可见文件，
                // 但不能因为目录里多了一个更新的说明文件就误把它当成待恢复备份。
                if (isWebDavBackupArchiveName(webDavFile.displayName, webDavFile.isDir)) {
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
        // 手动测试不能复用上一次的就绪状态，也不能用切换后的账号替原账号报成功。
        val expected = currentConfig()
        if (!expected.isConfigured) {
            clearAuthorizationState(WebDavConfigState.Unconfigured)
            throw WebDavFailureException(expected.missingConfigKind())
        }
        if (!expected.hasValidUrl()) {
            val error = WebDavFailureException(WebDavFailureKind.INVALID_ADDRESS)
            clearAuthorizationState(WebDavConfigState.Failed(error.message), error)
            throw error
        }
        if (!isLoopbackWebDavUrl(expected.rootUrl) && !NetworkUtils.isAvailable()) {
            val error = WebDavFailureException(WebDavFailureKind.NETWORK)
            clearAuthorizationState(WebDavConfigState.Failed(error.message), error)
            throw error
        }

        return try {
            val applied = applyConfig(force = true)
            if (applied == expected) return true
            if (applied != null) {
                throw WebDavFailureException(WebDavFailureKind.CONFIG_CHANGED)
            }
            val failure = configMutex.withLock {
                if (_configState.value == WebDavConfigState.Unconfigured) {
                    return@withLock WebDavFailureException(currentConfig().missingConfigKind())
                }
                lastConfigError?.let(::classifyWebDavFailure)
                    ?: if (expected != currentConfig()) {
                        WebDavFailureException(WebDavFailureKind.CONFIG_CHANGED)
                    } else {
                        WebDavFailureException(WebDavFailureKind.REMOTE_SERVICE)
                    }
            }
            throw failure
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
    suspend fun backUpWebDav(
        fileName: String,
        backgrounds: List<File> = emptyList(),
        backupLimit: Int = 0,
    ) {
        val config = requireConfig()
        currentCoroutineContext().ensureActive()
        // 自动备份会用压缩包是否存在判断当天是否已上传，所以最后才上传压缩包。
        if (backgrounds.isNotEmpty()) upBgs(backgrounds, config)
        checkBackupConfig(config)
        config.root(fileName).upload(Backup.zipFilePath)
        // 上传途中配置变化时，不能把旧账号的成功时间记到新账号上。
        checkBackupConfig(config)
        if (backupLimit > 0) {
            pruneOldBackups(config, keepName = fileName, limit = backupLimit)
        }
    }

    /**
     * 上传成功后的可选清理：只处理 WebDAV 根目录下的 backup*.zip 文件，
     * 始终保留刚上传的备份，再按修改时间从新到旧保留至上限。
     * 清理是上传后的附加动作，列表/删除失败只记录日志，不把已成功的上传判为失败。
     */
    private suspend fun pruneOldBackups(
        config: AppliedWebDavConfig,
        keepName: String,
        limit: Int,
    ) {
        try {
            checkBackupConfig(config)
            val keepScope = webDavBackupDeviceScope(keepName) ?: return
            val rootFiles = config.root().listFiles()
            val backups = rootFiles
                .filter { file ->
                    isWebDavBackupArchiveName(file.displayName, file.isDir) &&
                        webDavBackupDeviceScope(file.displayName) == keepScope
                }
                .map { WebDavBackupEntry(it.displayName, it.lastModify) }
            val deleteNames = selectWebDavBackupDeleteNames(backups, keepName, limit)
            deleteNames.forEach { name ->
                currentCoroutineContext().ensureActive()
                checkBackupConfig(config)
                // displayname 只是展示名，不能拿来拼删除地址；用列表返回的实际资源 URL。
                val matched = rootFiles.filter { !it.isDir && it.displayName == name }
                if (matched.size != 1) {
                    AppLog.put("跳过归属不明确的旧WebDAV备份：$name")
                    return@forEach
                }
                if (!matched.single().delete()) {
                    AppLog.put("清理旧WebDAV备份未成功：$name")
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.put("清理旧WebDAV备份失败\n${e.localizedMessage}", e)
        }
    }

    private fun checkBackupConfig(config: AppliedWebDavConfig) {
        if (config != currentConfig()) {
            throw WebDavFailureException(WebDavFailureKind.CONFIG_CHANGED)
        }
    }

    /** 下载旧版 WebDAV 独立背景目录，转换为当前恢复流程使用的 background 目录。 */
    private suspend fun downloadLegacyBackgrounds(
        config: AppliedWebDavConfig,
        targetDir: File,
    ) {
        if (!isLoopbackWebDavUrl(config.rootUrl) && !NetworkUtils.isAvailable()) return
        val existedBefore = targetDir.isDirectory
        var createdDir = false
        val canonicalRoot = targetDir.canonicalFile
        val remoteFiles = getAllBgWebDavFiles(config).getOrElse { error ->
            AppLog.put("获取旧版云端背景列表失败，已跳过背景目录同步\n${error.localizedMessage}", error)
            return
        }
        remoteFiles.forEach { remote ->
            if (remote.isDir) return@forEach
            val name = remote.displayName
            if (name.isBlank() || '/' in name || '\\' in name || '\u0000' in name || name == "." || name == "..") {
                AppLog.put("跳过非法旧版背景文件名：$name")
                return@forEach
            }
            val targetFile = File(canonicalRoot, name).canonicalFile
            if (!targetFile.path.startsWith(canonicalRoot.path + File.separator)) {
                AppLog.put("跳过越界旧版背景文件名：$name")
                return@forEach
            }
            if (!targetDir.isDirectory) {
                createdDir = targetDir.mkdirs() || targetDir.isDirectory
            }
            webDavRunCatching {
                config.background(name).downloadTo(
                    targetFile.absolutePath,
                    true,
                )
            }.onFailure { error ->
                FileUtils.delete(targetFile)
                AppLog.put("下载旧版背景失败：$name\n${error.localizedMessage}", error)
            }
        }
        if (createdDir && !existedBefore && targetDir.isDirectory && targetDir.list().isNullOrEmpty()) {
            FileUtils.delete(targetDir)
        }
    }

    /**
     * 获取云端所有背景名称
     */
    private suspend fun getAllBgWebDavFiles(config: AppliedWebDavConfig): Result<List<WebDavFile>> {
        return webDavRunCatching {
            if (!isLoopbackWebDavUrl(config.rootUrl) && !NetworkUtils.isAvailable()) {
                throw WebDavFailureException(WebDavFailureKind.NETWORK)
            }
            config.background().listFiles()
        }
    }

    /**
     * 上传背景图片
     */
    private suspend fun upBgs(files: List<File>, config: AppliedWebDavConfig) {
        val bgWebDavFiles = config.background().listFiles()
            .map { it.displayName }
            .toSet()
        files.forEach {
            if (!bgWebDavFiles.contains(it.name) && it.isFile) {
                checkBackupConfig(config)
                config.background(it.name).upload(it)
            }
        }
    }

    /**
     * 下载背景图片
     */
    suspend fun downBgs() {
        val config = appliedConfig ?: return
        if (!NetworkUtils.isAvailable()) return
        config.background().listFiles()
    }

    @Suppress("unused")
    suspend fun exportWebDav(byteArray: ByteArray, fileName: String) {
        if (!NetworkUtils.isAvailable()) return
        try {
            appliedConfig?.books(fileName)?.upload(byteArray, "text/plain")
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            AppLog.put("WebDav导出失败\n${e.localizedMessage}", e, true)
        }
    }

    suspend fun exportWebDav(uri: Uri, fileName: String) {
        if (!NetworkUtils.isAvailable()) return
        try {
            appliedConfig?.books(fileName)?.upload(uri, "text/plain")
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
        val configCandidate = currentConfig()
        if (!configCandidate.isConfigured) {
            if (toast) {
                appCtx.toastOnUi(configCandidate.missingConfigKind().messageRes())
            }
            return
        }
        if (!configCandidate.hasValidUrl()) {
            if (toast) {
                appCtx.toastOnUi(WebDavFailureKind.INVALID_ADDRESS.messageRes())
            }
            return
        }
        if (!isLoopbackWebDavUrl(configCandidate.rootUrl) && !NetworkUtils.isAvailable()) {
            if (toast) {
                appCtx.toastOnUi(R.string.webdav_failure_network)
            }
            return
        }
        ensureConfigured()
        val config = appliedConfig
        if (config == null) {
            if (toast) {
                val failure = if (!isConfigured) {
                    WebDavFailureException(currentConfig().missingConfigKind())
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
            val name = getProgressFileName(book.name, book.author)
            config.progress(name).upload(json.toByteArray(), "application/json")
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
            val configCandidate = currentConfig()
            if (!isLoopbackWebDavUrl(configCandidate.rootUrl) && !NetworkUtils.isAvailable()) return false
            ensureConfigured()
            val config = appliedConfig ?: return false
            val json = GSON.toJson(bookProgress)
            val name = getProgressFileName(bookProgress.name, bookProgress.author)
            config.progress(name).upload(json.toByteArray(), "application/json")
            onSuccess?.invoke()
            return true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            AppLog.put("上传进度失败\n${e.localizedMessage}", e)
            return false
        }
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
            val config = requireConfig()
            downloadProgressOrThrow(config, getProgressFileName(name, author))
        }.fold(
            onSuccess = { Result.success(it) },
            onFailure = { error ->
                val failure = classifyWebDavFailure(error)
                AppLog.put("获取书籍进度失败\n${error.localizedMessage}", error)
                Result.failure(failure)
            },
        )
    }

    private suspend fun downloadProgressOrThrow(
        config: AppliedWebDavConfig,
        fileName: String,
    ): BookProgress? {
        val byteArray = try {
            config.progress(fileName).download()
        } catch (e: CancellationException) {
            throw e
        } catch (_: ObjectNotFoundException) {
            return null
        } catch (e: WebDavHttpException) {
            if (e.code == 404) return null
            throw e
        }
        val json = String(byteArray)
        if (!json.isJson()) {
            throw WebDavException("云端阅读进度格式无效")
        }
        return GSON.fromJsonObject<BookProgress>(json).getOrThrow()
    }

    private suspend fun downloadProgress(
        config: AppliedWebDavConfig,
        fileName: String,
    ): BookProgress? = webDavRunCatching {
        downloadProgressOrThrow(config, fileName)
    }.onFailure { error ->
        AppLog.put("获取书籍进度失败\n${error.localizedMessage}", error)
    }.getOrNull()

    suspend fun downloadAllBookProgress() {
        val config = appliedConfig ?: return
        if (!isLoopbackWebDavUrl(config.rootUrl) && !NetworkUtils.isAvailable()) return
        val bookProgressFiles = config.progress().listFiles()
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
            downloadProgress(config, progressFileName)?.let { bookProgress ->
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
