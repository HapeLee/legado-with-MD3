package io.legado.app.model.localBook

import android.net.Uri
import android.util.Base64
import androidx.core.net.toUri
import androidx.documentfile.provider.DocumentFile
import com.script.ScriptBindings
import com.script.rhino.RhinoScriptEngine
import io.legado.app.R
import io.legado.app.constant.AppLog
import io.legado.app.constant.AppPattern
import io.legado.app.constant.BookType
import io.legado.app.data.appDb
import io.legado.app.data.entities.BaseSource
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.domain.model.LocalBookMetricInvalidation
import io.legado.app.domain.gateway.ImportBookSettingsGateway
import io.legado.app.domain.gateway.OtherSettingsGateway
import io.legado.app.domain.gateway.ReadSettingsGateway
import io.legado.app.exception.EmptyFileException
import io.legado.app.exception.NoBooksDirException
import io.legado.app.exception.NoStackTraceException
import io.legado.app.exception.TocEmptyException
import io.legado.app.help.AppWebDav
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.ContentProcessor
import io.legado.app.help.book.addType
import io.legado.app.help.book.archiveName
import io.legado.app.help.book.cacheLocalUri
import io.legado.app.help.book.canSafelyRebindTo
import io.legado.app.help.book.getArchiveUri
import io.legado.app.help.book.getLocalUri
import io.legado.app.help.book.getRemoteUrl
import io.legado.app.help.book.isArchive
import io.legado.app.help.book.isEpub
import io.legado.app.help.book.isLocalManga
import io.legado.app.help.book.isLocalMobiManga
import io.legado.app.help.book.isMarkdown
import io.legado.app.help.book.isMobi
import io.legado.app.help.book.isPdf
import io.legado.app.help.book.isUmd
import io.legado.app.help.book.removeLocalUriCache
import io.legado.app.help.book.simulatedTotalChapterNum
import io.legado.app.help.book.upKind
import io.legado.app.lib.webdav.WebDav
import io.legado.app.lib.webdav.WebDavException
import io.legado.app.model.analyzeRule.AnalyzeUrl
import io.legado.app.model.analyzeRule.CustomUrl
import io.legado.app.utils.ArchiveUtils
import io.legado.app.utils.FileDoc
import io.legado.app.utils.FileUtils
import io.legado.app.utils.GSON
import io.legado.app.utils.MD5Utils
import io.legado.app.utils.externalFiles
import io.legado.app.utils.fromJsonObject
import io.legado.app.utils.getFile
import io.legado.app.utils.inputStream
import io.legado.app.utils.isAbsUrl
import io.legado.app.utils.isContentScheme
import io.legado.app.utils.isDataUrl
import io.legado.app.utils.parseToUri
import io.legado.app.utils.printOnDebug
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.runBlocking
import org.koin.core.context.GlobalContext
import splitties.init.appCtx
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.InputStream

/**
 * 书籍文件导入 目录正文解析
 * 支持在线文件(txt epub umd 压缩文件 本地文件
 */
object LocalBook {

    /** 批量导入的单块提交规模；同时约束块事务持锁时长与书表失效次数 */
    private const val IMPORT_COMMIT_CHUNK = 200

    private val otherSettingsGateway get() = GlobalContext.get().get<OtherSettingsGateway>()
    private val readSettingsGateway get() = GlobalContext.get().get<ReadSettingsGateway>()
    private val importBookSettingsGateway get() = GlobalContext.get().get<ImportBookSettingsGateway>()

    private val nameAuthorPatterns = arrayOf(
        Regex("(.*?)《([^《》]+)》.*?作者：(.*)"),
        Regex("(.*?)《([^《》]+)》(.*)"),
        Regex("(^)(.+) 作者：(.+)$"),
        Regex("(^)(.+) by (.+)$")
    )

