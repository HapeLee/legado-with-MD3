package io.legado.app.help.storage

import android.content.Context
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import android.net.Uri
import androidx.core.net.toUri
import androidx.documentfile.provider.DocumentFile
import io.legado.app.domain.model.BackupCategoryResult
import io.legado.app.domain.model.BackupCategoryStatus
import io.legado.app.domain.model.BackupOperationResult
import io.legado.app.domain.model.BackupRestoreProgress
import io.legado.app.domain.model.BackupRestoreStage
import io.legado.app.domain.model.WebDavFailureKind
import io.legado.app.help.classifyWebDavFailure
import io.legado.app.BuildConfig
import io.legado.app.R
import io.legado.app.constant.AppLog
import io.legado.app.constant.PreferKey
import io.legado.app.data.repository.HttpTtsRepository
import io.legado.app.data.appDb
import io.legado.app.data.local.preferences.LocalPreferencesKeys
import io.legado.app.data.repository.toGatewayPrefMap
import io.legado.app.data.repository.toPrefMap
import io.legado.app.domain.gateway.AppShellSettingsGateway
import io.legado.app.domain.gateway.CheckSourceSettings
import io.legado.app.domain.model.DEFAULT_DAILY_READING_GOAL_MINUTES
import io.legado.app.domain.model.DEFAULT_HOME_DASHBOARD_SECTIONS
import io.legado.app.domain.model.settings.AppShellSettings
import io.legado.app.domain.model.settings.BackupSettings
import io.legado.app.domain.model.settings.BookExportSettings
import io.legado.app.domain.model.settings.BookshelfHeaderStyle
import io.legado.app.domain.model.settings.BookshelfSettings
import io.legado.app.domain.model.settings.ChangeSourceSettings
import io.legado.app.domain.model.settings.CoverSettings
import io.legado.app.domain.model.settings.DownloadCacheSettings
import io.legado.app.domain.model.settings.HomepageSettings
import io.legado.app.domain.model.settings.ImportBookSettings
import io.legado.app.domain.model.settings.LabSettings
import io.legado.app.domain.model.settings.MangaSettings
import io.legado.app.domain.model.settings.OtherSettings
import io.legado.app.domain.model.settings.PrivateAccessSettings
import io.legado.app.domain.model.settings.ReadAloudSettings
import io.legado.app.domain.model.settings.ReadSettings
import io.legado.app.domain.model.settings.ThemeSettings
import io.legado.app.domain.model.settings.TranslationSettings
import io.legado.app.domain.gateway.BackupSettingsGateway
import io.legado.app.domain.gateway.ReadSettingsGateway
import io.legado.app.domain.gateway.ReadStyleGateway
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.AppWebDav
import io.legado.app.help.DirectLinkUpload
import io.legado.app.help.book.isLocal
import io.legado.app.help.config.AppConfigStore
import io.legado.app.help.config.BubblePackageManager
import io.legado.app.help.config.LocalConfig
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.help.config.ThemeConfigStore
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.model.BookCover
import io.legado.app.utils.FileUtils
import io.legado.app.utils.GSON
import io.legado.app.utils.LogUtils
import io.legado.app.utils.compress.ZipUtils
import io.legado.app.utils.createFolderIfNotExist
import io.legado.app.utils.externalFiles
import io.legado.app.utils.getFile
import io.legado.app.utils.isContentScheme
import io.legado.app.utils.normalizeFileName
import io.legado.app.utils.openInputStream
import io.legado.app.utils.openOutputStream
import io.legado.app.utils.outputStream
import io.legado.app.utils.writeToOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.collections.immutable.toImmutableList
import org.koin.core.context.GlobalContext
import splitties.init.appCtx
import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.zip.CRC32
import java.util.zip.CheckedInputStream
import java.util.zip.ZipFile

/** 云端已有当天备份时只补本地；返回 null 表示无需再写任何目标。 */
internal suspend fun autoBackupMode(
    mode: String,
    configured: Boolean,
    alreadyUploaded: suspend () -> Boolean,
): String? = when {
    mode == "local" || (mode == "both" && !configured) -> "local"
    !configured -> mode
    !alreadyUploaded() -> mode
    mode == "webdav" -> null
    else -> "local"
}

/**
 * 备份
 */
object Backup {

    private val readStyleGateway: ReadStyleGateway
        get() = GlobalContext.get().get()

    private val backupSettingsGateway: BackupSettingsGateway
        get() = GlobalContext.get().get()

    val backupPath: String by lazy {
        appCtx.filesDir.getFile("backup").createFolderIfNotExist().absolutePath
    }
    val zipFilePath = "${appCtx.externalFiles.absolutePath}${File.separator}tmp_backup.zip"

    private const val TAG = "Backup"
    private const val RESOURCE_COPY_CONCURRENCY = 4

    /** 段评气泡包在备份里的目录名：整棵 `bubblePackages/` 树跟着备份走（与 Legado-Arc 对齐）。 */
    const val bubblePackagesDirName = "bubblePackages"
    const val backgroundDirName = "background"
    const val configResourceDirName = "resources"

    /** 旧版备份把全部气泡包打成一个 zip；仅用于恢复旧备份。 */
    const val legacyBubblePackagesFileName = "bubblePackages.zip"

    internal val backupFileNames: List<String> by lazy {
        BackupRestoreCategoryCatalog.allPayloadFileNames
    }

    private fun getNowZipFileName(): String {
        val backupDate = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
            .format(Date(System.currentTimeMillis()))
        val deviceName = backupSettingsGateway.currentSettings.webDavDeviceName
        return if (deviceName.isNotBlank()) {
            "backup${backupDate}-${deviceName}.zip"
        } else {
            "backup${backupDate}.zip"
        }.normalizeFileName()
    }

    private fun shouldBackup(): Boolean {
        val lastBackup = LocalConfig.lastBackup
        return lastBackup + TimeUnit.DAYS.toMillis(1) < System.currentTimeMillis()
    }

    private data class ResourceCopyRequest(
        val target: File,
        val uri: Uri?,
        val sourceFile: File?,
    )

    /** 资源复制失败只影响当前资源，不中断同一批其他文件复制。 */
    private fun copyResource(request: ResourceCopyRequest): Boolean = runCatching {
        request.target.parentFile?.mkdirs()
        val uri = request.uri
        if (uri != null) {
            val input = appCtx.contentResolver.openInputStream(uri) ?: return@runCatching false
            input.use { source ->
                request.target.outputStream().use { output -> source.copyTo(output) }
            }
        } else {
            val sourceFile = request.sourceFile ?: return@runCatching false
            sourceFile.copyTo(request.target, overwrite = true)
        }
        true
    }.getOrDefault(false)

    /** 备份资源按有限并发复制，避免大量小文件串行阻塞，也不放开无上限 IO。 */
    private suspend fun <T, R> copyResourcesConcurrently(
        resources: List<T>,
        copy: suspend (T) -> R,
    ): List<R> = coroutineScope {
        val semaphore = Semaphore(RESOURCE_COPY_CONCURRENCY)
        resources.map { resource ->
            async(IO) {
                semaphore.withPermit {
                    currentCoroutineContext().ensureActive()
                    copy(resource)
                }
            }
        }.awaitAll()
    }

