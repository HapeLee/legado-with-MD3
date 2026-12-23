package io.legado.app.help.storage

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import android.net.Uri
import android.os.Environment
import androidx.core.net.toUri
import androidx.room.withTransaction
import io.legado.app.BuildConfig
import io.legado.app.R
import io.legado.app.constant.AppLog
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
import io.legado.app.domain.gateway.ReadStyleGateway
import io.legado.app.data.repository.HttpTtsRepository
import io.legado.app.data.repository.ReadAloudBackup
import io.legado.app.data.repository.ReadAloudBackupRepository
import io.legado.app.data.repository.BookAssetsCleaner
import io.legado.app.help.readaloud.playback.ReadAloudAudioStore
import io.legado.app.data.entities.ReadAloudVoiceEntity
import io.legado.app.data.entities.CloudTtsEngineEntity
import io.legado.app.data.entities.BookVoiceBindingEntity
import io.legado.app.data.entities.CastCharacter
import io.legado.app.data.entities.VoicePoolEntity
import io.legado.app.data.entities.VoicePoolGroupEntity
import io.legado.app.data.entities.VoicePoolMember
import io.legado.app.data.entities.BgmTrackEntity
import io.legado.app.data.entities.BgmPoolEntity
import io.legado.app.data.entities.BgmPoolGroupEntity
import io.legado.app.data.entities.BgmPoolMember
import io.legado.app.data.entities.RegexCastRule
import io.legado.app.data.entities.RegexCastGroup
import io.legado.app.data.entities.VoiceEffectPreset
import io.legado.app.data.entities.ReadAloudAudioDownload
import io.legado.app.help.DirectLinkUpload
import io.legado.app.help.LauncherIconHelp
import io.legado.app.help.book.ContentProcessor
import io.legado.app.help.book.isLocal
import io.legado.app.help.readaloud.speech.HttpTtsCatalogParser
import io.legado.app.help.book.upType
import io.legado.app.help.config.AppConfigStore
import io.legado.app.help.config.BubblePackageManager
import io.legado.app.help.config.LocalConfig
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.help.config.ThemeConfigStore
import io.legado.app.help.config.parseReadStyleConfig
import io.legado.app.help.config.validateReadStyleConfigListForRestore
import io.legado.app.model.BookCover
import io.legado.app.model.localBook.LocalBook
import io.legado.app.ui.book.read.ConfigUpdateAction
import io.legado.app.ui.book.read.ReadConfigUpdateBus
import io.legado.app.utils.ACache
import io.legado.app.utils.FileUtils
import io.legado.app.utils.GSON
import io.legado.app.utils.LogUtils
import io.legado.app.utils.compress.ZipUtils
import io.legado.app.utils.fromJsonArray
import io.legado.app.utils.fromJsonObject
import io.legado.app.utils.getPrefString
import io.legado.app.utils.isContentScheme
import io.legado.app.utils.isJsonArray
import io.legado.app.utils.isUri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.Dispatchers.Main
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.koin.core.component.KoinComponent
import org.koin.core.component.get
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import splitties.init.appCtx
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.util.UUID

/**
 * 恢复
 */
object Restore : KoinComponent {

    private const val TAG = "Restore"
    // 阅读器当前只使用本地记录分区。旧版备份可能保留设备 Android ID，
    // 恢复时须归一化，否则同一本书会因 deviceId 不同而显示为两条记录。
    private const val LOCAL_READ_RECORD_DEVICE_ID = ""