    @Throws(FileNotFoundException::class, SecurityException::class)
    fun getBookInputStream(book: Book): InputStream {
        val uri = book.getLocalUri()
        val inputStream = uri.inputStream(appCtx).getOrNull()
            ?: let {
                book.removeLocalUriCache()
                val localArchiveUri = book.getArchiveUri()
                val webDavUrl = book.getRemoteUrl()
                if (localArchiveUri != null) {
                    // 重新导入对应的压缩包
                    importArchiveFile(localArchiveUri, book.originName) {
                        it.contains(book.originName)
                    }.firstOrNull()?.let {
                        getBookInputStream(it)
                    }
                } else if (webDavUrl != null && downloadRemoteBook(book)) {
                    // 下载远程链接
                    getBookInputStream(book)
                } else {
                    null
                }
            }
        if (inputStream != null) return inputStream
        book.removeLocalUriCache()
        throw FileNotFoundException("${uri.path} 文件不存在")
    }

    fun getLastModified(book: Book): Result<Long> {
        return kotlin.runCatching {
            val uri = book.bookUrl.toUri()
            if (uri.isContentScheme()) {
                val modified = DocumentFile.fromSingleUri(appCtx, uri)?.lastModified() ?: 0L
                if (modified != 0L || !book.isLocalManga || book.isLocalMangaArchive || book.isLocalMobiManga) {
                    return@runCatching modified
                }
                val readable = readableMangaDirectoryUri(uri)
                return@runCatching DocumentFile.fromSingleUri(appCtx, readable)?.lastModified() ?: 0L
            }
            val file = File(uri.path!!)
            if (file.exists()) {
                return@runCatching file.lastModified()
            }
            throw FileNotFoundException("${uri.path} 文件不存在")
        }
    }

    @Throws(TocEmptyException::class)
    fun getChapterList(book: Book): ArrayList<BookChapter> {
        if (book.isLocalManga && !book.isLocalMobiManga) {
            // 目录重建同样是一次书本初始化：历史导入的 CBZ 在这里补生成封面。
            LocalMangaFiles.upBookCover(book)
        }
        val chapters = when {
            book.isLocalManga -> LocalMangaFiles.chapters(book)

            book.isEpub -> {
                EpubFile.getChapterList(book)
            }

            book.isUmd -> {
                UmdFile.getChapterList(book)
            }

            book.isPdf -> {
                PdfFile.getChapterList(book)
            }

            book.isMobi -> {
                MobiFile.getChapterList(book)
            }

            book.isMarkdown -> {
                MarkdownFile.getChapterList(book)
            }

            else -> {
                TextFile.getChapterList(book)
            }
        }
        if (chapters.isEmpty()) {
            throw TocEmptyException(appCtx.getString(R.string.chapter_list_empty))
        }
        val list = ArrayList(LinkedHashSet(chapters))
        list.forEachIndexed { index, bookChapter ->
            bookChapter.index = index
            if (bookChapter.title.isEmpty()) {
                bookChapter.title = "无标题章节"
            }
        }
        val replaceRules = ContentProcessor.get(book).getTitleReplaceRules()
        book.durChapterTitle = list.getOrElse(book.durChapterIndex) { list.last() }
            .getDisplayTitle(
                replaceRules,
                book.getUseReplaceRule(otherSettingsGateway.currentSettings.replaceEnableDefault),
                chineseConverterType = readSettingsGateway.currentSettings.chineseConverterType,
            )
        book.latestChapterTitle =
            list.getOrElse(book.simulatedTotalChapterNum() - 1) { list.last() }
                .getDisplayTitle(
                    replaceRules,
                    book.getUseReplaceRule(otherSettingsGateway.currentSettings.replaceEnableDefault),
                    chineseConverterType = readSettingsGateway.currentSettings.chineseConverterType,
                )
        book.totalChapterNum = list.size
        book.latestChapterTime = System.currentTimeMillis()
        return list
    }