    fun autoBack(context: Context) {
        if (shouldBackup()) {
            Coroutine.async {
                BackupRestoreLock.withLock {
                    if (shouldBackup()) {
                        val settings = backupSettingsGateway.currentSettings
                        val syncMode = settings.backupSyncMode
                            .takeIf { it == "local" || it == "webdav" || it == "both" }
                            ?: "both"
                        val resolvedMode = autoBackupMode(syncMode, AppWebDav.isConfigured) {
                            AppWebDav.hasBackUp(getNowZipFileName())
                        }
                        if (resolvedMode == null) {
                            LocalConfig.lastBackup = System.currentTimeMillis()
                        } else {
                            backup(
                                context = context,
                                path = settings.backupPath,
                                mode = resolvedMode,
                                emitProgress = false,
                            )
                        }
                    }
                }
            }.onError {
                AppLog.put("自动备份失败\n${it.localizedMessage}")
            }
        }
    }

    suspend fun backupLocked(
        context: Context,
        path: String?,
        mode: String = "both",
        operationId: String? = null,
    ): BackupOperationResult {
        return BackupRestoreLock.withLock {
            withContext(IO) {
                backup(context, path, mode, emitProgress = true, operationId = operationId)
            }
        }
    }

    private suspend fun backup(
        context: Context,
        path: String?,
        mode: String = "both",
        emitProgress: Boolean = true,
        operationId: String? = null,
    ): BackupOperationResult {
        LogUtils.d(TAG, "开始备份 path:$path")
        val resolvedOperationId = operationId ?: UUID.randomUUID().toString()
        var completedProgressStages = 0
        var totalProgressStages = if (mode == "both") 7 else 6
        val exportCategoryTotal = 1 + BackupRestoreCategoryCatalog.dbIgnorableCategoryIds
            .count { BackupConfig.dbIsNotIgnored(it, true) }
        var exportCategoryCurrent = 0
        fun emitBackupProgress(stage: BackupRestoreStage, failures: Int = 0) {
            completedProgressStages++
            if (!emitProgress) return
            BackupRestoreProgressBus.emit(
                BackupRestoreProgress(
                    operationId = resolvedOperationId,
                    stage = stage,
                    current = completedProgressStages.coerceAtMost(totalProgressStages),
                    total = totalProgressStages,
                    failures = failures,
                )
            )
        }

        /** 数据库导出按类别补充当前处理对象，阶段计数保持不变。 */
        fun emitBackupCategoryProgress(category: String) {
            exportCategoryCurrent++
            if (!emitProgress) return
            BackupRestoreProgressBus.emit(
                BackupRestoreProgress(
                    operationId = resolvedOperationId,
                    stage = BackupRestoreStage.EXPORT_DATABASE,
                    current = completedProgressStages.coerceAtMost(totalProgressStages),
                    total = totalProgressStages,
                    category = category,
                    categoryCurrent = exportCategoryCurrent.coerceAtMost(exportCategoryTotal),
                    categoryTotal = exportCategoryTotal,
                )
            )
        }
        emitBackupProgress(BackupRestoreStage.PREPARE)
        var webDavFailureKind: WebDavFailureKind? = null
        var webDavError: String? = null
        if (mode == "both" || mode == "webdav") {
            try {
                AppWebDav.testWebDav()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                webDavFailureKind = classifyWebDavFailure(e).kind
                webDavError = e.localizedMessage ?: e::class.simpleName
                AppLog.put("备份前 WebDAV 检查失败\n$e", e)
                if (mode == "webdav") {
                    emitBackupProgress(BackupRestoreStage.COMPLETE, failures = 1)
                    return BackupOperationResult(
                        success = false,
                        message = appCtx.getString(R.string.backup_fail),
                        webDavFailureKind = webDavFailureKind,
                        webDavUploadAttempted = true,
                        webDavUploadSucceeded = false,
                        webDavError = webDavError,
                    )
                }
                if (mode == "both") {
                    // WebDAV 预检已失败时不会进入上传阶段，动态扣减总阶段数避免进度条提前结束。
                    totalProgressStages = 6
                }
            }
        }
        val aes = BackupAES()
        emitBackupProgress(BackupRestoreStage.EXPORT_DATABASE)
        var localBackupError: String? = null
        var cancelled = false
        val result: BackupOperationResult
        try {
            FileUtils.delete(backupPath)
        emitBackupCategoryProgress("bookshelf")
        writeListToJson(
            appDb.bookDao.all.filterNot { BackupConfig.backupIgnoreLocalBook && it.isLocal },
            "bookshelf.json",
            backupPath,
        )
        // 书签与划线/想法笔记（book_marks）视为一体，统一受既有 bookmark 忽略项控制
        if (BackupConfig.dbIsNotIgnored("bookmark", true)) {
            emitBackupCategoryProgress("bookmark")
            writeListToJson(appDb.bookmarkDao.all, "bookmark.json", backupPath)
            writeListToJson(appDb.bookMarkingDao.all, "bookMarking.json", backupPath)
        }
        if (BackupConfig.dbIsNotIgnored("bookGroup", true)) {
            emitBackupCategoryProgress("bookGroup")
            writeListToJson(appDb.bookGroupDao.all, "bookGroup.json", backupPath)
        }
        if (BackupConfig.dbIsNotIgnored("bookSeries", true)) {
            emitBackupCategoryProgress("bookSeries")
            writeListToJson(appDb.bookSeriesDao.all(), "bookSeries.json", backupPath)
        }
        if (BackupConfig.dbIsNotIgnored("bookSource", true)) {
            emitBackupCategoryProgress("bookSource")
            writeListToJson(appDb.bookSourceDao.all, "bookSource.json", backupPath)
        }
        if (BackupConfig.dbIsNotIgnored("rssSource", true)) {
            emitBackupCategoryProgress("rssSource")
            writeListToJson(appDb.rssSourceDao.all, "rssSources.json", backupPath)
        }
        if (BackupConfig.dbIsNotIgnored("rssStar", true)) {
            emitBackupCategoryProgress("rssStar")
            writeListToJson(appDb.rssStarDao.all, "rssStar.json", backupPath)
        }
        if (BackupConfig.dbIsNotIgnored("replaceRule", true)) {
            emitBackupCategoryProgress("replaceRule")
            writeListToJson(appDb.replaceRuleDao.all, "replaceRule.json", backupPath)
        }
        if (BackupConfig.dbIsNotIgnored("readRecord", true)) {
            emitBackupCategoryProgress("readRecord")
            writeListToJson(appDb.readRecordDao.all, "readRecord.json", backupPath)
            writeListToJson(appDb.readRecordDao.allDetail, "readRecordDetail.json", backupPath)
            writeListToJson(appDb.readRecordDao.allSession, "readRecordSession.json", backupPath)
        }
        if (BackupConfig.dbIsNotIgnored("searchHistory", true)) {
            emitBackupCategoryProgress("searchHistory")
            writeListToJson(appDb.searchKeywordDao.all, "searchHistory.json", backupPath)
        }
        if (BackupConfig.dbIsNotIgnored("sourceSub", true)) {
            emitBackupCategoryProgress("sourceSub")
            writeListToJson(appDb.ruleSubDao.all, "sourceSub.json", backupPath)
        }
        if (BackupConfig.dbIsNotIgnored("txtTocRule", true)) {
            emitBackupCategoryProgress("txtTocRule")
            writeListToJson(appDb.txtTocRuleDao.all, "txtTocRule.json", backupPath)
        }
        if (BackupConfig.dbIsNotIgnored("httpTTS", true)) {
            emitBackupCategoryProgress("httpTTS")
            val snapshot = GlobalContext.get().get<HttpTtsRepository>().backupSnapshot()
            writeListToJson(snapshot.sources, "httpTTS.json", backupPath)
            // 空数组也要写出，用来区分旧备份未保存音色与确实没有音色。
            File(backupPath, "httpTtsVoices.json").writeText(GSON.toJson(snapshot.voices))
        }
        if (BackupConfig.dbIsNotIgnored("keyboardAssists", true)) {
            emitBackupCategoryProgress("keyboardAssists")
            writeListToJson(appDb.keyboardAssistsDao.all, "keyboardAssists.json", backupPath)
        }
        if (BackupConfig.dbIsNotIgnored("dictRule", true)) {
            emitBackupCategoryProgress("dictRule")
            writeListToJson(appDb.dictRuleDao.all, "dictRule.json", backupPath)
        }
        if (BackupConfig.dbIsNotIgnored("homepageModules", true)) {
            emitBackupCategoryProgress("homepageModules")
            writeListToJson(appDb.homepageModuleDao.getAll(), "homepageModules.json", backupPath)
        }
        if (BackupConfig.dbIsNotIgnored("homepageCustomSets", true)) {
            emitBackupCategoryProgress("homepageCustomSets")
            writeListToJson(
                appDb.homepageCustomSetDao.getAll(),
                "homepageCustomSets.json",
                backupPath
            )
        }
        var highlightResourceFailures = 0
        if (BackupConfig.dbIsNotIgnored("highlightRule", true)) {
            emitBackupCategoryProgress("highlightRule")
            writeListToJson(appDb.highlightRuleDao.getAll(), "highlightRule.json", backupPath)
            highlightResourceFailures += backupHighlightResources(backupPath)
        }
        if (BackupConfig.dbIsNotIgnored("highlightTagRule", true)) {
            emitBackupCategoryProgress("highlightTagRule")
            writeListToJson(appDb.highlightTagRuleDao.getAll(), "highlightTagRule.json", backupPath)
        }
        if (BackupConfig.dbIsNotIgnored("tagGroupRule", true)) {
            emitBackupCategoryProgress("tagGroupRule")
            writeListToJson(appDb.tagGroupRuleDao.getAll(), "tagGroupRule.json", backupPath)
        }
        var serverItemCount: Int? = null
        if (BackupConfig.dbIsNotIgnored("server", true)) {
            emitBackupCategoryProgress("server")
            val servers = appDb.serverDao.all
            serverItemCount = servers.size
            GSON.toJson(servers).let { json ->
                // 服务配置属于加密载荷，加密失败时必须终止备份，不能把明文写入备份文件。
                aes.encryptBase64(json).let {
                    FileUtils.createFileIfNotExist(backupPath + File.separator + "servers.json")
                        .writeText(it)
                }
            }
        }
        currentCoroutineContext().ensureActive()
        var readerSettingsWritten = false
        if (!BackupConfig.backupIgnoreReadConfig) {
            val readerSettingsJson = JsonObject().apply {
                addProperty("formatVersion", 1)
                add(
                    "settings",
                    GSON.toJsonTree(GlobalContext.get().get<ReadSettingsGateway>().currentSettings),
                )
                add("styles", JsonParser.parseString(readStyleGateway.exportConfigsJson()))
                add("shareStyle", JsonParser.parseString(readStyleGateway.exportShareConfigJson()))
            }
            File(backupPath, BackupRestoreCategoryCatalog.readSettingsFileName)
                .writeText(readerSettingsJson.toString())
            readerSettingsWritten = true
        }
        DirectLinkUpload.getConfig()?.let {
            FileUtils.createFileIfNotExist(backupPath + File.separator + DirectLinkUpload.ruleFileName)
                .writeText(GSON.toJson(it))
        }
        currentCoroutineContext().ensureActive()
        val configMap = AppConfigStore.preferences.asMap()
            .mapKeys { it.key.name }
            .toMutableMap()
        // 主题模式和字体缩放有明确默认值，备份必须显式写入，
        // 否则新装应用的默认状态在备份里不可见，按类别恢复无法覆盖后续修改。
        val shellSettings = GlobalContext.get().get<AppShellSettingsGateway>().currentSettings
        if (PreferKey.themeMode !in configMap) {
            configMap[PreferKey.themeMode] = shellSettings.themeMode
        }
        if (PreferKey.fontScale !in configMap) {
            configMap[PreferKey.fontScale] = shellSettings.fontScale
        }
        // 默认值也必须写入备份：偏好里未显式设置的键在新装应用上不可见，
        // 按类别恢复时无法把后续修改回滚到默认状态。
        val defaultPrefs = buildMap {
            putAll(AppShellSettings().toPrefMap())
            putAll(BackupSettings().toPrefMap())
            putAll(BookExportSettings().toPrefMap())
            putAll(BookshelfSettings().toPrefMap())
            putAll(ChangeSourceSettings().toPrefMap())
            putAll(CoverSettings().toPrefMap())
            putAll(DownloadCacheSettings().toPrefMap())
            putAll(ImportBookSettings().toPrefMap())
            putAll(LabSettings().toPrefMap())
            putAll(MangaSettings().toPrefMap())
            putAll(OtherSettings().toPrefMap())
            putAll(ReadAloudSettings().toPrefMap())
            putAll(ReadSettings().toGatewayPrefMap())
            putAll(ThemeSettings().toGatewayPrefMap())
            putAll(TranslationSettings().toPrefMap())
            put(
                LocalPreferencesKeys.HOME_DASHBOARD_SECTIONS.name,
                DEFAULT_HOME_DASHBOARD_SECTIONS.joinToString(",") { it.storageValue },
            )
            put(LocalPreferencesKeys.HOME_HEADER_STYLE.name, BookshelfHeaderStyle.Hidden.storageValue)
            put(LocalPreferencesKeys.HOME_SOURCE_SET_URL.name, "")
            put(LocalPreferencesKeys.DAILY_READING_GOAL_MINUTES.name, DEFAULT_DAILY_READING_GOAL_MINUTES)
            put("homepageSourceHidden", HomepageSettings().hiddenSourceUrlsJson)
            // 补齐未通过 *Settings.toPrefMap() 统一导出的用户设置默认值，确保恢复可回滚回默认状态。
            val checkSourceDefaults = CheckSourceSettings()
            put(LocalPreferencesKeys.CHECK_SOURCE_TIMEOUT.name, checkSourceDefaults.timeoutMillis)
            put(LocalPreferencesKeys.CHECK_SOURCE_THREAD_COUNT.name, checkSourceDefaults.threadCount)
            put(
                LocalPreferencesKeys.CHECK_SOURCE_WRITE_COMMENT.name,
                checkSourceDefaults.writeSourceComment,
            )
            put(LocalPreferencesKeys.CHECK_SOURCE_QUICK_MODE.name, checkSourceDefaults.quickMode)
            put(LocalPreferencesKeys.CHECK_SOURCE_DOMAIN.name, checkSourceDefaults.checkDomain)
            put(LocalPreferencesKeys.CHECK_SOURCE_SEARCH.name, checkSourceDefaults.checkSearch)
            put(LocalPreferencesKeys.CHECK_SOURCE_DISCOVERY.name, checkSourceDefaults.checkDiscovery)
            put(LocalPreferencesKeys.CHECK_SOURCE_INFO.name, checkSourceDefaults.checkInfo)
            put(LocalPreferencesKeys.CHECK_SOURCE_CATEGORY.name, checkSourceDefaults.checkCategory)
            put(LocalPreferencesKeys.CHECK_SOURCE_CONTENT.name, checkSourceDefaults.checkContent)
            val privateDefaults = PrivateAccessSettings()
            put(LocalPreferencesKeys.PRIVATE_VERIFY_ON_ENTER_GROUP.name, privateDefaults.verifyOnEnterGroup)
            put(LocalPreferencesKeys.PRIVATE_VERIFY_ON_OPEN_BOOK.name, privateDefaults.verifyOnOpenBook)
            put(LocalPreferencesKeys.PRIVATE_VERIFY_ON_APP_START.name, privateDefaults.verifyOnAppStart)
            put(LocalPreferencesKeys.PRIVATE_UNLOCK_SCOPE.name, privateDefaults.unlockScope.name)
            put(LocalPreferencesKeys.PRIVATE_ENABLED.name, privateDefaults.enabled)
            put(
                LocalPreferencesKeys.PRIVATE_BACKGROUND_GRACE_SECONDS.name,
                privateDefaults.backgroundGraceSeconds,
            )
            put(LocalPreferencesKeys.EXPLORE_LAYOUT_MODE.name, 0)
            put(LocalPreferencesKeys.EXPLORE_LAYOUT_GRID_PORTRAIT.name, 3)
            put(LocalPreferencesKeys.EXPLORE_LAYOUT_GRID_LANDSCAPE.name, 7)
            put(LocalPreferencesKeys.SEARCH_LAYOUT_MODE.name, 0)
            put(LocalPreferencesKeys.ENABLE_READ_RECORD.name, true)
            put(LocalPreferencesKeys.READ_RECORD_DISPLAY_MODE.name, "AGGREGATE")
            put(LocalPreferencesKeys.READ_RECORD_SKIP_DELETE_CONFIRM.name, false)
        }
        defaultPrefs.forEach { (key, value) ->
            if (key !in configMap && value != null) {
                configMap[key] = value
            }
        }
        if (PreferKey.bookshelfSelectedGroupId !in configMap) {
            (configMap[PreferKey.saveTabPosition] as? Long)?.let {
                configMap[PreferKey.bookshelfSelectedGroupId] = it
            }
        }
        if (PreferKey.readBrightnessMode !in configMap) {
            when (val legacy = configMap[PreferKey.showBrightnessView]) {
                is String -> configMap[PreferKey.readBrightnessMode] = legacy
                is Boolean -> configMap[PreferKey.readBrightnessMode] = if (legacy) "1" else "0"
            }
        }
        if (PreferKey.readBrightnessControlPosition !in configMap) {
            when (val legacy = configMap[PreferKey.brightnessVwPos]) {
                is String -> configMap[PreferKey.readBrightnessControlPosition] = legacy
                is Boolean -> configMap[PreferKey.readBrightnessControlPosition] =
                    if (legacy) "1" else "0"
            }
        }
        backupConfigResources(configMap, backupPath)
        if (!BackupConfig.backupIgnoreReadConfig) {
            backupReaderResources(backupPath)
        }
        val legacyConfigKeys = setOf(
            PreferKey.saveTabPosition,
            PreferKey.showBrightnessView,
            PreferKey.brightnessVwPos,
        )
        val configReportKeys = configMap.keys
            .filterNot { it in alwaysIgnoredPreferenceKeys }
            .filterNot { it in legacyConfigKeys }
            .toSet()
        val writtenConfigKeys = mutableSetOf<String>()
        val ignoredConfigKeys = configReportKeys
            .filterNot { BackupConfig.keyIsNotIgnore(it, true) }
            .toMutableSet()
        val unsupportedConfigKeys = mutableSetOf<String>()
        val failedConfigKeys = mutableSetOf<String>()
        // 专项偏好写独立 JSON，config.xml 只保留未归类的通用设置。
        val eligibleConfigValues = configMap.filter { (key, _) ->
            key !in legacyConfigKeys &&
                !BackupConfig.isReadSettingsKey(key) &&
                BackupConfig.keyIsNotIgnore(key, true)
        }
        val configValuesByCategory = BackupConfigPayloadCodec.split(
            values = eligibleConfigValues,
            categoryForKey = { BackupConfig.configCategoryForKey(it) },
        )
        BackupConfig.configCategoryIds
            .filterNot { it == BackupConfig.configCategorySettings }
            .filter { BackupConfig.configCategoryIsNotIgnored(it, isBackup = true) }
            .forEach { category ->
                val values = configValuesByCategory[category].orEmpty()
                val fileName = BackupConfigPayloadCodec.preferenceFileByCategory[category]
                    ?: error("配置类别 $category 没有独立偏好载荷")
                val extras = when (category) {
                    BackupConfig.configCategoryTheme -> mapOf(
                        "themes" to GSON.toJsonTree(ThemeConfigStore.snapshotConfigs()),
                    )
                    BackupConfig.configCategoryCover -> mapOf(
                        "rules" to GSON.toJsonTree(BookCover.getCoverRule()),
                    )
                    else -> emptyMap()
                }
                val encoded = BackupConfigPayloadCodec.encodeCategory(values, extras)
                unsupportedConfigKeys += encoded.unsupportedKeys
                val supportedKeys = values.keys - encoded.unsupportedKeys
                try {
                    val json = encoded.json ?: error("配置类别 $category 没有可写入内容")
                    File(backupPath, fileName).writeText(json)
                    writtenConfigKeys += supportedKeys
                } catch (e: Exception) {
                    failedConfigKeys += values.keys
                    AppLog.put("写入配置载荷 $fileName 失败\n$e", e)
                }
        }
        val configEntries = configValuesByCategory[BackupConfig.configCategorySettings].orEmpty()
        val configFile = File(backupPath, "config.xml")
        if (configEntries.isNotEmpty()) {
            val xmlBuilder = StringBuilder()
            xmlBuilder.append("<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n")
            xmlBuilder.append("<map>\n")
            configEntries.forEach { (key, value) ->
                // WebDAV 密码属于加密配置，加密失败时必须终止备份，不能回退写入明文。
                val finalValue = if (key == PreferKey.webDavPassword) {
                    aes.encryptBase64(value.toString())
                } else value

                try {
                    val escapedKey = escapeXmlAttr(key)
                    when (finalValue) {
                        is String -> {
                            xmlBuilder.append("    <string name=\"$escapedKey\">${escapeXmlText(finalValue)}</string>\n")
                            writtenConfigKeys += key
                        }
                        is Int -> {
                            xmlBuilder.append("    <int name=\"$escapedKey\" value=\"$finalValue\" />\n")
                            writtenConfigKeys += key
                        }
                        is Long -> {
                            xmlBuilder.append("    <long name=\"$escapedKey\" value=\"$finalValue\" />\n")
                            writtenConfigKeys += key
                        }
                        is Float -> {
                            xmlBuilder.append("    <float name=\"$escapedKey\" value=\"$finalValue\" />\n")
                            writtenConfigKeys += key
                        }
                        is Boolean -> {
                            xmlBuilder.append("    <boolean name=\"$escapedKey\" value=\"$finalValue\" />\n")
                            writtenConfigKeys += key
                        }
                        is Set<*> -> {
                            if (finalValue.all { it is String }) {
                                xmlBuilder.append("    <set name=\"$escapedKey\">\n")
                                finalValue.map { it as String }.sorted().forEach { item ->
                                    xmlBuilder.append("        <string>${escapeXmlText(item)}</string>\n")
                                }
                                xmlBuilder.append("    </set>\n")
                                writtenConfigKeys += key
                            } else {
                                unsupportedConfigKeys += key
                            }
                        }
                        else -> unsupportedConfigKeys += key
                    }
                } catch (e: Exception) {
                    failedConfigKeys += key
                }
            }
            xmlBuilder.append("</map>")
            configFile.writeText(xmlBuilder.toString())
        } else {
            // 没有可备份的设置时不生成空载荷，避免清单显示一个不存在的配置类别。
            FileUtils.delete(configFile)
        }

        currentCoroutineContext().ensureActive()
        if (!BackupConfig.backupIgnoreReadConfig) {
            backupBackgrounds(backupPath)
        } else {
            FileUtils.delete(File(backupPath, backgroundDirName))
        }
        backupBubblePackages(backupPath)
        emitBackupProgress(BackupRestoreStage.GENERATE_MANIFEST)
        val missingManifestCategories = writeBackupManifest(backupPath, serverItemCount)
        if (missingManifestCategories.isNotEmpty()) {
            failedConfigKeys += configReportKeys.filter { key ->
                BackupConfig.configCategoryForKey(key) in missingManifestCategories
            }
        }
        val zipFileName = getNowZipFileName()
        emitBackupProgress(BackupRestoreStage.GENERATE_ZIP)
        val paths = (
            backupFileNames.map { File(backupPath, it) } +
                listOf(File(backupPath, BACKUP_MANIFEST_FILE_NAME)) +
                listOfNotNull(
                    File(backupPath, bubblePackagesDirName).takeIf { it.isDirectory },
                    File(backupPath, backgroundDirName).takeIf { it.isDirectory },
                    File(backupPath, configResourceDirName).takeIf { it.isDirectory },
                )
            )
            .filter { it.isFile || it.isDirectory }
            .map(File::getAbsolutePath)
        FileUtils.delete(zipFilePath)
        val backupFileName = if (backupSettingsGateway.currentSettings.onlyLatestBackup) {
            "backup.zip"
        } else {
            zipFileName
        }
        val zipped = ZipUtils.zipFiles(paths, zipFilePath)
        if (zipped) {
            ZipFile(zipFilePath).use { zip ->
                check(
                    zip.getEntry(BACKUP_MANIFEST_FILE_NAME) != null ||
                        zip.getEntry("config.xml") != null
                ) { "备份压缩包缺少清单或配置文件" }
            }
        }
        var localBackupCreated = false
        var webDavUploadSucceeded = false
        if (zipped) {
            if (mode == "both" || mode == "local") {
                emitBackupProgress(BackupRestoreStage.WRITE_LOCAL)
                try {
                    when {
                        path.isNullOrBlank() -> {
                            copyBackup(context.externalFiles, backupFileName)
                        }

                        path.isContentScheme() -> {
                            copyBackup(context, path.toUri(), backupFileName)
                        }

                        else -> {
                            copyBackup(File(path), backupFileName)
                        }
                    }
                    localBackupCreated = true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    localBackupError = e.localizedMessage ?: e::class.simpleName
                    AppLog.put("写入本地备份失败\n$e", e)
                }
            }
            if ((mode == "both" || mode == "webdav") && webDavFailureKind == null) {
                emitBackupProgress(BackupRestoreStage.UPLOAD_WEBDAV)
                try {
                    val backgrounds = if (BackupConfig.backupIgnoreReadConfig) {
                        emptyList()
                    } else {
                        readStyleGateway.allBackgroundImagePaths().map {
                            if (it.contains(File.separator)) File(it) else appCtx.externalFiles.getFile("bg", it)
                        }.filter { it.isFile }.distinctBy { it.name }
                    }
                    AppWebDav.backUpWebDav(
                        zipFileName,
                        backgrounds,
                        backupSettingsGateway.currentSettings.webDavBackupLimit,
                    )
                    webDavUploadSucceeded = true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    AppLog.put("上传备份至webdav失败\n$e", e)
                    webDavFailureKind = classifyWebDavFailure(e).kind
                    webDavError = e.localizedMessage ?: e::class.simpleName
                }
            }
        }
        val scan = if (zipped) BackupManifestScanner.scan(File(backupPath)) else null
        result = if (zipped) {
            val localBackupAttempted = mode == "both" || mode == "local"
            val webDavUploadAttempted = mode == "both" || mode == "webdav"
            val targetSucceeded = localBackupCreated || webDavUploadSucceeded
            BackupOperationResult(
                success = targetSucceeded,
                categories = scan?.categories.orEmpty().map { category ->
                    BackupCategoryResult(
                        categoryId = category.id,
                        itemCount = category.itemCount ?: category.files.size,
                        status = when (category.status) {
                            BACKUP_MANIFEST_STATUS_EMPTY -> BackupCategoryStatus.EMPTY
                            BACKUP_MANIFEST_STATUS_CONFIGURED -> BackupCategoryStatus.CONFIGURED
                            BACKUP_MANIFEST_STATUS_MISSING,
                            BACKUP_MANIFEST_STATUS_INVALID -> BackupCategoryStatus.FAILED
                            else -> BackupCategoryStatus.WRITTEN
                        },
                    )
                }.toImmutableList(),
                message = when {
                    !targetSucceeded -> appCtx.getString(R.string.backup_fail)
                    highlightResourceFailures > 0 -> appCtx.getString(R.string.backup_resource_warning)
                    else -> null
                },
                webDavFailureKind = webDavFailureKind,
                localBackupAttempted = localBackupAttempted,
                localBackupCreated = localBackupCreated,
                webDavUploadAttempted = webDavUploadAttempted,
                webDavUploadSucceeded = webDavUploadSucceeded,
                webDavName = zipFileName.takeIf { webDavUploadAttempted },
                localBackupError = localBackupError,
                webDavError = webDavError,
                configKeys = BackupConfigIntegrityChecker.check(
                    snapshotKeys = configReportKeys,
                    written = writtenConfigKeys + ReadSettings().toGatewayPrefMap().keys
                        .takeIf { readerSettingsWritten }.orEmpty(),
                    ignored = ignoredConfigKeys,
                    unsupported = unsupportedConfigKeys,
                    failed = failedConfigKeys,
                    requiredKeys = configReportKeys + ReadSettings().toGatewayPrefMap().keys,
                    defaultKeys = defaultPrefs.keys + ReadSettings().toGatewayPrefMap().keys,
                ),
            )
        } else {
            BackupOperationResult(success = false, message = appCtx.getString(R.string.backup_fail))
        }
        if (result.success &&
            (!result.localBackupAttempted || result.localBackupCreated) &&
            (!result.webDavUploadAttempted || result.webDavUploadSucceeded)
        ) {
            // 所有本次选中的目标全部完成后才推进自动备份时间，避免部分失败被跳过重试。
            LocalConfig.lastBackup = System.currentTimeMillis()
        }
        } catch (e: CancellationException) {
            cancelled = true
            throw e
        } finally {
            if (!cancelled) {
                emitBackupProgress(
                    BackupRestoreStage.COMPLETE,
                    failures = listOfNotNull(localBackupError, webDavError).size,
                )
            }
            // 异常或协程取消时也必须清理明文缓存目录与临时 zip，避免明文配置残留磁盘。
            clearCacheLocked()
        }
        currentCoroutineContext().ensureActive()
        return result
    }

