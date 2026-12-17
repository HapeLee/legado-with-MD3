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
import io.legado.app.help.storage.Restore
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
import io.legado.app.utils.compress.ZipUtils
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
import splitties.init.appCtx
import org.koin.core.context.GlobalContext
import java.io.File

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

/**
 * webDav初始化会访问网络,不要放到主线程
 */
object AppWebDav {
    private val backupGateway by lazy { GlobalContext.get().get<BackupSettingsGateway>() }

    private const val defaultWebDavUrl = "https://dav.jianguoyun.com/dav/"

    private val configMutex = Mutex()

    // 授权、目录和默认书库一起发布，读写过程中即使修改设置也不会串用不同账号。
    private class Session(val config: AppliedWebDavConfig, val books: RemoteBookWebDav)

    @Volatile
    private var session: Session? = null
    private val appliedConfig get() = session?.config

    /**
     * 云端配置（本地账号密码）的就绪状态，供 UI 观测。
     *
     * [upConfig] 会访问网络，成功与否不能靠「读一次 [isOk]」来判断：UI 的取值是快照，
     * 初始化晚到或失败时菜单会永远消失。故把状态建模成 flow，由 UI 订阅。
     */
    private val _configState = MutableStateFlow<WebDavConfigState>(WebDavConfigState.Idle)
    val configState: StateFlow<WebDavConfigState> = _configState.asStateFlow()

    val authorization: Authorization? get() = appliedConfig?.authorization
    val defaultBookWebDav: RemoteBookWebDav? get() = session?.books

    /**
     * 是否已配置 WebDAV 账号（纯本地判断，不触发网络）。
     *
     * 与上游一致：菜单可见性只看「配置了没」，网络校验属于 [upConfig] 的职责。
     * 此前这里返回 `authorization != null`，等于要求本次进程内已经完成过一次
     * 成功的网络初始化 + 目录创建，初始化失败就会让整个进度同步入口永久消失。
     */
    val isConfigured: Boolean get() = currentConfig().isConfigured

    /** 本次进程内初始化是否已成功（能真正读写云端）。 */
    val isOk get() = authorization != null

    val isJianGuoYun get() = appliedConfig?.rootUrl?.startsWith(defaultWebDavUrl, true) == true

    private fun currentConfig() = with(backupGateway.currentSettings) {
        AppliedWebDavConfig(webDavUrl, webDavAccount, webDavPassword, webDavDir)
    }

    suspend fun upConfig() {
        applyConfig()
    }

    private suspend fun applyConfig(): AppliedWebDavConfig? = configMutex.withLock {
        val config = currentConfig()
        appliedConfig?.let { if (it == config) return@withLock it }

        session = null
        if (!config.isConfigured) {
            _configState.value = WebDavConfigState.Unconfigured
            return@withLock null
        }

        _configState.value = WebDavConfigState.Preparing
        try {
            val root = config.root()
            checkAuthorization(root)
            root.makeAsDir()
            config.progress().makeAsDir()
            val books = config.books()
            books.makeAsDir()
            config.background().makeAsDir()
            val remoteBooks = RemoteBookWebDav(books.path, books.authorization)
            currentCoroutineContext().ensureActive()
            // 初始化耗时较长，期间已改过配置时，交给设置监听重新初始化。
            if (config != currentConfig()) {
                _configState.value = WebDavConfigState.Idle
                return@withLock null
            }
            session = Session(config, remoteBooks)
            _configState.value = WebDavConfigState.Ready
            config
        } catch (e: CancellationException) {
            _configState.value = WebDavConfigState.Idle
            throw e
        } catch (e: Exception) {
            _configState.value = WebDavConfigState.Failed(e.localizedMessage)
            currentCoroutineContext().ensureActive()
            AppLog.put("webDav初始化失败\n${e.localizedMessage}", e)
            null
        }
    }

    /**
     * 进度同步等入口在打开菜单时调用：配置齐备但本次进程尚未初始化成功时补一次。
     *
     * 等价于上游 `onPrepareOptionsMenu` 每次开菜单都重算 `AppWebDav.isOk` 的效果，
     * 但把网络动作留在 IO，UI 只读 [configState]。
     */
    suspend fun ensureConfigured() {
        upConfig()
    }

    internal data class AppliedWebDavConfig(
        private val url: String,
        private val account: String,
        private val password: String,
        private val dir: String,
    ) {
        val isConfigured = account.isNotBlank() && password.isNotEmpty()
        val rootUrl: String
        val authorization by lazy { Authorization(account, password) }

        init {
            val base = url.trim().ifEmpty { defaultWebDavUrl }.trimEnd('/') + "/"
            val folder = dir.trim().trim('/')
            rootUrl = if (folder.isEmpty()) base else "$base$folder/"
        }

        override fun toString() = "AppliedWebDavConfig(isConfigured=$isConfigured)"

        fun root(name: String = "") = WebDav(rootUrl + name, authorization)
        fun books(name: String = "") = root("books/$name")
        fun progress(name: String = "") = root("bookProgress/$name")
        fun background(name: String = "") = root("background/$name")
    }

