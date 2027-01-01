@file:Suppress("unused")

package io.legado.app.help.book

import android.net.Uri
import androidx.core.net.toUri
import com.script.buildScriptBindings
import com.script.rhino.RhinoScriptEngine
import io.legado.app.constant.AppLog
import io.legado.app.constant.AppPattern
import io.legado.app.constant.BookSourceType
import io.legado.app.constant.BookType
import io.legado.app.data.appDb
import io.legado.app.data.dao.BookDao
import io.legado.app.data.dao.BookGroupDao
import io.legado.app.data.entities.BaseBook
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookGroup
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.HighlightTagRule
import io.legado.app.data.entities.TagGroupRule
import io.legado.app.domain.model.LocalBookMetricInvalidation
import io.legado.app.domain.gateway.BookExportSettingsGateway
import io.legado.app.domain.gateway.ImportBookSettingsGateway
import io.legado.app.domain.gateway.OtherSettingsGateway
import io.legado.app.domain.gateway.ReadSettingsGateway
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.RuleBigDataHelp
import io.legado.app.model.localBook.LocalBook
import io.legado.app.model.localBook.readableMangaDirectoryUri
import io.legado.app.ui.book.info.HighlightedTag
import io.legado.app.utils.FileDoc
import io.legado.app.utils.GSON
import io.legado.app.utils.MD5Utils
import io.legado.app.utils.exists
import io.legado.app.utils.find
import io.legado.app.utils.inputStream
import io.legado.app.utils.isUri
import io.legado.app.utils.normalizeFileName
import io.legado.app.utils.splitNotBlank
import io.legado.app.utils.toastOnUi
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.daysUntil
import kotlinx.datetime.todayIn
import org.koin.core.context.GlobalContext
import splitties.init.appCtx
import java.io.File
import java.io.FileNotFoundException
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import kotlin.math.min
import kotlin.time.Clock

private val otherGateway by lazy { GlobalContext.get().get<OtherSettingsGateway>() }
private val importBookGateway by lazy { GlobalContext.get().get<ImportBookSettingsGateway>() }
private val readGateway by lazy { GlobalContext.get().get<ReadSettingsGateway>() }
private val exportGateway by lazy { GlobalContext.get().get<BookExportSettingsGateway>() }

val Book.isAudio: Boolean
    get() = isType(BookType.audio)

val Book.isImage: Boolean
    get() = isType(BookType.image)

val Book.isVideo: Boolean
    get() = isType(BookType.video)

val Book.isLocal: Boolean
    get() {
        if (type == 0) {
            return origin == BookType.localTag || origin.startsWith(BookType.webDavTag)
        }
        return isType(BookType.local)
    }

/** 本地漫画（图片目录或 CBZ/ZIP 压缩包）：旧文本阅读器会按电子书解析，读目录流必抛 EISDIR。 */
val Book.isLocalManga: Boolean
    get() = isLocal && (isImage || originName.endsWith(".cbz", ignoreCase = true))

/** 手改成图片类型的本地 MOBI/AZW3：漫画阅读器按内嵌图片资源分页，而非当目录或压缩包解析。 */
val Book.isLocalMobiManga: Boolean
    get() = isLocal && isImage && isMobi

/**
 * 阅读器统一分流（书架 / 详情页 / 各入口共用，勿再手写条件）：
 * - 本地漫画恒进漫画阅读器——旧阅读器无法读取图片目录，不受 showMangaUi 开关影响；
 * - 在线图片书跟随 showMangaUi 设置。
 */
fun Book.shouldOpenMangaReader(showMangaUi: Boolean): Boolean =
    isLocalManga || (isImage && showMangaUi)

val Book.isLocalTxt: Boolean
    get() = isLocal && originName.endsWith(".txt", true)

val Book.isEpub: Boolean
    get() = isLocal && originName.endsWith(".epub", true)

val Book.isUmd: Boolean
    get() = isLocal && originName.endsWith(".umd", true)

val Book.isPdf: Boolean
    get() = isLocal && originName.endsWith(".pdf", true)

val Book.isMobi: Boolean
    get() = isLocal && (originName.endsWith(".mobi", true) ||
            originName.endsWith(".azw3", true) ||
            originName.endsWith(".azw", true))

val Book.isMarkdown: Boolean
    get() = isLocal && (originName.endsWith(".md", true) ||
            originName.endsWith(".markdown", true))

val Book.isOnLineTxt: Boolean
    get() = !isLocal && isType(BookType.text)

