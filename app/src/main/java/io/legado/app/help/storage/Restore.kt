package io.legado.app.help.storage

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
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
import io.legado.app.constant.PreferKey
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookGroup
import io.legado.app.data.entities.BookMarking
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
import io.legado.app.domain.model.RestoreFailureReason
import io.legado.app.domain.model.RestoreWarningReason
import io.legado.app.domain.model.RestoreOperationResult
import io.legado.app.domain.model.RestoreCategoryResult
import io.legado.app.domain.model.RestoreCategoryStatus
import io.legado.app.domain.model.RestorePreview
import io.legado.app.data.repository.HttpTtsRepository
import io.legado.app.data.entities.ReadAloudVoiceEntity
import io.legado.app.help.AppWebDav
import io.legado.app.help.DirectLinkUpload
import io.legado.app.help.LauncherIconHelp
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
import io.legado.app.model.BookCover
import io.legado.app.model.localBook.LocalBook
import io.legado.app.ui.book.read.ConfigUpdateAction
import io.legado.app.ui.book.read.ReadConfigUpdateBus
import io.legado.app.utils.ACache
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.Dispatchers.Main
import kotlinx.coroutines.delay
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
import java.util.UUID

/**
 * 恢复
 */
private typealias RestoreSnapshot = Map<String, String>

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

    internal fun previewUnzipped(path: String): RestorePreview {
        val scan = BackupManifestScanner.scan(File(path))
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
            ignoredCategories = scan.categories
                .filter { isRestoreCategoryIgnored(it.id) }
                .mapTo(linkedSetOf()) { it.id }.toImmutableSet(),
        )
    }

    /**
     * 仅解压并扫描备份，不执行任何恢复写入。
     * 预览与实际恢复共用 [BackupManifestScanner]，避免页面自行按文件名统计。
     */
    suspend fun preview(context: Context, uri: Uri): RestorePreview {
        return BackupRestoreLock.withLock {
            FileUtils.delete(Backup.backupPath)
            if (uri.isContentScheme()) {
                DocumentFile.fromSingleUri(context, uri)?.openInputStream()?.use {
                    BackupZipExtractor.extract(it, File(Backup.backupPath))
                } ?: error("无法打开备份文件")
            } else {
                BackupZipExtractor.extract(File(uri.path!!).inputStream(), File(Backup.backupPath))
            }
            previewUnzipped(Backup.backupPath)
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
    ): RestoreOperationResult {
        return BackupRestoreLock.withLock {
            val operationId = UUID.randomUUID().toString()
            LogUtils.d(TAG, "开始恢复备份 uri:$uri")
            BackupRestoreProgressBus.emit(
                BackupRestoreProgress(
                    operationId = operationId,
                    stage = BackupRestoreStage.PREPARE,
                )
            )
            val unzipResult = restoreRunCatching {
                FileUtils.delete(Backup.backupPath)
                if (uri.isContentScheme()) {
                    DocumentFile.fromSingleUri(context, uri)!!.openInputStream()!!.use {
                        BackupZipExtractor.extract(it, File(Backup.backupPath))
                    }
                } else {
                    BackupZipExtractor.extract(File(uri.path!!).inputStream(), File(Backup.backupPath))
                }
            }.onFailure {
                AppLog.put("复制解压文件出错\n${it.localizedMessage}", it)
            }
            unzipResult.getOrElse { error ->
                throw IllegalStateException("无法解压备份文件：${error.localizedMessage ?: error::class.simpleName}", error)
            }
            BackupRestoreProgressBus.emit(
                BackupRestoreProgress(
                    operationId = operationId,
                    stage = BackupRestoreStage.READ_BACKUP,
                )
            )
            val result = restoreUnzipped(
                Backup.backupPath,
                mode,
                selectedCategories,
                categoryModes,
                operationId = operationId,
            )
            if (result.success) {
                LocalConfig.lastBackup = System.currentTimeMillis()
            }
            result
        }
    }

    suspend fun restoreLocked(path: String) {
        BackupRestoreLock.withLock {
            restoreUnzipped(path)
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
        return restore(path, mode, selectedCategories, categoryModes, operationId)
    }

    private fun isSelected(category: String, selectedCategories: Set<String>): Boolean =
        selectedCategories.isEmpty() || category in selectedCategories

    private fun captureApplicationSnapshot(
        selectedCategories: Set<String>,
        includeCategory: (String) -> Boolean = { true },
    ): RestoreSnapshot {
        fun selected(category: String) =
            isSelected(category, selectedCategories) && includeCategory(category)
        return buildMap {
            if (selected("bookshelf")) put("bookshelf", GSON.toJson(appDb.bookDao.all))
            if (selected("bookmark")) {
                put("bookmark", GSON.toJson(appDb.bookmarkDao.all))
                put("bookMarking", GSON.toJson(appDb.bookMarkingDao.all))
            }
            if (selected("bookGroup")) put("bookGroup", GSON.toJson(appDb.bookGroupDao.all))
            if (selected("bookSource")) put("bookSource", GSON.toJson(appDb.bookSourceDao.all))
            if (selected("rssSource")) put("rssSource", GSON.toJson(appDb.rssSourceDao.all))
            if (selected("rssStar")) put("rssStar", GSON.toJson(appDb.rssStarDao.all))
            if (selected("replaceRule")) put("replaceRule", GSON.toJson(appDb.replaceRuleDao.all))
            if (selected("searchHistory")) put("searchHistory", GSON.toJson(appDb.searchKeywordDao.all))
            if (selected("sourceSub")) put("sourceSub", GSON.toJson(appDb.ruleSubDao.all))
            if (selected("txtTocRule")) put("txtTocRule", GSON.toJson(appDb.txtTocRuleDao.all))
            if (selected("dictRule")) put("dictRule", GSON.toJson(appDb.dictRuleDao.all))
            if (selected("keyboardAssists")) put("keyboardAssists", GSON.toJson(appDb.keyboardAssistsDao.all))
            if (selected("homepageModules")) put("homepageModules", GSON.toJson(appDb.homepageModuleDao.getAll()))
            if (selected("homepageCustomSets")) put("homepageCustomSets", GSON.toJson(appDb.homepageCustomSetDao.getAll()))
            if (selected("highlightRule")) put("highlightRule", GSON.toJson(appDb.highlightRuleDao.getAll()))
            if (selected("highlightTagRule")) put("highlightTagRule", GSON.toJson(appDb.highlightTagRuleDao.getAll()))
            if (selected("tagGroupRule")) put("tagGroupRule", GSON.toJson(appDb.tagGroupRuleDao.getAll()))
            if (selected("httpTTS")) put("httpTTS", GSON.toJson(appDb.httpTTSDao.all))
            if (selected("server")) put("server", GSON.toJson(appDb.serverDao.all))
            BackupConfig.configCategoryIds.forEach { category ->
                if (selected(category)) {
                    val values = AppConfigStore.preferences.asMap()
                        .entries
                        .associate { it.key.name to it.value }
                        .filterKeys { BackupConfig.configCategoryForKey(it) == category }
                    put(category, GSON.toJson(values))
                }
            }
            if (selected("readSettings")) {
                put("readSettings", GSON.toJson(get<ReadSettingsGateway>().currentSettings))
            }
            if (selected("backgroundResources")) {
                put(
                    "backgroundResources",
                    GSON.toJson(resourceTreeSnapshot(appCtx.externalFiles.getFile("bg"))),
                )
            }
            if (selected("configResources")) {
                put(
                    "configResources",
                    GSON.toJson(resourceTreeSnapshot(appCtx.externalFiles.getFile("config-resources"))),
                )
            }
            if (selected("bubblePackages")) {
                put(
                    "bubblePackages",
                    GSON.toJson(resourceTreeSnapshot(BubblePackageManager.rootDir)),
                )
            }
            if (selected("readRecord")) {
                put("readRecord", GSON.toJson(appDb.readRecordDao.all))
                put("readRecordDetail", GSON.toJson(appDb.readRecordDao.allDetail))
                put("readRecordSession", GSON.toJson(appDb.readRecordDao.allSession))
            }
        }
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

    /** 同步一个资源目录；保留模式只覆盖备份文件，清空模式才删除备份中不存在的文件。 */
    private fun restoreResourceDirectory(
        sourceDir: File,
        targetDir: File,
        removeMissing: Boolean,
        includePaths: Set<String>? = null,
    ) {
        if (!sourceDir.isDirectory) return
        val sourceFiles = sourceDir.walkTopDown()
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
        sourceFiles.values.forEach { source ->
            val relative = sourceDir.toPath().relativize(source.toPath())
                .toString()
                .replace(File.separatorChar, '/')
            copyResourceIfChanged(source, File(targetDir, relative))
        }
        if (removeMissing) {
            targetDir.walkTopDown()
                .filter(File::isFile)
                .toList()
                .forEach { target ->
                    val relative = targetDir.toPath().relativize(target.toPath())
                        .toString()
                        .replace(File.separatorChar, '/')
                    if ((includePaths == null || relative in includePaths) && relative !in sourceFiles) {
                        target.delete()
                    }
                }
        }
    }

    /** 整个资源树内容一致时直接跳过事务和复制，用于段评气泡整树恢复。 */
    private fun resourceTreeContentEquals(sourceRoot: File, targetRoot: File): Boolean =
        resourceContentSnapshot(sourceRoot) == resourceContentSnapshot(targetRoot)

    private fun resourceContentSnapshot(root: File): Map<String, String> {
        if (!root.isDirectory) return emptyMap()
        return root.walkTopDown()
            .filter(File::isFile)
            .filter { file ->
                val relative = root.toPath().relativize(file.toPath())
                relative.none { segment -> segment.toString().startsWith(".") } &&
                    !(root.name == "bubblePackages" && relative.firstOrNull()?.toString() == "temp")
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
                    !(root.name == "bubblePackages" && relative.firstOrNull()?.toString() == "temp")
            }
            .associate { file ->
                val relative = root.toPath().relativize(file.toPath())
                    .toString()
                    .replace(File.separatorChar, '/')
                relative to "${file.length()}:${file.lastModified()}"
            }
    }
    /** 阅读排版样式两个运行时文件一起提交；任一写入失败时回滚，避免读取到半套样式。 */
    private suspend fun <T> restoreReaderStyleFiles(
        stylesJson: String?,
        shareStyleJson: String?,
        commit: suspend () -> T,
    ): T {
        if (stylesJson == null && shareStyleJson == null) return commit()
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
    }    private suspend fun restoreApplicationSnapshot(snapshot: RestoreSnapshot) {
        snapshot["bookshelf"]?.let { GSON.fromJsonArray<Book>(it).getOrNull()?.let { values -> appDb.bookDao.insert(*values.toTypedArray()) } }
        snapshot["bookmark"]?.let { GSON.fromJsonArray<Bookmark>(it).getOrNull()?.let { values -> appDb.bookmarkDao.insert(*values.toTypedArray()) } }
        snapshot["bookMarking"]?.let { GSON.fromJsonArray<BookMarking>(it).getOrNull()?.let { values -> appDb.bookMarkingDao.insert(*values.toTypedArray()) } }
        snapshot["bookGroup"]?.let { GSON.fromJsonArray<BookGroup>(it).getOrNull()?.let { values -> appDb.bookGroupDao.insert(*values.toTypedArray()) } }
        snapshot["bookSource"]?.let { GSON.fromJsonArray<BookSource>(it).getOrNull()?.let { values -> appDb.bookSourceDao.insert(*values.toTypedArray()) } }
        snapshot["rssSource"]?.let { GSON.fromJsonArray<RssSource>(it).getOrNull()?.let { values -> appDb.rssSourceDao.insert(*values.toTypedArray()) } }
        snapshot["rssStar"]?.let { GSON.fromJsonArray<RssStar>(it).getOrNull()?.let { values -> appDb.rssStarDao.insert(*values.toTypedArray()) } }
        snapshot["replaceRule"]?.let { GSON.fromJsonArray<ReplaceRule>(it).getOrNull()?.let { values -> appDb.replaceRuleDao.insert(*values.toTypedArray()) } }
        snapshot["searchHistory"]?.let { GSON.fromJsonArray<SearchKeyword>(it).getOrNull()?.let { values -> appDb.searchKeywordDao.insert(*values.toTypedArray()) } }
        snapshot["sourceSub"]?.let { GSON.fromJsonArray<RuleSub>(it).getOrNull()?.let { values -> appDb.ruleSubDao.insert(*values.toTypedArray()) } }
        snapshot["txtTocRule"]?.let { GSON.fromJsonArray<TxtTocRule>(it).getOrNull()?.let { values -> appDb.txtTocRuleDao.insert(*values.toTypedArray()) } }
        snapshot["dictRule"]?.let { GSON.fromJsonArray<DictRule>(it).getOrNull()?.let { values -> appDb.dictRuleDao.insert(*values.toTypedArray()) } }
        snapshot["keyboardAssists"]?.let { GSON.fromJsonArray<KeyboardAssist>(it).getOrNull()?.let { values -> appDb.keyboardAssistsDao.insert(*values.toTypedArray()) } }
        snapshot["homepageModules"]?.let { GSON.fromJsonArray<HomepageModule>(it).getOrNull()?.let { values -> appDb.homepageModuleDao.upsertAll(values) } }
        snapshot["homepageCustomSets"]?.let { GSON.fromJsonArray<HomepageCustomSet>(it).getOrNull()?.let { values -> appDb.homepageCustomSetDao.insertAll(values) } }
        snapshot["highlightRule"]?.let { GSON.fromJsonArray<HighlightRule>(it).getOrNull()?.let { values -> appDb.highlightRuleDao.insertAll(values) } }
        snapshot["highlightTagRule"]?.let { GSON.fromJsonArray<HighlightTagRule>(it).getOrNull()?.let { values -> appDb.highlightTagRuleDao.insert(*values.toTypedArray()) } }
        snapshot["tagGroupRule"]?.let { GSON.fromJsonArray<TagGroupRule>(it).getOrNull()?.let { values -> appDb.tagGroupRuleDao.insert(*values.toTypedArray()) } }
        snapshot["server"]?.let { GSON.fromJsonArray<Server>(it).getOrNull()?.let { values -> appDb.serverDao.insert(*values.toTypedArray()) } }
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
    ) {
        val scannedCategories = BackupManifestScanner.scan(File(path)).categories.associateBy { it.id }

        fun selected(category: String): Boolean {
            if (!isSelected(category, selectedCategories)) return false
            if (modeFor(category) != RestoreMode.CLEAR_THEN_RESTORE) return false
            if (isRestoreCategoryIgnored(category)) return false
            // 多文件类别只要有一个载荷缺失，就不能先删除本机数据；恢复阶段会报告失败。
            if (scannedCategories[category]?.status == BACKUP_MANIFEST_STATUS_MISSING) return false
            val hasRestorablePayloadGroup =
                BackupRestorePayloadPolicy.hasCompleteRestorablePayloadGroup(category, File(path))
            val hasDirectoryPayload = when (category) {
                "backgroundResources" -> File(path, Backup.backgroundDirName).isDirectory
                "configResources" -> File(path, Backup.configResourceDirName).isDirectory
                "bubblePackages" -> File(path, Backup.bubblePackagesDirName).isDirectory ||
                    File(path, Backup.legacyBubblePackagesFileName).isFile
                else -> false
            }
            val hasConfigPayload = category == BackupConfig.configCategorySettings &&
                scannedCategories[category]?.status != BACKUP_MANIFEST_STATUS_MISSING &&
                File(path, "config.xml").isFile
            return hasRestorablePayloadGroup || hasDirectoryPayload || hasConfigPayload
        }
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
        if (selected("bookSource")) appDb.bookSourceDao.delete(*appDb.bookSourceDao.all.toTypedArray())
        if (selected("rssSource")) appDb.rssSourceDao.all.forEach { appDb.rssSourceDao.delete(it) }
        if (selected("rssStar")) appDb.rssStarDao.deleteAll()
        if (selected("replaceRule")) appDb.replaceRuleDao.delete(*appDb.replaceRuleDao.all.toTypedArray())
        if (selected("searchHistory")) appDb.searchKeywordDao.delete(*appDb.searchKeywordDao.all.toTypedArray())
        if (selected("sourceSub")) appDb.ruleSubDao.delete(*appDb.ruleSubDao.all.toTypedArray())
        if (selected("txtTocRule")) appDb.txtTocRuleDao.delete(*appDb.txtTocRuleDao.all.toTypedArray())
        if (selected("httpTTS")) appDb.httpTTSDao.delete(*appDb.httpTTSDao.all.toTypedArray())
        if (selected("dictRule")) appDb.dictRuleDao.delete(*appDb.dictRuleDao.all.toTypedArray())
        if (selected("keyboardAssists")) appDb.keyboardAssistsDao.delete(*appDb.keyboardAssistsDao.all.toTypedArray())
        if (selected("homepageModules")) appDb.homepageModuleDao.deleteAll()
        if (selected("homepageCustomSets")) appDb.homepageCustomSetDao.deleteAll()
        if (selected("highlightRule")) appDb.highlightRuleDao.deleteAll()
        if (selected("highlightTagRule")) appDb.highlightTagRuleDao.deleteAll()
        if (selected("tagGroupRule")) appDb.tagGroupRuleDao.deleteAll()
        if (selected("readRecord")) appDb.readRecordDao.clear()
        if (selected("server")) appDb.serverDao.delete(*appDb.serverDao.all.toTypedArray())
        val hasReadSettings = File(path, BackupRestoreCategoryCatalog.readSettingsFileName).isFile
        if (selected("readSettings") && !hasReadSettings && !BackupConfig.ignoreReadConfig) {
            AppConfigStore.preferences.asMap()
                .map { it.key.name }
                .filter {
                    BackupConfig.keyIsNotIgnore(it) &&
                        BackupConfig.keyIsNotIgnore(it, true) &&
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
                            BackupConfig.keyIsNotIgnore(it, true) &&
                            BackupConfig.configCategoryForKey(it, hasReadSettings = hasReadSettings) == category
                    }
                    .forEach(AppConfigStore::remove)
            }
        }
        // 配置类别也要遵守“清空后恢复”的语义，不能只覆盖备份中出现的字段。
        if (selected("readConfig")) {
            FileUtils.delete(File(ReadBookConfig.configFilePath))
            FileUtils.delete(File(ReadBookConfig.shareConfigFilePath))
        }
        if (selected("readSettings")) {
            get<ReadSettingsGateway>().update { ReadSettings() }
        }
        if (selected("themeConfig")) {
            FileUtils.delete(File(ThemeConfigStore.configFilePath))
        }
        if (selected("coverConfig")) {
            BookCover.delCoverRule()
        }
        if (selected("directLinkUploadRule")) {
            DirectLinkUpload.delConfig()
        }
        if (selected("bubblePackages") &&
            !File(path, Backup.bubblePackagesDirName).isDirectory &&
            File(path, Backup.legacyBubblePackagesFileName).isFile
        ) {
            val staging = File(
                BubblePackageManager.rootDir.parentFile ?: error("bubble package root has no parent"),
                ".bubblePackages.clear-${UUID.randomUUID()}",
            ).apply { mkdirs() }
            BubblePackageManager.replacePackageTree(staging, allowEmpty = true)
        }
    }

    private suspend fun restore(
        path: String,
        mode: RestoreMode,
        selectedCategories: Set<String>,
        categoryModes: Map<String, RestoreMode>,
        operationId: String,
    ): RestoreOperationResult {
        fun modeFor(category: String): RestoreMode =
            RestoreModeResolver.resolve(mode, category, categoryModes)
        val beforeCounts = countApplicationCategories(selectedCategories)
        val beforeSnapshots = captureApplicationSnapshot(selectedCategories) { true }
        val selectedResourcePaths = mutableSetOf<String>()
        File(path).walkTopDown()
            .filter(File::isFile)
            .forEach { file ->
                val category = BackupRestoreCategoryCatalog.categoryForFile(file.name)
                if (category != null &&
                    isSelected(category, selectedCategories) &&
                    file.extension.lowercase() in setOf("json", "xml")
                ) {
                    runCatching {
                        selectedResourcePaths += BackupResourceMarkerPolicy.resourceMarkerPaths(file.readText())
                    }
                }
            }
        val shouldRestoreConfigResources = selectedResourcePaths.isNotEmpty() ||
            isSelected("configResources", selectedCategories)
        val shouldRestoreBackgroundResources =
            isSelected("backgroundResources", selectedCategories) ||
                isSelected("readSettings", selectedCategories)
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
                category in setOf(
                    "backgroundResources",
                    "configResources",
                    "bubblePackages",
                ) -> RestoreFailureReason.RESOURCE
                category in BackupConfig.configCategoryIds ||
                    category == "readSettings" -> RestoreFailureReason.CONFIG
                error is SecurityException || error is FileNotFoundException ->
                    RestoreFailureReason.FILE_ACCESS
                error is IOException -> RestoreFailureReason.STORAGE
                error is SQLiteException -> RestoreFailureReason.DATABASE
                else -> RestoreFailureReason.INVALID_BACKUP
            }
            AppLog.put("恢复 $category 失败\n$detail", error)
        }

        fun recordCategoryWarning(category: String, warning: RestoreWarningReason) {
            categoryWarnings.getOrPut(category) { mutableSetOf() } += warning
        }
        val scannedCategories = BackupManifestScanner.scan(File(path)).categories
        fun categoryBlocked(category: String): Boolean =
            categoryFailures.containsKey(category) ||
                scannedCategories.firstOrNull { it.id == category }?.status ==
                BACKUP_MANIFEST_STATUS_MISSING
        scannedCategories
            .filter { it.status == BACKUP_MANIFEST_STATUS_MISSING && isSelected(it.id, selectedCategories) }
            .forEach { category ->
                recordCategoryFailure(
                    category.id,
                    IllegalStateException("备份类别载荷缺失：${category.files.joinToString()}"),
                    RestoreFailureReason.MISSING_PAYLOAD,
                )
            }
        val totalCategories = if (selectedCategories.isEmpty()) {
            scannedCategories.size
        } else {
            selectedCategories.size
        }
        var processedCategories = 0
        fun emitRestoreProgress(stage: BackupRestoreStage, category: String? = null) {
            BackupRestoreProgressBus.emit(
                BackupRestoreProgress(
                    operationId = operationId,
                    stage = stage,
                    current = processedCategories,
                    total = totalCategories,
                    failures = categoryFailures.size,
                    category = category,
                )
            )
        }
        emitRestoreProgress(BackupRestoreStage.RESTORE_DATABASE)
        if (selectedCategories.any { modeFor(it) == RestoreMode.CLEAR_THEN_RESTORE }) {
            clearSelectedCategories(path, selectedCategories, ::modeFor)
        }
        val applicationSnapshot = captureApplicationSnapshot(selectedCategories) { modeFor(it) == RestoreMode.KEEP_APPLICATION }
        val aes = BackupAES()
        // 数据类别在“保留应用内容”模式下仍需导入本机缺少的备份记录，
        // 由快照在导入后恢复本机原有记录；配置和资源则保持应用现状。
        fun shouldRestoreConfig(category: String): Boolean =
            modeFor(category) != RestoreMode.KEEP_APPLICATION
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
                processedCategories++
                emitRestoreProgress(BackupRestoreStage.RESTORE_DATABASE, category)
            }
        }
        if (isSelected("bookshelf", selectedCategories)) {
            restoreCategory("bookshelf") {
                fileToListT<Book>(path, "bookshelf.json") { error -> recordCategoryFailure("bookshelf", error) }?.let {
                    it.forEach { book ->
                        book.upType()
                    }
                    val restorePlan = planBookRestore(
                        restoredBooks = it,
                        existingBooks = appDb.bookDao.all,
                        ignoreLocalBook = BackupConfig.ignoreLocalBook,
                        locationStatus = ::localBookLocationStatus,
                    )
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
        // 书签与划线/想法笔记（book_marks）视为一体，统一受既有 bookmark 忽略项控制
        if (isSelected("bookmark", selectedCategories) && BackupConfig.dbIsNotIgnored("bookmark")) {
            restoreCategory("bookmark") {
                val bookmarks = fileToListT<Bookmark>(path, "bookmark.json") { error ->
                    recordCategoryFailure("bookmark", error)
                }
                val markings = fileToListT<BookMarking>(path, "bookMarking.json") { error ->
                    recordCategoryFailure("bookmark", error)
                }
                if (bookmarks != null || markings != null) {
                    appDb.withTransaction {
                        bookmarks?.let {
                            try {
                                appDb.bookmarkDao.insert(*it.toTypedArray())
                            } catch (_: SQLiteConstraintException) {
                            }
                        }
                        markings?.let {
                            try {
                                appDb.bookMarkingDao.insert(*it.toTypedArray())
                            } catch (_: SQLiteConstraintException) {
                            }
                        }
                    }
                }
            }
        }
        if (isSelected("bookGroup", selectedCategories) && BackupConfig.dbIsNotIgnored("bookGroup")) {
            restoreCategory("bookGroup") {
                fileToListT<BookGroup>(path, "bookGroup.json") { error -> recordCategoryFailure("bookGroup", error) }?.let {
                    appDb.bookGroupDao.insert(*it.toTypedArray())
                }
            }
        }
        if (isSelected("bookSource", selectedCategories) && BackupConfig.dbIsNotIgnored("bookSource")) {
            restoreCategory("bookSource") {
                fileToListT<BookSource>(path, "bookSource.json") { error -> recordCategoryFailure("bookSource", error) }?.let {
                    try {
                        appDb.bookSourceDao.insert(*it.toTypedArray())
                    } catch (_: SQLiteConstraintException) {
                    }
                }
            }
        }
        if (isSelected("rssSource", selectedCategories) && BackupConfig.dbIsNotIgnored("rssSource")) {
            restoreCategory("rssSource") {
                fileToListT<RssSource>(path, "rssSources.json") { error -> recordCategoryFailure("rssSource", error) }?.let {
                    try {
                        appDb.rssSourceDao.insert(*it.toTypedArray())
                    } catch (_: SQLiteConstraintException) {
                    }
                }
            }
        }
        if (isSelected("rssStar", selectedCategories) && BackupConfig.dbIsNotIgnored("rssStar")) {
            restoreCategory("rssStar") {
                fileToListT<RssStar>(path, "rssStar.json") { error -> recordCategoryFailure("rssStar", error) }?.let {
                    try {
                        appDb.rssStarDao.insert(*it.toTypedArray())
                    } catch (_: SQLiteConstraintException) {
                    }
                }
            }
        }
        if (isSelected("replaceRule", selectedCategories) && BackupConfig.dbIsNotIgnored("replaceRule")) {
            restoreCategory("replaceRule") {
                fileToListT<ReplaceRule>(path, "replaceRule.json") { error -> recordCategoryFailure("replaceRule", error) }?.let {
                    try {
                        appDb.replaceRuleDao.insert(*it.toTypedArray())
                    } catch (_: SQLiteConstraintException) {
                    }
                }
            }
        }
        if (isSelected("searchHistory", selectedCategories) && BackupConfig.dbIsNotIgnored("searchHistory")) {
            restoreCategory("searchHistory") {
                fileToListT<SearchKeyword>(path, "searchHistory.json") { error -> recordCategoryFailure("searchHistory", error) }?.let {
                    try {
                        appDb.searchKeywordDao.insert(*it.toTypedArray())
                    } catch (_: SQLiteConstraintException) {
                    }
                }
            }
        }
        if (isSelected("sourceSub", selectedCategories) && BackupConfig.dbIsNotIgnored("sourceSub")) {
            restoreCategory("sourceSub") {
                fileToListT<RuleSub>(path, "sourceSub.json") { error -> recordCategoryFailure("sourceSub", error) }?.let {
                    try {
                        appDb.ruleSubDao.insert(*it.toTypedArray())
                    } catch (_: SQLiteConstraintException) {
                    }
                }
            }
        }
        if (isSelected("txtTocRule", selectedCategories) && BackupConfig.dbIsNotIgnored("txtTocRule")) {
            restoreCategory("txtTocRule") {
                fileToListT<TxtTocRule>(path, "txtTocRule.json") { error -> recordCategoryFailure("txtTocRule", error) }?.let {
                    try {
                        appDb.txtTocRuleDao.insert(*it.toTypedArray())
                    } catch (_: SQLiteConstraintException) {
                    }
                }
            }
        }
        if (isSelected("httpTTS", selectedCategories) && BackupConfig.dbIsNotIgnored("httpTTS")) {
            restoreCategory("httpTTS") {
                fileToListT<HttpTTS>(path, "httpTTS.json") { error -> recordCategoryFailure("httpTTS", error) }?.let {
                    restoreHttpTtsCatalogs(path, "httpTTS.json", it)
                }
            }
        }
        if (isSelected("dictRule", selectedCategories) && BackupConfig.dbIsNotIgnored("dictRule")) {
            restoreCategory("dictRule") {
                fileToListT<DictRule>(path, "dictRule.json") { error -> recordCategoryFailure("dictRule", error) }?.let {
                    try {
                        appDb.dictRuleDao.insert(*it.toTypedArray())
                    } catch (_: SQLiteConstraintException) {
                    }
                }
            }
        }
        if (isSelected("keyboardAssists", selectedCategories) && BackupConfig.dbIsNotIgnored("keyboardAssists")) {
            restoreCategory("keyboardAssists") {
                fileToListT<KeyboardAssist>(path, "keyboardAssists.json") { error -> recordCategoryFailure("keyboardAssists", error) }?.let {
                    try {
                        appDb.keyboardAssistsDao.insert(*it.toTypedArray())
                    } catch (_: SQLiteConstraintException) {
                    }
                }
            }
        }
        if (isSelected("homepageModules", selectedCategories) && BackupConfig.dbIsNotIgnored("homepageModules")) {
            restoreCategory("homepageModules") {
                fileToListT<HomepageModule>(path, "homepageModules.json") { error -> recordCategoryFailure("homepageModules", error) }?.let {
                    appDb.homepageModuleDao.upsertAll(it)
                }
            }
        }
        if (isSelected("homepageCustomSets", selectedCategories) && BackupConfig.dbIsNotIgnored("homepageCustomSets")) {
            restoreCategory("homepageCustomSets") {
                fileToListT<HomepageCustomSet>(path, "homepageCustomSets.json") { error -> recordCategoryFailure("homepageCustomSets", error) }?.let {
                    appDb.homepageCustomSetDao.insertAll(it)
                }
            }
        }
        if (isSelected("highlightRule", selectedCategories) && BackupConfig.dbIsNotIgnored("highlightRule")) {
            restoreCategory("highlightRule") {
                try {
                    val source = File(path, "highlightRule.json")
                    if (!source.isFile) return@restoreCategory
                    var missingResource = false
                    val json = resolveHighlightResourceMarkers(source.readText()) {
                        missingResource = true
                    }
                    val rules = GSON.fromJsonArray<HighlightRule>(json).getOrThrow()
                    if (missingResource) {
                        recordCategoryWarning("highlightRule", RestoreWarningReason.MISSING_RESOURCE)
                    }
                    appDb.highlightRuleDao.insertAll(rules)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    recordCategoryFailure("highlightRule", e)
                }
            }
        }
        if (isSelected("highlightTagRule", selectedCategories) && BackupConfig.dbIsNotIgnored("highlightTagRule")) {
            restoreCategory("highlightTagRule") {
                fileToListT<HighlightTagRule>(path, "highlightTagRule.json") { error -> recordCategoryFailure("highlightTagRule", error) }?.let {
                    appDb.highlightTagRuleDao.insert(*it.toTypedArray())
                }
            }
        }
        if (isSelected("tagGroupRule", selectedCategories) && BackupConfig.dbIsNotIgnored("tagGroupRule")) {
            restoreCategory("tagGroupRule") {
                fileToListT<TagGroupRule>(path, "tagGroupRule.json") { error -> recordCategoryFailure("tagGroupRule", error) }?.let {
                    appDb.tagGroupRuleDao.insert(*it.toTypedArray())
                }
            }
        }
        if (isSelected("readRecord", selectedCategories) && BackupConfig.dbIsNotIgnored("readRecord")) {
            restoreCategory("readRecord") {
                appDb.withTransaction {
                    fileToListT<ReadRecord>(path, "readRecord.json") { error -> recordCategoryFailure("readRecord", error) }?.forEach { readRecord ->
                        try { restoreReadRecord(readRecord, modeFor("readRecord")) } catch (_: SQLiteConstraintException) { }
                    }
                    fileToListT<ReadRecordDetail>(path, "readRecordDetail.json") { error -> recordCategoryFailure("readRecord", error) }?.forEach { detail ->
                        try { restoreReadRecordDetail(detail, modeFor("readRecord")) } catch (_: SQLiteConstraintException) { }
                    }
                    fileToListT<ReadRecordSession>(path, "readRecordSession.json") { error -> recordCategoryFailure("readRecord", error) }?.forEach { session ->
                        try { restoreReadRecordSession(session, modeFor("readRecord")) } catch (_: SQLiteConstraintException) { }
                    }
                }
                reconcileReadRecordAliases()
                // 会话导入按身份去重（幂等），汇总/明细取较大值后按会话重算，
                // 避免同一备份重复导入导致阅读时长翻倍。
                get<ReadRecordRepository>().reconcileRestoredReadRecordTotals()
            }
        }
        if (isSelected("server", selectedCategories) && BackupConfig.dbIsNotIgnored("server")) {
            File(path, "servers.json").takeIf {
                it.exists()
            }?.runCatching {
                var json = readText()
                if (!json.isJsonArray()) {
                    json = aes.decryptStr(json)
                }
                GSON.fromJsonArray<Server>(json).getOrThrow().let {
                    try {
                        appDb.serverDao.insert(*it.toTypedArray())
                    } catch (_: SQLiteConstraintException) {
                    }
                }
            }?.onFailure {
                recordCategoryFailure("server", it)
            }
        }
        // 配置载荷从这里开始处理，过程弹窗不再一直停留在数据库阶段。
        val configCategoryIds = BackupConfig.configCategoryIds + setOf(
            "directLinkUploadRule",
            "readSettings",
        )
        val configSelected = selectedCategories.isEmpty() ||
            selectedCategories.any { it in configCategoryIds }
        if (configSelected) {
            emitRestoreProgress(BackupRestoreStage.RESTORE_CONFIG)
        }
        var resourcesStageEmitted = false
        fun emitResourcesStage() {
            if (!resourcesStageEmitted) {
                emitRestoreProgress(BackupRestoreStage.RESTORE_RESOURCES)
                resourcesStageEmitted = true
            }
        }
        File(path, DirectLinkUpload.ruleFileName).takeIf {
            !categoryBlocked("directLinkUploadRule") &&
            shouldRestoreConfig("directLinkUploadRule") &&
            isSelected("directLinkUploadRule", selectedCategories) &&
            it.exists()
        }?.runCatching {
            val json = readText()
            ACache.get(cacheDir = false).put(DirectLinkUpload.ruleFileName, json)
        }?.onFailure {
            recordCategoryFailure("directLinkUploadRule", it)
        }
        var pendingThemeJson: String? = null
        var pendingCoverJson: String? = null
        // 恢复主题和封面类别：新备份从单文件包络读取，旧 main 从旧规则文件读取。
        if (!categoryBlocked("themeConfig") &&
            shouldRestoreConfig("themeConfig") &&
            isSelected("themeConfig", selectedCategories) &&
            !BackupConfig.ignoreThemeConfig
        ) {
            val themePayload = BackupConfigPayloadCodec.readCategoryPayload(
                root = File(path),
                fileName = BackupConfigPayloadCodec.preferenceFileByCategory.getValue(BackupConfig.configCategoryTheme),
            )
            val themesJson = themePayload?.extras?.get("themes")?.toString()
                ?: File(path, ThemeConfigStore.configFileName).takeIf(File::isFile)?.readText()
            pendingThemeJson = themesJson
        }
        if (!categoryBlocked("coverConfig") &&
            shouldRestoreConfig("coverConfig") &&
            isSelected("coverConfig", selectedCategories) &&
            !BackupConfig.ignoreCoverConfig
        ) {
            val coverPayload = BackupConfigPayloadCodec.readCategoryPayload(
                root = File(path),
                fileName = BackupConfigPayloadCodec.preferenceFileByCategory.getValue(BackupConfig.configCategoryCover),
            )
            val rulesJson = coverPayload?.extras?.get("rules")?.toString()
                ?: File(path, BookCover.configFileName).takeIf(File::isFile)?.readText()
            pendingCoverJson = rulesJson
        }
        // 恢复阅读设置：新备份一个 readerSettings.json，旧 main 备份读取 readConfig.json + shareReadConfig.json。
        val readerSettingsFile = File(path, BackupRestoreCategoryCatalog.readSettingsFileName)
        val legacyReadConfigFile = File(path, BackupRestoreCategoryCatalog.legacyReadConfigFileName)
        val legacyShareReadConfigFile = File(path, BackupRestoreCategoryCatalog.legacyShareReadConfigFileName)
        if (!categoryBlocked("readSettings") &&
            shouldRestoreConfig("readSettings") &&
            isSelected("readSettings", selectedCategories) &&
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
                        json = resolveReaderResourceMarkers(json)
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
                    restoreReaderStyleFiles(
                        stylesJson = payload.get("styles")?.toString()
                            ?: if (clearThenRestore) "[]" else null,
                        shareStyleJson = payload.get("shareStyle")?.toString()
                            ?: if (clearThenRestore) "{}" else null,
                    ) {
                        gateway.update { restoredSettings }
                    }
                } else {
                    // 旧 main 备份只包含排版样式和共享排版两个文件；缺失的一侧保留本机现有内容。
                    restoreReaderStyleFiles(
                        stylesJson = legacyReadConfigFile.takeIf(File::isFile)?.readText(),
                        shareStyleJson = legacyShareReadConfigFile.takeIf(File::isFile)?.readText(),
                    ) { }
                }
                get<ReadStyleGateway>().refresh()
                // refresh 只重建 Compose 侧 state；阅读器开着时渲染层的两份快照与已排版内容
                // 不会跟着刷新，得走配置总线让 controller 重建并重排。
                ReadConfigUpdateBus.post(
                    setOf(
                        ConfigUpdateAction.UpdateBackground,
                        ConfigUpdateAction.UpdateStyle,
                        ConfigUpdateAction.ReloadContent,
                        ConfigUpdateAction.RebuildWholeBookPageIndex,
                    )
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                recordCategoryFailure("readSettings", e)
            }
        }

        // 恢复段评气泡包：新版走整棵树，旧版仍按 zip 兼容恢复。
        val bubbleDir = File(path, Backup.bubblePackagesDirName)
        val legacyBubbleZip = File(path, Backup.legacyBubblePackagesFileName)
        if (!categoryBlocked("bubblePackages") &&
            shouldRestoreConfig("bubblePackages") &&
            isSelected("bubblePackages", selectedCategories) &&
            (bubbleDir.isDirectory || legacyBubbleZip.isFile)
        ) {
            emitResourcesStage()
            if (bubbleDir.isDirectory) {
                restoreRunCatching {
                    restoreBubblePackageTree(
                        sourceDir = bubbleDir,
                        removeMissing = modeFor("bubblePackages") == RestoreMode.CLEAR_THEN_RESTORE,
                    )
                }.onFailure { error -> recordCategoryFailure("bubblePackages", error) }
            } else {
                restoreRunCatching { restoreBubblePackages(legacyBubbleZip) }
                    .onFailure { error -> recordCategoryFailure("bubblePackages", error) }
            }
        }

        // 恢复配置偏好：新版按物理载荷读取，旧 config.xml 只在对应独立载荷缺失时按 owner 归一化。
        val configFile = File(path, "config.xml")
        if (configSelected) {
            emitRestoreProgress(BackupRestoreStage.RESTORE_CONFIG)
        }
        val selectedConfigCategories = (BackupConfig.configCategoryIds + "readSettings").filter { category ->
            shouldRestoreConfig(category) && isSelected(category, selectedCategories)
        }.toSet()
        val legacyConfigResult: Result<Map<String, Any?>> = if (configFile.isFile) {
            runCatching { readBackupConfigXml(configFile) }
        } else {
            runCatching { emptyMap() }
        }
        val selectedConfigValues = linkedMapOf<String, Any?>()
        var restoreConfigKeyReport = BackupConfigKeyReport()
        selectedConfigCategories.forEach { category ->
            if (categoryBlocked(category)) return@forEach
            try {
                val preferenceFileName =
                    BackupConfigPayloadCodec.preferenceFileByCategory[category]
                val hasIndependentPayload = preferenceFileName != null &&
                    File(path, preferenceFileName).isFile
                if (!hasIndependentPayload) legacyConfigResult.getOrThrow()
                selectedConfigValues.putAll(
                    BackupConfigPayloadCodec.readCategoryValues(
                        root = File(path),
                        category = category,
                        legacyValues = legacyConfigResult.getOrNull().orEmpty(),
                        categoryForKey = { BackupConfig.configCategoryForKey(it, hasReadSettings = readerSettingsFile.isFile) },
                    ),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                recordCategoryFailure(category, e)
            }
        }
        val originalConfigValues = AppConfigStore.preferences.asMap().entries
            .associate { it.key.name to it.value }
        if (shouldRestoreBackgroundResources) {
            emitResourcesStage()
            restoreRunCatching {
                restoreBackgrounds(
                    path = path,
                    removeMissing = modeFor("backgroundResources") == RestoreMode.CLEAR_THEN_RESTORE,
                )
            }.onFailure { error -> recordCategoryFailure("backgroundResources", error) }
        }
        if (shouldRestoreConfigResources) {
            emitResourcesStage()
            restoreRunCatching {
                restoreConfigResources(
                    path = path,
                    removeMissing = modeFor("configResources") == RestoreMode.CLEAR_THEN_RESTORE,
                    includePaths = selectedResourcePaths.takeIf {
                        it.isNotEmpty() || !isSelected("configResources", selectedCategories)
                    },
                )
            }.onFailure { error -> recordCategoryFailure("configResources", error) }
        }
        if (selectedConfigValues.isNotEmpty()) {
            val ignoredConfigKeys = selectedConfigValues.keys
                .filterNot { BackupConfig.keyIsNotIgnore(it) }
                .toSet()
            val supportedConfigKeys = selectedConfigValues.keys
                .filter { BackupConfigPayloadCodec.isSupportedPreferenceValue(selectedConfigValues[it]) }
                .toSet()
            val unsupportedConfigKeys = selectedConfigValues.keys - supportedConfigKeys
            var writtenConfigKeys = emptySet<String>()
            var failedConfigKeys = emptySet<String>()
            try {
                applyConfigMap(
                    map = selectedConfigValues,
                    aes = aes,
                    restoreResources = shouldRestoreConfigResources,
                )
                val originalThemeJson = File(ThemeConfigStore.configFilePath)
                    .takeIf(File::isFile)?.readText()
                val originalCoverJson = BookCover.getConfig()?.let(GSON::toJson)
                try {
                    pendingThemeJson?.let {
                        File(ThemeConfigStore.configFilePath).writeText(it)
                        ThemeConfigStore.upConfig()
                    }
                    pendingCoverJson?.let(BookCover::saveCoverRule)
                } catch (e: Exception) {
                    runCatching {
                        if (originalThemeJson == null) {
                            FileUtils.delete(File(ThemeConfigStore.configFilePath))
                        } else {
                            File(ThemeConfigStore.configFilePath).writeText(originalThemeJson)
                            ThemeConfigStore.upConfig()
                        }
                        if (originalCoverJson == null) {
                            BookCover.delCoverRule()
                        } else {
                            BookCover.saveCoverRule(originalCoverJson)
                        }
                        selectedConfigValues.keys.forEach { key ->
                            val original = originalConfigValues[key]
                            if (original == null) {
                                AppConfigStore.remove(key)
                            } else {
                                AppConfigStore.putAll(mapOf(key to original))
                            }
                        }
                        SettingsWriter.awaitPendingWrites()
                    }
                    throw e
                }
                writtenConfigKeys = supportedConfigKeys - ignoredConfigKeys
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failedConfigKeys = supportedConfigKeys - ignoredConfigKeys
                selectedConfigCategories.forEach { category -> recordCategoryFailure(category, e) }
            }
            restoreConfigKeyReport = BackupConfigIntegrityChecker.check(
                snapshotKeys = selectedConfigValues.keys,
                written = writtenConfigKeys,
                ignored = ignoredConfigKeys,
                unsupported = unsupportedConfigKeys,
                failed = failedConfigKeys,
            )
        }
        if (applicationSnapshot.isNotEmpty()) {
            restoreApplicationSnapshot(applicationSnapshot)
        }
        emitRestoreProgress(BackupRestoreStage.REFRESH_RUNTIME)
        val afterSnapshots = captureApplicationSnapshot(selectedCategories) { true }
        val result = buildRestoreOperationResult(
            path = path,
            selectedCategories = selectedCategories,
            beforeCounts = beforeCounts,
            beforeSnapshots = beforeSnapshots,
            afterSnapshots = afterSnapshots,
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
    }

    private fun countApplicationCategories(selectedCategories: Set<String>): Map<String, Int> = buildMap {
        fun putIfSelected(category: String, count: Int) {
            if (isSelected(category, selectedCategories)) put(category, count)
        }
        putIfSelected("bookshelf", appDb.bookDao.all.size)
        putIfSelected("bookmark", appDb.bookmarkDao.all.size + appDb.bookMarkingDao.all.size)
        putIfSelected("bookGroup", appDb.bookGroupDao.all.size)
        putIfSelected("bookSource", appDb.bookSourceDao.all.size)
        putIfSelected("rssSource", appDb.rssSourceDao.all.size)
        putIfSelected("rssStar", appDb.rssStarDao.all.size)
        putIfSelected("replaceRule", appDb.replaceRuleDao.all.size)
        putIfSelected("searchHistory", appDb.searchKeywordDao.all.size)
        putIfSelected("sourceSub", appDb.ruleSubDao.all.size)
        putIfSelected("txtTocRule", appDb.txtTocRuleDao.all.size)
        putIfSelected("httpTTS", appDb.httpTTSDao.all.size)
        putIfSelected("dictRule", appDb.dictRuleDao.all.size)
        putIfSelected("keyboardAssists", appDb.keyboardAssistsDao.all.size)
        putIfSelected("homepageModules", appDb.homepageModuleDao.getAll().size)
        putIfSelected("homepageCustomSets", appDb.homepageCustomSetDao.getAll().size)
        putIfSelected("highlightRule", appDb.highlightRuleDao.getAll().size)
        putIfSelected("highlightTagRule", appDb.highlightTagRuleDao.getAll().size)
        putIfSelected("tagGroupRule", appDb.tagGroupRuleDao.getAll().size)
        putIfSelected("server", appDb.serverDao.all.size)
        BackupConfig.configCategoryIds.forEach { category ->
            putIfSelected(category, AppConfigStore.preferences.asMap().count {
                !BackupConfig.isReadSettingsKey(it.key.name) &&
                    BackupConfig.keyIsNotIgnore(it.key.name, true) &&
                    BackupConfig.configCategoryForKey(it.key.name) == category
            })
        }
        putIfSelected("readSettings", 1)
        putIfSelected("backgroundResources", resourceFileCount(appCtx.externalFiles.getFile("bg")))
        putIfSelected("configResources", resourceFileCount(appCtx.externalFiles.getFile("config-resources")))
        putIfSelected("bubblePackages", resourceFileCount(BubblePackageManager.rootDir))
    }

    private fun buildRestoreOperationResult(
        path: String,
        selectedCategories: Set<String>,
        beforeCounts: Map<String, Int>,
        beforeSnapshots: RestoreSnapshot,
        afterSnapshots: RestoreSnapshot,
        categoryFailures: Map<String, RestoreFailureReason>,
        categoryWarnings: Map<String, Set<RestoreWarningReason>>,
        configKeys: BackupConfigKeyReport,
    ): RestoreOperationResult {
        val scan = BackupManifestScanner.scan(File(path))
        val categories = scan.categories.map { category ->
            val categoryId = if (category.id == "readConfig") "readSettings" else category.id
            val backupCount = category.itemCount ?: category.files.size
            val beforeCount = beforeCounts[categoryId] ?: 0
            val afterCount = countApplicationCategory(categoryId)
            val status = when {
                categoryId !in selectedCategories && selectedCategories.isNotEmpty() -> RestoreCategoryStatus.NOT_SELECTED
                isRestoreCategoryIgnored(categoryId) -> RestoreCategoryStatus.IGNORED
                categoryId in categoryFailures -> RestoreCategoryStatus.FAILED
                category.status == BACKUP_MANIFEST_STATUS_EMPTY || backupCount == 0 -> RestoreCategoryStatus.EMPTY
                categorySnapshotEquals(categoryId, beforeSnapshots, afterSnapshots) ->
                    RestoreCategoryStatus.UNCHANGED
                else -> RestoreCategoryStatus.RESTORED
            }
            RestoreCategoryResult(
                categoryId = categoryId,
                backupCount = backupCount,
                beforeCount = beforeCount,
                afterCount = afterCount,
                status = status,
                failureReason = categoryFailures[categoryId],
                warnings = categoryWarnings[categoryId].orEmpty().sorted().toImmutableList(),
                changes = RestoreChangeStatsCalculator.calculate(
                    category = categoryId,
                    before = beforeSnapshots,
                    after = afterSnapshots,
                ),
            )
        }
        return RestoreOperationResult(
            success = categoryFailures.isEmpty(),
            categories = categories.toImmutableList(),
            failureReason = categoryFailures.values.firstOrNull(),
            configKeys = configKeys,
        )
    }

    private fun categorySnapshotEquals(
        category: String,
        beforeSnapshots: RestoreSnapshot,
        afterSnapshots: RestoreSnapshot,
    ): Boolean {
        val keys = when (category) {
            "bookmark" -> listOf("bookmark", "bookMarking")
            "readRecord" -> listOf("readRecord", "readRecordDetail", "readRecordSession")
            "bookshelf", "bookGroup", "bookSource", "rssSource", "rssStar",
            "replaceRule", "searchHistory", "sourceSub", "txtTocRule", "httpTTS",
            "dictRule", "keyboardAssists", "homepageModules", "homepageCustomSets",
            "highlightRule", "highlightTagRule", "tagGroupRule", "server",
            "readSettings", "themeConfig", "coverConfig", "mainNavigation",
            "homepageSettings", "bookshelfSettings", "mangaSettings", "settings",
            "backgroundResources", "configResources", "bubblePackages" -> listOf(category)
            else -> return false
        }
        return keys.all { key ->
            (beforeSnapshots.containsKey(key) || afterSnapshots.containsKey(key)) &&
                beforeSnapshots[key] == afterSnapshots[key]
        }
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

    private fun countApplicationCategory(category: String): Int = when (category) {
        "bookshelf" -> appDb.bookDao.all.size
        "bookmark" -> appDb.bookmarkDao.all.size + appDb.bookMarkingDao.all.size
        "bookGroup" -> appDb.bookGroupDao.all.size
        "bookSource" -> appDb.bookSourceDao.all.size
        "rssSource" -> appDb.rssSourceDao.all.size
        "rssStar" -> appDb.rssStarDao.all.size
        "replaceRule" -> appDb.replaceRuleDao.all.size
        "searchHistory" -> appDb.searchKeywordDao.all.size
        "sourceSub" -> appDb.ruleSubDao.all.size
        "txtTocRule" -> appDb.txtTocRuleDao.all.size
        "httpTTS" -> appDb.httpTTSDao.all.size
        "dictRule" -> appDb.dictRuleDao.all.size
        "keyboardAssists" -> appDb.keyboardAssistsDao.all.size
        "homepageModules" -> appDb.homepageModuleDao.getAll().size
        "homepageCustomSets" -> appDb.homepageCustomSetDao.getAll().size
        "highlightRule" -> appDb.highlightRuleDao.getAll().size
        "highlightTagRule" -> appDb.highlightTagRuleDao.getAll().size
        "tagGroupRule" -> appDb.tagGroupRuleDao.getAll().size
        "server" -> appDb.serverDao.all.size
        in BackupConfig.configCategoryIds -> AppConfigStore.preferences.asMap().count {
            !BackupConfig.isReadSettingsKey(it.key.name) &&
                BackupConfig.keyIsNotIgnore(it.key.name, true) &&
                BackupConfig.configCategoryForKey(it.key.name) == category
        }
        "readConfig" -> ReadBookConfig.configCount
        "readSettings" -> 1
        "backgroundResources" -> resourceFileCount(appCtx.externalFiles.getFile("bg"))
        "configResources" -> resourceFileCount(appCtx.externalFiles.getFile("config-resources"))
        "bubblePackages" -> resourceFileCount(BubblePackageManager.rootDir)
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
    ): String = BackupResourceMarkerPolicy.resolveHighlightRuleResources(json) { relativePath ->
        val target = appCtx.externalFiles.getFile("config-resources", relativePath)
        if (target.isFile) {
            target.absolutePath
        } else {
            onMissingResource()
            ""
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

    private fun resolveReaderResourceMarkers(json: String): String =
        BackupResourceMarkerPolicy.resolveMarkers(json) { relativePath ->
            appCtx.externalFiles.getFile("config-resources", relativePath).absolutePath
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

    /**
     * 目录式恢复（新版备份）：把备份里的包拷进 `rootDir` 同分区的暂存树，再由
     * [BubblePackageManager.replacePackageTree] 整棵替换。事务失败会回滚旧树；
     * 任何一包清单不合格都整体拒绝，不会留下半套包。
     */
    private suspend fun restoreBubblePackageTree(
        sourceDir: File,
        removeMissing: Boolean,
    ) = withContext(IO) {
        if (resourceTreeContentEquals(sourceDir, BubblePackageManager.rootDir)) {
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
            if (staging.listFiles().isNullOrEmpty()) {
                if (removeMissing) {
                    BubblePackageManager.replacePackageTree(staging, allowEmpty = true)
                } else {
                    AppLog.put("恢复段评气泡：备份里没有可恢复的包")
                }
                return@withContext
            }
            BubblePackageManager.replacePackageTree(staging)
        } finally {
            staging.deleteRecursively()
        }
    }

    /**
     * 旧版备份（`bubblePackages.zip`）的恢复：解压到 rootDir 下的隐藏暂存目录（同分区才能走原子
     * move），再逐个包校验清单后原子安装；坏包只记日志，不影响其余备份项。
     */
    private suspend fun restoreBubblePackages(zipFile: File) = withContext(IO) {
        val rootDir = BubblePackageManager.rootDir.apply { mkdirs() }
        val stagingRoot = File(rootDir, ".restore-${UUID.randomUUID()}").apply { mkdirs() }
        try {
            BackupZipExtractor.extract(zipFile.inputStream(), stagingRoot)
            val container = File(stagingRoot, "bubblePackages").takeIf { it.isDirectory }
                ?: stagingRoot
            container.listFiles()
                ?.filter { it.isDirectory && !it.name.startsWith('.') }
                ?.forEach { staged ->
                    restoreRunCatching { BubblePackageManager.installStagedPackage(staged) }
                        .onFailure {
                            AppLog.put("恢复气泡包失败：${staged.name}\n${it.localizedMessage}", it)
                        }
                }
            BubblePackageManager.invalidateCurrentEntry()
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
    private suspend fun restoreReadRecordSession(session: ReadRecordSession, mode: RestoreMode) {
        val localSession = session.copy(
            deviceId = LOCAL_READ_RECORD_DEVICE_ID,
            bookName = ReadRecordIdentity.bookName(session.bookName),
            bookAuthor = ReadRecordIdentity.author(session.bookAuthor)
        )
        val existing = appDb.readRecordDao.getSession(
            localSession.deviceId,
            localSession.bookName,
            localSession.bookAuthor,
            localSession.bookUrl,
            localSession.startTime,
            localSession.endTime,
            localSession.words
        )
        if (existing == null || mode != RestoreMode.KEEP_APPLICATION) {
            appDb.readRecordDao.insertSession(localSession)
        }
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
    ) {
        val localValues = if (restoreResources) {
            emptyMap()
        } else {
            AppConfigStore.preferences.asMap().entries.associate { it.key.name to it.value }
        }
        val resolvedMap = map.mapValues { (key, value) ->
            val marker = (value as? String)?.takeIf { it.startsWith("backup-resource:") }
            when {
                marker == null -> value
                restoreResources -> appCtx.externalFiles.getFile(
                    "config-resources",
                    marker.removePrefix("backup-resource:")
                ).absolutePath
                else -> localValues[key]
            }
        }
        val finalMap = normalizeConfigMap(
            map = resolvedMap,
            keyIsNotIgnore = { BackupConfig.keyIsNotIgnore(it) },
            decryptWebDavPassword = { runCatching { aes.decryptStr(it) }.getOrNull() },
            hasLocalWebDavPassword = !appCtx.getPrefString(PreferKey.webDavPassword)
                .isNullOrBlank(),
        )
        // 经快照层批量恢复：立即对读侧生效（onRestoreFinish 的读取不再依赖回灌时机），单次原子 edit 落盘
        AppConfigStore.putAll(finalMap)
        // 恢复完成提示前等待落盘，dataStore.edit 返回即持久化完成
        SettingsWriter.awaitPendingWrites()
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

    private inline fun <reified T> fileToListT(
        path: String,
        fileName: String,
        noinline onFailure: ((Exception) -> Unit)? = null,
    ): List<T>? {
        try {
            val file = File(path, fileName)
            if (file.exists()) {
                LogUtils.d(TAG, "阅读恢复备份 $fileName 文件大小 ${file.length()}")
                FileInputStream(file).use {
                    return GSON.fromJsonArray<T>(it).getOrThrow().also { list ->
                        LogUtils.d(TAG, "阅读恢复备份 $fileName 列表大小 ${list.size}")
                    }
                }
            } else {
                LogUtils.d(TAG, "阅读恢复备份 $fileName 文件不存在")
            }
        } catch (e: Exception) {
            AppLog.put("$fileName\n读取解析出错\n${e.localizedMessage}", e)
            onFailure?.invoke(e)
            if (onFailure == null) {
            }
        }
        return null
    }

}