    suspend fun restore(context: Context, uri: Uri) = withContext(IO) {
        BackupRestoreLock.withLock {
            LogUtils.d(TAG, "开始恢复备份 uri:$uri")
            // 只读取本次解压的内容，防止上次中断后残留的文件混入恢复。
            val staging = File(context.cacheDir, "restore-${UUID.randomUUID()}")
            try {
                try {
                    val input = if (uri.isContentScheme()) {
                        context.contentResolver.openInputStream(uri) ?: throw FileNotFoundException(uri.toString())
                    } else {
                        FileInputStream(uri.path ?: throw FileNotFoundException(uri.toString()))
                    }
                    input.use { ZipUtils.unZipToPath(it, staging) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    AppLog.put("复制解压文件出错\n${e.localizedMessage}", e)
                    throw e
                }
                restoreUnzipped(staging.absolutePath)
                LocalConfig.lastBackup = System.currentTimeMillis()
            } finally {
                staging.deleteRecursively()
            }
        }
    }

    suspend fun restoreLocked(path: String) {
        BackupRestoreLock.withLock {
            restoreUnzipped(path)
        }
    }

    internal suspend fun restoreUnzipped(path: String) {
        currentCoroutineContext().ensureActive()
        // 空文件或非 ZIP 输入也可能正常读到流末尾。兼容只含部分项目的旧备份。
        val root = File(path)
        val hasBackup = (Backup.backupFileNames + Backup.legacyBubblePackagesFileName).any { name ->
            val file = File(root, name)
            file.isFile && file.length() > 0
        } || File(root, Backup.bubblePackagesDirName).walkTopDown().any { it.isFile && it.length() > 0 }
        require(hasBackup) { appCtx.getString(R.string.invalid_format) }
        restore(path)
    }

    private suspend fun restore(path: String) {
        val aes = BackupAES()
        // 先完整解析设置，避免损坏的 XML 在书架等内容已写入后才报错。
        val config = File(path, "config.xml").takeIf { it.exists() }?.let(::readXmlToMap)
        fileToListT<Book>(path, "bookshelf.json")?.let {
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
            val booksToDelete = restorePlan.booksToDelete
            appDb.withTransaction {
                if (booksToDelete.isNotEmpty()) {
                    // 派生表清理与书籍行删除必须在同一个事务提交：先删书行再在事务外清理，
                    // 两步之间崩溃会留下无书可依的孤儿，下次恢复 booksToDelete 已为空而无法补清。
                    // 先清派生表再删书行；中途崩溃整体回滚，下次仍会进入本分支。
                    BookAssetsCleaner(appDb).deleteInTransaction(booksToDelete.map { it.bookUrl })
                    appDb.bookDao.delete(*booksToDelete.toTypedArray())
                }
                if (restorePlan.booksToUpdate.isNotEmpty()) {
                    appDb.bookDao.update(*restorePlan.booksToUpdate.toTypedArray())
                }
                if (restorePlan.booksToInsert.isNotEmpty()) {
                    appDb.bookDao.insert(*restorePlan.booksToInsert.toTypedArray())
                }
            }
            if (booksToDelete.isNotEmpty()) {
                // 音频目录在文件系统上，事务回滚不了它；放在数据库事务提交之后删，失败重试无副作用
                booksToDelete.forEach {
                    runCatching { ReadAloudAudioStore.deleteAudioDir(it.bookUrl) }
                        .onFailure { e -> AppLog.put("删除朗读音频目录失败：${it.bookUrl}", e) }
                }
            }
        }
        // 书签与划线/想法笔记（book_marks）视为一体，统一受既有 bookmark 忽略项控制
        if (BackupConfig.dbIsNotIgnored("bookmark")) {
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
        if (BackupConfig.dbIsNotIgnored("bookGroup")) {
            fileToListT<BookGroup>(path, "bookGroup.json")?.let {
                appDb.bookGroupDao.replaceAll(it)
            }
        }
        // 系列独立封面：旧备份里没有这个文件，取不到时保持现有封面不动
        if (BackupConfig.dbIsNotIgnored("bookSeries")) {
            fileToListT<BookSeries>(path, "bookSeries.json")?.let { seriesList ->
                // Gson 反序列化不走构造器，缺字段时 name 可能是 null，主键为空的行直接跳过
                seriesList.filter { !it.name.isNullOrBlank() }
                    .forEach { appDb.bookSeriesDao.upsert(it) }
            }
        }
        if (BackupConfig.dbIsNotIgnored("bookSource")) {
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
        if (BackupConfig.dbIsNotIgnored("rssSource")) {
            fileToListT<RssSource>(path, "rssSources.json")?.let {
                try {
                    appDb.rssSourceDao.insert(*it.toTypedArray())
                } catch (_: SQLiteConstraintException) {
                }
            }
        }
        if (BackupConfig.dbIsNotIgnored("rssStar")) {
            fileToListT<RssStar>(path, "rssStar.json")?.let {
                try {
                    appDb.rssStarDao.insert(*it.toTypedArray())
                } catch (_: SQLiteConstraintException) {
                }
            }
        }
        if (BackupConfig.dbIsNotIgnored("replaceRule")) {
            fileToListT<ReplaceRule>(path, "replaceRule.json")?.let {
                try {
                    appDb.replaceRuleDao.insert(*it.toTypedArray())
                    // 恢复不走 ReplaceRuleRepository，需显式失效净化规则缓存。
                    ContentProcessor.upReplaceRules()
                } catch (_: SQLiteConstraintException) {
                }
            }
        }
        if (BackupConfig.dbIsNotIgnored("searchHistory")) {
            fileToListT<SearchKeyword>(path, "searchHistory.json")?.let {
                try {
                    appDb.searchKeywordDao.insert(*it.toTypedArray())
                } catch (_: SQLiteConstraintException) {
                }
            }
        }
        if (BackupConfig.dbIsNotIgnored("sourceSub")) {
            fileToListT<RuleSub>(path, "sourceSub.json")?.let {
                try {
                    appDb.ruleSubDao.insert(*it.toTypedArray())
                } catch (_: SQLiteConstraintException) {
                }
            }
        }
        if (BackupConfig.dbIsNotIgnored("txtTocRule")) {
            fileToListT<TxtTocRule>(path, "txtTocRule.json")?.let {
                try {
                    appDb.txtTocRuleDao.insert(*it.toTypedArray())
                } catch (_: SQLiteConstraintException) {
                }
            }
        }
        if (BackupConfig.dbIsNotIgnored("httpTTS")) {
            fileToListT<HttpTTS>(path, "httpTTS.json")?.let {
                restoreHttpTtsCatalogs(path, "httpTTS.json", it)
            }
        }
        if (BackupConfig.dbIsNotIgnored("readAloudConfig")) {
            restoreReadAloudConfig(path)
        }
        if (BackupConfig.dbIsNotIgnored("dictRule")) {
            fileToListT<DictRule>(path, "dictRule.json")?.let {
                try {
                    appDb.dictRuleDao.insert(*it.toTypedArray())
                } catch (_: SQLiteConstraintException) {
                }
            }
        }
        if (BackupConfig.dbIsNotIgnored("keyboardAssists")) {
            fileToListT<KeyboardAssist>(path, "keyboardAssists.json")?.let {
                try {
                    appDb.keyboardAssistsDao.insert(*it.toTypedArray())
                } catch (_: SQLiteConstraintException) {
                }
            }
        }
        if (BackupConfig.dbIsNotIgnored("homepageModules")) {
            fileToListT<HomepageModule>(path, "homepageModules.json")?.let {
                appDb.homepageModuleDao.replaceAll(it)
            }
        }
        if (BackupConfig.dbIsNotIgnored("homepageCustomSets")) {
            fileToListT<HomepageCustomSet>(path, "homepageCustomSets.json")?.let {
                appDb.homepageCustomSetDao.replaceAll(it)
            }
        }
        if (BackupConfig.dbIsNotIgnored("highlightRule")) {
            fileToListT<HighlightRule>(path, "highlightRule.json")?.let {
                appDb.highlightRuleDao.replaceAll(it)
            }
        }
        if (BackupConfig.dbIsNotIgnored("highlightTagRule")) {
            fileToListT<HighlightTagRule>(path, "highlightTagRule.json")?.let {
                appDb.highlightTagRuleDao.replaceAll(it)
            }
        }
        if (BackupConfig.dbIsNotIgnored("tagGroupRule")) {
            fileToListT<TagGroupRule>(path, "tagGroupRule.json")?.let {
                appDb.tagGroupRuleDao.replaceAll(it)
            }
        }
        if (BackupConfig.dbIsNotIgnored("readRecord")) {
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
        if (BackupConfig.dbIsNotIgnored("server")) {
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
            it.exists()
        }?.runCatching {
            val json = readText()
            ACache.get(cacheDir = false).put(DirectLinkUpload.ruleFileName, json)
        }?.onFailure {
            AppLog.put("恢复直链上传出错\n${it.localizedMessage}", it)
        }
        val failedItems = restoreAppearance(File(path))

        config?.let { applyConfigMap(it, aes) }
        if (!BackupConfig.ignoreReadConfig) {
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
        }

        withContext(Main) {
            delay(100)
            get<AppLocaleGateway>().apply { setLanguage(currentLanguage) }
            if (!BuildConfig.DEBUG) {
                LauncherIconHelp.changeIcon(appCtx.getPrefString(PreferKey.launcherIcon))
            }
            ThemeConfigStore.applyDayNight(appCtx)
        }
        // 先完成其余设置的应用和刷新，再向所有恢复入口报告未恢复的项目。
        check(failedItems.isEmpty()) {
            appCtx.getString(R.string.restore_incomplete, failedItems.joinToString { appCtx.getString(it) })
        }
    }

    /** 旧备份可缺少这些文件。某一项损坏时保留原配置，继续恢复其他项目。 */
    internal suspend fun restoreAppearance(root: File): Set<Int> {
        val failures = mutableSetOf<Int>()

        suspend fun restoreItem(name: String, label: Int, apply: suspend File.() -> Unit) {
            currentCoroutineContext().ensureActive()
            val file = File(root, name)
            if (!file.exists()) return
            try {
                file.apply()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failures += label
                AppLog.put("恢复 $name 出错\n${e.localizedMessage}", e)
            }
        }

        if (!BackupConfig.ignoreThemeConfig) {
            restoreItem(ThemeConfigStore.configFileName, R.string.theme_config) {
                val themes = GSON.fromJsonArray<ThemeConfigStore.Config>(readText()).getOrThrow()
                require(themes.all { !it.themeName.isNullOrBlank() && ThemeConfigStore.validateConfig(it) })
                FileUtils.copyFileAtomic(this, ThemeConfigStore.configFilePath)
                ThemeConfigStore.upConfig()
            }
        }
        if (!BackupConfig.ignoreCoverConfig) {
            restoreItem(BookCover.configFileName, R.string.cover_rule) {
                val json = readText()
                val rule = GSON.fromJsonObject<BookCover.CoverRule>(json).getOrThrow()
                require(!rule.searchUrl.isNullOrBlank() && !rule.coverRule.isNullOrBlank())
                BookCover.saveCoverRule(json)
            }
        }
        if (!BackupConfig.ignoreReadConfig) {
            restoreItem(ReadBookConfig.configFileName, R.string.read_config) {
                validateReadStyleConfigListForRestore(GSON, readText()).getOrThrow()
                FileUtils.copyFileAtomic(this, ReadBookConfig.configFilePath)
            }
            restoreItem(ReadBookConfig.shareConfigFileName, R.string.read_config) {
                parseReadStyleConfig(GSON, readText()).getOrThrow()
                FileUtils.copyFileAtomic(this, ReadBookConfig.shareConfigFilePath)
            }
        }
        if (File(root, Backup.bubblePackagesDirName).isDirectory) {
            restoreItem(Backup.bubblePackagesDirName, R.string.bubble_config) {
                restoreBubblePackageTree(this)
            }
        } else {
            restoreItem(Backup.legacyBubblePackagesFileName, R.string.bubble_config) {
                restoreBubblePackages(this)
            }
        }
        return failures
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
            // 交给整树校验拒绝空目录，避免损坏的包被当作缺失。
            BubblePackageManager.replacePackageTree(staging)
        } finally {
            staging.deleteRecursively()
        }
    }

    /**
     * 旧版备份（`bubblePackages.zip`）的恢复：解压到 rootDir 下的隐藏暂存目录（同分区才能走原子
     * move），再逐个包校验清单后原子安装；坏包不影响后续安装，最后统一报告。
     */
    private suspend fun restoreBubblePackages(zipFile: File): Unit = withContext(IO) {
        val rootDir = BubblePackageManager.rootDir.apply { mkdirs() }
        val stagingRoot = File(rootDir, ".restore-${UUID.randomUUID()}").apply { mkdirs() }
        try {
            ZipUtils.unZipToPath(zipFile, stagingRoot)
            val container = File(stagingRoot, "bubblePackages").takeIf { it.isDirectory }
                ?: stagingRoot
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
        val finalMap = normalizeConfigMap(
            map = map,
            keyIsNotIgnore = { BackupConfig.keyIsNotIgnore(it) },
            decryptWebDavPassword = { runCatching { aes.decryptStr(it) }.getOrNull() },
            hasLocalWebDavPassword = !appCtx.getPrefString(PreferKey.webDavPassword)
                .isNullOrBlank(),
        )
        // 必须等待这一次写入完成，失败时由调用方显示恢复错误。
        AppConfigStore.putAllAndAwait(finalMap)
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
                                "set" -> {
                                    val values = linkedSetOf<String>()
                                    while (true) {
                                        val next = parser.next()
                                        if (next == XmlPullParser.END_DOCUMENT) break
                                        if (next == XmlPullParser.END_TAG && parser.name == "set") break
                                        if (next == XmlPullParser.START_TAG && parser.name == "string") {
                                            values += parser.nextText()
                                        }
                                    }
                                    map[name] = values
                                }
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

    /**
     * 恢复朗读配置十五张表。
     *
     * 逐文件读、缺文件即跳过（旧备份没有这些成员），成员存在但解析失败则中止整次恢复，
     * 不能把损坏成员当成空表继续写其余成员；全部解析成功后拼成一个快照交由仓库在**一个事务**里
     * 写回，中途失败整体回滚（N-07）。
     */
    private suspend fun restoreReadAloudConfig(path: String) {
        if (ReadAloudBackup.allFileNames.none { File(path, it).exists() }) {
            LogUtils.d(TAG, "备份内没有朗读配置成员，跳过")
            return
        }
        val bundle = ReadAloudBackup(
            engines = readAloudBackupListT<CloudTtsEngineEntity>(path, ReadAloudBackup.FILE_ENGINES),
            voices = readAloudBackupListT<ReadAloudVoiceEntity>(path, ReadAloudBackup.FILE_VOICES),
            bindings = readAloudBackupListT<BookVoiceBindingEntity>(path, ReadAloudBackup.FILE_BINDINGS),
            castCharacters = readAloudBackupListT<CastCharacter>(path, ReadAloudBackup.FILE_CAST_CHARACTERS),
            voicePools = readAloudBackupListT<VoicePoolEntity>(path, ReadAloudBackup.FILE_VOICE_POOLS),
            voicePoolGroups = readAloudBackupListT<VoicePoolGroupEntity>(path, ReadAloudBackup.FILE_VOICE_POOL_GROUPS),
            voicePoolMembers = readAloudBackupListT<VoicePoolMember>(path, ReadAloudBackup.FILE_VOICE_POOL_MEMBERS),
            bgmTracks = readAloudBackupListT<BgmTrackEntity>(path, ReadAloudBackup.FILE_BGM_TRACKS),
            bgmPools = readAloudBackupListT<BgmPoolEntity>(path, ReadAloudBackup.FILE_BGM_POOLS),
            bgmPoolGroups = readAloudBackupListT<BgmPoolGroupEntity>(path, ReadAloudBackup.FILE_BGM_POOL_GROUPS),
            bgmPoolMembers = readAloudBackupListT<BgmPoolMember>(path, ReadAloudBackup.FILE_BGM_POOL_MEMBERS),
            regexRules = readAloudBackupListT<RegexCastRule>(path, ReadAloudBackup.FILE_REGEX_RULES),
            regexGroups = readAloudBackupListT<RegexCastGroup>(path, ReadAloudBackup.FILE_REGEX_GROUPS),
            voiceEffects = readAloudBackupListT<VoiceEffectPreset>(path, ReadAloudBackup.FILE_VOICE_EFFECTS),
            downloads = readAloudBackupListT<ReadAloudAudioDownload>(path, ReadAloudBackup.FILE_DOWNLOADS),
        )
        get<ReadAloudBackupRepository>().restore(bundle)
        // 备份只带下载记录、不带音频文件；恢复后按磁盘核对一遍，避免面板与阅读页长期显示
        // 不存在的“已下载”章节。播放进行中不打扰，交给下次启动或面板打开时对账。
        if (!ReadAloudAudioStore.progress.value.running) {
            runCatching { ReadAloudAudioStore.reconcileAll() }
                .onFailure { e -> AppLog.put("恢复朗读配置后对账音频记录失败", e) }
        }
    }

    /**
     * 朗读配置成员专用读取：缺文件表示旧备份没有这张表，跳过；
     * 文件存在却解析失败必须让整批恢复失败，不能当成空表继续写其余成员。
     */
    private inline fun <reified T> readAloudBackupListT(path: String, fileName: String): List<T> {
        val file = File(path, fileName)
        if (!file.exists()) {
            LogUtils.d(TAG, "阅读恢复备份 $fileName 文件不存在")
            return emptyList()
        }
        return try {
            LogUtils.d(TAG, "阅读恢复备份 $fileName 文件大小 ${file.length()}")
            FileInputStream(file).use {
                GSON.fromJsonArray<T>(it).getOrThrow().also { list ->
                    LogUtils.d(TAG, "阅读恢复备份 $fileName 列表大小 ${list.size}")
                }
            }
        } catch (e: Exception) {
            throw IllegalStateException("朗读配置备份 $fileName 读取解析出错", e)
        }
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
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.put("$fileName\n读取解析出错\n${e.localizedMessage}", e)
            // 旧版书源由调用方继续走兼容导入，其他损坏的文件不能当成缺失。
            if (fileName != "bookSource.json") throw e
        }
        return null
    }

}