internal fun supportsOrphanRecovery(type: Int): Boolean =
    type and BookType.allBookTypeLocal == BookType.text

internal val Book.supportsOrphanRecovery: Boolean get() = supportsOrphanRecovery(type)

val Book.isWebFile: Boolean
    get() = isType(BookType.webFile)

val Book.isUpError: Boolean
    get() = isType(BookType.updateError)

val Book.isArchive: Boolean
    get() = isType(BookType.archive)

val Book.isNotShelf: Boolean
    get() = isType(BookType.notShelf)

val Book.archiveName: String
    get() {
        if (!isArchive) throw NoStackTraceException("Book is not deCompressed from archive")
        // local_book::archive.rar
        // webDav::https://...../archive.rar
        return origin.substringAfter("::").substringAfterLast("/")
    }

fun Book.getBookTypeName(): String {
    return when {
        isLocalTxt   -> "TXT"
        isEpub       -> "EPUB"
        isUmd        -> "UMD"
        isPdf        -> "PDF"
        isMobi       -> "MOBI"
        isMarkdown   -> "MD"
        isAudio      -> "有声书"
        isImage      -> "漫画"
        isOnLineTxt  -> "小说"
        isWebFile    -> "网页文件"
        else         -> "未知类型"
    }
}


fun Book.contains(word: String?): Boolean {
    if (word.isNullOrEmpty()) {
        return true
    }
    return name.contains(word)
            || author.contains(word)
            || originName.contains(word)
            || origin.contains(word)
            || kind?.contains(word) == true
            || customTag?.contains(word) == true
            || intro?.contains(word) == true
}

fun Book.getSourceTagList(): List<String> =
    kind?.splitNotBlank(",", "\n").orEmpty().distinct()

fun Book.getCustomTagList(): List<String> =
    customTag?.splitNotBlank(",", "\n").orEmpty().distinct()

fun Book.getDisplayTagList(): List<String> =
    (getCustomTagList() + getSourceTagList()).distinct()

/**
 * 仅在目标bookUrl未被其他书占用，或判定为同一本书时，允许迁移主键。
 */
fun Book.canSafelyRebindTo(newBookUrl: String): Boolean {
    if (newBookUrl == bookUrl) return true
    val targetBook = appDb.bookDao.getBook(newBookUrl) ?: return true

    val sameOriginName = originName.isNotBlank() && originName == targetBook.originName
    val sameNameAuthor = name.isNotBlank() && author.isNotBlank()
            && name == targetBook.name && author == targetBook.author
    val sameOrigin = origin.isNotBlank() && origin == targetBook.origin
    val canMerge = sameOriginName && (sameNameAuthor || sameOrigin)
    if (!canMerge) {
        AppLog.put(
            "书籍重定位冲突，已跳过迁移\n" +
                    "old=$bookUrl\nnew=$newBookUrl\n" +
                    "oldName=$name oldAuthor=$author oldOriginName=$originName\n" +
                    "targetName=${targetBook.name} targetAuthor=${targetBook.author} targetOriginName=${targetBook.originName}"
        )
    }
    return canMerge
}

private val localUriCache by lazy {
    ConcurrentHashMap<String, Uri>()
}