    fun getContent(book: Book, chapter: BookChapter): String? {
        if (book.isLocalManga) return null
        val content = try {
            when {
                book.isEpub -> {
                    EpubFile.getContent(book, chapter)
                }

                book.isUmd -> {
                    UmdFile.getContent(book, chapter)
                }

                book.isPdf -> {
                    PdfFile.getContent(book, chapter)
                }

                book.isMobi -> {
                    MobiFile.getContent(book, chapter)
                }

                book.isMarkdown -> {
                    MarkdownFile.getContent(book, chapter)
                }

                else -> {
                    TextFile.getContent(book, chapter)
                }
            }
        } catch (e: Exception) {
            e.printOnDebug()
            AppLog.put("获取本地书籍内容失败\n${e.localizedMessage}", e)
            "获取本地书籍内容失败\n${e.localizedMessage}"
        }
        // EPUB's mixed-channel emitter already decodes plain text once. Rich text is
        // decoded by the reader parser; decoding here would corrupt literal entities.
        // An empty chapter body ("") is a valid blank page and renders through the
        // title pipeline; only null means the content is genuinely unavailable.
        return content
    }

    internal fun upgradeCachedRubyText(book: Book, chapter: BookChapter, cached: String): String? = try {
        when {
            book.isEpub -> EpubFile.upgradeCachedRubyText(book, chapter, cached)
            book.isMobi -> MobiFile.upgradeCachedRubyText(book, chapter, cached)
            else -> null
        }
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        AppLog.put("本地注音缓存检查失败: chapter=${chapter.index}, ${error.javaClass.simpleName}")
        null
    }

    /** Optional original markup. Failure must never replace the authoritative chapter text. */
    fun getPresentation(book: Book, chapter: BookChapter): io.legado.app.feature.reader.core.source.ReaderLocalPresentation? = try {
        when {
            book.isEpub -> EpubFile.getPresentation(book, chapter)
            book.isMobi -> MobiFile.getPresentation(book, chapter)
            book.isMarkdown -> MarkdownFile.getPresentation(book, chapter)
            else -> null
        }
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        AppLog.put("本地呈现读取失败: chapter=${chapter.index}, ${error.javaClass.simpleName}")
        null
    }

    fun getCoverPath(book: Book): String {
        return getCoverPath(book.bookUrl)
    }

    private fun getCoverPath(bookUrl: String): String {
        return FileUtils.getPath(
            appCtx.externalFiles,
            "covers",
            "${MD5Utils.md5Encode16(bookUrl)}.jpg"
        )
    }

    /**
     * 下载在线的文件并自动导入到阅读（txt umd epub)
     */
    suspend fun importFileOnLine(
        str: String,
        fileName: String,
        source: BaseSource? = null,
    ): Book {
        return importFile(saveBookFile(str, fileName, source))
    }

    /**
     * 导入本地文件
     */
    fun importFile(uri: Uri): Book = importFiles(uri).first()

    private data class NewExport(
        val privateBook: Boolean,
        val groupMask: Long,
        val knownNameAuthor: Pair<String, String>?,
    )

    /** A newly generated external document must never rebind a stale or existing book. */
    internal fun importNewExport(
        uri: Uri, privateBook: Boolean, groupMask: Long,
        knownNameAuthor: Pair<String, String>? = null,
    ): Book = importSingleFile(
        FileDoc.fromUri(uri, false), newExport = NewExport(privateBook, groupMask, knownNameAuthor),
    )

