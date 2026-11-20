package io.legado.app.help.storage

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import android.net.Uri
import android.os.Environment
import androidx.core.net.toUri
import androidx.documentfile.provider.DocumentFile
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
import io.legado.app.domain.gateway.ReadStyleGateway
import io.legado.app.domain.model.RestoreMode
import io.legado.app.domain.model.RestoreOperationResult
import io.legado.app.domain.model.RestoreCategoryResult
import io.legado.app.domain.model.RestoreCategoryStatus
import io.legado.app.domain.model.RestorePreview
import io.legado.app.data.repository.HttpTtsRepository
import io.legado.app.data.entities.ReadAloudVoiceEntity
import io.legado.app.help.DirectLinkUpload
import io.legado.app.help.LauncherIconHelp
import io.legado.app.help.book.isLocal
import io.legado.app.help.readaloud.speech.HttpTtsCatalogParser
import io.legado.app.help.book.upType
import io.legado.app.help.config.AppConfigStore
import io.legado.app.help.config.BubblePackageManager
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
import io.legado.app.utils.compress.ZipUtils
import io.legado.app.utils.externalFiles
import io.legado.app.utils.fromJsonArray
import io.legado.app.utils.getFile
import io.legado.app.utils.getPrefString
import io.legado.app.utils.isContentScheme
import io.legado.app.utils.isJsonArray
import io.legado.app.utils.isUri
import io.legado.app.utils.openInputStream
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.Dispatchers.Main
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.koin.core.component.KoinComponent
import org.koin.core.component.get
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import splitties.init.appCtx
import java.io.File
import java.io.FileInputStream
import java.util.UUID

/**
 * 恢复
 */
private typealias RestoreSnapshot = Map<String, String>