fun Book.getLocalUri(directory: Boolean = false): Uri {
    if (!isLocal) {
        throw NoStackTraceException("不是本地书籍")
    }
    val cachedUri = localUriCache[bookUrl]
    if (!directory && cachedUri != null) return cachedUri
    val uri = if (bookUrl.isUri()) {
        bookUrl.toUri()
    } else {
        Uri.fromFile(File(bookUrl))
    }
    // 目录通过元数据验证。文件继续走现有的流探测与重定位流程。
    val directoryError = if (directory) {
        try {
            val readable = readableMangaDirectoryUri(cachedUri ?: uri)
            localUriCache[bookUrl] = readable
            return readable
        } catch (error: SecurityException) {
            error
        } catch (error: FileNotFoundException) {
            error
        }
    } else {
        uri.inputStream(appCtx).getOrNull()?.use {
            localUriCache[bookUrl] = uri
            return uri
        }
        null
    }
    //不同的设备书籍保存路径可能不一样, uri无效时尝试寻找当前保存路径下的文件
    val defaultBookDir = otherGateway.currentSettings.defaultBookTreeUri
    val importBookDir = importBookGateway.currentSettings.importBookPath

    // 查找书籍保存目录
    if (!defaultBookDir.isNullOrBlank()) {
        val treeUri = defaultBookDir.toUri()
        val treeFileDoc = FileDoc.fromUri(treeUri, true)

        if (!treeFileDoc.exists()) {
            appCtx.toastOnUi("书籍保存目录失效，请重新设置！")
        } else {
            val fileDoc = treeFileDoc.takeIf { directory && it.name == originName }
                ?: treeFileDoc.find(originName, 5, 100, if (directory) true else null)
            if (fileDoc != null) {
                val readableUri = if (directory) readableMangaDirectoryUri(fileDoc.uri) else fileDoc.uri
                val newBookUrl = if (directory && fileDoc.isContentScheme) readableUri.toString() else fileDoc.toString()
                val oldBook = copy()
                if (!oldBook.canSafelyRebindTo(newBookUrl)) {
                    return readableUri
                }
                appDb.runInTransaction {
                    if (oldBook.bookUrl == newBookUrl) {
                        save()
                    } else {
                        // 主键迁移后旧目录的正文偏移对新文件没有意义：清掉解析时间让
                        // isLocalModified() 为真，本次会话内就会按新文件重新解析目录，
                        // 否则阅读器会拿旧章节偏移读新文件，一直停在加载占位页。
                        val newBook = oldBook.copy(bookUrl = newBookUrl, latestChapterTime = 0)
                        appDb.bookChapterDao.delByBook(oldBook.bookUrl)
                        appDb.bookDao.replace(oldBook, newBook)
                        BookHelp.updateCacheFolder(oldBook, newBook)
                        this.bookUrl = newBookUrl
                        this.latestChapterTime = 0
                    }
                }
                if (oldBook.bookUrl != newBookUrl) {
                    LocalBookMetricInvalidation.notifyChanged(newBookUrl)
                }
                localUriCache[newBookUrl] = readableUri
                return readableUri
            }
        }
    }

    // 查找添加本地选择的目录
    if (!importBookDir.isNullOrBlank() && defaultBookDir != importBookDir) {
        val treeUri = if (importBookDir.isUri()) {
            importBookDir.toUri()
        } else {
            Uri.fromFile(File(importBookDir))
        }
        val treeFileDoc = FileDoc.fromUri(treeUri, true)
        val fileDoc = treeFileDoc.takeIf { directory && it.name == originName }
            ?: treeFileDoc.find(originName, 5, 100, if (directory) true else null)
        if (fileDoc != null) {
            val readableUri = if (directory) readableMangaDirectoryUri(fileDoc.uri) else fileDoc.uri
            val newBookUrl = if (directory && fileDoc.isContentScheme) readableUri.toString() else fileDoc.toString()
            val oldBook = copy()
            if (!oldBook.canSafelyRebindTo(newBookUrl)) {
                return readableUri
            }

            appDb.runInTransaction {
                if (oldBook.bookUrl == newBookUrl) {
                    save()
                } else {
                    // 同保存目录分支：迁主键后必须按新文件重新解析目录
                    val newBook = oldBook.copy(bookUrl = newBookUrl, latestChapterTime = 0)
                    appDb.bookChapterDao.delByBook(oldBook.bookUrl)
                    appDb.bookDao.replace(oldBook, newBook)
                    BookHelp.updateCacheFolder(oldBook, newBook)
                    this.bookUrl = newBookUrl
                    this.latestChapterTime = 0
                }
            }
            if (oldBook.bookUrl != newBookUrl) {
                LocalBookMetricInvalidation.notifyChanged(newBookUrl)
            }
            localUriCache[newBookUrl] = readableUri
            return readableUri
        }
    }

    if (directoryError != null) throw directoryError
    localUriCache[bookUrl] = uri
    return uri
}


fun Book.getArchiveUri(): Uri? {
    val defaultBookDir = otherGateway.currentSettings.defaultBookTreeUri
    return if (isArchive && !defaultBookDir.isNullOrBlank()) {
        FileDoc.fromUri(defaultBookDir.toUri(), true)
            .find(archiveName)?.uri
    } else {
        null
    }
}

fun Book.cacheLocalUri(uri: Uri) {
    localUriCache[bookUrl] = uri
}

fun Book.removeLocalUriCache() {
    localUriCache.remove(bookUrl)
}

fun Book.getRemoteUrl(): String? {
    if (origin.startsWith(BookType.webDavTag)) {
        return origin.substring(BookType.webDavTag.length)
    }
    return null
}

fun Book.setType(@BookType.Type vararg types: Int) {
    type = 0
    addType(*types)
}

