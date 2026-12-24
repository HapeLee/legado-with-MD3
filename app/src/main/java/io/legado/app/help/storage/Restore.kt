package io.legado.app.help.storage

import android.content.Context
import android.database.sqlite.SQLiteException
import android.net.Uri
import android.os.Environment
import androidx.core.net.toUri
import androidx.documentfile.provider.DocumentFile
import com.google.gson.JsonParser
import androidx.room.withTransaction
import io.legado.app.BuildConfig
import io.legado.app.R
import io.legado.app.constant.AppLog
import io.legado.app.constant.EventBus
import io.legado.app.constant.PreferKey
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookGroup
import io.legado.app.data.entities.BookMarking
import io.legado.app.data.entities.BookSeries
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.Bookmark
import io.legado.app.data.entities.DictRule
import io.legado.app.data.entities.HighlightRule
import io.legado.app.data.entities.HighlightTagRule
import io.legado.app.data.entities.HomepageCustomSet
import io.legado.app.data.entities.HomepageModule
import io.legado.app.data.entities.HttpTTS
import io.legado.app.data.entities.KeyboardAssist
import io.legado.app.data.entities.ReplaceRule
import io.legado.app.data.entities.RssSource
import io.legado.app.data.entities.RssStar
import io.legado.app.data.entities.RuleSub
import io.legado.app.data.entities.SearchKeyword
import io.legado.app.data.entities.Server
import io.legado.app.data.entities.TagGroupRule
import io.legado.app.data.entities.TxtTocRule
import io.legado.app.data.entities.readRecord.ReadRecord
import io.legado.app.data.entities.readRecord.ReadRecordDetail
import io.legado.app.data.entities.readRecord.ReadRecordIdentity
import io.legado.app.data.entities.readRecord.ReadRecordSession
import io.legado.app.data.repository.ReadRecordRepository
import io.legado.app.domain.gateway.AppLocaleGateway
import io.legado.app.domain.gateway.ReadSettingsGateway
import io.legado.app.domain.gateway.ReadStyleGateway
import io.legado.app.domain.model.BackupConfigKeyReport
import io.legado.app.domain.model.BackupRestoreProgress
import io.legado.app.domain.model.BackupRestoreStage
import io.legado.app.domain.model.RestoreMode
import io.legado.app.domain.model.settings.ReadSettings
import io.legado.app.domain.model.RestoreChangeStats
import io.legado.app.domain.model.RestoreFailureReason
import io.legado.app.domain.model.RestoreWarningReason
import io.legado.app.domain.model.RestoreOperationResult
import io.legado.app.domain.model.RestoreCategoryResult
import io.legado.app.domain.model.RestoreCategoryStatus
import io.legado.app.domain.model.RestorePreview
import io.legado.app.domain.model.readaloud.ReadAloudVoice
import io.legado.app.data.repository.HttpTtsRepository
import io.legado.app.data.entities.ReadAloudVoiceEntity
import io.legado.app.help.AppWebDav
import io.legado.app.help.DirectLinkUpload
import io.legado.app.help.LauncherIconHelp
import io.legado.app.help.book.ContentProcessor
import io.legado.app.help.book.isLocal
import io.legado.app.help.readaloud.speech.HttpTtsCatalogParser
import io.legado.app.help.book.upType
import io.legado.app.help.config.AppConfigStore
import io.legado.app.help.config.BubblePackageManager
import io.legado.app.help.crypto.digest
import io.legado.app.help.config.LocalConfig
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.help.config.SettingsWriter
import io.legado.app.help.config.ThemeConfigStore
import io.legado.app.help.config.parseReadStyleConfig
import io.legado.app.help.config.parseReadStyleConfigList
import io.legado.app.help.config.validateReadStyleConfigListForRestore
import io.legado.app.model.BookCover
import io.legado.app.model.localBook.LocalBook
import io.legado.app.ui.book.read.ConfigUpdateAction
import io.legado.app.ui.book.read.ReadConfigUpdateBus
import io.legado.app.utils.FileUtils
import io.legado.app.utils.GSON
import io.legado.app.utils.LogUtils
import io.legado.app.utils.externalFiles
import io.legado.app.utils.fromJsonArray
import io.legado.app.utils.fromJsonObject
import io.legado.app.utils.getFile
import io.legado.app.utils.getPrefString
import io.legado.app.utils.isContentScheme
import io.legado.app.utils.isJsonArray
import io.legado.app.utils.isUri
import io.legado.app.utils.openInputStream
import io.legado.app.utils.postEvent
import io.legado.app.utils.writeToOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.Dispatchers.Main
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableMap
import kotlinx.collections.immutable.toImmutableSet
import kotlinx.coroutines.withContext
import org.koin.core.component.KoinComponent
import org.koin.core.component.get
import splitties.init.appCtx
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.security.GeneralSecurityException
import java.util.UUID

/**
 * 恢复
 */
private typealias CategoryFingerprints = Map<String, Map<String, String>>