    private fun importSingleFile(
        input: FileDoc,
        comicArchive: Boolean = false,
        newExport: NewExport? = null,
    ): Book {
        if (input.size == 0L) throw EmptyFileException("Unexpected empty File")
        val (fileName, _, _, updateTime) = input
        val bookUrl = input.toString()
        val type = if (comicArchive) {
            BookType.local or BookType.image or BookType.archive
        } else {
            BookType.local or BookType.text
        }
        var book = appDb.bookDao.getBook(bookUrl)
        if (newExport != null && (book != null || appDb.bookDao.hasFile(fileName))) {
            throw java.io.IOException("Exported file conflicts with an existing local book")
        }
        if (book == null) {
            // 源文件被删掉后重新导入同名文件时，书架里那条记录只是文件位置失效；
            // 直接 insert 会再裂出一条同名书，应先把它接回这次导入的文件。
            val reusableBook = if (newExport == null) findReusableStaleLocalBook(bookUrl, fileName) else null
            if (reusableBook != null) {
                return rebindLocalBook(reusableBook, bookUrl, fileName, type.takeIf { comicArchive })
            }
            // The recovery TXT exporter already knows these fields; the file name may be truncated or numbered.
            val nameAuthor = newExport?.knownNameAuthor ?: analyzeNameAuthor(fileName)
            book = Book(
                type = type,
                bookUrl = bookUrl,
                name = nameAuthor.first,
                author = nameAuthor.second,
                originName = fileName,
                isPrivate = newExport?.privateBook ?: false,
                group = newExport?.groupMask ?: 0L,
                latestChapterTime = updateTime,
                order = appDb.bookDao.minOrder - 1
            )
            upBookInfo(book)
            book.upKind()
            if (newExport == null) appDb.bookDao.insert(book) else appDb.bookDao.insertNewLocalBook(book)
        } else {
            deleteBook(book, false)
            if (comicArchive) book.type = type
            upBookInfo(book)
            book.upKind()
            // 触发 isLocalModified
            book.latestChapterTime = 0
            //已有书籍说明是更新,删除原有目录
            appDb.bookChapterDao.delByBook(bookUrl)
            appDb.bookDao.update(book)
        }
        // 同路径重导时 latestChapterTime 固定为 0、新建导入也可能沿用移出书架前的校验戳，
        // 替换后的文件可能保持同一校验戳，必须按书籍失效大小缓存，否则会继续命中旧文件的大小
        LocalBookMetricInvalidation.notifyChanged(bookUrl)
        return book
    }

    /**
     * 找出"同名、但文件已经读不到"的旧记录，用于把重新导入的同名文件接回这条记录。
     * 判据见 [planLocalBookImportReuse]。
     */
    private fun findReusableStaleLocalBook(importedBookUrl: String, fileName: String): Book? {
        if (fileName.isBlank()) return null
        val existingBook = appDb.bookDao.getBookByFileName(fileName) ?: return null
        return planLocalBookImportReuse(
            existingBook = existingBook,
            existingFileReadable = isBookFileReadable(existingBook),
            importedFileName = fileName,
            importedBookUrl = importedBookUrl,
        )
    }

    /**
     * 记录的文件是否还读得到。
     *
     * 这里刻意不做 [io.legado.app.help.book.getLocalUri] 那样的兜底搜索：那条路径会顺手
     * 迁移主键，探测本身不应该有副作用；只按 `bookUrl` 直接开一次流。
     */
    private fun isBookFileReadable(book: Book): Boolean {
        val stream = book.bookUrl.parseToUri().inputStream(appCtx).getOrNull() ?: return false
        stream.use { }
        return true
    }

    /**
     * 把失效记录迁到新文件上：保留分组、阅读进度等用户数据，清掉旧目录、缓存与封面。
     */
    private fun rebindLocalBook(
        staleBook: Book,
        newBookUrl: String,
        fileName: String,
        type: Int?,
    ): Book {
        val oldBook = staleBook.copy()
        deleteBook(oldBook, false)
        val reboundBook = oldBook.copy(
            bookUrl = newBookUrl,
            originName = fileName,
            type = type ?: oldBook.type,
        )
        // 触发 isLocalModified：旧目录的正文偏移对新文件没有意义，必须重新解析
        reboundBook.latestChapterTime = 0
        upBookInfo(reboundBook)
        reboundBook.upKind()
        appDb.runInTransaction {
            // 旧主键下的章节随记录一起废弃，避免留下查不到的脏行
            appDb.bookChapterDao.delByBook(oldBook.bookUrl)
            appDb.bookDao.replace(oldBook, reboundBook)
            BookHelp.updateCacheFolder(oldBook, reboundBook)
        }
        oldBook.removeLocalUriCache()
        reboundBook.removeLocalUriCache()
        // 新路径之前可能被测过大小（如曾导入后又移除），接回后同样按书籍失效
        LocalBookMetricInvalidation.notifyChanged(newBookUrl)
        return reboundBook
    }