fun Book.addType(@BookType.Type vararg types: Int) {
    types.forEach {
        type = type or it
    }
}

fun Book.removeType(@BookType.Type vararg types: Int) {
    types.forEach {
        type = type and it.inv()
    }
}

fun Book.removeAllBookType() {
    removeType(BookType.allBookType)
}

fun Book.clearType() {
    type = 0
}

fun Book.isType(@BookType.Type bookType: Int): Boolean = type and bookType > 0

fun Book.upType() {
    if (type < 8) {
        type = when (type) {
            BookSourceType.image -> BookType.image
            BookSourceType.audio -> BookType.audio
            BookSourceType.video -> BookType.video
            BookSourceType.file -> BookType.webFile
            else -> BookType.text
        }
        if (origin == BookType.localTag || origin.startsWith(BookType.webDavTag)) {
            type = type or BookType.local
        }
    }
}

fun Book.upKind() {
    val fileSizePattern = Regex("""^\d[\d,.]*\s*(b|kb|M|G|T)$""", RegexOption.IGNORE_CASE)
    val wordCountPattern = Regex(""".*?\d.*字$""")
    val kinds = kind?.splitNotBlank(",", "\n").orEmpty()
        .filter {
            it.isNotBlank() && !fileSizePattern.matches(it.trim()) && !wordCountPattern.matches(
                it.trim()
            )
        }
        .toMutableList()

    if (isLocal) {
        // 添加格式
        val typeName = getBookTypeName()
        if (typeName != "未知类型" && !kinds.contains(typeName)) {
            kinds.add(0, typeName)
        }
        // 添加大小
        try {
            val size = FileDoc.fromFile(bookUrl).size
            if (size > 0) {
                kinds.add(io.legado.app.utils.ConvertUtils.formatFileSize(size))
            }
        } catch (e: Exception) {
            // ignore
        }
    }

    // 添加字数
    wordCount?.let {
        if (it.isNotBlank()) {
            kinds.add(it)
        }
    }

    kind = kinds.distinct().joinToString(",")
}

fun parseHighlightedTags(
    kindLabels: List<String>,
    rules: List<HighlightTagRule>,
): Pair<List<HighlightedTag>, List<String>> {
    if (rules.isEmpty()) {
        return emptyList<HighlightedTag>() to kindLabels
    }

    val compiledRules = rules.sortedBy { it.order }.mapNotNull { rule ->
        val regex = try {
            Regex(rule.pattern)
        } catch (_: Exception) {
            return@mapNotNull null
        }
        rule to regex
    }
    if (compiledRules.isEmpty()) {
        return emptyList<HighlightedTag>() to kindLabels
    }

    val ruleToLabels = mutableMapOf<HighlightTagRule, MutableList<String>>()
    val regular = mutableListOf<String>()

    for (tag in kindLabels) {
        var matched = false
        for ((rule, regex) in compiledRules) {
            if (regex.containsMatchIn(tag)) {
                matched = true
                ruleToLabels.getOrPut(rule) { mutableListOf() }.add(tag)
                break
            }
        }
        if (!matched) {
            regular.add(tag)
        }
    }

    val highlighted = compiledRules.mapNotNull { (rule, _) ->
        ruleToLabels[rule]?.let { labels ->
            HighlightedTag(
                matchedLabels = labels,
                title = rule.title.takeIf { it.isNotBlank() },
            )
        }
    }

    return highlighted to regular
}

fun applyTagGroupRules(
    books: List<Book>,
    rules: List<TagGroupRule>,
) {
    appDb.runInTransaction {
        applyTagGroupRules(
            books = books,
            rules = rules,
            groupDao = appDb.bookGroupDao,
            bookDao = appDb.bookDao,
        )
    }
}