    internal suspend fun backupConfigResources(configMap: MutableMap<String, Any>, path: String) {
        val resourceKeys = setOf(
            PreferKey.appFontPath,
            PreferKey.largeContainerBackgroundImageLight,
            PreferKey.largeContainerBackgroundImageDark,
            PreferKey.itemBackgroundImageLight,
            PreferKey.itemBackgroundImageDark,
            PreferKey.bgImage,
            PreferKey.bgImageN,
        )
        val targetDir = File(path, configResourceDirName)
        val copies = configMap.entries.mapNotNull { (key, rawValue) ->
            if ((key !in resourceKeys && !key.startsWith("navIcon")) ||
                !BackupConfig.keyIsNotIgnore(key, true)
            ) return@mapNotNull null
            val value = (rawValue as? String)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val uri = value.takeIf { it.startsWith("content://") }?.let(Uri::parse)
            val sourceFile = uri?.let { null } ?: File(value).takeIf { it.isFile }
            val sourceName = if (uri != null) {
                DocumentFile.fromSingleUri(appCtx, uri)?.name
                    ?: uri.lastPathSegment?.substringAfterLast('/')
            } else {
                sourceFile?.name
            }?.let(::sanitizeResourceFileName) ?: return@mapNotNull null
            val targetName = sanitizeResourceFileName("${key}_${sourceName}") ?: return@mapNotNull null
            val targetFile = BackupResourceMarkerPolicy.resolveSafeResourceFile(targetDir, targetName)
                ?: return@mapNotNull null
            Triple(key, targetName, ResourceCopyRequest(targetFile, uri, sourceFile))
        }
        val copied = copyResourcesConcurrently(copies) { (key, targetName, request) ->
            if (copyResource(request)) key to targetName else null
        }.filterNotNull()
        copied.forEach { (key, targetName) ->
            configMap[key] = "backup-resource:$targetName"
        }
        // 高亮规则可能已经向 resources/highlightRule 写入资源，绝不能整目录 delete(targetDir)。
        if (targetDir.isDirectory && targetDir.listFiles().isNullOrEmpty()) {
            FileUtils.delete(targetDir)
        }
    }