    fun importMangaDirectory(directory: FileDoc): Book {
        require(directory.isDir) { "Expected a directory" }
        val bookUrl = directory.toString()
        val existing = appDb.bookDao.getBook(bookUrl)
        val book = existing ?: Book(
            type = BookType.local or BookType.image,
            bookUrl = bookUrl,
            name = directory.name,
            author = "",
            originName = directory.name,
            origin = BookType.localTag,
            latestChapterTime = directory.lastModified,
            order = appDb.bookDao.minOrder - 1,
        )
        book.type = BookType.local or BookType.image
        book.origin = BookType.localTag
        book.originName = directory.name
        book.latestChapterTime = directory.lastModified
        book.upKind()
        if (existing == null) appDb.bookDao.insert(book) else {
            appDb.bookChapterDao.delByBook(bookUrl)
            appDb.bookDao.update(book)
        }
        // 原地覆盖图片不改变目录时间；移出书架后再导入同一目录同样可能沿用旧校验戳
        LocalBookMetricInvalidation.notifyChanged(bookUrl)
        return book
    }

    fun upBookInfo(book: Book) {
        when {
            book.isLocalMobiManga -> MobiFile.upBookInfo(book)
            book.isLocalManga -> LocalMangaFiles.upBookCover(book)
            book.isEpub -> EpubFile.upBookInfo(book)
            book.isUmd -> UmdFile.upBookInfo(book)
            book.isPdf -> PdfFile.upBookInfo(book)
            book.isMobi -> MobiFile.upBookInfo(book)
        }
    }

    /* 导入压缩包内的书籍 */
    fun importArchiveFile(
        archiveFileUri: Uri,
        saveFileName: String? = null,
        filter: ((String) -> Boolean)? = null
    ): List<Book> {
        val archiveFileDoc = FileDoc.fromUri(archiveFileUri, false)
        val files = ArchiveUtils.deCompress(archiveFileDoc, filter = filter)
        if (files.isEmpty()) {
            throw NoStackTraceException(appCtx.getString(R.string.unsupport_archivefile_entry))
        }
        return files.map {
            saveBookFile(FileInputStream(it), saveFileName ?: it.name).let { uri ->
                importSingleFile(FileDoc.fromUri(uri, false)).apply {
                    //附加压缩包名称 以便解压文件被删后再解压
                    origin = "${BookType.localTag}::${archiveFileDoc.name}"
                    addType(BookType.archive)
                    upKind()
                    save()
                }
            }
        }
    }

    /* 批量导入 支持自动导入压缩包的支持书籍 */
    fun importFiles(uri: Uri): List<Book> {
        val fileDoc = FileDoc.fromUri(uri, false)
        if (!ArchiveUtils.isArchive(fileDoc.name)) return listOf(importSingleFile(fileDoc))
        return if (LocalMangaFiles.isMangaArchive(fileDoc)) {
            listOf(importSingleFile(fileDoc, comicArchive = true))
        } else {
            importArchiveFile(uri) { it.matches(AppPattern.bookFileRegex) }
        }
    }

    /**
     * 批量导入按块提交：逐本 insert 每本都会广播一次书表失效，书架各 Flow 收到后
     * 对整架全量重查重排，数千本规模形成 O(n²) 分配风暴。分块事务把失效次数压到
     * 块数，块内有界持锁。
     *
     * 失败语义（骨架见 [importInChunks]）：块事务内不吞异常——Android SQLite 的
     * 嵌套事务失败会静默毒化外层事务，块内 runCatching 吞掉异常后外层可能已整体
     * 回滚，而错误计数只记了个别本，计数与落库不一致。任一本抛错即让异常越过块
     * 事务边界（整块回滚有保证），该块退回逐本无事务重放，单本失败按本隔离计数。
     */
    fun importFiles(uris: List<Uri>) {
        var errorCount = 0
        importInChunks(
            items = uris,
            chunkSize = IMPORT_COMMIT_CHUNK,
            importOne = { uri -> importFiles(uri) },
            runChunkInTransaction = { block -> appDb.runInTransaction { block() } },
            onImportError = { uri, error ->
                val fileDoc = FileDoc.fromUri(uri, false)
                AppLog.put("ImportFile Error:\nFile $fileDoc\n${error.localizedMessage}", error)
                errorCount += 1
            },
        )
        if (uris.isNotEmpty() && errorCount >= uris.size) {
            throw NoStackTraceException("ImportFiles Error:\nAll input files occur error")
        }
    }