fun applyTagGroupRules(
    books: List<Book>,
    rules: List<TagGroupRule>,
    groupDao: BookGroupDao,
    bookDao: BookDao,
) {
    if (rules.isEmpty()) return

    val compiledRules = rules.mapNotNull { rule ->
        val regex = try {
            Regex(rule.pattern)
        } catch (_: Exception) {
            return@mapNotNull null
        }
        rule to regex
    }
    if (compiledRules.isEmpty()) return

    // Resolve groupName -> groupId (find or create BookGroup)
    val groupCache = mutableMapOf<String, Long>()
    for ((rule, _) in compiledRules) {
        if (rule.groupName !in groupCache) {
            val existing = groupDao.getByName(rule.groupName)
            val groupId = existing?.groupId ?: run {
                val newId = groupDao.getUnusedId()
                groupDao.insert(
                    BookGroup(
                        groupId = newId,
                        groupName = rule.groupName,
                    )
                )
                newId
            }
            groupCache[rule.groupName] = groupId
        }
    }

    val updatedBooks = mutableListOf<Book>()
    for (book in books) {
        val kinds = book.getDisplayTagList()
        var newGroupMask = 0L
        for ((rule, regex) in compiledRules) {
            if (kinds.any { regex.containsMatchIn(it) }) {
                newGroupMask = newGroupMask or (groupCache[rule.groupName] ?: 0L)
            }
        }
        // Tag rules only add matching groups; manually assigned groups are preserved.
        val finalGroup = book.group or newGroupMask
        if (book.group != finalGroup) {
            book.group = finalGroup
            updatedBooks.add(book)
        }
    }

    if (updatedBooks.isNotEmpty()) {
        bookDao.update(*updatedBooks.toTypedArray())
    }
}

/**
 * Apply tag group rules to a single book. Called from Book.save().
 * Lightweight: only processes the given book, not all books.
 */
fun applyTagGroupRulesForBook(book: Book) {
    val rules = appDb.tagGroupRuleDao.getAll()
    if (rules.isEmpty()) return

    val compiledRules = rules.mapNotNull { rule ->
        val regex = try { Regex(rule.pattern) } catch (_: Exception) { return@mapNotNull null }
        rule to regex
    }
    if (compiledRules.isEmpty()) return

    val groupDao = appDb.bookGroupDao
    val groupCache = mutableMapOf<String, Long>()
    for ((rule, _) in compiledRules) {
        if (rule.groupName !in groupCache) {
            val existing = groupDao.getByName(rule.groupName)
            val groupId = existing?.groupId ?: run {
                val newId = groupDao.getUnusedId()
                groupDao.insert(
                    io.legado.app.data.entities.BookGroup(
                        groupId = newId,
                        groupName = rule.groupName,
                    )
                )
                newId
            }
            groupCache[rule.groupName] = groupId
        }
    }

    val kinds = book.getDisplayTagList()
    var newGroupMask = 0L
    for ((rule, regex) in compiledRules) {
        if (kinds.any { regex.containsMatchIn(it) }) {
            newGroupMask = newGroupMask or (groupCache[rule.groupName] ?: 0L)
        }
    }
    val finalGroup = book.group or newGroupMask
    if (book.group != finalGroup) {
        book.group = finalGroup
    }
}

fun Book.sync(oldBook: Book) {
    val curBook = appDb.bookDao.getBook(oldBook.bookUrl)!!
    durChapterTime = curBook.durChapterTime
    durChapterPos = curBook.durChapterPos
    if (durChapterIndex != curBook.durChapterIndex) {
        durChapterIndex = curBook.durChapterIndex
        val replaceRules = ContentProcessor.get(this).getTitleReplaceRules()
        appDb.bookChapterDao.getChapter(bookUrl, durChapterIndex)?.let {
            durChapterTitle = it.getDisplayTitle(
                replaceRules,
                getUseReplaceRule(otherGateway.currentSettings.replaceEnableDefault),
                chineseConverterType = readGateway.currentSettings.chineseConverterType,
            )
        }
    }
    canUpdate = curBook.canUpdate
    readConfig = curBook.readConfig
}

fun Book.update() {
    appDb.bookDao.update(this)
}

fun Book.primaryStr(): String {
    return origin + bookUrl
}

fun Book.updateTo(newBook: Book): Book {
    newBook.durChapterIndex = durChapterIndex
    newBook.durChapterTitle = durChapterTitle
    newBook.durChapterPos = durChapterPos
    newBook.durChapterTime = durChapterTime
    newBook.group = group
    newBook.order = order
    newBook.customCoverUrl = customCoverUrl
    newBook.customIntro = customIntro
    newBook.customTag = customTag
    newBook.canUpdate = canUpdate
    if (config.fixedType) {
        newBook.type = type
    }
    newBook.readConfig = readConfig
    if (newBook.wordCount.isNullOrBlank()) {
        newBook.wordCount = wordCount
    }
    newBook.upKind()
    val variableMap = variableMap.toMutableMap()
    variableMap.keys.removeIf {
        newBook.hasVariable(it)
    }
    newBook.variableMap.putAll(variableMap)
    newBook.variable = GSON.toJson(newBook.variableMap)
    return newBook
}