    internal fun sanitizeResourceFileName(rawName: String?): String? =
        BackupResourceMarkerPolicy.sanitizeResourceFileName(rawName)


    /** 备份高亮规则实际引用的字体和图片；只复制引用文件，不复制整个字体目录。 */
    private suspend fun backupHighlightResources(path: String): Int {
        val file = File(path, "highlightRule.json")
        if (!file.isFile) return 0
        val originalJson = file.readText()
        val requests = linkedMapOf<String, ResourceCopyRequest>()

        fun resolveRequest(
            field: String,
            sourcePath: String,
            index: Int,
            ruleId: String,
        ): Pair<String, ResourceCopyRequest>? {
            val sourceUri = sourcePath.takeIf { it.startsWith("content://") }?.let(Uri::parse)
            val sourceFile = sourceUri?.let { null } ?: File(sourcePath).takeIf { it.isFile }
            val sourceName = if (sourceUri != null) {
                DocumentFile.fromSingleUri(appCtx, sourceUri)?.name
                    ?: sourceUri.lastPathSegment?.substringAfterLast('/')
            } else {
                sourceFile?.name
            }?.takeIf { it.isNotBlank() } ?: return null
            val safeRuleId = ruleId.filter { it.isLetterOrDigit() || it == '-' || it == '_' }
                .ifBlank { "rule$index" }
            val safeFileName = sourceName.replace(Regex("[^A-Za-z0-9._-]"), "_")
            val relativePath = "highlightRule/${safeRuleId}_${field}_$safeFileName"
            return relativePath to ResourceCopyRequest(
                target = File(File(path, configResourceDirName), relativePath),
                uri = sourceUri,
                sourceFile = sourceFile,
            )
        }

        val collected = runCatching {
            BackupResourceMarkerPolicy.rewriteHighlightRuleResources(originalJson) { field, sourcePath, index, ruleId ->
                val (relativePath, request) = resolveRequest(field, sourcePath, index, ruleId)
                    ?: return@rewriteHighlightRuleResources null
                if (relativePath !in requests) requests[relativePath] = request
                null
            }
        }.isSuccess
        if (!collected) {
            AppLog.put("备份高亮规则资源失败")
            return 1
        }

        val copied = copyResourcesConcurrently(requests.entries.toList()) { (relativePath, request) ->
            relativePath.takeIf { copyResource(request) }
        }.filterNotNull().toSet()
        val failures = requests.size - copied.size
        val rewritten = runCatching {
            BackupResourceMarkerPolicy.rewriteHighlightRuleResources(originalJson) { field, sourcePath, index, ruleId ->
                resolveRequest(field, sourcePath, index, ruleId)
                    ?.first
                    ?.takeIf { it in copied }
            }
        }.getOrElse { error ->
            AppLog.put("备份高亮规则资源失败", error)
            return failures + 1
        }
        file.writeText(rewritten)
        return failures
    }