    /**
     * 从文件分析书籍必要信息（书名 作者等）
     */
    private fun analyzeNameAuthor(fileName: String): Pair<String, String> {
        val tempFileName = fileName.substringBeforeLast(".")
        var name = ""
        var author = ""
        if (!importBookSettingsGateway.currentSettings.bookImportFileName.isNullOrBlank()) {
            try {
                //在用户脚本后添加捕获author、name的代码，只要脚本中author、name有值就会被捕获
                val js =
                    importBookSettingsGateway.currentSettings.bookImportFileName + "\nJSON.stringify({author:author,name:name})"
                //在脚本中定义如何分解文件名成书名、作者名
                val jsonStr = RhinoScriptEngine.run {
                    val bindings = ScriptBindings()
                    bindings["src"] = tempFileName
                    eval(js, bindings)
                }.toString()
                val bookMess = GSON.fromJsonObject<HashMap<String, String>>(jsonStr)
                    .getOrThrow()
                name = bookMess["name"] ?: ""
                author = bookMess["author"]?.takeIf { it.length != tempFileName.length } ?: ""
            } catch (e: Exception) {
                AppLog.put("执行导入文件名规则出错\n${e.localizedMessage}", e)
            }
        }
        if (name.isBlank()) {
            for (pattern in nameAuthorPatterns) {
                pattern.find(tempFileName)?.let { m ->
                    name = m.groupValues[2]
                    val group1 = m.groupValues[1]
                    val group3 = m.groupValues[3]
                    author = BookHelp.formatBookAuthor(group1 + group3)
                    return Pair(name, author)
                }
            }
            name = BookHelp.formatBookName(tempFileName)
            author = BookHelp.formatBookAuthor(tempFileName.replace(name, ""))
                .takeIf { it.length != tempFileName.length } ?: ""
        }
        return Pair(name, author)
    }

    fun deleteBook(book: Book, deleteOriginal: Boolean) {
        kotlin.runCatching {
            BookHelp.clearCache(book)
            if (!book.coverUrl.isNullOrEmpty()) {
                FileUtils.delete(book.coverUrl!!)
            }
            if (deleteOriginal) {
                if (book.bookUrl.isContentScheme()) {
                    val uri = book.bookUrl.toUri()
                    DocumentFile.fromSingleUri(appCtx, uri)?.delete()
                } else {
                    FileUtils.delete(book.bookUrl)
                }
            }
        }
    }

    /**
     * 下载在线的文件
     */
    suspend fun saveBookFile(
        str: String,
        fileName: String,
        source: BaseSource? = null,
    ): Uri {
        otherSettingsGateway.currentSettings.defaultBookTreeUri
            ?: throw NoBooksDirException()
        val inputStream = when {
            str.isAbsUrl() -> AnalyzeUrl(
                str, source = source, callTimeout = 0,
                coroutineContext = currentCoroutineContext()
            ).getInputStreamAwait()

            str.isDataUrl() -> ByteArrayInputStream(
                Base64.decode(
                    str.substringAfter("base64,"),
                    Base64.DEFAULT
                )
            )

            else -> throw NoStackTraceException("在线导入书籍支持http/https/DataURL")
        }
        return saveBookFile(inputStream, fileName)
    }