fun Book.hasVariable(key: String): Boolean {
    return variableMap.contains(key) || RuleBigDataHelp.hasBookVariable(bookUrl, key)
}

fun Book.getFolderNameNoCache(): String {
    return name.replace(AppPattern.fileNameRegex, "").let {
        it.substring(0, min(9, it.length)) + MD5Utils.md5Encode16(bookUrl)
    }
}

fun Book.getBookSource(): BookSource? {
    return appDb.bookSourceDao.getBookSource(origin)
}

fun Book.isLocalModified(): Boolean {
    return isLocal && LocalBook.getLastModified(this).getOrDefault(0L) > latestChapterTime
}

fun Book.releaseHtmlData() {
    infoHtml = null
    tocHtml = null
}

fun Book.isSameNameAuthor(other: Any?): Boolean {
    if (other is BaseBook) {
        return name == other.name && author == other.author
    }
    return false
}

fun Book.getExportFileName(
    suffix: String,
    template: String? = exportGateway.currentSettings.bookExportFileName,
): String {
    if (template.isNullOrBlank()) {
        return "$name 作者：${getRealAuthor()}.$suffix"
    }

    return try {
        val regex = Regex("\\{([^}]*)\\}")
        val result = StringBuilder()
        var lastEnd = 0

        for (match in regex.findAll(template)) {
            result.append(template.substring(lastEnd, match.range.first))

            val inside = match.groupValues[1]

            val field = when {
                inside.equals("name", ignoreCase = true) -> name
                inside.equals("author", ignoreCase = true) -> getRealAuthor()
                inside.equals("group", ignoreCase = true) -> group
                inside.equals("source", ignoreCase = true) -> originName
                inside.equals("remark", ignoreCase = true) -> remark
                else -> null
            }

            if (field != null) {
                result.append(field)
            } else {
                result.append(inside)
            }

            lastEnd = match.range.last + 1
        }

        if (lastEnd < template.length) {
            result.append(template.substring(lastEnd))
        }

        "${result}.$suffix"

    } catch (e: Exception) {
        AppLog.put("导出书名规则错误,使用默认规则\n${e.localizedMessage}", e)
        "$name 作者：${getRealAuthor()}.$suffix"
    }
}


/**
 * 获取分割文件后的文件名
 */
fun Book.getExportFileName(
    suffix: String,
    epubIndex: Int,
    jsStr: String? = exportGateway.currentSettings.episodeExportFileName
): String {
    // 默认规则
    val default = "$name 作者：${getRealAuthor()} [${epubIndex}].$suffix"
    if (jsStr.isNullOrBlank()) {
        return default
    }
    val bindings = buildScriptBindings { bindings ->
        bindings["name"] = name
        bindings["author"] = getRealAuthor()
        bindings["epubIndex"] = epubIndex
    }
    return kotlin.runCatching {
        RhinoScriptEngine.eval(jsStr, bindings).toString() + "." + suffix
    }.onFailure {
        AppLog.put("导出书名规则错误,使用默认规则\n${it.localizedMessage}", it)
    }.getOrDefault(default).normalizeFileName()
}

// 根据当前日期计算章节总数
fun Book.simulatedTotalChapterNum(): Int {
    return if (readSimulating()) {
        val currentDate = Clock.System.todayIn(TimeZone.currentSystemDefault())
        val startDateStr = config.startDate
        val daysPassed = if (startDateStr != null) {
            try {
                val startDate = LocalDate.parse(startDateStr)
                startDate.daysUntil(currentDate) + 1
            } catch (e: Exception) {
                println("解析起始日期失败: ${config.startDate}, 错误: ${e.message}")
                1 // 解析失败时返回默认值1
            }
        } else {
            1 // 没有设置起始日期时返回默认值1
        }
        // 计算当前应该解锁到哪一章
        val chaptersToUnlock =
            max(0, (config.startChapter ?: 0) + (daysPassed * config.dailyChapters))
        min(totalChapterNum, chaptersToUnlock)
    } else {
        totalChapterNum
    }
}

fun Book.readSimulating(): Boolean {
    return config.readSimulating
}

fun tryParesExportFileName(jsStr: String): Boolean {
    val bindings = buildScriptBindings { bindings ->
        bindings["name"] = "name"
        bindings["author"] = "author"
        bindings["epubIndex"] = "epubIndex"
    }
    return runCatching {
        RhinoScriptEngine.eval(jsStr, bindings)
        true
    }.getOrDefault(false)
}