    private sealed interface ReaderResourceTarget {
        data class ReadMenuIcon(val key: String) : ReaderResourceTarget
        data class TitleBarIcon(val key: String) : ReaderResourceTarget
        data object BookmarkBadge : ReaderResourceTarget
    }

    /** 复制阅读菜单、顶栏和书签徽标引用的本地资源，并把备份内的引用改成稳定标记。 */
    private suspend fun backupReaderResources(path: String) {
        val settingsFile = File(path, BackupRestoreCategoryCatalog.readSettingsFileName)
        if (!settingsFile.isFile) return
        val references = buildList {
            ReadBookConfig.readMenuCustomIcons.forEach { (id, value) ->
                val safeId = if (
                    '/' !in id &&
                    BackupResourceMarkerPolicy.isSafeRelativeResourcePath("read_menu_icons/$id")
                ) {
                    id
                } else {
                    id.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "icon" }
                }
                add(Triple(ReaderResourceTarget.ReadMenuIcon(id), "read_menu_icons/$safeId", value))
            }
            ReadBookConfig.titleBarCustomIcons.forEach { (id, value) ->
                val safeId = if (
                    '/' !in id &&
                    BackupResourceMarkerPolicy.isSafeRelativeResourcePath("title_bar_icons/$id")
                ) {
                    id
                } else {
                    id.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "icon" }
                }
                add(Triple(ReaderResourceTarget.TitleBarIcon(id), "title_bar_icons/$safeId", value))
            }
            GlobalContext.get().get<ReadSettingsGateway>().currentSettings.bookmarkBadgeImage
                .takeIf { it.isNotBlank() }
                ?.let { source ->
                    val sourceUri = source.takeIf { it.startsWith("content://") }?.let(Uri::parse)
                    val rawName = if (sourceUri != null) {
                        DocumentFile.fromSingleUri(appCtx, sourceUri)?.name
                            ?: sourceUri.lastPathSegment?.substringAfterLast('/')
                    } else {
                        File(source).name
                    }
                    val safeName = rawName
                        ?.takeIf { it.isNotBlank() }
                        ?.replace(Regex("[^A-Za-z0-9._-]"), "_")
                        ?: "badge"
                    add(Triple(ReaderResourceTarget.BookmarkBadge, "bookmark_badge/$safeName", source))
                }
        }
        if (references.isEmpty()) return
        val resourceRoot = File(path, configResourceDirName)
        val copied = copyResourcesConcurrently(references) { (targetKey, relativePath, sourcePath) ->
            val sourceUri = sourcePath.takeIf { it.startsWith("content://") }?.let(Uri::parse)
            val sourceFile = sourceUri?.let { null } ?: File(sourcePath).takeIf { it.isFile }
            val target = BackupResourceMarkerPolicy.resolveSafeResourceFile(resourceRoot, relativePath)
                ?: return@copyResourcesConcurrently null
            if (copyResource(ResourceCopyRequest(target, sourceUri, sourceFile))) {
                targetKey to relativePath
            } else {
                null
            }
        }.filterNotNull()
        if (copied.isEmpty()) return
        val readMenuIconMarkers = linkedMapOf<String, String>()
        val titleBarIconMarkers = linkedMapOf<String, String>()
        var bookmarkBadgeMarker: String? = null
        copied.forEach { (targetKey, relativePath) ->
            when (targetKey) {
                is ReaderResourceTarget.ReadMenuIcon -> readMenuIconMarkers[targetKey.key] = relativePath
                is ReaderResourceTarget.TitleBarIcon -> titleBarIconMarkers[targetKey.key] = relativePath
                ReaderResourceTarget.BookmarkBadge -> bookmarkBadgeMarker = relativePath
            }
        }
        val rewritten = BackupResourceMarkerPolicy.rewriteReadSettingsResources(
            json = settingsFile.readText(),
            readMenuIconMarkers = readMenuIconMarkers,
            titleBarIconMarkers = titleBarIconMarkers,
            bookmarkBadgeMarker = bookmarkBadgeMarker,
        )
        settingsFile.writeText(rewritten)
    }

    /**
     * 写入用户层清单。清单只从实际生成的载荷文件推导，不把忽略项、永久排除项或恢复技术字段写入。
     * 旧备份没有该文件时，恢复扫描仍应按 [BackupRestoreCategoryCatalog] 做兼容判断。
     */
    private fun writeBackupManifest(path: String, serverItemCount: Int? = null): Set<String> {
        val root = File(path)
        val missingConfigCategories = linkedSetOf<String>()
        val categories = BackupRestoreCategoryCatalog.filesByCategory.mapNotNull { (category, files) ->
            if (category in BackupConfig.configCategoryIds) return@mapNotNull null
            val payloads = files.map { File(root, it) }.filter(File::isFile)
            if (payloads.isEmpty()) return@mapNotNull null
            val isConfig = category in BackupRestoreCategoryCatalog.configGroupCategoryIds
            val count = when {
                category == "server" -> serverItemCount
                category == "readSettings" -> payloads.firstOrNull {
                    it.name == BackupRestoreCategoryCatalog.readSettingsFileName
                }?.let(BackupManifestScanner::countReaderSettingsItems)
                else -> {
                    val counts = payloads.map(BackupManifestScanner::countPayloadItems)
                    if (counts.any { it == null }) null else if (isConfig) {
                        counts.count { it != 0 }
                    } else {
                        counts.filterNotNull().sum()
                    }
                }
            }
            BackupManifestCategory(
                id = category,
                status = when {
                    count == 0 -> BACKUP_MANIFEST_STATUS_EMPTY
                    isConfig -> BACKUP_MANIFEST_STATUS_CONFIGURED
                    else -> BACKUP_MANIFEST_STATUS_DATA
                },
                itemCount = count,
            )
        } + BackupManifestScanner.scanConfigCategories(root).map { category ->
            if (category.status == BACKUP_MANIFEST_STATUS_MISSING ||
                category.status == BACKUP_MANIFEST_STATUS_INVALID
            ) {
                missingConfigCategories += category.id
                AppLog.put("备份清单自检警告：配置类别 ${category.id} 载荷缺失或不可读")
            }
            BackupManifestCategory(category.id, category.status, category.itemCount)
        }

        val resourceCategories = buildList {
            fun addDirectoryCategory(id: String, dirName: String) {
                if (id == "backgroundResources" && BackupConfig.backupIgnoreReadConfig) {
                    return
                }
                val count = File(path, dirName)
                    .takeIf { it.isDirectory }
                    ?.walkTopDown()
                    ?.count { it.isFile }
                    ?: 0
                add(
                    BackupManifestCategory(
                        id = id,
                        status = if (count > 0) {
                            BACKUP_MANIFEST_STATUS_DATA
                        } else {
                            BACKUP_MANIFEST_STATUS_EMPTY
                        },
                        itemCount = count,
                    )
                )
            }
            BackupRestoreCategoryCatalog.resourceDirByCategoryId.forEach { (id, dirName) ->
                addDirectoryCategory(id, dirName)
            }
        }
        val manifest = BackupManifestDocument(
            appVersion = BuildConfig.VERSION_NAME,
            createdAt = System.currentTimeMillis(),
            categories = (categories + resourceCategories).distinctBy { it.id },
        )
        FileUtils.createFileIfNotExist(path + File.separator + BACKUP_MANIFEST_FILE_NAME)
            .writeText(BackupManifestCodec.toJson(manifest))
        return missingConfigCategories
    }

    /** 只复制阅读配置实际引用的背景图，按文件名复用，避免把整个用户目录放进备份。 */
    private suspend fun backupBackgrounds(path: String) = withContext(IO) {
        val target = File(path, backgroundDirName)
        FileUtils.delete(target)
        val copies = readStyleGateway.allBackgroundImagePaths().distinct().mapNotNull { value ->
            val uri = value.takeIf { it.startsWith("content://") }?.let(Uri::parse)
            val sourceFile = if (uri == null) {
                if (value.contains(File.separator)) File(value) else appCtx.externalFiles.getFile("bg", value)
            } else {
                null
            }
            val name = if (uri != null) {
                DocumentFile.fromSingleUri(appCtx, uri)?.name
                    ?: uri.lastPathSegment?.substringAfterLast('/')
            } else {
                sourceFile?.name
            }?.let(BackupResourceMarkerPolicy::sanitizeBackgroundFileName) ?: return@mapNotNull null
            val targetFile = BackupResourceMarkerPolicy.resolveSafeResourceFile(target, name)
                ?: return@mapNotNull null
            ResourceCopyRequest(targetFile, uri, sourceFile)
        }.associateBy { it.target.name }.values.toList()
        if (copies.isEmpty()) return@withContext
        val copied = copyResourcesConcurrently(copies) { copyResource(it) }.any { it }
        if (!copied) FileUtils.delete(target)
    }

    /**
     * 段评气泡包不在 [backupFileNames] 那批 json/xml 里，备份里保留整棵 `bubblePackages/` 目录
     * （与 Legado-Arc 的备份布局一致；旧版 `bubblePackages.zip` 仍可恢复）。
     * 只装本地包：内置的、temp、remote_cache 一律不进。
     */
    private suspend fun backupBubblePackages(backupPath: String) = withContext(IO) {
        val target = File(backupPath, bubblePackagesDirName)
        try {
            FileUtils.delete(target)
            val dirs = BubblePackageManager.localPackageDirs()
            if (dirs.isEmpty()) return@withContext
            target.mkdirs()
            copyResourcesConcurrently(dirs) { dir ->
                check(dir.copyRecursively(File(target, dir.name), overwrite = true)) {
                    "failed to copy ${dir.name}"
                }
            }
        } catch (e: CancellationException) {
            FileUtils.delete(target)
            throw e
        } catch (error: Exception) {
            AppLog.put("备份段评气泡出错\n${error.localizedMessage}", error)
            FileUtils.delete(target)
        }
    }

    private fun escapeXmlAttr(value: String): String = value
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")

    private fun escapeXmlText(value: String): String = value
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\r", "&#13;")

    private suspend fun writeListToJson(list: List<Any>, fileName: String, path: String) {
        currentCoroutineContext().ensureActive()
        withContext(IO) {
            val file = FileUtils.createFileIfNotExist(path + File.separator + fileName)
            file.outputStream().buffered().use {
                GSON.writeToOutputStream(it, list)
            }
            LogUtils.d(TAG, "阅读备份 $fileName 列表大小 ${list.size}，写入大小 ${file.length()}")
        }
    }

    private suspend fun copyBackup(context: Context, uri: Uri, fileName: String) {
        val directory = DocumentFile.fromTreeUri(context, uri)
            ?: throw NoStackTraceException("无法打开备份目录")
        val previous = directory.findFile(fileName)
        check(previous == null || previous.isFile) { "备份目标不是普通文件，已保留原内容" }
        saveBackupDocument(
            fileName, previous,
            create = { name ->
                val file = directory.createFile("application/zip", name)
                    ?: throw NoStackTraceException("无法创建备份文件")
                check(file.uri != previous?.uri) { "无法创建独立的备份文件" }
                file
            },
            write = { target, from ->
                val source = File(zipFilePath)
                val expected = from?.length() ?: source.length()
                val input = if (from == null) source.inputStream() else from.openInputStream()
                    ?: throw NoStackTraceException("无法读取原备份")
                val checksum = CRC32()
                val copied = CheckedInputStream(input, checksum).use { stream ->
                    val output = if (target === previous) {
                        context.contentResolver.openOutputStream(target.uri, "wt")
                    } else {
                        target.openOutputStream()
                    } ?: throw NoStackTraceException("无法写入备份文件")
                    output.use { stream.copyTo(it) }
                }
                val size = target.length()
                check((expected <= 0 || copied == expected) && (size <= 0 || copied == size)) {
                    "备份文件写入不完整"
                }
                // 提供方未报告大小或不能重命名时，重新读取验证，确保回滚副本可用。
                if (size <= 0 || from != null || target === previous) {
                    val stored = CRC32()
                    val length = target.openInputStream()?.use { stream ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        var total = 0L
                        while (true) {
                            val count = stream.read(buffer)
                            if (count < 0) break
                            stored.update(buffer, 0, count)
                            total += count
                        }
                        total
                    }
                    check(length == copied && stored.value == checksum.value) { "备份文件校验失败" }
                }
            },
            rename = DocumentFile::renameTo,
            delete = { if (!it.delete()) AppLog.put("备份临时文件未能清理：${it.name}") }
        )
    }

    private suspend fun copyBackup(rootFile: File, fileName: String) {
        rootFile.createFolderIfNotExist()
        val pending = File.createTempFile("backup-", ".tmp", rootFile)
        try {
            val source = File(zipFilePath)
            pending.outputStream().use { out -> source.inputStream().use { it.copyTo(out) } }
            check(pending.length() == source.length()) { "备份文件写入不完整" }
            currentCoroutineContext().ensureActive()
            // 临时文件与目标同目录。无法原子替换时保留旧包，避免直接截断它。
            Files.move(
                pending.toPath(), File(rootFile, fileName).toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING,
            )
        } catch (e: AtomicMoveNotSupportedException) {
            throw IOException("当前目录不支持安全替换备份，请选择其他备份目录", e)
        } catch (e: UnsupportedOperationException) {
            throw IOException("当前目录不支持安全替换备份，请选择其他备份目录", e)
        } finally {
            pending.delete()
        }
    }

    suspend fun clearCache() = BackupRestoreLock.withLock { clearCacheLocked() }

    private fun clearCacheLocked() {
        FileUtils.delete(backupPath)
        FileUtils.delete(zipFilePath)
    }
}