    @Throws(SecurityException::class)
    fun saveBookFile(
        inputStream: InputStream,
        fileName: String
    ): Uri {
        inputStream.use {
            val defaultBookTreeUri = otherSettingsGateway.currentSettings.defaultBookTreeUri
            if (defaultBookTreeUri.isNullOrBlank()) throw NoBooksDirException()
            val treeUri = defaultBookTreeUri.toUri()
            return if (treeUri.isContentScheme()) {
                val treeDoc = DocumentFile.fromTreeUri(appCtx, treeUri)
                var doc = treeDoc!!.findFile(fileName)
                if (doc == null) {
                    doc = treeDoc.createFile(FileUtils.getMimeType(fileName), fileName)
                        ?: throw SecurityException("请重新设置书籍保存位置\nPermission Denial")
                }
                appCtx.contentResolver.openOutputStream(doc.uri)!!.use { oStream ->
                    it.copyTo(oStream)
                }
                doc.uri
            } else {
                try {
                    val treeFile = File(treeUri.path!!)
                    val file = treeFile.getFile(fileName)
                    FileOutputStream(file).use { oStream ->
                        it.copyTo(oStream)
                    }
                    Uri.fromFile(file)
                } catch (e: FileNotFoundException) {
                    throw SecurityException("请重新设置书籍保存位置\nPermission Denial\n$e").apply {
                        addSuppressed(e)
                    }
                }
            }
        }
    }

    fun isOnBookShelf(
        fileName: String
    ): Boolean {
        return appDb.bookDao.hasFile(fileName)
    }

    //文件类书源 合并在线书籍信息 在线 > 本地
    fun mergeBook(localBook: Book, onLineBook: Book?): Book {
        onLineBook ?: return localBook
        localBook.name = onLineBook.name.ifBlank { localBook.name }
        localBook.author = onLineBook.author.ifBlank { localBook.author }
        localBook.coverUrl = onLineBook.coverUrl
        localBook.intro =
            if (onLineBook.intro.isNullOrBlank()) localBook.intro else onLineBook.intro
        localBook.save()
        return localBook
    }

    //下载book对应的远程文件 并更新Book
    private fun downloadRemoteBook(localBook: Book): Boolean {
        val webDavUrl = localBook.getRemoteUrl()
        if (webDavUrl.isNullOrBlank()) throw NoStackTraceException("Book file is not webDav File")
        try {
            otherSettingsGateway.currentSettings.defaultBookTreeUri
                ?: throw NoBooksDirException()
            // 兼容旧版链接
            val webdav: WebDav = kotlin.runCatching {
                WebDav.fromPath(webDavUrl)
            }.getOrElse {
                AppWebDav.authorization?.let { WebDav(webDavUrl, it) }
                    ?: throw WebDavException("Unexpected defaultBookWebDav")
            }
            val inputStream = runBlocking {
                webdav.downloadInputStream()
            }
            inputStream.use {
                if (localBook.isArchive) {
                    // 压缩包
                    val archiveUri = saveBookFile(it, localBook.archiveName)
                    val newBook = importArchiveFile(archiveUri, localBook.originName) { name ->
                        name.contains(localBook.originName)
                    }.first()
                    localBook.origin = newBook.origin
                    localBook.bookUrl = newBook.bookUrl
                } else {
                    // txt epub pdf umd
                    val oldBook = localBook.copy()
                    val fileUri = saveBookFile(it, localBook.originName)
                    val newBookUrl = FileDoc.fromUri(fileUri, false).toString()
                    if (!oldBook.canSafelyRebindTo(newBookUrl)) {
                        localBook.cacheLocalUri(fileUri)
                        return true
                    }

                    appDb.runInTransaction {
                        if (oldBook.bookUrl == newBookUrl) {
                            localBook.origin =
                                BookType.webDavTag + CustomUrl(webDavUrl).toString()

                            localBook.save()
                        } else {
                            val newBook = oldBook.copy(
                                bookUrl = newBookUrl,
                                origin = BookType.webDavTag + CustomUrl(webDavUrl).toString()
                            )
                            appDb.bookDao.replace(oldBook, newBook)
                            BookHelp.updateCacheFolder(oldBook, newBook)
                            localBook.bookUrl = newBookUrl
                            localBook.origin = newBook.origin
                        }
                    }
                    // 远程恢复的文件可能落在原路径（校验戳不变）或新路径，之前可能记为测不到
                    LocalBookMetricInvalidation.notifyChanged(localBook.bookUrl)
                }
            }
            return true
        } catch (e: Exception) {
            e.printOnDebug()
            AppLog.put("自动下载webDav书籍失败", e)
            return false
        }
    }

}