    @Throws(WebDavException::class)
    private suspend fun checkAuthorization(root: WebDav) {
        if (!root.check()) {
            appCtx.toastOnUi(R.string.webdav_application_authorization_error)
            throw WebDavException(appCtx.getString(R.string.webdav_application_authorization_error))
        }
    }

    @Throws(Exception::class)
    suspend fun getBackupNames(): ArrayList<String> {
        val names = arrayListOf<String>()
        appliedConfig?.let { config ->
            var files = config.root().listFiles()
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
    suspend fun restoreWebDav(name: String) {
        val config = appliedConfig
            ?: throw WebDavException(appCtx.getString(R.string.webdav_application_authorization_error))
        val webDav = config.root(name)
        BackupRestoreLock.withLock {
            webDav.downloadTo(Backup.zipFilePath, true)
            FileUtils.delete(Backup.backupPath)
            ZipUtils.unZipToPath(File(Backup.zipFilePath), Backup.backupPath)
            Restore.restoreUnzipped(Backup.backupPath)
            LocalConfig.lastBackup = System.currentTimeMillis()
        }
    }

    suspend fun hasBackUp(backUpName: String): Boolean {
        val config = applyConfig() ?: return false
        // 查询途中切换了账号时，旧目录中有同名备份也不能跳过新账号的备份。
        return config.root(backUpName).exists() && config == currentConfig()
    }

    suspend fun lastBackUp(): Result<WebDavFile?> {
        return kotlin.runCatching {
            appliedConfig?.let { config ->
                var lastBackupFile: WebDavFile? = null
                config.root().listFiles().reversed().forEach { webDavFile ->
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
    }

    suspend fun testWebDav(): Boolean {
        return kotlin.runCatching {
            val config = currentConfig()
            if (!config.isConfigured) {
                appCtx.toastOnUi("账号或密码为空")
                return false
            }
            checkAuthorization(config.root())
            // 测试期间若用户又编辑了配置，不能把旧账号的校验结果当作新配置的成功结果。
            if (applyConfig() != config) return false

            appCtx.toastOnUi("WebDAV 服务可用")
            true
        }.getOrElse {
            if (it is CancellationException) throw it
            currentCoroutineContext().ensureActive()
            it.printStackTrace()
            if (it !is WebDavException) {
                appCtx.toastOnUi(it.message ?: "未知错误")
            }
            false
        }
    }

    /**
     * webDav备份
     * @param fileName 备份文件名
     */
    @Throws(Exception::class)
    suspend fun backUpWebDav(fileName: String, backgrounds: List<File>) {
        if (!NetworkUtils.isAvailable()) {
            throw NoStackTraceException(appCtx.getString(R.string.network_connection_unavailable))
        }
        val config = applyConfig()
            ?: throw NoStackTraceException(appCtx.getString(R.string.webdav_application_authorization_error))
        currentCoroutineContext().ensureActive()
        // 自动备份会用压缩包是否存在判断当天是否已上传，所以最后才上传压缩包。
        if (backgrounds.isNotEmpty()) upBgs(backgrounds, config)
        checkBackupConfig(config)
        config.root(fileName).upload(Backup.zipFilePath)
        // 上传途中配置变化时，不能把旧账号的成功时间记到新账号上。
        checkBackupConfig(config)
    }

    private fun checkBackupConfig(config: AppliedWebDavConfig) {
        if (config != currentConfig()) {
            throw NoStackTraceException(appCtx.getString(R.string.webdav_config_changed))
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
        val config = appliedConfig ?: return
        if (!backupGateway.currentSettings.syncBookProgress) return
        if (!NetworkUtils.isAvailable()) return
        try {
            val bookProgress = BookProgress(book)
            val json = GSON.toJson(bookProgress)
            val name = getProgressFileName(book.name, book.author)
            config.progress(name).upload(json.toByteArray(), "application/json")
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
            val config = appliedConfig ?: return false
            if (!backupGateway.currentSettings.syncBookProgress) return false
            if (!NetworkUtils.isAvailable()) return false
            val json = GSON.toJson(bookProgress)
            val name = getProgressFileName(bookProgress.name, bookProgress.author)
            config.progress(name).upload(json.toByteArray(), "application/json")
            onSuccess?.invoke()
            return true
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
     * 获取书籍进度
     */
    suspend fun getBookProgress(book: Book): BookProgress? {
        return getBookProgress(book.name, book.author)
    }

    /**
     * 获取书籍进度
     */
    suspend fun getBookProgress(name: String, author: String): BookProgress? {
        val config = appliedConfig ?: return null
        return downloadProgress(config, getProgressFileName(name, author))
    }

    private suspend fun downloadProgress(config: AppliedWebDavConfig, fileName: String): BookProgress? {
        kotlin.runCatching {
            val json = String(config.progress(fileName).download())
            if (json.isJson()) {
                return GSON.fromJsonObject<BookProgress>(json).getOrNull()
            }
        }.onFailure {
            currentCoroutineContext().ensureActive()
            AppLog.put("获取书籍进度失败\n${it.localizedMessage}", it)
        }
        return null
    }

    suspend fun downloadAllBookProgress() {
        val config = appliedConfig ?: return
        if (!NetworkUtils.isAvailable()) return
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