object Restore : KoinComponent {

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
            fileCount = scan.categories.sumOf { it.files.size },
            resourceCount = scan.categories.count { it.id == "bubblePackages" },
            categories = categories,
            emptyCategories = scan.categories
                .filter { it.status == BACKUP_MANIFEST_STATUS_EMPTY }
                .mapTo(linkedSetOf()) { it.id },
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
                    ZipUtils.unZipToPath(it, Backup.backupPath)
                } ?: error("无法打开备份文件")
            } else {
                ZipUtils.unZipToPath(File(uri.path!!), Backup.backupPath)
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
    ): RestoreOperationResult {
        return BackupRestoreLock.withLock {
            LogUtils.d(TAG, "开始恢复备份 uri:$uri")
            val unzipResult = kotlin.runCatching {
                FileUtils.delete(Backup.backupPath)
                if (uri.isContentScheme()) {
                    DocumentFile.fromSingleUri(context, uri)!!.openInputStream()!!.use {
                        ZipUtils.unZipToPath(it, Backup.backupPath)
                    }
                } else {
                    ZipUtils.unZipToPath(File(uri.path!!), Backup.backupPath)
                }
            }.onFailure {
                AppLog.put("复制解压文件出错\n${it.localizedMessage}", it)
            }
            check(unzipResult.isSuccess) { "无法解压备份文件" }
            val result = restoreUnzipped(Backup.backupPath, mode, selectedCategories)
            LocalConfig.lastBackup = System.currentTimeMillis()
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
    ): RestoreOperationResult {
        return restore(path, mode, selectedCategories)
    }

    private fun isSelected(category: String, selectedCategories: Set<String>): Boolean =
        selectedCategories.isEmpty() || category in selectedCategories

    private fun captureApplicationSnapshot(selectedCategories: Set<String>): RestoreSnapshot {
        fun selected(category: String) = isSelected(category, selectedCategories)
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
            if (selected("server")) put("server", GSON.toJson(appDb.serverDao.all))
        }
    }

    private suspend fun restoreApplicationSnapshot(snapshot: RestoreSnapshot) {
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

    private suspend fun clearSelectedCategories(path: String, selectedCategories: Set<String>) {
        fun selected(category: String) =
            isSelected(category, selectedCategories) &&
                BackupRestoreCategoryCatalog.filesByCategory[category]
                    .orEmpty()
                    .any { File(path, it).isFile }
        if (selected("bookshelf")) appDb.bookDao.deleteAll()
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
        if (selected("settings")) {
            AppConfigStore.preferences.asMap()
                .map { it.key.name }
                .filter { BackupConfig.keyIsNotIgnore(it, true) }
                .forEach(AppConfigStore::remove)
        }
    }

    private suspend fun restore(path: String, mode: RestoreMode, selectedCategories: Set<String>): RestoreOperationResult {
        val beforeCounts = countApplicationCategories(selectedCategories)
        if (mode == RestoreMode.CLEAR_THEN_RESTORE) {
            clearSelectedCategories(path, selectedCategories)
        }
        val applicationSnapshot = if (mode == RestoreMode.KEEP_APPLICATION) {
            captureApplicationSnapshot(selectedCategories)
        } else {
            emptyMap()
        }
        val aes = BackupAES()
        if (isSelected("bookshelf", selectedCategories)) fileToListT<Book>(path, "bookshelf.json")?.let {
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
        // 书签与划线/想法笔记（book_marks）视为一体，统一受既有 bookmark 忽略项控制
        if (isSelected("bookmark", selectedCategories) && BackupConfig.dbIsNotIgnored("bookmark")) {
            fileToListT<Bookmark>(path, "bookmark.json")?.let {
                try {
                    appDb.bookmarkDao.insert(*it.toTypedArray())
                } catch (_: SQLiteConstraintException) {
                }
            }
            fileToListT<BookMarking>(path, "bookMarking.json")?.let {
                try {
                    appDb.bookMarkingDao.insert(*it.toTypedArray())
                } catch (_: SQLiteConstraintException) {
                }
            }
        }
        if (isSelected("bookGroup", selectedCategories) && BackupConfig.dbIsNotIgnored("bookGroup")) {
            fileToListT<BookGroup>(path, "bookGroup.json")?.let {
                appDb.bookGroupDao.insert(*it.toTypedArray())
            }
        }
        if (isSelected("bookSource", selectedCategories) && BackupConfig.dbIsNotIgnored("bookSource")) {
            fileToListT<BookSource>(path, "bookSource.json")?.let {
                try {
                    appDb.bookSourceDao.insert(*it.toTypedArray())
                } catch (_: SQLiteConstraintException) {
                }
            } ?: run {
                val bookSourceFile = File(path, "bookSource.json")
                if (bookSourceFile.exists()) {
                    val json = bookSourceFile.readText()
                    ImportOldData.importOldSource(json)
                }
            }
        }
        if (isSelected("rssSource", selectedCategories) && BackupConfig.dbIsNotIgnored("rssSource")) {
            fileToListT<RssSource>(path, "rssSources.json")?.let {
                try {
                    appDb.rssSourceDao.insert(*it.toTypedArray())
                } catch (_: SQLiteConstraintException) {
                }
            }
        }
        if (isSelected("rssStar", selectedCategories) && BackupConfig.dbIsNotIgnored("rssStar")) {
            fileToListT<RssStar>(path, "rssStar.json")?.let {
                try {
                    appDb.rssStarDao.insert(*it.toTypedArray())
                } catch (_: SQLiteConstraintException) {
                }
            }
        }
        if (isSelected("replaceRule", selectedCategories) && BackupConfig.dbIsNotIgnored("replaceRule")) {
            fileToListT<ReplaceRule>(path, "replaceRule.json")?.let {
                try {
                    appDb.replaceRuleDao.insert(*it.toTypedArray())
                } catch (_: SQLiteConstraintException) {
                }
            }
        }
        if (isSelected("searchHistory", selectedCategories) && BackupConfig.dbIsNotIgnored("searchHistory")) {
            fileToListT<SearchKeyword>(path, "searchHistory.json")?.let {
                try {
                    appDb.searchKeywordDao.insert(*it.toTypedArray())
                } catch (_: SQLiteConstraintException) {
                }
            }
        }
        if (isSelected("sourceSub", selectedCategories) && BackupConfig.dbIsNotIgnored("sourceSub")) {
            fileToListT<RuleSub>(path, "sourceSub.json")?.let {
                try {
                    appDb.ruleSubDao.insert(*it.toTypedArray())
                } catch (_: SQLiteConstraintException) {
                }
            }
        }
        if (isSelected("txtTocRule", selectedCategories) && BackupConfig.dbIsNotIgnored("txtTocRule")) {
            fileToListT<TxtTocRule>(path, "txtTocRule.json")?.let {
                try {
                    appDb.txtTocRuleDao.insert(*it.toTypedArray())
                } catch (_: SQLiteConstraintException) {
                }
            }
        }
        if (isSelected("httpTTS", selectedCategories) && BackupConfig.dbIsNotIgnored("httpTTS")) {
            fileToListT<HttpTTS>(path, "httpTTS.json")?.let {
                restoreHttpTtsCatalogs(path, "httpTTS.json", it)
            }
        }
        if (isSelected("dictRule", selectedCategories) && BackupConfig.dbIsNotIgnored("dictRule")) {
            fileToListT<DictRule>(path, "dictRule.json")?.let {
                try {
                    appDb.dictRuleDao.insert(*it.toTypedArray())
                } catch (_: SQLiteConstraintException) {
                }
            }
        }
        if (isSelected("keyboardAssists", selectedCategories) && BackupConfig.dbIsNotIgnored("keyboardAssists")) {
            fileToListT<KeyboardAssist>(path, "keyboardAssists.json")?.let {
                try {
                    appDb.keyboardAssistsDao.insert(*it.toTypedArray())
                } catch (_: SQLiteConstraintException) {
                }
            }
        }
        if (isSelected("homepageModules", selectedCategories) && BackupConfig.dbIsNotIgnored("homepageModules")) {
            fileToListT<HomepageModule>(path, "homepageModules.json")?.let {
                appDb.homepageModuleDao.upsertAll(it)
            }
        }
        if (isSelected("homepageCustomSets", selectedCategories) && BackupConfig.dbIsNotIgnored("homepageCustomSets")) {
            fileToListT<HomepageCustomSet>(path, "homepageCustomSets.json")?.let {
                appDb.homepageCustomSetDao.insertAll(it)
            }
        }
        if (isSelected("highlightRule", selectedCategories) && BackupConfig.dbIsNotIgnored("highlightRule")) {
            fileToListT<HighlightRule>(path, "highlightRule.json")?.let {
                appDb.highlightRuleDao.insertAll(it)
            }
        }
        if (isSelected("highlightTagRule", selectedCategories) && BackupConfig.dbIsNotIgnored("highlightTagRule")) {
            fileToListT<HighlightTagRule>(path, "highlightTagRule.json")?.let {
                appDb.highlightTagRuleDao.insert(*it.toTypedArray())
            }
        }
        if (isSelected("tagGroupRule", selectedCategories) && BackupConfig.dbIsNotIgnored("tagGroupRule")) {
            fileToListT<TagGroupRule>(path, "tagGroupRule.json")?.let {
                appDb.tagGroupRuleDao.insert(*it.toTypedArray())
            }
        }
        if (isSelected("readRecord", selectedCategories) && BackupConfig.dbIsNotIgnored("readRecord")) {
            appDb.withTransaction {
                fileToListT<ReadRecord>(path, "readRecord.json")?.forEach { readRecord ->
                    try { restoreReadRecord(readRecord) } catch (_: SQLiteConstraintException) { }
                }
                fileToListT<ReadRecordDetail>(path, "readRecordDetail.json")?.forEach { detail ->
                    try { restoreReadRecordDetail(detail) } catch (_: SQLiteConstraintException) { }
                }
                fileToListT<ReadRecordSession>(path, "readRecordSession.json")?.forEach { session ->
                    try { restoreReadRecordSession(session) } catch (_: SQLiteConstraintException) { }
                }
            }
            reconcileReadRecordAliases()
            // 会话导入按身份去重（幂等），汇总/明细取较大值后按会话重算，
            // 避免同一备份重复导入导致阅读时长翻倍。
            get<ReadRecordRepository>().reconcileRestoredReadRecordTotals()
        }
        if (isSelected("server", selectedCategories) && BackupConfig.dbIsNotIgnored("server")) {
            File(path, "servers.json").takeIf {
                it.exists()
            }?.runCatching {
                var json = readText()
                if (!json.isJsonArray()) {
                    json = aes.decryptStr(json)
                }
                GSON.fromJsonArray<Server>(json).getOrNull()?.let {
                    try {
                        appDb.serverDao.insert(*it.toTypedArray())
                    } catch (_: SQLiteConstraintException) {
                    }
                }
            }?.onFailure {
                AppLog.put("恢复服务器配置出错\n${it.localizedMessage}", it)
            }
        }
        File(path, DirectLinkUpload.ruleFileName).takeIf {
            mode != RestoreMode.KEEP_APPLICATION &&
            isSelected("directLinkUploadRule", selectedCategories) &&
            it.exists()
        }?.runCatching {
            val json = readText()
            ACache.get(cacheDir = false).put(DirectLinkUpload.ruleFileName, json)
        }?.onFailure {
            AppLog.put("恢复直链上传出错\n${it.localizedMessage}", it)
        }
        //恢复主题配置
        if (mode != RestoreMode.KEEP_APPLICATION &&
            isSelected("themeConfig", selectedCategories) &&
            !BackupConfig.ignoreThemeConfig
        ) {
            File(path, ThemeConfigStore.configFileName).takeIf {
                it.exists()
            }?.runCatching {
                FileUtils.copyFileAtomic(this, ThemeConfigStore.configFilePath)
                ThemeConfigStore.upConfig()
            }?.onFailure {
                AppLog.put("恢复主题出错\n${it.localizedMessage}", it)
            }
        }
        File(path, BookCover.configFileName).takeIf {
            mode != RestoreMode.KEEP_APPLICATION &&
            isSelected("coverConfig", selectedCategories) &&
            it.exists() && !BackupConfig.ignoreCoverConfig
        }?.runCatching {
            val json = readText()
            BookCover.saveCoverRule(json)
        }?.onFailure {
            AppLog.put("恢复封面规则出错\n${it.localizedMessage}", it)
        }
        if (mode != RestoreMode.KEEP_APPLICATION &&
            isSelected("readConfig", selectedCategories) &&
            !BackupConfig.ignoreReadConfig
        ) {
            //恢复阅读界面配置
            File(path, ReadBookConfig.configFileName).takeIf {
                it.exists()
            }?.runCatching {
                FileUtils.copyFileAtomic(this, ReadBookConfig.configFilePath)
            }?.onFailure {
                AppLog.put("恢复阅读界面出错\n${it.localizedMessage}", it)
            }
            File(path, ReadBookConfig.shareConfigFileName).takeIf {
                it.exists()
            }?.runCatching {
                FileUtils.copyFileAtomic(this, ReadBookConfig.shareConfigFilePath)
            }?.onFailure {
                AppLog.put("恢复阅读界面出错\n${it.localizedMessage}", it)
            }
            if (mode != RestoreMode.KEEP_APPLICATION &&
                isSelected("readConfig", selectedCategories)
            ) {
                restoreBackgrounds(path)
            }
            // 两个文件都落地后再整体重读：分开重读会让 shareConfig 的兜底
            // （configList[5]）取到还没被覆盖的旧列表。refresh 顺带发布 state。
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
        }
        if (mode != RestoreMode.KEEP_APPLICATION &&
            isSelected("backgroundResources", selectedCategories) &&
            !isSelected("readConfig", selectedCategories)
        ) {
            restoreBackgrounds(path)
            ReadConfigUpdateBus.post(
                setOf(ConfigUpdateAction.UpdateBackground, ConfigUpdateAction.UpdateStyle)
            )
        }
        // 恢复段评气泡包：新版备份是整棵 bubblePackages/ 目录，走目录事务整体替换；
        // 旧版备份（bubblePackages.zip）仍按逐包原子安装合并，老备份不能失效。
        val bubbleDir = File(path, Backup.bubblePackagesDirName)
        if (mode != RestoreMode.KEEP_APPLICATION &&
            isSelected("bubblePackages", selectedCategories) &&
            bubbleDir.isDirectory
        ) {
            runCatching { restoreBubblePackageTree(bubbleDir) }.onFailure {
                AppLog.put("恢复段评气泡出错\n${it.localizedMessage}", it)
            }
        } else {
            File(path, Backup.legacyBubblePackagesFileName).takeIf {
                mode != RestoreMode.KEEP_APPLICATION &&
                isSelected("bubblePackages", selectedCategories) &&
                it.exists()
            }?.runCatching {
                restoreBubblePackages(this)
            }?.onFailure {
                AppLog.put("恢复段评气泡出错\n${it.localizedMessage}", it)
            }
        }

        // 恢复配置文件 (手动解析 XML，替代反射逻辑)
        val configFile = File(path, "config.xml")
        if (mode != RestoreMode.KEEP_APPLICATION &&
            isSelected("settings", selectedCategories) &&
            configFile.exists()
        ) {
            try {
                restoreConfigResources(path)
                val map = readXmlToMap(configFile)
                if (map.isNotEmpty()) {
                    applyConfigMap(map, aes)
                }
            } catch (e: Exception) {
                AppLog.put("恢复配置 XML 出错\n${e.localizedMessage}", e)
            }
        }

        if (applicationSnapshot.isNotEmpty()) {
            restoreApplicationSnapshot(applicationSnapshot)
        }
        val result = buildRestoreOperationResult(path, selectedCategories, beforeCounts)
        appCtx.toastOnUi(R.string.restore_success)
        withContext(Main) {
            delay(100)
            get<AppLocaleGateway>().apply { setLanguage(currentLanguage) }
            if (!BuildConfig.DEBUG) {
                LauncherIconHelp.changeIcon(appCtx.getPrefString(PreferKey.launcherIcon))
            }
            ThemeConfigStore.applyDayNight(appCtx)
        }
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
        putIfSelected("settings", AppConfigStore.preferences.asMap().count { BackupConfig.keyIsNotIgnore(it.key.name, true) })
    }

    private fun buildRestoreOperationResult(
        path: String,
        selectedCategories: Set<String>,
        beforeCounts: Map<String, Int>,
    ): RestoreOperationResult {
        val scan = BackupManifestScanner.scan(File(path))
        val categories = scan.categories.map { category ->
            val backupCount = category.itemCount ?: category.files.size
            val beforeCount = beforeCounts[category.id] ?: 0
            val afterCount = countApplicationCategory(category.id)
            val status = when {
                category.id !in selectedCategories && selectedCategories.isNotEmpty() -> RestoreCategoryStatus.NOT_SELECTED
                category.id in BackupConfig.dbIgnoreKeys && !BackupConfig.dbIsNotIgnored(category.id) -> RestoreCategoryStatus.IGNORED
                category.status == BACKUP_MANIFEST_STATUS_EMPTY || backupCount == 0 -> RestoreCategoryStatus.EMPTY
                beforeCount == afterCount -> RestoreCategoryStatus.UNCHANGED
                else -> RestoreCategoryStatus.RESTORED
            }
            RestoreCategoryResult(
                categoryId = category.id,
                backupCount = backupCount,
                beforeCount = beforeCount,
                afterCount = afterCount,
                status = status,
            )
        }
        return RestoreOperationResult(success = true, categories = categories)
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
        "settings" -> AppConfigStore.preferences.asMap().count { BackupConfig.keyIsNotIgnore(it.key.name, true) }
        else -> 0
    }

    private suspend fun restoreConfigResources(path: String) = withContext(IO) {
        val sourceDir = File(path, Backup.configResourceDirName)
        if (!sourceDir.isDirectory) return@withContext
        val targetDir = appCtx.externalFiles.getFile("config-resources").apply { mkdirs() }
        sourceDir.listFiles()
            ?.filter { it.isFile }
            ?.forEach { source ->
                source.copyTo(File(targetDir, source.name), overwrite = true)
            }
    }

    private suspend fun restoreBackgrounds(path: String) = withContext(IO) {
        val sourceDir = File(path, Backup.backgroundDirName)
        if (!sourceDir.isDirectory) return@withContext
        val targetDir = appCtx.externalFiles.getFile("bg").apply { mkdirs() }
        sourceDir.listFiles()
            ?.filter { it.isFile }
            ?.forEach { source ->
                source.copyTo(File(targetDir, source.name), overwrite = true)
            }
    }

    /**
     * 目录式恢复（新版备份）：把备份里的包拷进 `rootDir` 同分区的暂存树，再由
     * [BubblePackageManager.replacePackageTree] 整棵替换。事务失败会回滚旧树；
     * 任何一包清单不合格都整体拒绝，不会留下半套包。
     */
    private suspend fun restoreBubblePackageTree(sourceDir: File) = withContext(IO) {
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
                AppLog.put("恢复段评气泡：备份里没有可恢复的包")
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
            ZipUtils.unZipToPath(zipFile, stagingRoot)
            val container = File(stagingRoot, "bubblePackages").takeIf { it.isDirectory }
                ?: stagingRoot
            container.listFiles()
                ?.filter { it.isDirectory && !it.name.startsWith('.') }
                ?.forEach { staged ->
                    runCatching { BubblePackageManager.installStagedPackage(staged) }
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
    private suspend fun restoreReadRecord(readRecord: ReadRecord) {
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
        appDb.readRecordDao.insert(
            existing?.copy(
                readTime = maxOf(existing.readTime, localRecord.readTime),
                lastRead = maxOf(existing.lastRead, localRecord.lastRead)
            ) ?: localRecord
        )
    }

    /** 导入每日详情时统一到本地分区，取已有与导入两者中的较大统计值，保证重复导入幂等。 */
    private suspend fun restoreReadRecordDetail(detail: ReadRecordDetail) {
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
    private suspend fun restoreReadRecordSession(session: ReadRecordSession) {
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
        if (existing == null) {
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

    private suspend fun applyConfigMap(map: Map<String, Any?>, aes: BackupAES) {
        val resolvedMap = map.mapValues { (_, value) ->
            val marker = (value as? String)?.takeIf { it.startsWith("backup-resource:") }
            if (marker == null) {
                value
            } else {
                appCtx.externalFiles.getFile(
                    "config-resources",
                    marker.removePrefix("backup-resource:")
                ).absolutePath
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
    }

    private fun readXmlToMap(file: File): Map<String, Any?> {
        val map = mutableMapOf<String, Any?>()
        try {
            val factory = XmlPullParserFactory.newInstance()
            val parser = factory.newPullParser()
            FileInputStream(file).use { fis ->
                parser.setInput(fis, "UTF-8")
                var eventType = parser.eventType
                while (eventType != XmlPullParser.END_DOCUMENT) {
                    if (eventType == XmlPullParser.START_TAG) {
                        val tagName = parser.name
                        val name = parser.getAttributeValue(null, "name")
                        if (name != null) {
                            when (tagName) {
                                "string" -> map[name] = parser.nextText()
                                "int" -> map[name] = parser.getAttributeValue(null, "value").toInt()
                                "long" -> map[name] = parser.getAttributeValue(null, "value").toLong()
                                "float" -> map[name] = parser.getAttributeValue(null, "value").toFloat()
                                "boolean" -> map[name] = parser.getAttributeValue(null, "value").toBoolean()
                            }
                        }
                    }
                    eventType = parser.next()
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return map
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

    private inline fun <reified T> fileToListT(path: String, fileName: String): List<T>? {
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
            appCtx.toastOnUi("$fileName\n读取文件出错\n${e.localizedMessage}")
        }
        return null
    }

}