/**
 * 首次写入也先暂存。write 的来源为 null 时写入本次压缩包，否则复制旧文档。
 * 不支持重命名的提供方只能原地写入，开始之前必须已验证可供恢复的完整副本。
 */
internal suspend fun <T : Any> saveBackupDocument(
    fileName: String,
    previous: T?,
    create: (String) -> T,
    write: (target: T, from: T?) -> Unit,
    rename: (T, String) -> Boolean,
    delete: (T) -> Unit,
) {
    suspend fun createVerified(name: String, from: T? = null): T {
        val document = create(name)
        try {
            write(document, from)
            currentCoroutineContext().ensureActive()
            return document
        } catch (error: Exception) {
            delete(document)
            throw error
        }
    }

    val token = UUID.randomUUID()
    val pending = createVerified("pending-$token.zip")
    var moved = false
    try {
        if (previous == null) {
            moved = rename(pending, fileName)
            if (!moved) createVerified(fileName)
            return
        }

        val savedName = "previous-$token.zip"
        val renamed = rename(previous, savedName)
        val saved = if (renamed) previous else createVerified(savedName, previous)
        try {
            if (renamed) {
                moved = rename(pending, fileName)
                check(moved) { "备份文件重命名失败" }
            } else {
                write(previous, null)
            }
        } catch (error: Exception) {
            try {
                if (renamed) check(rename(saved, fileName)) else write(previous, saved)
            } catch (rollbackError: Exception) {
                error.addSuppressed(rollbackError)
                throw IOException("替换失败，原备份保存在 $savedName", error)
            }
            if (!renamed) delete(saved)
            throw error
        }
        delete(saved)
    } finally {
        if (!moved) delete(pending)
    }
}