object Restore : KoinComponent {
    /** 执行恢复阶段的可取消操作，避免把协程取消误判为普通失败。 */
    private suspend inline fun <T> restoreRunCatching(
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

    private const val TAG = "Restore"
    // 阅读器当前只使用本地记录分区。旧版备份可能保留设备 Android ID，
    // 恢复时须归一化，否则同一本书会因 deviceId 不同而显示为两条记录。
    private const val LOCAL_READ_RECORD_DEVICE_ID = ""

    /** 若备份包外层多套了一层目录，自动向下解包一层到真正载荷根。 */
    internal fun normalizeBackupRoot(root: File): File {
        fun looksLikeBackupRoot(dir: File): Boolean =
            File(dir, BACKUP_MANIFEST_FILE_NAME).isFile ||
                File(dir, "config.xml").isFile ||
                BackupRestoreCategoryCatalog.allPayloadFileNames.any { File(dir, it).isFile } ||
                BackupRestoreCategoryCatalog.legacyFilesByCategory.values.flatten().any { File(dir, it).isFile }
        if (looksLikeBackupRoot(root)) return root
        val visibleEntries = root.listFiles()
            ?.filterNot { it.name.startsWith(".") || it.name == "__MACOSX" }
            .orEmpty()
        val singleDir = visibleEntries.singleOrNull()?.takeIf(File::isDirectory) ?: return root
        return if (looksLikeBackupRoot(singleDir)) singleDir else root
    }

    internal suspend fun previewUnzipped(path: String): RestorePreview {
        val scanRoot = normalizeBackupRoot(File(path))
        val scan = BackupManifestScanner.scan(scanRoot)
        val categories = scan.categories.associate { category ->
            category.id to (category.itemCount ?: 0)
        }
        return RestorePreview(
            legacyFormat = !scan.hasManifest,
            categories = categories.toImmutableMap(),
            applicationCounts = countApplicationCategories(emptySet()).toImmutableMap(),
            emptyCategories = scan.categories
                .filter { it.status == BACKUP_MANIFEST_STATUS_EMPTY }
                .mapTo(linkedSetOf()) { it.id }.toImmutableSet(),
            missingCategories = scan.categories
                .filter { it.status == BACKUP_MANIFEST_STATUS_MISSING }
                .mapTo(linkedSetOf()) { it.id }.toImmutableSet(),
            invalidCategories = scan.categories
                .filter { it.status == BACKUP_MANIFEST_STATUS_INVALID }
                .mapTo(linkedSetOf()) { it.id }.toImmutableSet(),
            ignoredCategories = scan.categories
                .filter { isRestoreCategoryIgnored(it.id) }
                .mapTo(linkedSetOf()) { it.id }.toImmutableSet(),
        )
    }

    /**
     * 仅解压并扫描备份，不执行任何恢复写入。
     * 预览与实际恢复共用 [BackupManifestScanner]，使用独立临时目录避免持有全局锁并支持取消。
     */
    suspend fun preview(
        context: Context,
        uri: Uri,
        operationId: String? = null,
    ): RestorePreview {
        val resolvedOperationId = operationId ?: UUID.randomUUID().toString()
        val previewDir = File(appCtx.cacheDir, "backup-preview-$resolvedOperationId")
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
            scopeContext.ensureActive()
            if (uri.isContentScheme()) {
                val input = DocumentFile.fromSingleUri(context, uri)?.openInputStream()
                    ?: throw FileNotFoundException("无法打开备份文件")
                input.use {
                    BackupZipExtractor.extract(it, previewDir) {
                        scopeContext.ensureActive()
                    }
                }
            } else {
                val filePath = uri.path?.takeIf { it.isNotBlank() }
                    ?: throw FileNotFoundException("无法打开备份文件")
                File(filePath).inputStream().use {
                    BackupZipExtractor.extract(it, previewDir) {
                        scopeContext.ensureActive()
                    }
                }
            }
            scopeContext.ensureActive()
            BackupRestoreProgressBus.emit(
                BackupRestoreProgress(
                    operationId = resolvedOperationId,
                    stage = BackupRestoreStage.READ_BACKUP,
                    current = 2,
                    total = 3,
                )
            )
            return previewUnzipped(previewDir.absolutePath).also {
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

    suspend fun restore(context: Context, uri: Uri): RestoreOperationResult {
        return restore(context, uri, RestoreMode.USE_BACKUP, emptySet())
    }

    suspend fun restore(
        context: Context,
        uri: Uri,
        mode: RestoreMode,
        selectedCategories: Set<String> = emptySet(),
        categoryModes: Map<String, RestoreMode> = emptyMap(),
        operationId: String? = null,
    ): RestoreOperationResult {
        return BackupRestoreLock.withLock {
            val resolvedOperationId = operationId ?: UUID.randomUUID().toString()
            val stagingDir = File(context.cacheDir, "restore-$resolvedOperationId")
            var completeEmitted = false
            var cancelled = false
            LogUtils.d(TAG, "开始恢复备份 uri:$uri")
            BackupRestoreProgressBus.emit(
                BackupRestoreProgress(
                    operationId = resolvedOperationId,
                    stage = BackupRestoreStage.PREPARE,
                )
            )
            try {
                val scopeContext = currentCoroutineContext()
                val unzipResult = restoreRunCatching {
                    // 只读取本次解压的独立暂存目录，防止上次中断后残留的文件混入恢复。
                    FileUtils.delete(stagingDir)
                    if (uri.isContentScheme()) {
                        val input = DocumentFile.fromSingleUri(context, uri)?.openInputStream()
                            ?: throw FileNotFoundException("无法打开备份文件")
                        input.use {
                            BackupZipExtractor.extract(it, stagingDir) {
                                scopeContext.ensureActive()
                            }
                        }
                    } else {
                        val filePath = uri.path?.takeIf { it.isNotBlank() }
                            ?: throw FileNotFoundException("无法打开备份文件")
                        File(filePath).inputStream().use {
                            BackupZipExtractor.extract(it, stagingDir) {
                                scopeContext.ensureActive()
                            }
                        }
                    }
                }.onFailure {
                    AppLog.put("复制解压文件出错\n${it.localizedMessage}", it)
                }
                unzipResult.getOrElse { error -> throw error }
                BackupRestoreProgressBus.emit(
                    BackupRestoreProgress(
                        operationId = resolvedOperationId,
                        stage = BackupRestoreStage.READ_BACKUP,
                    )
                )
                val result = restoreUnzipped(
                    stagingDir.absolutePath,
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
                stagingDir.deleteRecursively()
            }
        }
    }

    internal suspend fun restoreUnzipped(path: String): RestoreOperationResult {
        return restoreUnzipped(path, RestoreMode.USE_BACKUP, emptySet())
    }

    internal suspend fun restoreUnzipped(
        path: String,
        mode: RestoreMode,
        selectedCategories: Set<String> = emptySet(),
        categoryModes: Map<String, RestoreMode> = emptyMap(),
        operationId: String = UUID.randomUUID().toString(),
    ): RestoreOperationResult {
        currentCoroutineContext().ensureActive()
        // 空文件或非 ZIP 输入也可能正常读到流末尾。兼容只含部分项目的旧备份。
        val root = normalizeBackupRoot(File(path))
        val hasBackup = File(root, BACKUP_MANIFEST_FILE_NAME).let { it.isFile && it.length() > 0 } ||
            (Backup.backupFileNames +
                BackupRestoreCategoryCatalog.legacyFilesByCategory.values.flatten() +
                Backup.legacyBubblePackagesFileName
                ).any { name ->
                val file = File(root, name)
                file.isFile && file.length() > 0
            } || File(root, Backup.bubblePackagesDirName).walkTopDown().any { it.isFile && it.length() > 0 }
        require(hasBackup) { appCtx.getString(R.string.invalid_format) }
        return restore(root.absolutePath, mode, selectedCategories, categoryModes, operationId)
    }

    private fun isSelected(category: String, selectedCategories: Set<String>): Boolean =
        selectedCategories.isEmpty() || category in selectedCategories

    private fun writeSnapshotListToFile(
        dir: File,
        key: String,
        items: List<Any>,
        savedKeys: MutableSet<String>,
    ) {
        dir.mkdirs()
        val file = File(dir, "$key.json")
        file.outputStream().buffered().use { output ->
            GSON.writeToOutputStream(output, items)
        }
        savedKeys += key
    }

    private data class CategorySnapshot(
        val fingerprints: Map<String, String>,
        val itemCount: Int,
    )

    /**
     * 按单个类别流式采集轻量 SHA-256 指纹与当前应用项数，避免把整库实体序列化成几十 MB JSON 驻留内存，
     * 同时消除恢复前后各扫一次的重复读取；
     * 若当前类别处于 [RestoreMode.KEEP_APPLICATION]，顺便流式落盘到临时目录供导入后回写本机记录。
     */
    private suspend fun captureCategorySnapshot(
        category: String,
        saveKeepSnapshotDir: File? = null,
        savedKeepKeys: MutableSet<String>? = null,
    ): CategorySnapshot {
        val result = linkedMapOf<String, String>()
        var itemCount = 0
        fun captureList(
            snapshotKey: String,
            items: List<Any>,
            saveForKeep: Boolean = true,
            countItem: Boolean = true,
        ) {
            RestoreChangeStatsCalculator.collectListFingerprints(category, snapshotKey, items, result)
            if (countItem) itemCount += items.size
            if (saveForKeep && saveKeepSnapshotDir != null && savedKeepKeys != null) {
                writeSnapshotListToFile(saveKeepSnapshotDir, snapshotKey, items, savedKeepKeys)
            }
        }
        when (category) {
            "bookshelf" -> captureList("bookshelf", appDb.bookDao.all)
            "bookmark" -> {
                captureList("bookmark", appDb.bookmarkDao.all)
                captureList("bookMarking", appDb.bookMarkingDao.all)
            }
            "bookGroup" -> captureList("bookGroup", appDb.bookGroupDao.all)
            "bookSeries" -> captureList("bookSeries", appDb.bookSeriesDao.all())
            "bookSource" -> captureList("bookSource", appDb.bookSourceDao.all)
            "rssSource" -> captureList("rssSource", appDb.rssSourceDao.all)
            "rssStar" -> captureList("rssStar", appDb.rssStarDao.all)
            "replaceRule" -> captureList("replaceRule", appDb.replaceRuleDao.all)
            "searchHistory" -> captureList("searchHistory", appDb.searchKeywordDao.all)
            "sourceSub" -> captureList("sourceSub", appDb.ruleSubDao.all)
            "txtTocRule" -> captureList("txtTocRule", appDb.txtTocRuleDao.all)
            "dictRule" -> captureList("dictRule", appDb.dictRuleDao.all)
            "keyboardAssists" -> captureList("keyboardAssists", appDb.keyboardAssistsDao.all)
            "homepageModules" -> captureList("homepageModules", appDb.homepageModuleDao.getAll())
            "homepageCustomSets" -> captureList("homepageCustomSets", appDb.homepageCustomSetDao.getAll())
            "highlightRule" -> captureList("highlightRule", appDb.highlightRuleDao.getAll())
            "highlightTagRule" -> captureList("highlightTagRule", appDb.highlightTagRuleDao.getAll())
            "tagGroupRule" -> captureList("tagGroupRule", appDb.tagGroupRuleDao.getAll())
            "httpTTS" -> {
                val ttsSnapshot = get<HttpTtsRepository>().backupSnapshot()
                captureList("httpTTS", ttsSnapshot.sources)
                captureList("httpTtsVoices", ttsSnapshot.voices, countItem = true)
            }
            "server" -> captureList("server", appDb.serverDao.all)
            "readRecord" -> {
                captureList("readRecord", appDb.readRecordDao.all, saveForKeep = false)
                captureList("readRecordDetail", appDb.readRecordDao.allDetail, saveForKeep = false)
                captureList("readRecordSession", appDb.readRecordDao.allSession, saveForKeep = false)
            }
            in BackupConfig.configCategoryIds -> {
                val values = AppConfigStore.preferences.asMap()
                    .entries
                    .associate { it.key.name to it.value }
                    .filterKeys {
                        !BackupConfig.isReadSettingsKey(it) &&
                            BackupConfig.keyIsNotIgnore(it, false) &&
                            BackupConfig.configCategoryForKey(it) == category
                    }
                itemCount = values.size
                RestoreChangeStatsCalculator.collectMapFingerprints(category, values, result)
                if (category == BackupConfig.configCategoryTheme) {
                    val themes = ThemeConfigStore.snapshotConfigs()
                    itemCount += themes.size
                    RestoreChangeStatsCalculator.collectListFingerprints(
                        category = category,
                        snapshotKey = "themeConfigExtras",
                        items = themes,
                        target = result,
                    )
                }
                if (category == BackupConfig.configCategoryCover) {
                    BookCover.getConfig()?.let { config ->
                        itemCount += 1
                        RestoreChangeStatsCalculator.collectJsonText(
                            category = category,
                            snapshotKey = "coverConfigExtras",
                            text = GSON.toJson(config),
                            target = result,
                        )
                    }
                }
            }
            "readSettings" -> {
                val currentReadSettings = get<ReadSettingsGateway>().currentSettings
                val readSettingsTree = GSON.toJsonTree(currentReadSettings)
                val settingsCount = readSettingsTree
                    .takeIf { it.isJsonObject }
                    ?.asJsonObject
                    ?.entrySet()
                    ?.size
                    ?: 0
                RestoreChangeStatsCalculator.collectJsonText(
                    category = "readSettings",
                    snapshotKey = "readSettings",
                    text = readSettingsTree.toString(),
                    target = result,
                )
                val stylesFile = File(ReadBookConfig.configFilePath).takeIf(File::isFile)
                val stylesText = stylesFile?.readText() ?: get<ReadStyleGateway>().exportConfigsJson()
                RestoreChangeStatsCalculator.collectJsonText(
                    category = "readSettings",
                    snapshotKey = "readSettingsStyles",
                    text = stylesText,
                    target = result,
                )
                val shareFile = File(ReadBookConfig.shareConfigFilePath).takeIf(File::isFile)
                val shareText = shareFile?.readText()
                    ?: runCatching { get<ReadStyleGateway>().exportShareConfigJson() }.getOrNull()
                shareText?.let { share ->
                    RestoreChangeStatsCalculator.collectJsonText(
                        category = "readSettings",
                        snapshotKey = "readSettingsShareStyle",
                        text = share,
                        target = result,
                    )
                }
                itemCount = settingsCount + ReadBookConfig.configCount + if (shareText != null) 1 else 0
            }
            "directLinkUploadRule" -> {
                DirectLinkUpload.getConfig()?.let { config ->
                    itemCount = 1
                    RestoreChangeStatsCalculator.collectJsonText(
                        category = "directLinkUploadRule",
                        snapshotKey = "directLinkUploadRule",
                        text = GSON.toJson(config),
                        target = result,
                    )
                }
            }
            "backgroundResources" -> {
                val snapshot = resourceTreeSnapshot(appCtx.externalFiles.getFile("bg"))
                itemCount = snapshot.size
                RestoreChangeStatsCalculator.collectMapFingerprints(
                    snapshotKey = "backgroundResources",
                    values = snapshot,
                    target = result,
                )
            }
            "configResources" -> {
                val snapshot = resourceTreeSnapshot(appCtx.externalFiles.getFile("config-resources"))
                itemCount = snapshot.size
                RestoreChangeStatsCalculator.collectMapFingerprints(
                    snapshotKey = "configResources",
                    values = snapshot,
                    target = result,
                )
            }
            "bubblePackages" -> {
                val snapshot = resourceTreeSnapshot(BubblePackageManager.rootDir)
                itemCount = snapshot.size
                RestoreChangeStatsCalculator.collectMapFingerprints(
                    snapshotKey = "bubblePackages",
                    values = snapshot,
                    target = result,
                )
            }
        }
        return CategorySnapshot(result, itemCount)
    }

    private fun resourceFileCount(root: File): Int =
        if (root.isDirectory) {
            root.walkTopDown().count { it.isFile }
        } else {
            0
        }

    /** 资源跳过复制前用大小和 SHA-256 确认内容一致，避免同大小文件被误判为未变化。 */
    private fun resourceFilesEqual(source: File, target: File): Boolean {
        if (!source.isFile || !target.isFile || source.length() != target.length()) return false
        return runCatching {
            source.inputStream().use { sourceInput ->
                target.inputStream().use { targetInput ->
                    digest("SHA-256", sourceInput).contentEquals(digest("SHA-256", targetInput))
                }
            }
        }.getOrDefault(false)
    }

    /** 已经一致的资源不重复读写；返回是否实际复制。 */
    private fun copyResourceIfChanged(source: File, target: File): Boolean {
        if (resourceFilesEqual(source, target)) return false
        target.parentFile?.mkdirs()
        source.copyTo(target, overwrite = true)
        return true
    }

    /** 同步一个资源目录；保留或按子集恢复时只覆盖匹配文件，全量清空模式才删除备份中不存在的旧文件。 */
    private fun restoreResourceDirectory(
        sourceDir: File,
        targetDir: File,
        removeMissing: Boolean,
        includePaths: Set<String>? = null,
    ) {
        if (!sourceDir.isDirectory && (!removeMissing || includePaths != null)) return
        val sourceFiles = if (sourceDir.isDirectory) {
            sourceDir.walkTopDown()
                .filter(File::isFile)
                .mapNotNull { source ->
                    val relative = sourceDir.toPath().relativize(source.toPath())
                        .toString()
                        .replace(File.separatorChar, '/')
                    if (includePaths == null || relative in includePaths) {
                        relative to source
                    } else {
                        null
                    }
                }
                .toMap()
        } else {
            emptyMap()
        }
        sourceFiles.forEach { (relative, source) ->
            copyResourceIfChanged(source, File(targetDir, relative))
        }
        if (removeMissing && includePaths == null && targetDir.isDirectory) {
            targetDir.walkTopDown()
                .filter(File::isFile)
                .toList()
                .forEach { target ->
                    val relative = targetDir.toPath().relativize(target.toPath())
                        .toString()
                        .replace(File.separatorChar, '/')
                    if (relative !in sourceFiles) {
                        target.delete()
                    }
                }
            targetDir.walkBottomUp()
                .filter { it.isDirectory && it != targetDir && it.listFiles().isNullOrEmpty() }
                .forEach(File::delete)
        }
    }

    private fun resourceContentSnapshot(root: File): Map<String, String> {
        if (!root.isDirectory) return emptyMap()
        return root.walkTopDown()
            .filter(File::isFile)
            .filter { file ->
                val relative = root.toPath().relativize(file.toPath())
                relative.none { segment -> segment.toString().startsWith(".") } &&
                    !(root.name == "bubblePackages" &&
                        relative.firstOrNull()?.toString() in setOf("temp", "remote_cache"))
            }
            .associate { file ->
                val relative = root.toPath().relativize(file.toPath())
                    .toString()
                    .replace(File.separatorChar, '/')
                val fingerprint = runCatching {
                    file.inputStream().use { input ->
                        digest("SHA-256", input).joinToString(",")
                    }
                }.getOrDefault("unreadable")
                relative to "${file.length()}:$fingerprint"
            }
    }

    /**
     * 资源变更统计使用大小和修改时间生成轻量指纹。
     *
     * 这里不读取文件正文，避免大资源目录在恢复前后各做一次完整哈希扫描，拖慢备份和恢复。
     */
    private fun resourceTreeSnapshot(root: File): Map<String, String> {
        if (!root.isDirectory) return emptyMap()
        return root.walkTopDown()
            .filter(File::isFile)
            .filter { file ->
                val relative = root.toPath().relativize(file.toPath())
                relative.none { segment -> segment.toString().startsWith(".") } &&
                    !(root.name == "bubblePackages" &&
                        relative.firstOrNull()?.toString() in setOf("temp", "remote_cache"))
            }
            .associate { file ->
                val relative = root.toPath().relativize(file.toPath())
                    .toString()
                    .replace(File.separatorChar, '/')
                relative to "${file.length()}:${file.lastModified()}"
            }
    }
    /** 阅读排版样式两个运行时文件一起提交；写入前校验兼容格式，任一失败时回滚，避免读取到半套样式。 */
    private suspend fun <T> restoreReaderStyleFiles(
        stylesJson: String?,
        shareStyleJson: String?,
        allowEmptyStyles: Boolean = false,
        commit: suspend () -> T,
    ): T {
        if (stylesJson == null && shareStyleJson == null) return commit()
        stylesJson?.let {
            if (allowEmptyStyles) {
                parseReadStyleConfigList(GSON, it).getOrThrow()
            } else {
                validateReadStyleConfigListForRestore(GSON, it).getOrThrow()
            }
        }
        shareStyleJson?.let {
            parseReadStyleConfig(GSON, it).getOrThrow()
        }
        val stylesFile = File(ReadBookConfig.configFilePath)
        val shareFile = File(ReadBookConfig.shareConfigFilePath)
        val originalStyles = stylesFile.takeIf(File::isFile)?.readText()
        val originalShare = shareFile.takeIf(File::isFile)?.readText()
        try {
            stylesJson?.let { stylesFile.writeText(it) }
            shareStyleJson?.let { shareFile.writeText(it) }
            return commit()
        } catch (e: Exception) {
            runCatching {
                if (originalStyles == null) stylesFile.delete() else stylesFile.writeText(originalStyles)
                if (originalShare == null) shareFile.delete() else shareFile.writeText(originalShare)
            }
            throw e
        }
    }

    private inline fun <reified T> readSnapshotListFromFile(
        dir: File,
        key: String,
        savedKeys: Set<String>,
    ): List<T>? {
        if (key !in savedKeys) return null
        val file = File(dir, "$key.json")
        if (!file.isFile) return null
        return FileInputStream(file).use { input ->
            GSON.fromJsonArray<T>(input).getOrThrow()
        }
    }

    private suspend fun restoreApplicationSnapshot(
        snapshotDir: File,
        savedKeys: Set<String>,
        excludedBookUrls: Set<String> = emptySet(),
        onCategoryFailure: (String, Throwable) -> Unit = { _, _ -> },
    ) {
        suspend fun restoreTable(category: String, block: suspend () -> Unit) {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                onCategoryFailure(category, e)
            }
        }
        if ("bookshelf" in savedKeys) {
            restoreTable("bookshelf") {
                readSnapshotListFromFile<Book>(snapshotDir, "bookshelf", savedKeys)
                    ?.filterNot { it.bookUrl in excludedBookUrls }
                    ?.takeIf { it.isNotEmpty() }
                    ?.let { values -> appDb.bookDao.insert(*values.toTypedArray()) }
            }
        }
        if ("bookmark" in savedKeys || "bookMarking" in savedKeys) {
            restoreTable("bookmark") {
                readSnapshotListFromFile<Bookmark>(snapshotDir, "bookmark", savedKeys)
                    ?.let { values -> appDb.bookmarkDao.insert(*values.toTypedArray()) }
                readSnapshotListFromFile<BookMarking>(snapshotDir, "bookMarking", savedKeys)
                    ?.let { values -> appDb.bookMarkingDao.insert(*values.toTypedArray()) }
            }
        }
        if ("bookGroup" in savedKeys) {
            restoreTable("bookGroup") {
                readSnapshotListFromFile<BookGroup>(snapshotDir, "bookGroup", savedKeys)
                    ?.let { values -> appDb.bookGroupDao.insert(*values.toTypedArray()) }
            }
        }
        if ("bookSeries" in savedKeys) {
            restoreTable("bookSeries") {
                readSnapshotListFromFile<BookSeries>(snapshotDir, "bookSeries", savedKeys)
                    ?.filter { series -> !series.name.isNullOrBlank() }
                    ?.forEach { series -> appDb.bookSeriesDao.upsert(series) }
            }
        }
        if ("bookSource" in savedKeys) {
            restoreTable("bookSource") {
                readSnapshotListFromFile<BookSource>(snapshotDir, "bookSource", savedKeys)
                    ?.let { values -> appDb.bookSourceDao.insert(*values.toTypedArray()) }
            }
        }
        if ("rssSource" in savedKeys) {
            restoreTable("rssSource") {
                readSnapshotListFromFile<RssSource>(snapshotDir, "rssSource", savedKeys)
                    ?.let { values -> appDb.rssSourceDao.insert(*values.toTypedArray()) }
            }
        }
        if ("rssStar" in savedKeys) {
            restoreTable("rssStar") {
                readSnapshotListFromFile<RssStar>(snapshotDir, "rssStar", savedKeys)
                    ?.let { values -> appDb.rssStarDao.insert(*values.toTypedArray()) }
            }
        }
        if ("replaceRule" in savedKeys) {
            restoreTable("replaceRule") {
                readSnapshotListFromFile<ReplaceRule>(snapshotDir, "replaceRule", savedKeys)
                    ?.let { values ->
                        appDb.replaceRuleDao.insert(*values.toTypedArray())
                        ContentProcessor.upReplaceRules()
                    }
            }
        }
        if ("searchHistory" in savedKeys) {
            restoreTable("searchHistory") {
                readSnapshotListFromFile<SearchKeyword>(snapshotDir, "searchHistory", savedKeys)
                    ?.let { values -> appDb.searchKeywordDao.insert(*values.toTypedArray()) }
            }
        }
        if ("sourceSub" in savedKeys) {
            restoreTable("sourceSub") {
                readSnapshotListFromFile<RuleSub>(snapshotDir, "sourceSub", savedKeys)
                    ?.let { values -> appDb.ruleSubDao.insert(*values.toTypedArray()) }
            }
        }
        if ("txtTocRule" in savedKeys) {
            restoreTable("txtTocRule") {
                readSnapshotListFromFile<TxtTocRule>(snapshotDir, "txtTocRule", savedKeys)
                    ?.let { values -> appDb.txtTocRuleDao.insert(*values.toTypedArray()) }
            }
        }
        if ("dictRule" in savedKeys) {
            restoreTable("dictRule") {
                readSnapshotListFromFile<DictRule>(snapshotDir, "dictRule", savedKeys)
                    ?.let { values -> appDb.dictRuleDao.insert(*values.toTypedArray()) }
            }
        }
        if ("keyboardAssists" in savedKeys) {
            restoreTable("keyboardAssists") {
                readSnapshotListFromFile<KeyboardAssist>(snapshotDir, "keyboardAssists", savedKeys)
                    ?.let { values -> appDb.keyboardAssistsDao.insert(*values.toTypedArray()) }
            }
        }
        if ("homepageModules" in savedKeys) {
            restoreTable("homepageModules") {
                readSnapshotListFromFile<HomepageModule>(snapshotDir, "homepageModules", savedKeys)
                    ?.let { values -> appDb.homepageModuleDao.upsertAll(values) }
            }
        }
        if ("homepageCustomSets" in savedKeys) {
            restoreTable("homepageCustomSets") {
                readSnapshotListFromFile<HomepageCustomSet>(snapshotDir, "homepageCustomSets", savedKeys)
                    ?.let { values -> appDb.homepageCustomSetDao.insertAll(values) }
            }
        }
        if ("highlightRule" in savedKeys) {
            restoreTable("highlightRule") {
                readSnapshotListFromFile<HighlightRule>(snapshotDir, "highlightRule", savedKeys)
                    ?.let { values -> appDb.highlightRuleDao.insertAll(values) }
            }
        }
        if ("highlightTagRule" in savedKeys) {
            restoreTable("highlightTagRule") {
                readSnapshotListFromFile<HighlightTagRule>(snapshotDir, "highlightTagRule", savedKeys)
                    ?.let { values -> appDb.highlightTagRuleDao.insert(*values.toTypedArray()) }
            }
        }
        if ("tagGroupRule" in savedKeys) {
            restoreTable("tagGroupRule") {
                readSnapshotListFromFile<TagGroupRule>(snapshotDir, "tagGroupRule", savedKeys)
                    ?.let { values -> appDb.tagGroupRuleDao.insert(*values.toTypedArray()) }
            }
        }
        if ("httpTTS" in savedKeys) {
            restoreTable("httpTTS") {
                val sources = readSnapshotListFromFile<HttpTTS>(snapshotDir, "httpTTS", savedKeys)
                val voices = readSnapshotListFromFile<ReadAloudVoiceEntity>(snapshotDir, "httpTtsVoices", savedKeys)
                if (sources != null) {
                    appDb.withTransaction {
                        appDb.httpTTSDao.insert(*sources.toTypedArray())
                        if (voices != null) {
                            val restoredIds = sources.mapTo(mutableSetOf()) { it.id.toString() }
                            restoredIds.forEach { appDb.readAloudVoiceDao.deleteHttpVoices(it) }
                            appDb.readAloudVoiceDao.upsertVoices(
                                voices.filter {
                                    it.engineType == ReadAloudVoice.ENGINE_HTTP && it.engineId in restoredIds
                                }
                            )
                        }
                    }
                }
            }
        }
        if ("server" in savedKeys) {
            restoreTable("server") {
                readSnapshotListFromFile<Server>(snapshotDir, "server", savedKeys)
                    ?.let { values -> appDb.serverDao.insert(*values.toTypedArray()) }
            }
        }
    }

    private inline fun <reified T> canParseJsonArrayFile(file: File): Boolean =
        file.isFile && runCatching {
            FileInputStream(file).use { input -> GSON.fromJsonArray<T>(input).getOrThrow() }
            true
        }.getOrDefault(false)

    private inline fun <reified T> canParseOptionalJsonArrayFile(file: File): Boolean =
        !file.isFile || canParseJsonArrayFile<T>(file)

    /** 清空前校验关键载荷结构，防止解密失败或格式损坏的备份先删本机数据再恢复失败。 */
    private fun canSafelyClearCategory(
        category: String,
        root: File,
        aes: BackupAES,
        manifestStatus: String? = null,
    ): Boolean = when (category) {
        "bookshelf" -> canParseJsonArrayFile<Book>(File(root, "bookshelf.json"))
        "bookmark" -> {
            val bookmarkFile = File(root, "bookmark.json")
            val markingFile = File(root, "bookMarking.json")
            (bookmarkFile.isFile || markingFile.isFile) &&
                canParseOptionalJsonArrayFile<Bookmark>(bookmarkFile) &&
                canParseOptionalJsonArrayFile<BookMarking>(markingFile)
        }
        "bookGroup" -> canParseJsonArrayFile<BookGroup>(File(root, "bookGroup.json"))
        "bookSeries" -> canParseJsonArrayFile<BookSeries>(File(root, "bookSeries.json"))
        "bookSource" -> canParseJsonArrayFile<BookSource>(File(root, "bookSource.json"))
        "rssSource" -> canParseJsonArrayFile<RssSource>(File(root, "rssSources.json"))
        "rssStar" -> canParseJsonArrayFile<RssStar>(File(root, "rssStar.json"))
        "replaceRule" -> canParseJsonArrayFile<ReplaceRule>(File(root, "replaceRule.json"))
        "searchHistory" -> canParseJsonArrayFile<SearchKeyword>(File(root, "searchHistory.json"))
        "sourceSub" -> canParseJsonArrayFile<RuleSub>(File(root, "sourceSub.json"))
        "txtTocRule" -> canParseJsonArrayFile<TxtTocRule>(File(root, "txtTocRule.json"))
        "httpTTS" -> runCatching {
            val sourceFile = File(root, "httpTTS.json")
            if (!sourceFile.isFile) return@runCatching false
            val sources = FileInputStream(sourceFile).use { GSON.fromJsonArray<HttpTTS>(it).getOrThrow() }
            val drafts = HttpTtsCatalogParser.parseList(sourceFile.readText())
            if (drafts.size != sources.size) return@runCatching false
            canParseOptionalJsonArrayFile<ReadAloudVoiceEntity>(File(root, "httpTtsVoices.json"))
        }.getOrDefault(false)
        "dictRule" -> canParseJsonArrayFile<DictRule>(File(root, "dictRule.json"))
        "keyboardAssists" -> canParseJsonArrayFile<KeyboardAssist>(File(root, "keyboardAssists.json"))
        "homepageModules" -> canParseJsonArrayFile<HomepageModule>(File(root, "homepageModules.json"))
        "homepageCustomSets" -> canParseJsonArrayFile<HomepageCustomSet>(File(root, "homepageCustomSets.json"))
        "highlightRule" -> canParseJsonArrayFile<HighlightRule>(File(root, "highlightRule.json"))
        "highlightTagRule" -> canParseJsonArrayFile<HighlightTagRule>(File(root, "highlightTagRule.json"))
        "tagGroupRule" -> canParseJsonArrayFile<TagGroupRule>(File(root, "tagGroupRule.json"))
        "readRecord" -> {
            val mainFile = File(root, "readRecord.json")
            val detailFile = File(root, "readRecordDetail.json")
            val sessionFile = File(root, "readRecordSession.json")
            (mainFile.isFile || detailFile.isFile || sessionFile.isFile) &&
                canParseOptionalJsonArrayFile<ReadRecord>(mainFile) &&
                canParseOptionalJsonArrayFile<ReadRecordDetail>(detailFile) &&
                canParseOptionalJsonArrayFile<ReadRecordSession>(sessionFile)
        }
        "directLinkUploadRule" -> {
            val file = File(root, DirectLinkUpload.ruleFileName)
            file.isFile && runCatching {
                val rule = GSON.fromJsonObject<DirectLinkUpload.Rule>(file.readText()).getOrThrow()
                @Suppress("SENSELESS_COMPARISON")
                rule.uploadUrl != null && rule.downloadUrlRule != null && rule.summary != null
            }.getOrDefault(false)
        }
        "server" -> runCatching {
            val file = File(root, "servers.json")
            if (!file.isFile) return@runCatching false
            var json = file.readText()
            if (!json.isJsonArray()) {
                json = aes.decryptStr(json)
            }
            GSON.fromJsonArray<Server>(json).getOrThrow()
            true
        }.getOrDefault(false)

        "readSettings" -> {
            val readerSettingsFile = File(root, BackupRestoreCategoryCatalog.readSettingsFileName)
            if (readerSettingsFile.isFile) {
                runCatching {
                    val payload = JsonParser.parseString(readerSettingsFile.readText())
                        .takeIf { it.isJsonObject }?.asJsonObject ?: return@runCatching false
                    val formatVersion = payload.get("formatVersion")
                        ?.takeIf { it.isJsonPrimitive }?.asJsonPrimitive?.asInt
                    if (formatVersion != 1) return@runCatching false
                    val settingsTree = payload.get("settings")
                        ?.takeIf { it.isJsonObject }?.asJsonObject ?: return@runCatching false
                    GSON.fromJsonObject<ReadSettings>(settingsTree.toString()).getOrThrow()
                    val stylesElement = payload.get("styles")
                    if (stylesElement != null && !stylesElement.isJsonNull) {
                        parseReadStyleConfigList(GSON, stylesElement.toString()).getOrThrow()
                    }
                    val shareStyleElement = payload.get("shareStyle")
                    if (shareStyleElement != null && !shareStyleElement.isJsonNull) {
                        parseReadStyleConfig(GSON, shareStyleElement.toString()).getOrThrow()
                    }
                    true
                }.getOrDefault(false)
            } else {
                val legacyReadFile = File(root, BackupRestoreCategoryCatalog.legacyReadConfigFileName)
                val legacyShareFile = File(root, BackupRestoreCategoryCatalog.legacyShareReadConfigFileName)
                runCatching {
                    if (legacyReadFile.isFile) {
                        validateReadStyleConfigListForRestore(GSON, legacyReadFile.readText()).getOrThrow()
                    }
                    if (legacyShareFile.isFile) {
                        parseReadStyleConfig(GSON, legacyShareFile.readText()).getOrThrow()
                    }
                    true
                }.getOrDefault(false)
            }
        }

        "bubblePackages" -> {
            val bubbleDir = File(root, Backup.bubblePackagesDirName)
            if (bubbleDir.isDirectory) {
                true
            } else {
                val legacyZip = File(root, Backup.legacyBubblePackagesFileName)
                legacyZip.isFile && runCatching {
                    legacyZip.inputStream().use { BackupZipExtractor.validate(it) }
                }.getOrDefault(false)
            }
        }

        BackupConfig.configCategoryTheme -> runCatching {
            val themePayload = BackupConfigPayloadCodec.readCategoryPayload(
                root = root,
                fileName = BackupConfigPayloadCodec.preferenceFileByCategory.getValue(BackupConfig.configCategoryTheme),
            )
            val themesJson = themePayload?.extras?.get("themes")?.toString()
                ?: File(root, ThemeConfigStore.configFileName).takeIf(File::isFile)?.readText()
            if (themesJson != null) {
                val themes = GSON.fromJsonArray<ThemeConfigStore.Config>(themesJson).getOrThrow()
                require(themes.all { !it.themeName.isNullOrBlank() && ThemeConfigStore.validateConfig(it) })
            }
            true
        }.getOrDefault(false)

        BackupConfig.configCategoryCover -> runCatching {
            val coverPayload = BackupConfigPayloadCodec.readCategoryPayload(
                root = root,
                fileName = BackupConfigPayloadCodec.preferenceFileByCategory.getValue(BackupConfig.configCategoryCover),
            )
            val rulesJson = coverPayload?.extras?.get("rules")?.toString()
                ?: File(root, BookCover.configFileName).takeIf(File::isFile)?.readText()
            if (rulesJson != null && BookCover.validateCoverRuleJson(rulesJson)) {
                val rule = GSON.fromJsonObject<BookCover.CoverRule>(rulesJson).getOrThrow()
                require(!rule.searchUrl.isNullOrBlank() && !rule.coverRule.isNullOrBlank())
            }
            true
        }.getOrDefault(false)

        in BackupConfig.configCategoryIds,
        "backgroundResources",
        "configResources" -> true

        else -> manifestStatus == BACKUP_MANIFEST_STATUS_EMPTY
    }

    /**
     * 判断指定类别在本次清空恢复中是否确实满足清空条件。
     * 同时用于清空执行层和关联资源（configResources / backgroundResources）清空门控，
     * 避免被忽略、缺失、损坏或备份未包含的类别误触发共享资源目录清空。
     */
    private fun canClearCategoryInBackup(
        category: String,
        root: File,
        scannedCategories: Map<String, BackupScanCategory>,
        selectedCategories: Set<String>,
        modeFor: (String) -> RestoreMode,
        aes: BackupAES,
    ): Boolean {
        if (category !in selectedCategories) return false
        if (modeFor(category) != RestoreMode.CLEAR_THEN_RESTORE) return false
        if (isRestoreCategoryIgnored(category)) return false
        // 多文件类别缺失或任一载荷损坏，都不能先删除本机数据；恢复阶段会报告失败。
        val scanned = scannedCategories[category]
        if (scanned?.status == BACKUP_MANIFEST_STATUS_MISSING ||
            scanned?.status == BACKUP_MANIFEST_STATUS_INVALID
        ) {
            return false
        }
        if (scanned?.status == BACKUP_MANIFEST_STATUS_EMPTY &&
            BackupRestoreCategoryCatalog.payloadFiles(root, category).none { File(root, it).isFile }
        ) {
            return true
        }
        val hasRestorablePayloadGroup =
            BackupRestorePayloadPolicy.hasCompleteRestorablePayloadGroup(category, root)
        val hasDirectoryPayload = when (category) {
            "backgroundResources" -> File(root, Backup.backgroundDirName).isDirectory
            "configResources" -> File(root, Backup.configResourceDirName).isDirectory
            "bubblePackages" -> File(root, Backup.bubblePackagesDirName).isDirectory ||
                File(root, Backup.legacyBubblePackagesFileName).isFile
            else -> false
        }
        val hasConfigPayload = category in BackupConfig.configCategoryIds &&
            scanned != null &&
            scanned.status != BACKUP_MANIFEST_STATUS_MISSING &&
            scanned.status != BACKUP_MANIFEST_STATUS_INVALID &&
            File(root, "config.xml").isFile &&
            (category == BackupConfig.configCategorySettings || scanned.configKeys.isNotEmpty())
        val hasLegacyReadSettingsConfig = category == "readSettings" &&
            scanned != null &&
            scanned.status != BACKUP_MANIFEST_STATUS_MISSING &&
            scanned.status != BACKUP_MANIFEST_STATUS_INVALID &&
            File(root, "config.xml").isFile &&
            scanned.configKeys.isNotEmpty()
        if (!(hasRestorablePayloadGroup || hasDirectoryPayload || hasConfigPayload || hasLegacyReadSettingsConfig)) {
            return false
        }
        return canSafelyClearCategory(category, root, aes, scanned?.status)
    }

    /**
     * 清空恢复执行层。
     *
     * 只处理已选择、可解析且明确存在的类别；明确为空视为有效空结果。
     * 缺失、损坏或忽略的载荷保留本机数据，避免破坏性误删。
     */
    private suspend fun clearSelectedCategories(
        path: String,
        selectedCategories: Set<String>,
        modeFor: (String) -> RestoreMode,
        aes: BackupAES,
        scannedCategories: Map<String, BackupScanCategory>,
    ): Boolean {
        val root = File(path)

        fun selected(category: String): Boolean = canClearCategoryInBackup(
            category = category,
            root = root,
            scannedCategories = scannedCategories,
            selectedCategories = selectedCategories,
            modeFor = modeFor,
            aes = aes,
        )
        if (selected("bookshelf")) {
            // 恢复忽略本地书时，清空后恢复也不能删除本地书。
            val booksToDelete = appDb.bookDao.all
                .filterNot { BackupConfig.ignoreLocalBook && it.isLocal }
            if (booksToDelete.isNotEmpty()) {
                appDb.bookDao.delete(*booksToDelete.toTypedArray())
            }
        }
        if (selected("bookmark")) {
            appDb.bookmarkDao.all.takeIf { it.isNotEmpty() }?.let { appDb.bookmarkDao.delete(*it.toTypedArray()) }
            appDb.bookMarkingDao.all.forEach { appDb.bookMarkingDao.delete(it.id) }
        }
        if (selected("bookGroup")) appDb.bookGroupDao.deleteAll()
        if (selected("bookSeries")) appDb.bookSeriesDao.all().forEach { appDb.bookSeriesDao.delete(it.name) }
        if (selected("bookSource")) appDb.bookSourceDao.delete(*appDb.bookSourceDao.all.toTypedArray())
        if (selected("rssSource")) appDb.rssSourceDao.all.forEach { appDb.rssSourceDao.delete(it) }
        if (selected("rssStar")) appDb.rssStarDao.deleteAll()
        if (selected("replaceRule")) appDb.replaceRuleDao.delete(*appDb.replaceRuleDao.all.toTypedArray())
        if (selected("searchHistory")) appDb.searchKeywordDao.delete(*appDb.searchKeywordDao.all.toTypedArray())
        if (selected("sourceSub")) appDb.ruleSubDao.delete(*appDb.ruleSubDao.all.toTypedArray())
        if (selected("txtTocRule")) appDb.txtTocRuleDao.delete(*appDb.txtTocRuleDao.all.toTypedArray())
        if (selected("httpTTS")) {
            appDb.httpTTSDao.delete(*appDb.httpTTSDao.all.toTypedArray())
            get<HttpTtsRepository>().pruneOrphanedVoices()
        }
        if (selected("dictRule")) appDb.dictRuleDao.delete(*appDb.dictRuleDao.all.toTypedArray())
        if (selected("keyboardAssists")) appDb.keyboardAssistsDao.delete(*appDb.keyboardAssistsDao.all.toTypedArray())
        if (selected("homepageModules")) appDb.homepageModuleDao.deleteAll()
        if (selected("homepageCustomSets")) appDb.homepageCustomSetDao.deleteAll()
        if (selected("highlightRule")) appDb.highlightRuleDao.deleteAll()
        if (selected("highlightTagRule")) appDb.highlightTagRuleDao.deleteAll()
        if (selected("tagGroupRule")) appDb.tagGroupRuleDao.deleteAll()
        if (selected("readRecord")) {
            appDb.withTransaction {
                appDb.readRecordDao.clearReadRecords()
                appDb.readRecordDao.clearReadRecordDetails()
                appDb.readRecordDao.clearReadRecordSessions()
            }
        }
        if (selected("server")) appDb.serverDao.delete(*appDb.serverDao.all.toTypedArray())
        val hasReadSettings = File(root, BackupRestoreCategoryCatalog.readSettingsFileName).isFile
        val hasAnyReadStylePayload = hasReadSettings ||
            File(root, BackupRestoreCategoryCatalog.legacyReadConfigFileName).isFile ||
            File(root, BackupRestoreCategoryCatalog.legacyShareReadConfigFileName).isFile
        if (selected("readSettings") && !hasReadSettings && !BackupConfig.ignoreReadConfig) {
            AppConfigStore.preferences.asMap()
                .map { it.key.name }
                .filter {
                    BackupConfig.keyIsNotIgnore(it) &&
                        BackupConfig.configCategoryForKey(it, hasReadSettings = false) == "readSettings"
                }
                .forEach(AppConfigStore::remove)
        }
        BackupConfig.configCategoryIds.forEach { category ->
            if (selected(category)) {
                AppConfigStore.preferences.asMap()
                    .map { it.key.name }
                    .filter {
                        !BackupConfig.isReadSettingsKey(it) &&
                            BackupConfig.keyIsNotIgnore(it) &&
                            BackupConfig.configCategoryForKey(it, hasReadSettings = hasReadSettings) == category
                    }
                    .forEach(AppConfigStore::remove)
            }
        }
        // 配置类别也要遵守“清空后恢复”的语义：仅当备份中明确没有任何阅读设置载荷（空备份）时提前清空，
        // 若存在载荷则交由后续 restoreReaderStyleFiles 原子替换，确保失败时可完整回滚至原始文件。
        val clearedEmptyReadSettings = selected("readSettings") && !hasAnyReadStylePayload
        if (clearedEmptyReadSettings) {
            FileUtils.delete(File(ReadBookConfig.configFilePath))
            FileUtils.delete(File(ReadBookConfig.shareConfigFilePath))
            get<ReadSettingsGateway>().update { ReadSettings() }
            SettingsWriter.awaitPendingWrites()
        }
        if (selected("themeConfig")) {
            ThemeConfigStore.clearConfigs()
        }
        if (selected("coverConfig")) {
            BookCover.delCoverRule()
        }
        if (selected("directLinkUploadRule")) {
            DirectLinkUpload.delConfig()
        }
        return clearedEmptyReadSettings
    }

    private suspend fun restore(
        path: String,
        mode: RestoreMode,
        requestedSelectedCategories: Set<String>,
        categoryModes: Map<String, RestoreMode>,
        operationId: String,
    ): RestoreOperationResult {
        val backupRoot = normalizeBackupRoot(File(path))
        val rootPath = backupRoot.absolutePath
        fun modeFor(category: String): RestoreMode =
            RestoreModeResolver.resolve(mode, category, categoryModes)
        // 数据类别在“保留应用内容”模式下仍需导入本机缺少的备份记录，
        // 由快照在导入后恢复本机原有记录；配置和资源则保持应用现状。
        fun shouldRestoreConfig(category: String): Boolean =
            modeFor(category) != RestoreMode.KEEP_APPLICATION
        val keepSnapshotDir = File(appCtx.cacheDir, "restore-snapshot-$operationId")
        val savedKeepSnapshotKeys = linkedSetOf<String>()
        var keepSnapshotRestored = false
        val categoryFailures = linkedMapOf<String, RestoreFailureReason>()
        val categoryWarnings = linkedMapOf<String, MutableSet<RestoreWarningReason>>()
        fun recordCategoryFailure(
            category: String,
            error: Throwable,
            reason: RestoreFailureReason? = null,
        ) {
            val detail = error.localizedMessage?.takeIf { it.isNotBlank() }
                ?: error::class.simpleName
                ?: "unknown"
            categoryFailures[category] = reason ?: when {
                category in BackupRestoreCategoryCatalog.resourceGroupCategoryIds -> RestoreFailureReason.RESOURCE
                category in BackupConfig.configCategoryIds ||
                    category == "readSettings" -> RestoreFailureReason.CONFIG
                error is GeneralSecurityException -> RestoreFailureReason.DECRYPTION
                error is SecurityException || error is FileNotFoundException ->
                    RestoreFailureReason.FILE_ACCESS
                error is IOException -> RestoreFailureReason.STORAGE
                error is SQLiteException -> RestoreFailureReason.DATABASE
                else -> RestoreFailureReason.INVALID_CATEGORY_DATA
            }
            AppLog.put("恢复 $category 失败\n$detail", error)
        }
        val deletedDuplicateBookUrls = mutableSetOf<String>()
        try {
        val scannedCategories = BackupManifestScanner.scan(backupRoot).categories
        val selectedCategories = if (requestedSelectedCategories.isNotEmpty()) {
            requestedSelectedCategories
        } else {
            val scannedCounts = scannedCategories.associate { category ->
                category.id to (category.itemCount ?: category.files.size)
            }
            val scannedEmpty = scannedCategories
                .filter { it.status == BACKUP_MANIFEST_STATUS_EMPTY }
                .mapTo(linkedSetOf()) { it.id }
            val scannedMissing = scannedCategories
                .filter { it.status == BACKUP_MANIFEST_STATUS_MISSING }
                .mapTo(linkedSetOf()) { it.id }
            val scannedInvalid = scannedCategories
                .filter { it.status == BACKUP_MANIFEST_STATUS_INVALID }
                .mapTo(linkedSetOf()) { it.id }
            val scannedIgnored = scannedCategories
                .filter { isRestoreCategoryIgnored(it.id) }
                .mapTo(linkedSetOf()) { it.id }
            RestoreModeResolver.resolveDirectRestoreCategories(
                categories = scannedCounts,
                emptyCategories = scannedEmpty,
                missingCategories = scannedMissing,
                invalidCategories = scannedInvalid,
                ignoredCategories = scannedIgnored,
                associatedResourceCategoryIds = BackupRestoreCategoryCatalog.associatedResourceCategoryIds,
                resourceDependencies = BackupRestoreCategoryCatalog.resourceDependenciesByCategory,
                mode = mode,
            )
        }
        fun recordCategoryWarning(category: String, warning: RestoreWarningReason) {
            categoryWarnings.getOrPut(category) { mutableSetOf() } += warning
        }
        fun categoryBlocked(category: String): Boolean {
            if (categoryFailures.containsKey(category)) return true
            val status = scannedCategories.firstOrNull { it.id == category }?.status
            return status == BACKUP_MANIFEST_STATUS_MISSING || status == BACKUP_MANIFEST_STATUS_INVALID
        }
        scannedCategories
            .filter {
                (it.status == BACKUP_MANIFEST_STATUS_MISSING ||
                    it.status == BACKUP_MANIFEST_STATUS_INVALID) &&
                    it.id in selectedCategories &&
                    !isRestoreCategoryIgnored(it.id)
            }
            .forEach { category ->
                if (category.status == BACKUP_MANIFEST_STATUS_INVALID) {
                    recordCategoryFailure(
                        category.id,
                        IllegalStateException("备份类别载荷损坏或无法解析：${category.files.joinToString()}"),
                        RestoreFailureReason.INVALID_CATEGORY_DATA,
                    )
                } else {
                    recordCategoryFailure(
                        category.id,
                        IllegalStateException("备份类别载荷缺失：${category.files.joinToString()}"),
                        RestoreFailureReason.MISSING_PAYLOAD,
                    )
                }
            }
        val selectedResourcePaths = mutableSetOf<String>()
        val configOwningResourceCategories = BackupConfig.configCategoryIds + "readSettings"
        // 只有配置与高亮规则载荷会包含 backup-resource 标记，避免把几十 MB 的书源/书架整文件 readText 进内存。
        val resourceMarkerCategories = configOwningResourceCategories + "highlightRule"
        backupRoot.listFiles().orEmpty()
            .filter(File::isFile)
            .forEach { file ->
                val category = BackupRestoreCategoryCatalog.categoryForFile(file.name)
                val allowedForResources = category != null &&
                    category in resourceMarkerCategories &&
                    category in selectedCategories &&
                    !isRestoreCategoryIgnored(category) &&
                    (category !in configOwningResourceCategories || shouldRestoreConfig(category))
                if (allowedForResources &&
                    file.extension.lowercase() in setOf("json", "xml")
                ) {
                    runCatching {
                        selectedResourcePaths += BackupResourceMarkerPolicy.resourceMarkerPaths(file.readText())
                    }
                }
            }
        val scannedById = scannedCategories.associateBy { it.id }
        val aes = BackupAES()
        val restoreAllConfigResources = requestedSelectedCategories.isEmpty() ||
            requestedSelectedCategories == setOf("configResources")
        val configResourceDependents = BackupRestoreCategoryCatalog.resourceDependenciesByCategory
            .filterValues { "configResources" in it }
            .keys
        val allConfigDependentsClearing = configResourceDependents.isNotEmpty() &&
            configResourceDependents.all { dep ->
                canClearCategoryInBackup(
                    category = dep,
                    root = backupRoot,
                    scannedCategories = scannedById,
                    selectedCategories = selectedCategories,
                    modeFor = ::modeFor,
                    aes = aes,
                )
            }
        val hasExplicitConfigResourcesBackup = File(rootPath, Backup.configResourceDirName).isDirectory ||
            scannedById["configResources"]?.status == BACKUP_MANIFEST_STATUS_EMPTY
        val configResourcesMode = RestoreModeResolver.resolveAssociatedResourceMode(
            globalMode = mode,
            resourceCategory = "configResources",
            categoryModes = categoryModes,
            dependentCategoryNeedsRestore = selectedResourcePaths.isNotEmpty() || allConfigDependentsClearing,
        )
        val clearAllConfigResources = configResourcesMode == RestoreMode.CLEAR_THEN_RESTORE &&
            hasExplicitConfigResourcesBackup &&
            (requestedSelectedCategories == setOf("configResources") || allConfigDependentsClearing)
        val shouldRestoreConfigResources = !categoryBlocked("configResources") &&
            configResourcesMode != RestoreMode.KEEP_APPLICATION &&
            (restoreAllConfigResources || clearAllConfigResources || selectedResourcePaths.isNotEmpty())
        val readSettingsBackgroundAllowed = "readSettings" in selectedCategories &&
            !categoryBlocked("readSettings") &&
            !BackupConfig.ignoreReadConfig &&
            shouldRestoreConfig("readSettings")
        val readSettingsClearing = canClearCategoryInBackup(
            category = "readSettings",
            root = backupRoot,
            scannedCategories = scannedById,
            selectedCategories = selectedCategories,
            modeFor = ::modeFor,
            aes = aes,
        )
        val hasBackgroundDir = File(rootPath, Backup.backgroundDirName).isDirectory
        val hasExplicitBackgroundBackup = hasBackgroundDir ||
            scannedById["backgroundResources"]?.status == BACKUP_MANIFEST_STATUS_EMPTY
        val directBackgroundAllowed =
            requestedSelectedCategories == setOf("backgroundResources") ||
                (requestedSelectedCategories.isEmpty() && !BackupConfig.ignoreReadConfig && hasBackgroundDir)
        val backgroundResourcesMode = RestoreModeResolver.resolveAssociatedResourceMode(
            globalMode = mode,
            resourceCategory = "backgroundResources",
            categoryModes = categoryModes,
            dependentCategoryNeedsRestore = readSettingsBackgroundAllowed,
        )
        val clearBackgroundResources = backgroundResourcesMode == RestoreMode.CLEAR_THEN_RESTORE &&
            hasExplicitBackgroundBackup &&
            (requestedSelectedCategories == setOf("backgroundResources") || readSettingsClearing)
        val shouldRestoreBackgroundResources = !categoryBlocked("backgroundResources") &&
            backgroundResourcesMode != RestoreMode.KEEP_APPLICATION &&
            (readSettingsBackgroundAllowed || directBackgroundAllowed) &&
            (hasBackgroundDir || clearBackgroundResources)
        val effectiveSelectedForSnapshots = selectedCategories + listOfNotNull(
            "backgroundResources".takeIf { shouldRestoreBackgroundResources },
            "configResources".takeIf { shouldRestoreConfigResources },
        )
        val beforeCounts = linkedMapOf<String, Int>()
        val beforeFingerprints = linkedMapOf<String, Map<String, String>>()
        scannedCategories.forEach { scanned ->
            val category = scanned.id
            if (category in effectiveSelectedForSnapshots && !isRestoreCategoryIgnored(category)) {
                val snapshot = captureCategorySnapshot(
                    category = category,
                    saveKeepSnapshotDir = keepSnapshotDir.takeIf {
                        modeFor(category) == RestoreMode.KEEP_APPLICATION
                    },
                    savedKeepKeys = savedKeepSnapshotKeys,
                )
                beforeCounts[category] = snapshot.itemCount
                beforeFingerprints[category] = snapshot.fingerprints
            } else {
                beforeCounts[category] = countApplicationCategory(category)
            }
        }
        val preClearConfigValues = AppConfigStore.preferences.asMap().entries
            .associate { it.key.name to it.value }
        val preClearThemeJson = File(ThemeConfigStore.configFilePath)
            .takeIf(File::isFile)?.readText()
        val preClearCoverJson = BookCover.getConfig()?.let(GSON::toJson)
        val totalCategories = selectedCategories.size
        val completedProgressCategories = linkedSetOf<String>()
        fun emitRestoreProgress(stage: BackupRestoreStage, category: String? = null) {
            BackupRestoreProgressBus.emit(
                BackupRestoreProgress(
                    operationId = operationId,
                    stage = stage,
                    current = completedProgressCategories.size.coerceAtMost(totalCategories),
                    total = totalCategories,
                    failures = categoryFailures.size,
                    category = category,
                )
            )
        }
        fun markCategoryProcessed(category: String, stage: BackupRestoreStage) {
            if (category in selectedCategories && completedProgressCategories.add(category)) {
                emitRestoreProgress(stage, category)
            }
        }
        emitRestoreProgress(BackupRestoreStage.RESTORE_DATABASE)
        val clearedEmptyReadSettings = if (selectedCategories.any { modeFor(it) == RestoreMode.CLEAR_THEN_RESTORE }) {
            clearSelectedCategories(rootPath, selectedCategories, ::modeFor, aes, scannedById)
        } else {
            false
        }
        suspend fun restoreCategory(category: String, action: suspend () -> Unit) {
            emitRestoreProgress(BackupRestoreStage.RESTORE_DATABASE, category)
            try {
                if (categoryBlocked(category)) return
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 单个类别失败不能阻断其余类别恢复，结果中保留具体失败类别。
                recordCategoryFailure(category, e)
            } finally {
                markCategoryProcessed(category, BackupRestoreStage.RESTORE_DATABASE)
            }
        }
        if ("bookshelf" in selectedCategories) {
            restoreCategory("bookshelf") {
                readJsonListOrNull<Book>(rootPath, "bookshelf.json")?.let {
                    it.forEach { book ->
                        book.upType()
                    }
                    val restorePlan = planBookRestore(
                        restoredBooks = it,
                        existingBooks = appDb.bookDao.all,
                        ignoreLocalBook = BackupConfig.ignoreLocalBook,
                        locationStatus = ::localBookLocationStatus,
                    )
                    deletedDuplicateBookUrls += restorePlan.booksToDelete.map { book -> book.bookUrl }
                    restorePlan.booksToUpsert
                        .filter { book -> book.isLocal }
                        .forEach { book -> book.coverUrl = LocalBook.getCoverPath(book) }
                    appDb.runInTransaction {
                        if (restorePlan.booksToDelete.isNotEmpty()) {
                            appDb.bookDao.delete(*restorePlan.booksToDelete.toTypedArray())
                        }
                        if (restorePlan.booksToUpdate.isNotEmpty()) {
                            appDb.bookDao.update(*restorePlan.booksToUpdate.toTypedArray())
                        }
                        if (restorePlan.booksToInsert.isNotEmpty()) {
                            appDb.bookDao.insert(*restorePlan.booksToInsert.toTypedArray())
                        }
                    }
                }
            }
        }
        // 书签与划线/想法笔记（book_marks）视为一体，统一受既有 bookmark 忽略项控制；
        // 任一文件解析失败时整类中止，避免提交半套数据。
        if ("bookmark" in selectedCategories && BackupConfig.dbIsNotIgnored("bookmark")) {
            restoreCategory("bookmark") {
                val bookmarks = readJsonListOrNull<Bookmark>(rootPath, "bookmark.json")
                val markings = readJsonListOrNull<BookMarking>(rootPath, "bookMarking.json")
                if (bookmarks != null || markings != null) {
                    appDb.withTransaction {
                        bookmarks?.let { appDb.bookmarkDao.insert(*it.toTypedArray()) }
                        markings?.let { appDb.bookMarkingDao.insert(*it.toTypedArray()) }
                    }
                }
            }
        }
        if ("bookGroup" in selectedCategories && BackupConfig.dbIsNotIgnored("bookGroup")) {
            restoreCategory("bookGroup") {
                readJsonListOrNull<BookGroup>(rootPath, "bookGroup.json")?.let {
                    appDb.bookGroupDao.insert(*it.toTypedArray())
                }
            }
        }
        // 系列独立封面：旧备份里没有这个文件，取不到时保持现有封面不动
        if ("bookSeries" in selectedCategories && BackupConfig.dbIsNotIgnored("bookSeries")) {
            restoreCategory("bookSeries") {
                readJsonListOrNull<BookSeries>(rootPath, "bookSeries.json")?.let { seriesList ->
                    // Gson 反序列化不走构造器，缺字段时 name 可能是 null，主键为空的行直接跳过
                    seriesList.filter { !it.name.isNullOrBlank() }
                        .forEach { appDb.bookSeriesDao.upsert(it) }
                }
            }
        }
        if ("bookSource" in selectedCategories && BackupConfig.dbIsNotIgnored("bookSource")) {
            restoreCategory("bookSource") {
                readJsonListOrNull<BookSource>(rootPath, "bookSource.json")?.let {
                    appDb.bookSourceDao.insert(*it.toTypedArray())
                }
            }
        }
        if ("rssSource" in selectedCategories && BackupConfig.dbIsNotIgnored("rssSource")) {
            restoreCategory("rssSource") {
                readJsonListOrNull<RssSource>(rootPath, "rssSources.json")?.let {
                    appDb.rssSourceDao.insert(*it.toTypedArray())
                }
            }
        }
        if ("rssStar" in selectedCategories && BackupConfig.dbIsNotIgnored("rssStar")) {
            restoreCategory("rssStar") {
                readJsonListOrNull<RssStar>(rootPath, "rssStar.json")?.let {
                    appDb.rssStarDao.insert(*it.toTypedArray())
                }
            }
        }
        if ("replaceRule" in selectedCategories && BackupConfig.dbIsNotIgnored("replaceRule")) {
            restoreCategory("replaceRule") {
                readJsonListOrNull<ReplaceRule>(rootPath, "replaceRule.json")?.let {
                    appDb.replaceRuleDao.insert(*it.toTypedArray())
                    // 恢复不走 ReplaceRuleRepository，需显式失效净化规则缓存。
                    ContentProcessor.upReplaceRules()
                }
            }
        }
        if ("searchHistory" in selectedCategories && BackupConfig.dbIsNotIgnored("searchHistory")) {
            restoreCategory("searchHistory") {
                readJsonListOrNull<SearchKeyword>(rootPath, "searchHistory.json")?.let {
                    appDb.searchKeywordDao.insert(*it.toTypedArray())
                }
            }
        }
        if ("sourceSub" in selectedCategories && BackupConfig.dbIsNotIgnored("sourceSub")) {
            restoreCategory("sourceSub") {
                readJsonListOrNull<RuleSub>(rootPath, "sourceSub.json")?.let {
                    appDb.ruleSubDao.insert(*it.toTypedArray())
                }
            }
        }
        if ("txtTocRule" in selectedCategories && BackupConfig.dbIsNotIgnored("txtTocRule")) {
            restoreCategory("txtTocRule") {
                readJsonListOrNull<TxtTocRule>(rootPath, "txtTocRule.json")?.let {
                    appDb.txtTocRuleDao.insert(*it.toTypedArray())
                }
            }
        }
        if ("httpTTS" in selectedCategories && BackupConfig.dbIsNotIgnored("httpTTS")) {
            restoreCategory("httpTTS") {
                readJsonListOrNull<HttpTTS>(rootPath, "httpTTS.json")?.let {
                    restoreHttpTtsCatalogs(rootPath, "httpTTS.json", it)
                }
            }
        }
        if ("dictRule" in selectedCategories && BackupConfig.dbIsNotIgnored("dictRule")) {
            restoreCategory("dictRule") {
                readJsonListOrNull<DictRule>(rootPath, "dictRule.json")?.let {
                    appDb.dictRuleDao.insert(*it.toTypedArray())
                }
            }
        }
        if ("keyboardAssists" in selectedCategories && BackupConfig.dbIsNotIgnored("keyboardAssists")) {
            restoreCategory("keyboardAssists") {
                readJsonListOrNull<KeyboardAssist>(rootPath, "keyboardAssists.json")?.let {
                    appDb.keyboardAssistsDao.insert(*it.toTypedArray())
                }
            }
        }
        if ("homepageModules" in selectedCategories && BackupConfig.dbIsNotIgnored("homepageModules")) {
            restoreCategory("homepageModules") {
                readJsonListOrNull<HomepageModule>(rootPath, "homepageModules.json")?.let {
                    appDb.homepageModuleDao.upsertAll(it)
                }
            }
        }
        if ("homepageCustomSets" in selectedCategories && BackupConfig.dbIsNotIgnored("homepageCustomSets")) {
            restoreCategory("homepageCustomSets") {
                readJsonListOrNull<HomepageCustomSet>(rootPath, "homepageCustomSets.json")?.let {
                    appDb.homepageCustomSetDao.insertAll(it)
                }
            }
        }
        val configCategoryIds = BackupConfig.configCategoryIds + setOf(
            "directLinkUploadRule",
            "readSettings",
        )
        val configSelected = selectedCategories.isEmpty() ||
            selectedCategories.any { it in configCategoryIds }
        var resourcesStageEmitted = false
        fun emitResourcesStage() {
            if (!resourcesStageEmitted) {
                emitRestoreProgress(BackupRestoreStage.RESTORE_RESOURCES)
                resourcesStageEmitted = true
            }
        }
        // 配置资源需先于高亮规则与阅读设置落地，确保 resolveMarkers 能找到已复制的字体和图标文件。
        if (shouldRestoreConfigResources) {
            emitResourcesStage()
            try {
                restoreRunCatching {
                    restoreConfigResources(
                        path = rootPath,
                        removeMissing = clearAllConfigResources,
                        includePaths = if (restoreAllConfigResources || clearAllConfigResources) {
                            null
                        } else {
                            selectedResourcePaths
                        },
                    )
                }.onFailure { error -> recordCategoryFailure("configResources", error) }
            } finally {
                markCategoryProcessed("configResources", BackupRestoreStage.RESTORE_RESOURCES)
            }
        }
        if ("highlightRule" in selectedCategories && BackupConfig.dbIsNotIgnored("highlightRule")) {
            restoreCategory("highlightRule") {
                val source = File(rootPath, "highlightRule.json")
                if (!source.isFile) return@restoreCategory
                var missingResource = false
                val json = resolveHighlightResourceMarkers(
                    json = source.readText(),
                ) {
                    missingResource = true
                }
                val rules = GSON.fromJsonArray<HighlightRule>(json).getOrThrow()
                if (missingResource) {
                    recordCategoryWarning("highlightRule", RestoreWarningReason.MISSING_RESOURCE)
                }
                appDb.highlightRuleDao.insertAll(rules)
            }
        }
        if ("highlightTagRule" in selectedCategories && BackupConfig.dbIsNotIgnored("highlightTagRule")) {
            restoreCategory("highlightTagRule") {
                readJsonListOrNull<HighlightTagRule>(rootPath, "highlightTagRule.json")?.let {
                    appDb.highlightTagRuleDao.insert(*it.toTypedArray())
                }
            }
        }
        if ("tagGroupRule" in selectedCategories && BackupConfig.dbIsNotIgnored("tagGroupRule")) {
            restoreCategory("tagGroupRule") {
                readJsonListOrNull<TagGroupRule>(rootPath, "tagGroupRule.json")?.let {
                    appDb.tagGroupRuleDao.insert(*it.toTypedArray())
                }
            }
        }
        if ("readRecord" in selectedCategories && BackupConfig.dbIsNotIgnored("readRecord")) {
            restoreCategory("readRecord") {
                val records = readJsonListOrNull<ReadRecord>(rootPath, "readRecord.json")
                val details = readJsonListOrNull<ReadRecordDetail>(rootPath, "readRecordDetail.json")
                val sessions = readJsonListOrNull<ReadRecordSession>(rootPath, "readRecordSession.json")
                val readRecordMode = modeFor("readRecord")
                val existingSessionBookKeys = if (readRecordMode == RestoreMode.KEEP_APPLICATION) {
                    buildSet {
                        appDb.readRecordDao.all.forEach {
                            add(
                                ReadRecordIdentity.bookName(it.bookName) to
                                    ReadRecordIdentity.author(it.bookAuthor)
                            )
                        }
                        appDb.readRecordDao.allSession.forEach {
                            add(
                                ReadRecordIdentity.bookName(it.bookName) to
                                    ReadRecordIdentity.author(it.bookAuthor)
                            )
                        }
                    }
                } else {
                    emptySet()
                }
                var sessionsInserted = false
                appDb.withTransaction {
                    records?.forEach { readRecord ->
                        restoreReadRecord(readRecord, readRecordMode)
                    }
                    details?.forEach { detail ->
                        restoreReadRecordDetail(detail, readRecordMode)
                    }
                    sessions?.forEach { session ->
                        if (restoreReadRecordSession(session, readRecordMode, existingSessionBookKeys)) {
                            sessionsInserted = true
                        }
                    }
                }
                reconcileReadRecordAliases()
                if (readRecordMode != RestoreMode.KEEP_APPLICATION || sessionsInserted) {
                    // 会话导入按身份去重（幂等），汇总/明细取较大值后按会话重算，
                    // 避免同一备份重复导入导致阅读时长翻倍。
                    get<ReadRecordRepository>().reconcileRestoredReadRecordTotals()
                }
            }
        }
        if ("server" in selectedCategories && BackupConfig.dbIsNotIgnored("server")) {
            restoreCategory("server") {
                val file = File(rootPath, "servers.json")
                if (!file.exists()) return@restoreCategory
                var json = file.readText()
                if (!json.isJsonArray()) {
                    json = try {
                        aes.decryptStr(json)
                    } catch (e: Exception) {
                        recordCategoryFailure("server", e, RestoreFailureReason.DECRYPTION)
                        return@restoreCategory
                    }
                }
                GSON.fromJsonArray<Server>(json).getOrThrow().let {
                    appDb.serverDao.insert(*it.toTypedArray())
                }
            }
        }
        // 配置载荷从这里开始处理，过程弹窗不再一直停留在数据库阶段。
        if (configSelected) {
            emitRestoreProgress(BackupRestoreStage.RESTORE_CONFIG)
        }
        try {
            File(rootPath, DirectLinkUpload.ruleFileName).takeIf {
                !categoryBlocked("directLinkUploadRule") &&
                shouldRestoreConfig("directLinkUploadRule") &&
                "directLinkUploadRule" in selectedCategories &&
                it.exists()
            }?.runCatching {
                val json = readText()
                val rule = GSON.fromJsonObject<DirectLinkUpload.Rule>(json).getOrThrow()
                @Suppress("SENSELESS_COMPARISON")
                require(rule.uploadUrl != null && rule.downloadUrlRule != null && rule.summary != null) {
                    "直链上传规则字段无效"
                }
                DirectLinkUpload.putConfig(rule)
            }?.onFailure {
                recordCategoryFailure("directLinkUploadRule", it)
            }
        } finally {
            markCategoryProcessed("directLinkUploadRule", BackupRestoreStage.RESTORE_CONFIG)
        }
        // 先把阅读背景图落地到本机 bg 目录，确保后续 readSettings 写出样式并重映射 bgStr 时目标文件已就位。
        if (shouldRestoreBackgroundResources) {
            emitResourcesStage()
            try {
                restoreRunCatching {
                    restoreBackgrounds(
                        path = rootPath,
                        removeMissing = clearBackgroundResources,
                    )
                }.onFailure { error -> recordCategoryFailure("backgroundResources", error) }
            } finally {
                markCategoryProcessed("backgroundResources", BackupRestoreStage.RESTORE_RESOURCES)
            }
        }
        // 恢复阅读设置：新备份一个 readerSettings.json，旧 main 备份读取 readConfig.json + shareReadConfig.json。
        val readerSettingsFile = File(rootPath, BackupRestoreCategoryCatalog.readSettingsFileName)
        val legacyReadConfigFile = File(rootPath, BackupRestoreCategoryCatalog.legacyReadConfigFileName)
        val legacyShareReadConfigFile = File(rootPath, BackupRestoreCategoryCatalog.legacyShareReadConfigFileName)
        suspend fun rollbackConfigCategory(
            category: String,
            writtenKeys: Set<String> = emptySet(),
        ) {
            withContext(NonCancellable) {
                runCatching {
                    if (category == BackupConfig.configCategoryTheme) {
                        if (preClearThemeJson == null) {
                            ThemeConfigStore.clearConfigs()
                            ThemeConfigStore.reloadConfigs()
                        } else {
                            ThemeConfigStore.replaceConfigs(preClearThemeJson)
                        }
                    }
                    if (category == BackupConfig.configCategoryCover) {
                        if (preClearCoverJson == null) {
                            BookCover.delCoverRule()
                        } else {
                            BookCover.saveCoverRule(preClearCoverJson)
                        }
                    }
                    val keysToRollback = writtenKeys + preClearConfigValues.keys.filter {
                        BackupConfig.configCategoryForKey(it, hasReadSettings = readerSettingsFile.isFile) == category
                    }
                    keysToRollback.forEach { key ->
                        val original = preClearConfigValues[key]
                        if (original == null) {
                            AppConfigStore.remove(key)
                        } else {
                            AppConfigStore.putAll(mapOf(key to original))
                        }
                    }
                    SettingsWriter.awaitPendingWrites()
                }
            }
        }
        var shouldRefreshReadStyle = clearedEmptyReadSettings
        if (!categoryBlocked("readSettings") &&
            !BackupConfig.ignoreReadConfig &&
            shouldRestoreConfig("readSettings") &&
            "readSettings" in selectedCategories &&
            (readerSettingsFile.isFile ||
                legacyReadConfigFile.isFile ||
                legacyShareReadConfigFile.isFile)
        ) {
            try {
                val resourceSelected = shouldRestoreConfigResources
                if (readerSettingsFile.isFile) {
                    val payload = JsonParser.parseString(readerSettingsFile.readText())
                        .takeIf { it.isJsonObject }?.asJsonObject
                        ?: error("阅读设置格式无效")
                    val formatVersion = payload.get("formatVersion")
                        ?.takeIf { it.isJsonPrimitive }?.asJsonPrimitive?.asInt
                    if (formatVersion != 1) error("阅读设置格式版本无效")
                    val settingsTree = payload.get("settings")
                        ?.takeIf { it.isJsonObject }?.asJsonObject
                        ?: error("阅读设置格式无效")
                    val gateway = get<ReadSettingsGateway>()
                    val currentSettings = gateway.currentSettings
                    val baseSettings = if (modeFor("readSettings") == RestoreMode.CLEAR_THEN_RESTORE) {
                        ReadSettings()
                    } else {
                        currentSettings
                    }
                    var json = mergeReadSettingsJson(baseSettings, settingsTree.toString())
                    if (resourceSelected) {
                        json = resolveReaderResourceMarkers(
                            json = json,
                            onMissingResource = {
                                recordCategoryWarning("readSettings", RestoreWarningReason.MISSING_RESOURCE)
                            },
                        )
                    }
                    val settings = GSON.fromJsonObject<ReadSettings>(json)
                        .getOrNull() ?: error("阅读设置格式无效")
                    val restoredSettings = if (resourceSelected) {
                        settings
                    } else {
                        // 未选择资源时，备份中的标记只代表备份内文件，不能覆盖本机仍在使用的资源路径。
                        settings.copy(
                            bookmarkBadgeImage = settings.bookmarkBadgeImage
                                .takeUnless { it.startsWith("backup-resource:") }
                                ?: currentSettings.bookmarkBadgeImage,
                            readMenuCustomIcons = preserveLocalReaderResourceMarkers(
                                settings.readMenuCustomIcons,
                                currentSettings.readMenuCustomIcons,
                            ),
                            titleBarCustomIcons = preserveLocalReaderResourceMarkers(
                                settings.titleBarCustomIcons,
                                currentSettings.titleBarCustomIcons,
                            ),
                        )
                    }
                    val clearThenRestore = modeFor("readSettings") == RestoreMode.CLEAR_THEN_RESTORE
                    val rawStylesJson = payload.get("styles")?.takeUnless { it.isJsonNull }?.toString()
                        ?: if (clearThenRestore) "[]" else null
                    val rawShareStyleJson = payload.get("shareStyle")?.takeUnless { it.isJsonNull }?.toString()
                        ?: if (clearThenRestore) "{}" else null
                    restoreReaderStyleFiles(
                        stylesJson = if (shouldRestoreBackgroundResources) {
                            rawStylesJson?.let(::resolveReaderBackgroundPaths)
                        } else {
                            rawStylesJson
                        },
                        shareStyleJson = if (shouldRestoreBackgroundResources) {
                            rawShareStyleJson?.let(::resolveReaderBackgroundPaths)
                        } else {
                            rawShareStyleJson
                        },
                        allowEmptyStyles = clearThenRestore,
                    ) {
                        gateway.update { restoredSettings }
                        SettingsWriter.awaitPendingWrites()
                    }
                } else {
                    // 旧 main 备份只包含排版样式和共享排版两个文件；缺失的一侧保留本机现有内容。
                    val rawLegacyStyles = legacyReadConfigFile.takeIf(File::isFile)?.readText()
                    val rawLegacyShare = legacyShareReadConfigFile.takeIf(File::isFile)?.readText()
                    restoreReaderStyleFiles(
                        stylesJson = if (shouldRestoreBackgroundResources) {
                            rawLegacyStyles?.let(::resolveReaderBackgroundPaths)
                        } else {
                            rawLegacyStyles
                        },
                        shareStyleJson = if (shouldRestoreBackgroundResources) {
                            rawLegacyShare?.let(::resolveReaderBackgroundPaths)
                        } else {
                            rawLegacyShare
                        },
                    ) { }
                }
                shouldRefreshReadStyle = true
            } catch (e: CancellationException) {
                if (modeFor("readSettings") == RestoreMode.CLEAR_THEN_RESTORE && !readerSettingsFile.isFile) {
                    rollbackConfigCategory("readSettings")
                }
                throw e
            } catch (e: Exception) {
                if (modeFor("readSettings") == RestoreMode.CLEAR_THEN_RESTORE && !readerSettingsFile.isFile) {
                    rollbackConfigCategory("readSettings")
                }
                recordCategoryFailure("readSettings", e)
            }
        }

        // 恢复段评气泡包：新版走整棵树，旧版仍按 zip 兼容恢复，清空模式下显式空备份清空本机。
        val bubbleDir = File(rootPath, Backup.bubblePackagesDirName)
        val legacyBubbleZip = File(rootPath, Backup.legacyBubblePackagesFileName)
        val clearEmptyBubblePackages = modeFor("bubblePackages") == RestoreMode.CLEAR_THEN_RESTORE &&
            scannedById["bubblePackages"]?.status == BACKUP_MANIFEST_STATUS_EMPTY
        if (!categoryBlocked("bubblePackages") &&
            shouldRestoreConfig("bubblePackages") &&
            "bubblePackages" in selectedCategories &&
            (bubbleDir.isDirectory || legacyBubbleZip.isFile || clearEmptyBubblePackages)
        ) {
            emitResourcesStage()
            try {
                when {
                    bubbleDir.isDirectory -> restoreRunCatching {
                        restoreBubblePackageTree(
                            sourceDir = bubbleDir,
                            removeMissing = modeFor("bubblePackages") == RestoreMode.CLEAR_THEN_RESTORE,
                        )
                    }.onFailure { error -> recordCategoryFailure("bubblePackages", error) }
                    legacyBubbleZip.isFile -> restoreRunCatching {
                        restoreBubblePackages(
                            zipFile = legacyBubbleZip,
                            removeMissing = modeFor("bubblePackages") == RestoreMode.CLEAR_THEN_RESTORE,
                        )
                    }.onFailure { error -> recordCategoryFailure("bubblePackages", error) }
                    else -> restoreRunCatching {
                        clearBubblePackageTree()
                    }.onFailure { error -> recordCategoryFailure("bubblePackages", error) }
                }
            } finally {
                markCategoryProcessed("bubblePackages", BackupRestoreStage.RESTORE_RESOURCES)
            }
        }

        // 恢复配置偏好：按类别独立读取、写入与回滚，避免单类别异常误伤其余配置类别。
        val configFile = File(rootPath, "config.xml")
        if (configSelected) {
            emitRestoreProgress(BackupRestoreStage.RESTORE_CONFIG)
        }
        val selectedConfigCategories = (BackupConfig.configCategoryIds + "readSettings").filter { category ->
            shouldRestoreConfig(category) &&
                category in selectedCategories &&
                !isRestoreCategoryIgnored(category)
        }.toSet()
        val legacyConfigResult: Result<Map<String, Any?>> = if (configFile.isFile) {
            runCatching { readBackupConfigXml(configFile) }
        } else {
            runCatching { emptyMap() }
        }
        val allSnapshotKeys = linkedSetOf<String>()
        val allWrittenConfigKeys = linkedSetOf<String>()
        val allIgnoredConfigKeys = linkedSetOf<String>()
        val allUnsupportedConfigKeys = linkedSetOf<String>()
        val allFailedConfigKeys = linkedSetOf<String>()
        selectedConfigCategories.forEach { category ->
            try {
                if (categoryBlocked(category)) return@forEach
                val categoryValues = try {
                    val preferenceFileName =
                        BackupConfigPayloadCodec.preferenceFileByCategory[category]
                    val hasIndependentPayload = category == "readSettings" && readerSettingsFile.isFile ||
                        (preferenceFileName != null && File(rootPath, preferenceFileName).isFile)
                    if (!hasIndependentPayload) legacyConfigResult.getOrThrow()
                    BackupConfigPayloadCodec.readCategoryValues(
                        root = backupRoot,
                        category = category,
                        legacyValues = legacyConfigResult.getOrNull().orEmpty(),
                        categoryForKey = { BackupConfig.configCategoryForKey(it, hasReadSettings = readerSettingsFile.isFile) },
                    )
                } catch (e: CancellationException) {
                    if (modeFor(category) == RestoreMode.CLEAR_THEN_RESTORE) {
                        rollbackConfigCategory(category)
                    }
                    throw e
                } catch (e: Exception) {
                    if (modeFor(category) == RestoreMode.CLEAR_THEN_RESTORE) {
                        rollbackConfigCategory(category)
                    }
                    recordCategoryFailure(category, e)
                    return@forEach
                }
                val pendingThemeJson = if (category == BackupConfig.configCategoryTheme) {
                    try {
                        val themePayload = BackupConfigPayloadCodec.readCategoryPayload(
                            root = backupRoot,
                            fileName = BackupConfigPayloadCodec.preferenceFileByCategory.getValue(BackupConfig.configCategoryTheme),
                        )
                        themePayload?.extras?.get("themes")?.toString()
                            ?: File(rootPath, ThemeConfigStore.configFileName).takeIf(File::isFile)?.readText()
                    } catch (e: CancellationException) {
                        if (modeFor(category) == RestoreMode.CLEAR_THEN_RESTORE) {
                            rollbackConfigCategory(category)
                        }
                        throw e
                    } catch (e: Exception) {
                        if (modeFor(category) == RestoreMode.CLEAR_THEN_RESTORE) {
                            rollbackConfigCategory(category)
                        }
                        recordCategoryFailure(category, e)
                        return@forEach
                    }
                } else {
                    null
                }
                val pendingCoverJson = if (category == BackupConfig.configCategoryCover) {
                    try {
                        val coverPayload = BackupConfigPayloadCodec.readCategoryPayload(
                            root = backupRoot,
                            fileName = BackupConfigPayloadCodec.preferenceFileByCategory.getValue(BackupConfig.configCategoryCover),
                        )
                        coverPayload?.extras?.get("rules")?.toString()
                            ?: File(rootPath, BookCover.configFileName).takeIf(File::isFile)?.readText()
                    } catch (e: CancellationException) {
                        if (modeFor(category) == RestoreMode.CLEAR_THEN_RESTORE) {
                            rollbackConfigCategory(category)
                        }
                        throw e
                    } catch (e: Exception) {
                        if (modeFor(category) == RestoreMode.CLEAR_THEN_RESTORE) {
                            rollbackConfigCategory(category)
                        }
                        recordCategoryFailure(category, e)
                        return@forEach
                    }
                } else {
                    null
                }
                if (categoryValues.isEmpty() && pendingThemeJson == null && pendingCoverJson == null) {
                    if (category == BackupConfig.configCategoryTheme &&
                        modeFor(category) == RestoreMode.CLEAR_THEN_RESTORE
                    ) {
                        ThemeConfigStore.reloadConfigs()
                    }
                    return@forEach
                }
                val ignoredConfigKeys = categoryValues.keys
                    .filterNot { BackupConfig.keyIsNotIgnore(it) }
                    .toSet()
                val supportedConfigKeys = categoryValues.keys
                    .filter { BackupConfigPayloadCodec.isSupportedPreferenceValue(categoryValues[it]) }
                    .toSet()
                val unsupportedConfigKeys = categoryValues.keys - supportedConfigKeys
                allSnapshotKeys += categoryValues.keys
                allIgnoredConfigKeys += ignoredConfigKeys
                allUnsupportedConfigKeys += unsupportedConfigKeys
                try {
                    if (categoryValues.isNotEmpty()) {
                        applyConfigMap(
                            map = categoryValues,
                            aes = aes,
                            restoreResources = shouldRestoreConfigResources,
                            targetCategory = category,
                            hasReadSettings = readerSettingsFile.isFile,
                            onMissingResource = {
                                recordCategoryWarning(category, RestoreWarningReason.MISSING_RESOURCE)
                            },
                        )
                    }
                    if (pendingThemeJson != null) {
                        if (modeFor(category) == RestoreMode.CLEAR_THEN_RESTORE) {
                            ThemeConfigStore.replaceConfigs(pendingThemeJson)
                        } else {
                            ThemeConfigStore.mergeConfigs(pendingThemeJson)
                        }
                    } else if (category == BackupConfig.configCategoryTheme &&
                        modeFor(category) == RestoreMode.CLEAR_THEN_RESTORE
                    ) {
                        ThemeConfigStore.reloadConfigs()
                    }
                    if (pendingCoverJson != null) {
                        if (BookCover.validateCoverRuleJson(pendingCoverJson)) {
                            val rule = GSON.fromJsonObject<BookCover.CoverRule>(pendingCoverJson).getOrThrow()
                            require(!rule.searchUrl.isNullOrBlank() && !rule.coverRule.isNullOrBlank()) {
                                "封面规则格式无效"
                            }
                        }
                        BookCover.saveCoverRule(pendingCoverJson)
                    }
                    allWrittenConfigKeys += (supportedConfigKeys - ignoredConfigKeys)
                    if (category == "readSettings") {
                        shouldRefreshReadStyle = true
                    }
                } catch (e: CancellationException) {
                    rollbackConfigCategory(category, categoryValues.keys)
                    throw e
                } catch (e: Exception) {
                    rollbackConfigCategory(category, categoryValues.keys)
                    allFailedConfigKeys += (supportedConfigKeys - ignoredConfigKeys)
                    recordCategoryFailure(category, e)
                }
            } finally {
                markCategoryProcessed(category, BackupRestoreStage.RESTORE_CONFIG)
            }
        }
        if (shouldRefreshReadStyle && !BackupConfig.ignoreReadConfig) {
            // 两个阅读配置文件与 config.xml（含 readStyleSelect / shareLayout）都落地后再整体重读，
            // 既避免 shareConfig 兜底取到旧列表，也保证发布的样式状态与恢复后的选中样式、共享开关一致。
            get<ReadStyleGateway>().refresh()
            // refresh 只重建 Compose 侧 state；阅读器开着时渲染层的两份快照（RenderStyle/
            // TipStyle）与已排版内容不会跟着刷新，得走配置总线让 controller 重建并重排。
            // 阅读器没开时无人消费，重开后由 Compose 阅读路由的分页重建入口兜底。
            ReadConfigUpdateBus.post(
                setOf(
                    ConfigUpdateAction.UpdateBackground,
                    ConfigUpdateAction.UpdateStyle,
                    ConfigUpdateAction.ReloadContent,
                    ConfigUpdateAction.RebuildWholeBookPageIndex,
                )
            )
            postEvent(EventBus.UPDATE_READ_ACTION_BAR, true)
        }
        val restoreConfigKeyReport = if (allSnapshotKeys.isNotEmpty()) {
            BackupConfigIntegrityChecker.check(
                snapshotKeys = allSnapshotKeys,
                written = allWrittenConfigKeys,
                ignored = allIgnoredConfigKeys,
                unsupported = allUnsupportedConfigKeys,
                failed = allFailedConfigKeys,
            )
        } else {
            BackupConfigKeyReport()
        }
        if (savedKeepSnapshotKeys.isNotEmpty()) {
            restoreApplicationSnapshot(
                snapshotDir = keepSnapshotDir,
                savedKeys = savedKeepSnapshotKeys,
                excludedBookUrls = deletedDuplicateBookUrls,
                onCategoryFailure = { category, error -> recordCategoryFailure(category, error) },
            )
            keepSnapshotRestored = true
            FileUtils.delete(keepSnapshotDir)
        }
        completedProgressCategories.addAll(selectedCategories)
        emitRestoreProgress(BackupRestoreStage.REFRESH_RUNTIME)
        val effectiveSelectedForResult = effectiveSelectedForSnapshots
        val afterCounts = linkedMapOf<String, Int>()
        val afterFingerprints = linkedMapOf<String, Map<String, String>>()
        scannedCategories
            .map { it.id }
            .filter { categoryId ->
                categoryId in effectiveSelectedForResult &&
                    !isRestoreCategoryIgnored(categoryId) &&
                    categoryId !in categoryFailures
            }
            .forEach { categoryId ->
                val snapshot = captureCategorySnapshot(categoryId)
                afterCounts[categoryId] = snapshot.itemCount
                afterFingerprints[categoryId] = snapshot.fingerprints
            }
        val result = buildRestoreOperationResult(
            scannedCategories = scannedCategories,
            selectedCategories = effectiveSelectedForResult,
            beforeCounts = beforeCounts,
            afterCounts = afterCounts,
            beforeFingerprints = beforeFingerprints,
            afterFingerprints = afterFingerprints,
            categoryFailures = categoryFailures,
            categoryWarnings = categoryWarnings,
            configKeys = restoreConfigKeyReport,
        )
        withContext(Main) {
            delay(100)
            get<AppLocaleGateway>().apply { setLanguage(currentLanguage) }
            if (!BuildConfig.DEBUG) {
                LauncherIconHelp.changeIcon(appCtx.getPrefString(PreferKey.launcherIcon))
            }
            ThemeConfigStore.applyDayNight(appCtx)
        }
        emitRestoreProgress(BackupRestoreStage.COMPLETE)
        return result
        } finally {
            // 若 KEEP_APPLICATION 在写回本地快照前被取消或异常中断，必须在 finally 内兜底恢复本机表，避免被备份覆盖。
            if (savedKeepSnapshotKeys.isNotEmpty() && !keepSnapshotRestored) {
                withContext(NonCancellable) {
                    runCatching {
                        restoreApplicationSnapshot(
                            snapshotDir = keepSnapshotDir,
                            savedKeys = savedKeepSnapshotKeys,
                            excludedBookUrls = deletedDuplicateBookUrls,
                        )
                    }.onFailure { error ->
                        AppLog.put("保留本机模式兜底回灌快照失败\n${error.localizedMessage}", error)
                    }
                }
            }
            FileUtils.delete(keepSnapshotDir)
        }
    }

    private val applicationCategoryIds: List<String>
        get() = BackupRestoreCategoryCatalog.allCategoryIds

    private suspend fun countApplicationCategories(selectedCategories: Set<String>): Map<String, Int> = buildMap {
        applicationCategoryIds.forEach { category ->
            if (isSelected(category, selectedCategories)) {
                put(category, countApplicationCategory(category))
            }
        }
    }

    private fun buildRestoreOperationResult(
        scannedCategories: List<BackupScanCategory>,
        selectedCategories: Set<String>,
        beforeCounts: Map<String, Int>,
        afterCounts: Map<String, Int>,
        beforeFingerprints: CategoryFingerprints,
        afterFingerprints: CategoryFingerprints,
        categoryFailures: Map<String, RestoreFailureReason>,
        categoryWarnings: Map<String, Set<RestoreWarningReason>>,
        configKeys: BackupConfigKeyReport,
    ): RestoreOperationResult {
        val categories = scannedCategories.map { category ->
            val categoryId = category.id
            val backupCount = category.itemCount ?: category.files.size
            val beforeCount = beforeCounts[categoryId] ?: 0
            val afterCount = afterCounts[categoryId] ?: beforeCount
            val beforeItems = beforeFingerprints[categoryId]
            val afterItems = afterFingerprints[categoryId]
            val unchanged = (beforeItems != null || afterItems != null) && beforeItems == afterItems
            val status = resolveRestoreCategoryStatus(
                isSelected = categoryId in selectedCategories,
                isIgnored = isRestoreCategoryIgnored(categoryId),
                hasFailure = categoryId in categoryFailures,
                manifestStatus = category.status,
                backupCount = backupCount,
                unchanged = unchanged,
                afterCount = afterCount,
            )
            val changes = if (status == RestoreCategoryStatus.RESTORED ||
                (status == RestoreCategoryStatus.EMPTY && !unchanged)
            ) {
                RestoreChangeStatsCalculator.calculateFromFingerprints(
                    beforeItems = beforeItems.orEmpty(),
                    afterItems = afterItems.orEmpty(),
                )
            } else {
                RestoreChangeStats()
            }
            RestoreCategoryResult(
                categoryId = categoryId,
                backupCount = backupCount,
                beforeCount = beforeCount,
                afterCount = afterCount,
                status = status,
                failureReason = categoryFailures[categoryId],
                warnings = categoryWarnings[categoryId].orEmpty().sorted().toImmutableList(),
                changes = changes,
            )
        }
        return RestoreOperationResult(
            success = categoryFailures.isEmpty(),
            categories = categories.toImmutableList(),
            failureReason = categoryFailures.values.firstOrNull(),
            configKeys = configKeys,
        )
    }

    private fun isRestoreCategoryIgnored(category: String): Boolean = when {
        category in BackupConfig.dbIgnoreKeys -> !BackupConfig.dbIsNotIgnored(category)
        category == "readSettings" -> BackupConfig.ignoreReadConfig
        category == "themeConfig" -> BackupConfig.ignoreThemeConfig
        category == "coverConfig" -> BackupConfig.ignoreCoverConfig
        category == "mainNavigation" -> BackupConfig.ignoreMainNavigation
        category == "homepageSettings" -> BackupConfig.ignoreHomepageSettings
        category == "bookshelfSettings" -> BackupConfig.ignoreBookshelfLayout
        category == "mangaSettings" -> BackupConfig.ignoreManga
        else -> false
    }

    private suspend fun countApplicationCategory(category: String): Int = when (category) {
        "bookshelf" -> appDb.bookDao.all.size
        "bookmark" -> appDb.bookmarkDao.all.size + appDb.bookMarkingDao.all.size
        "bookGroup" -> appDb.bookGroupDao.all.size
        "bookSeries" -> appDb.bookSeriesDao.all().size
        "bookSource" -> appDb.bookSourceDao.all.size
        "rssSource" -> appDb.rssSourceDao.all.size
        "rssStar" -> appDb.rssStarDao.all.size
        "replaceRule" -> appDb.replaceRuleDao.all.size
        "readRecord" -> appDb.readRecordDao.all.size +
            appDb.readRecordDao.allDetail.size +
            appDb.readRecordDao.allSession.size
        "searchHistory" -> appDb.searchKeywordDao.all.size
        "sourceSub" -> appDb.ruleSubDao.all.size
        "txtTocRule" -> appDb.txtTocRuleDao.all.size
        "httpTTS" -> get<HttpTtsRepository>().backupSnapshot().let { it.sources.size + it.voices.size }
        "dictRule" -> appDb.dictRuleDao.all.size
        "keyboardAssists" -> appDb.keyboardAssistsDao.all.size
        "homepageModules" -> appDb.homepageModuleDao.getAll().size
        "homepageCustomSets" -> appDb.homepageCustomSetDao.getAll().size
        "highlightRule" -> appDb.highlightRuleDao.getAll().size
        "highlightTagRule" -> appDb.highlightTagRuleDao.getAll().size
        "tagGroupRule" -> appDb.tagGroupRuleDao.getAll().size
        "server" -> appDb.serverDao.all.size
        "directLinkUploadRule" -> if (DirectLinkUpload.getConfig() != null) 1 else 0
        in BackupConfig.configCategoryIds -> {
            val baseCount = AppConfigStore.preferences.asMap().count {
                !BackupConfig.isReadSettingsKey(it.key.name) &&
                    BackupConfig.keyIsNotIgnore(it.key.name, false) &&
                    BackupConfig.configCategoryForKey(it.key.name) == category
            }
            when (category) {
                BackupConfig.configCategoryTheme -> baseCount + ThemeConfigStore.snapshotConfigs().size
                BackupConfig.configCategoryCover -> baseCount + if (BookCover.getConfig() != null) 1 else 0
                else -> baseCount
            }
        }
        "readSettings" -> {
            val settingsCount = GSON.toJsonTree(get<ReadSettingsGateway>().currentSettings)
                .takeIf { it.isJsonObject }
                ?.asJsonObject
                ?.entrySet()
                ?.size
                ?: 0
            val stylesCount = ReadBookConfig.configCount
            val shareCount = if (
                File(ReadBookConfig.shareConfigFilePath).isFile ||
                runCatching { get<ReadStyleGateway>().exportShareConfigJson() }.getOrNull() != null
            ) {
                1
            } else {
                0
            }
            settingsCount + stylesCount + shareCount
        }
        "backgroundResources" -> resourceFileCount(appCtx.externalFiles.getFile("bg"))
        "configResources" -> resourceFileCount(appCtx.externalFiles.getFile("config-resources"))
        "bubblePackages" -> resourceTreeSnapshot(BubblePackageManager.rootDir).size
        else -> 0
    }

    private suspend fun restoreConfigResources(
        path: String,
        removeMissing: Boolean,
        includePaths: Set<String>? = null,
    ) = withContext(IO) {
        restoreResourceDirectory(
            sourceDir = File(path, Backup.configResourceDirName),
            targetDir = appCtx.externalFiles.getFile("config-resources"),
            removeMissing = removeMissing,
            includePaths = includePaths,
        )
    }

    private fun resolveHighlightResourceMarkers(
        json: String,
        onMissingResource: () -> Unit,
    ): String {
        val configResourceRoot = appCtx.externalFiles.getFile("config-resources")
        return BackupResourceMarkerPolicy.resolveHighlightRuleResources(json) { relativePath ->
            val target = BackupResourceMarkerPolicy.resolveSafeResourceFile(
                configResourceRoot,
                relativePath,
            )
            if (target != null && target.isFile) {
                target.absolutePath
            } else {
                onMissingResource()
                ""
            }
        }
    }

    private fun preserveLocalReaderResourceMarkers(
        backupValue: String,
        currentValue: String,
    ): String {
        val mergedJson = BackupResourceMarkerPolicy.mergeLocalMarkers(backupValue, currentValue)
        val merged = GSON.fromJsonObject<Map<String, String>>(mergedJson).getOrNull()
            ?: return backupValue
        return ReadBookConfig.encodeReadMenuCustomIcons(merged)
    }

    private fun resolveReaderResourceMarkers(
        json: String,
        onMissingResource: () -> Unit,
    ): String {
        val configResourceRoot = appCtx.externalFiles.getFile("config-resources")
        return BackupResourceMarkerPolicy.resolveReadSettingsMarkers(json) { relativePath ->
            val target = BackupResourceMarkerPolicy.resolveSafeResourceFile(
                configResourceRoot,
                relativePath,
            )
            if (target != null && target.isFile) {
                target.absolutePath
            } else {
                onMissingResource()
                ""
            }
        }
    }

    private fun resolveReaderBackgroundPaths(json: String): String {
        val bgDir = appCtx.externalFiles.getFile("bg")
        return BackupResourceMarkerPolicy.rewriteReadStyleBackgroundPaths(json) { fileName ->
            BackupResourceMarkerPolicy.resolveSafeResourceFile(bgDir, fileName)
                ?.takeIf(File::isFile)
                ?.absolutePath
        }
    }

    private suspend fun restoreBackgrounds(
        path: String,
        removeMissing: Boolean,
    ) = withContext(IO) {
        restoreResourceDirectory(
            sourceDir = File(path, Backup.backgroundDirName),
            targetDir = appCtx.externalFiles.getFile("bg"),
            removeMissing = removeMissing,
        )
    }

    private suspend fun clearBubblePackageTree() = withContext(IO) {
        val parentDir = BubblePackageManager.rootDir.parentFile
            ?: error("bubble package root has no parent")
        parentDir.mkdirs()
        val staging = File(parentDir, ".bubblePackages.clear-${UUID.randomUUID()}")
            .apply { mkdirs() }
        try {
            BubblePackageManager.replacePackageTree(staging, allowEmpty = true)
        } finally {
            staging.deleteRecursively()
        }
    }

    /**
     * 目录式恢复（新版备份）：把备份里的包拷进 `rootDir` 同分区的暂存树，再由
     * [BubblePackageManager.replacePackageTree] 整棵替换。事务失败会回滚旧树；
     * 任何一包清单不合格都整体拒绝，不会留下半套包。
     */
    private suspend fun restoreBubblePackageTree(
        sourceDir: File,
        removeMissing: Boolean,
    ) = withContext(IO) {
        val sourceSnapshot = resourceContentSnapshot(sourceDir)
        if (sourceSnapshot.isNotEmpty() &&
            sourceSnapshot == resourceContentSnapshot(BubblePackageManager.rootDir)
        ) {
            return@withContext
        }
        val parentDir = BubblePackageManager.rootDir.parentFile
            ?: error("bubble package root has no parent")
        parentDir.mkdirs()
        val staging = File(parentDir, ".bubblePackages.restore-${UUID.randomUUID()}")
            .apply { mkdirs() }
        try {
            sourceDir.listFiles()
                ?.filter { it.isDirectory && !it.name.startsWith('.') }
                ?.forEach { dir ->
                    check(dir.copyRecursively(File(staging, dir.name), overwrite = true)) {
                        "failed to stage ${dir.name}"
                    }
                }
            if (staging.listFiles().isNullOrEmpty() && removeMissing) {
                BubblePackageManager.replacePackageTree(staging, allowEmpty = true)
                return@withContext
            }
            // 交给整树校验拒绝空目录，避免损坏或非结构化的包被当作缺失。
            BubblePackageManager.replacePackageTree(staging)
        } finally {
            staging.deleteRecursively()
        }
    }

    /**
     * 旧版备份（`bubblePackages.zip`）的恢复：解压到 rootDir 下的隐藏暂存目录（同分区才能走原子
     * move），再逐个包校验清单后原子安装；坏包只记日志，不影响其余备份项。
     */
    private suspend fun restoreBubblePackages(
        zipFile: File,
        removeMissing: Boolean = false,
    ) = withContext(IO) {
        val rootDir = BubblePackageManager.rootDir.apply { mkdirs() }
        val stagingRoot = File(rootDir, ".restore-${UUID.randomUUID()}").apply { mkdirs() }
        try {
            val scopeContext = currentCoroutineContext()
            zipFile.inputStream().use { input ->
                BackupZipExtractor.extract(input, stagingRoot) {
                    scopeContext.ensureActive()
                }
            }
            val container = File(stagingRoot, "bubblePackages").takeIf { it.isDirectory }
                ?: stagingRoot
            if (removeMissing) {
                val packages = container.listFiles().orEmpty()
                    .filter { it.isDirectory && !it.name.startsWith('.') }
                require(packages.isNotEmpty()) { "备份里没有可恢复的气泡包" }
                val cleanStaging = File(
                    rootDir.parentFile ?: error("bubble package root has no parent"),
                    ".bubblePackages.legacy-${UUID.randomUUID()}",
                ).apply { mkdirs() }
                try {
                    packages.forEach { staged ->
                        check(staged.copyRecursively(File(cleanStaging, staged.name), overwrite = true)) {
                            "failed to stage ${staged.name}"
                        }
                    }
                    BubblePackageManager.replacePackageTree(cleanStaging, allowEmpty = false)
                } finally {
                    cleanStaging.deleteRecursively()
                }
            } else {
                val packages = container.listFiles().orEmpty()
                    .filter { it.isDirectory && !it.name.startsWith('.') }
                require(packages.isNotEmpty()) { "备份里没有可恢复的气泡包" }
                var firstFailure: Exception? = null
                for (staged in packages) {
                    try {
                        BubblePackageManager.installStagedPackage(staged)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        if (firstFailure == null) firstFailure = e
                        AppLog.put("恢复气泡包失败：${staged.name}\n${e.localizedMessage}", e)
                    }
                }
                BubblePackageManager.invalidateCurrentEntry()
                if (firstFailure != null) throw firstFailure
            }
        } finally {
            stagingRoot.deleteRecursively()
        }
    }

    private fun localBookLocationStatus(bookUrl: String): LocalBookLocationStatus {
        val uri = bookUrl.takeIf { it.isUri() }?.toUri()
        if (uri?.isContentScheme() == true) {
            // Provider 离线、临时权限问题与文件确实删除无法可靠区分，失败时保守保留记录。
            return kotlin.runCatching {
                if (appCtx.contentResolver.openInputStream(uri)?.use { true } == true) {
                    LocalBookLocationStatus.Available
                } else {
                    LocalBookLocationStatus.Unknown
                }
            }.getOrDefault(LocalBookLocationStatus.Unknown)
        }

        val file = File(uri?.path ?: bookUrl)
        if (file.isFile) return LocalBookLocationStatus.Available
        return when (runCatching { Environment.getExternalStorageState(file) }.getOrNull()) {
            Environment.MEDIA_MOUNTED,
            Environment.MEDIA_MOUNTED_READ_ONLY -> LocalBookLocationStatus.Missing

            Environment.MEDIA_UNKNOWN -> LocalBookLocationStatus.Unknown
            null -> LocalBookLocationStatus.Unknown
            else -> LocalBookLocationStatus.Unknown
        }
    }

    /** 导入汇总记录时统一到本地分区，取已有与导入两者中的较大时长，保证重复导入幂等。 */
    private suspend fun restoreReadRecord(readRecord: ReadRecord, mode: RestoreMode) {
        val localRecord = readRecord.copy(
            deviceId = LOCAL_READ_RECORD_DEVICE_ID,
            bookName = ReadRecordIdentity.bookName(readRecord.bookName),
            bookAuthor = ReadRecordIdentity.author(readRecord.bookAuthor)
        )
        val existing = appDb.readRecordDao.getReadRecord(
            localRecord.deviceId,
            localRecord.bookName,
            localRecord.bookAuthor
        )
        if (mode == RestoreMode.KEEP_APPLICATION && existing != null) return
        appDb.readRecordDao.insert(
            existing?.copy(
                readTime = maxOf(existing.readTime, localRecord.readTime),
                lastRead = maxOf(existing.lastRead, localRecord.lastRead)
            ) ?: localRecord
        )
    }

    /** 导入每日详情时统一到本地分区，取已有与导入两者中的较大统计值，保证重复导入幂等。 */
    private suspend fun restoreReadRecordDetail(detail: ReadRecordDetail, mode: RestoreMode) {
        val localDetail = detail.copy(
            deviceId = LOCAL_READ_RECORD_DEVICE_ID,
            bookName = ReadRecordIdentity.bookName(detail.bookName),
            bookAuthor = ReadRecordIdentity.author(detail.bookAuthor)
        )
        val existing = appDb.readRecordDao.getDetail(
            localDetail.deviceId,
            localDetail.bookName,
            localDetail.bookAuthor,
            localDetail.date
        )
        if (mode == RestoreMode.KEEP_APPLICATION && existing != null) return
        appDb.readRecordDao.insertDetail(
            existing?.copy(
                readTime = maxOf(existing.readTime, localDetail.readTime),
                readWords = maxOf(existing.readWords, localDetail.readWords),
                firstReadTime = minPositive(existing.firstReadTime, localDetail.firstReadTime),
                lastReadTime = maxOf(existing.lastReadTime, localDetail.lastReadTime)
            ) ?: localDetail
        )
    }

    /** 导入会话时统一到本地分区，并按完整会话身份跳过已有副本。 */
    private suspend fun restoreReadRecordSession(
        session: ReadRecordSession,
        mode: RestoreMode,
        existingBookKeys: Set<Pair<String, String>> = emptySet(),
    ): Boolean {
        val localSession = session.copy(
            deviceId = LOCAL_READ_RECORD_DEVICE_ID,
            bookName = ReadRecordIdentity.bookName(session.bookName),
            bookAuthor = ReadRecordIdentity.author(session.bookAuthor)
        )
        if (mode == RestoreMode.KEEP_APPLICATION &&
            (localSession.bookName to localSession.bookAuthor) in existingBookKeys
        ) {
            return false
        }
        val existing = appDb.readRecordDao.getSession(
            localSession.deviceId,
            localSession.bookName,
            localSession.bookAuthor,
            localSession.bookUrl,
            localSession.startTime,
            localSession.endTime,
            localSession.words
        )
        if (existing == null) {
            appDb.readRecordDao.insertSession(localSession.copy(id = 0L))
            return true
        }
        return false
    }

    /** 导入完成后，将能唯一匹配书架作者的旧空作者记录迁移到规范作者。 */
    private suspend fun reconcileReadRecordAliases() {
        val repository = get<ReadRecordRepository>()
        appDb.readRecordDao.all
            .filter { it.bookAuthor.isBlank() }
            .forEach { source ->
                val authors = appDb.bookDao.findByName(source.bookName)
                    .asSequence()
                    .map { it.author.trim() }
                    .filter { it.isNotBlank() }
                    .distinct()
                    .toList()
                val author = authors.singleOrNull() ?: return@forEach
                repository.mergeIndependentReadRecordsInto(
                    targetRecord = ReadRecord(
                        deviceId = source.deviceId,
                        bookName = source.bookName,
                        bookAuthor = ReadRecordIdentity.author(author),
                    ),
                    sourceRecords = listOf(source),
                )
            }
    }

    private fun minPositive(left: Long, right: Long): Long {
        return when {
            left <= 0L -> right
            right <= 0L -> left
            else -> minOf(left, right)
        }
    }

    private suspend fun applyConfigMap(
        map: Map<String, Any?>,
        aes: BackupAES,
        restoreResources: Boolean,
        targetCategory: String,
        hasReadSettings: Boolean,
        onMissingResource: (() -> Unit)? = null,
    ) {
        val localValues = AppConfigStore.preferences.asMap().entries
            .associate { it.key.name to it.value }
        val configResourceRoot = appCtx.externalFiles.getFile("config-resources")
        val resolvedMap = map.mapValues { (key, value) ->
            val marker = (value as? String)?.takeIf { it.startsWith("backup-resource:") }
            when {
                marker == null -> value
                restoreResources -> {
                    val target = BackupResourceMarkerPolicy.resolveSafeResourceFile(
                        configResourceRoot,
                        marker.removePrefix("backup-resource:"),
                    )
                    if (target != null && target.isFile) {
                        target.absolutePath
                    } else {
                        onMissingResource?.invoke()
                        localValues[key]
                    }
                }
                else -> localValues[key]
            }
        }
        val finalMap = normalizeConfigMap(
            map = resolvedMap,
            keyIsNotIgnore = {
                BackupConfig.keyIsNotIgnore(it) &&
                    BackupConfig.configCategoryForKey(it, hasReadSettings = hasReadSettings) == targetCategory
            },
            decryptWebDavPassword = { runCatching { aes.decryptStr(it) }.getOrNull() },
        )
        // 必须等待这一次写入完成，失败时由调用方显示恢复错误。
        AppConfigStore.putAllAndAwait(finalMap)
        if (finalMap.keys.any {
                it == PreferKey.webDavUrl ||
                    it == PreferKey.webDavDir ||
                    it == PreferKey.webDavAccount ||
                    it == PreferKey.webDavPassword
            }
        ) {
            // WebDAV 授权缓存不随设置写入自动更新；恢复后立即重建，避免必须重启应用才生效。
            AppWebDav.upConfig()
        }
    }

    /**
     * 恢复源自带的发言人 / 情绪目录。
     *
     * `speakersJson` / `emotionsJson` 不写回源行，目录的权威副本在 `read_aloud_voices`，
     * 所以只能拿原始文本再解析一次——光看反序列化出来的实体拿不到这两个字段。
     */
    private suspend fun restoreHttpTtsCatalogs(
        path: String,
        fileName: String,
        sources: List<HttpTTS>,
    ) {
        val file = File(path, fileName)
        if (!file.exists()) return
        val drafts = HttpTtsCatalogParser.parseList(file.readText())
        require(drafts.size == sources.size) { "httpTTS 目录条数与源条数不一致" }
        val voicesFile = File(path, "httpTtsVoices.json")
        val voices = if (voicesFile.exists()) {
            // 不能把损坏的新备份当成旧备份忽略，否则会静默丢失排除状态。
            GSON.fromJsonArray<ReadAloudVoiceEntity>(voicesFile.readText()).getOrThrow()
        } else null
        get<HttpTtsRepository>().restore(sources.zip(drafts), voices)
    }

    private inline fun <reified T> readJsonListOrNull(
        path: String,
        fileName: String,
    ): List<T>? {
        val file = File(path, fileName)
        if (!file.exists()) {
            LogUtils.d(TAG, "阅读恢复备份 $fileName 文件不存在")
            return null
        }
        LogUtils.d(TAG, "阅读恢复备份 $fileName 文件大小 ${file.length()}")
        return try {
            FileInputStream(file).use {
                GSON.fromJsonArray<T>(it).getOrThrow().also { list ->
                    LogUtils.d(TAG, "阅读恢复备份 $fileName 列表大小 ${list.size}")
                }
            }
        } catch (e: Exception) {
            AppLog.put("$fileName\n读取解析出错\n${e.localizedMessage}", e)
            throw e
        }
    }

}
