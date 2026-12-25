package io.legado.app.help.book

import android.graphics.BitmapFactory
import android.os.ParcelFileDescriptor
import android.system.Os
import androidx.collection.LruCache
import androidx.documentfile.provider.DocumentFile
import com.script.rhino.runScriptWithContext
import io.legado.app.constant.AppLog
import io.legado.app.constant.AppPattern
import io.legado.app.constant.EventBus
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.domain.gateway.DownloadCacheSettingsGateway
import io.legado.app.domain.gateway.ReadSettingsGateway
import io.legado.app.domain.model.ChapterMatchMode
import io.legado.app.domain.model.ChapterSourceOverride
import io.legado.app.help.book.BookHelp.saveText
import io.legado.app.help.book.BookHelp.saveToLocalTxt
import io.legado.app.help.glide.progress.ProgressManager
import io.legado.app.help.glide.progress.ProgressResponseBody
import io.legado.app.help.http.await
import io.legado.app.help.http.okHttpClient
import io.legado.app.model.ParagraphBubbleRenderer
import io.legado.app.model.analyzeRule.AnalyzeUrl
import io.legado.app.model.localBook.LocalBook
import io.legado.app.model.localBook.MarkdownFile
import io.legado.app.model.localBook.MarkdownImageSource
import io.legado.app.model.localBook.TextFile
import io.legado.app.utils.ArchiveUtils
import io.legado.app.utils.FileUtils
import io.legado.app.utils.HtmlFormatter
import io.legado.app.utils.ImageUtils
import io.legado.app.utils.MD5Utils
import io.legado.app.utils.NetworkUtils
import io.legado.app.utils.StringUtils
import io.legado.app.utils.SvgUtils
import io.legado.app.utils.UrlUtil
import io.legado.app.utils.exists
import io.legado.app.utils.externalFiles
import io.legado.app.utils.getFile
import io.legado.app.utils.isContentScheme
import io.legado.app.utils.isWifiConnect
import io.legado.app.utils.onEachParallel
import io.legado.app.utils.postEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.apache.commons.text.similarity.JaccardSimilarity
import org.koin.core.context.GlobalContext
import splitties.init.appCtx
import java.io.ByteArrayInputStream
import java.io.Closeable
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipFile
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

@Suppress("unused", "ConstPropertyName")
object BookHelp {
    private val readGateway by lazy { GlobalContext.get().get<ReadSettingsGateway>() }
    private val cacheGateway by lazy { GlobalContext.get().get<DownloadCacheSettingsGateway>() }

    private const val CACHED_CONTENT_PREFIX_LENGTH = 1_024
    private val localRubyCacheLock = Any()
    private val chapterContentFileLocks = Array(64) { Any() }
    private val chapterEditLocks = Array(64) { Any() }
    private val downloadDir: File = appCtx.externalFiles
    private const val cacheFolderName = "book_cache"
    private const val beforeThemeCacheFolder = "before-theme-cache"
    private const val beforeSourcePrefix = "before-source-"
    private const val cacheImageFolderName = "images"
    private const val cacheEpubFolderName = "epub"
    private val imageFiles = BookImageFileStore(validate = ::checkImage)
    private const val ONLINE_IMAGE_BUDGET = 1000L * 1024 * 1024
    private val imageCleanupScope = CoroutineScope(SupervisorJob() + IO)
    private val imageCleanupRequests = Channel<Unit>(Channel.CONFLATED)
    private val pendingImageCacheMoves = ConcurrentHashMap<File, File>()
    private val locatedChapterImages = LruCache<String, File>(256)

    val cachePath = FileUtils.getPath(downloadDir, cacheFolderName)

    init {
        imageCleanupScope.launch {
            for (request in imageCleanupRequests) {
                try {
                    // 合并一批预取/预览/瓦片租约变化，避免每次释放都重新遍历缓存。
                    kotlinx.coroutines.delay(250)
                    while (imageCleanupRequests.tryReceive().isSuccess) {
                        // 当前批次处理全部已到达的请求。
                    }
                    pendingImageCacheMoves.forEach { (source, target) ->
                        if (source.exists() && imageFiles.moveIfIdle(source, target, FileUtils::move)) {
                            pendingImageCacheMoves.remove(source, target)
                            if (pendingImageCacheMoves.isNotEmpty()) imageCleanupRequests.trySend(Unit)
                        } else if (!source.exists() && !pendingImageCacheMoves.containsValue(source)) {
                            pendingImageCacheMoves.remove(source, target)
                        }
                    }
                    imageFiles.trimOnlineCache(File(cachePath), ONLINE_IMAGE_BUDGET)
                } catch (error: kotlinx.coroutines.CancellationException) {
                    throw error
                } catch (error: Exception) {
                    AppLog.put("在线漫画缓存清理失败", error)
                }
            }
        }
    }

    fun clearCache() {
        deleteImageCacheDirectory(File(FileUtils.getPath(downloadDir, cacheFolderName)))
    }

    fun clearCache(book: Book) {
        val filePath = FileUtils.getPath(downloadDir, cacheFolderName, book.getFolderName())
        deleteImageCacheDirectory(File(filePath))
        if (book.isMarkdown) MarkdownFile.clear()
    }

    private fun deleteImageCacheDirectory(directory: File) {
        imageFiles.deleteIfIdle(directory) {
            FileUtils.delete(it.absolutePath)
            !it.exists()
        }
    }

    /**
     * 章节目录下的图片是否「不能安全删除」。
     *
     * 判据与 clearChapterImageCache 对齐，另加 locatedChapterImages：A 章可能把图片
     * 定位到 B 章目录下，删 B 的整棵 images/ 会连 A 正在用的图片一起删掉。
     */
    private fun hasProtectedChapterImages(imageDir: File): Boolean {
        // 一次快照 + 路径集合：逐文件线性扫 256 项在 20 万条目规模下是几千万次比较。
        val referenced = locatedChapterImages.snapshot().values
            .mapTo(HashSet<String>()) { it.absolutePath }
        return imageDir.listFiles()?.any { file ->
            file.name.endsWith(".tmp") ||
                file.name == BookImageFileStore.ONLINE_MARKER_DIRECTORY ||
                file.name == BookImageFileStore.DOWNLOAD_INDEX_DIRECTORY ||
                imageFiles.isOnline(file) ||
                imageFiles.isExplicitDownload(file) ||
                file.absolutePath in referenced
        } ?: false
    }

    /** 只清章节目录下的正文文件，整棵 images/ 保持不动；返回真正删掉的正文文件数。 */
    private fun deleteChapterTextOnly(dir: File, imageDir: File): Int {
        var deleted = 0
        dir.listFiles()?.forEach { child ->
            if (child == imageDir) return@forEach
            if (child.isFile && child.name.endsWith(".nb") &&
                FileUtils.delete(child.absolutePath)
            ) {
                ChapterSourceCache.clear(child)
                userEditStamp(child).delete()
                themeCacheStamp(child).delete()
                deleted++
            }
        }
        return deleted
    }

    /**
     * 缓存维护删除孤立章节缓存条目时使用：与整书清缓存共用同一套图片文件租约判定。
     *
     * 若章节目录里的 images/ 含受保护图片，只删正文、保留整棵 images/，
     * 避免误删被其它章节共享的图片或在线/显式下载的资源。
     * @return 是否已处理（正文已删）；false 表示有活跃租约，整条没动。
     */
    fun deleteChapterCacheEntryIfIdle(entry: File): Boolean =
        imageFiles.deleteIfIdle(entry) {
            val imageDir = File(it, cacheImageFolderName)
            if (it.isDirectory && imageDir.isDirectory && hasProtectedChapterImages(imageDir)) {
                // 没有正文可删（或删除失败）时不能算成功，否则会虚报「已删除」并把书从列表移除。
                deleteChapterTextOnly(it, imageDir) > 0
            } else {
                FileUtils.delete(it.absolutePath)
                !it.exists()
            }
        }

    fun updateCacheFolder(oldBook: Book, newBook: Book) {
        if (oldBook.origin != newBook.origin || oldBook.bookUrl != newBook.bookUrl) clearChapterSources(oldBook)
        val oldFolderName = oldBook.getFolderNameNoCache()
        val newFolderName = newBook.getFolderNameNoCache()
        if (oldFolderName == newFolderName) return
        val oldFolderPath = FileUtils.getPath(
            downloadDir,
            cacheFolderName,
            oldFolderName
        )
        val newFolderPath = FileUtils.getPath(
            downloadDir,
            cacheFolderName,
            newFolderName
        )
        val source = File(oldFolderPath)
        val target = File(newFolderPath)
        if ((source.exists() || pendingImageCacheMoves.containsValue(source)) &&
            !imageFiles.moveIfIdle(source, target, FileUtils::move)
        ) {
            pendingImageCacheMoves[source] = target
            imageCleanupRequests.trySend(Unit)
        }
    }

    /**
     * 清除已删除书的缓存 解压缓存
     */
    suspend fun clearInvalidCache() {
        withContext(IO) {
            val bookFolderNames = hashSetOf<String>()
            val originNames = hashSetOf<String>()
            appDb.bookDao.all.forEach {
                clearComicCache(it)
                bookFolderNames.add(it.getFolderName())
                if (it.isEpub) originNames.add(it.originName)
            }
            downloadDir.getFile(cacheFolderName)
                .listFiles()?.forEach { bookFile ->
                    if (!bookFolderNames.contains(bookFile.name)) {
                        deleteImageCacheDirectory(bookFile)
                    }
                }
            downloadDir.getFile(cacheEpubFolderName)
                .listFiles()?.forEach { epubFile ->
                    if (!originNames.contains(epubFile.name)) {
                        FileUtils.delete(epubFile.absolutePath)
                    }
                }
            FileUtils.delete(ArchiveUtils.TEMP_PATH)
            val filesDir = appCtx.filesDir
            FileUtils.delete("$filesDir/shareBookSource.json")
            FileUtils.delete("$filesDir/shareRssSource.json")
            FileUtils.delete("$filesDir/books.json")
        }
    }

    //清除已经看过的漫画数据
    private fun clearComicCache(book: Book) {
        //只处理漫画
        //为0的时候，不清除已缓存数据
        if (!book.isImage || cacheGateway.currentSettings.imageRetainNum == 0) {
            return
        }
        //向前保留设定数量，向后保留预下载数量
        val startIndex = book.durChapterIndex - cacheGateway.currentSettings.imageRetainNum
        val endIndex = book.durChapterIndex + readGateway.currentSettings.preDownloadNum
        // 章节图片按章存在 <章节主体>/images；窗口外章节的图片整目录清理。
        val keepSubjects = appDb.bookChapterDao.getChapterList(book.bookUrl, startIndex, endIndex)
            .mapTo(hashSetOf()) { it.getFileName().substringBeforeLast('.') }
        val bookDir = downloadDir.getFile(cacheFolderName, book.getFolderName())
        bookDir.listFiles()?.forEach { entry ->
            if (entry.isDirectory && entry.name != cacheImageFolderName &&
                entry.name !in keepSubjects
            ) {
                clearChapterImageCache(File(entry, cacheImageFolderName))
            }
        }
    }

    private fun clearChapterImageCache(imageDir: File) {
        imageDir.listFiles()?.forEach { imgFile ->
            // 临时文件的所有权属于写入者；清理不能在校验/发布前删除它。
            if (!imgFile.name.endsWith(".tmp")) {
                imageFiles.deleteIfIdle(imgFile) {
                    // 普通在线缓存由字节预算淘汰，不能被章节窗口清理绕过。
                    if (it.name == BookImageFileStore.ONLINE_MARKER_DIRECTORY ||
                        it.name == BookImageFileStore.DOWNLOAD_INDEX_DIRECTORY ||
                        it.name == BookImageFileStore.THEME_DIRECTORY ||
                        imageFiles.isOnline(it) || imageFiles.isExplicitDownload(it)
                    ) false else imageFiles.deleteImage(it)
                }
            }
        }
    }

    internal fun saveContent(
        book: Book,
        bookChapter: BookChapter,
        content: String,
        theme: ChapterCacheTheme?,
    ): Exception? {
        val written = try {
            synchronized(chapterEditLock(bookChapter)) {
                refreshChapterTitle(bookChapter)
                saveText(book, bookChapter, content, fromSource = true, theme = theme)
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            AppLog.put("保存正文失败 ${book.name} ${bookChapter.title}", e)
            return e
        }
        if (written) postEvent(EventBus.SAVE_CONTENT, Pair(book, bookChapter))
        return null
    }

    fun saveText(
        book: Book,
        bookChapter: BookChapter,
        content: String,
        saveToSource: Boolean = false,
        // Initial EPUB extraction only populates a cache; its semantic source is unchanged.
        notifyContentChange: Boolean = true,
    ) {
        saveText(
            book, bookChapter, content, saveToSource, notifyContentChange,
            fromSource = false, theme = null,
        )
    }

    private fun saveText(
        book: Book,
        bookChapter: BookChapter,
        content: String,
        saveToSource: Boolean = false,
        notifyContentChange: Boolean = true,
        fromSource: Boolean,
        theme: ChapterCacheTheme?,
        userEdit: Boolean = false,
    ): Boolean {
        if (content.isEmpty()) return true
        // 保存阅读缓存文本(.nb)
        val file = getChapterContentFile(book, bookChapter)
        if (book.isEpub || book.isMobi) {
            synchronized(localRubyCacheLock) {
                if (userEdit) {
                    // 手改标记同样会保留原文，读取时优先于 Ruby 升级标记。
                    writeEditedCache(file, content)
                } else {
                    writeCheckedRubyCache(file, content)
                }
            }
        } else {
            val written = withChapterContentFileLock(file) {
                if (theme != null && !theme.isCurrent()) return@withChapterContentFileLock false
                val stamp = themeCacheStamp(file)
                if (fromSource) {
                    val cached = cachedChapterContentFile(book, bookChapter)
                    if (cached.isFile && userEditStamp(cached).isFile &&
                        matchesChapterSource(cached, book, bookChapter, theme?.fingerprint)
                    ) return@withChapterContentFileLock false
                }
                if (theme != null && !stamp.exists()) {
                    // 老版本手动修改与普通缓存共用 .nb；首次替换时保留可由孤立缓存恢复的原件。
                    val previous = cachedChapterContentFile(book, bookChapter)
                    if (previous.isFile && previous.length() > 0L) {
                        preserveBeforeThemeCache(previous, file.parentFile!!.parentFile!!)
                    }
                }
                // 先取消旧指纹，防止正文写入中断后仍命中旧主题。
                if (fromSource && stamp.exists() && !stamp.delete()) {
                    throw IOException("无法删除章节主题指纹: $stamp")
                }
                if (userEdit) {
                    writeEditedCache(file, content)
                    stamp.delete()
                } else if (theme == null) {
                    FileUtils.writeTextAtomic(file.path, content)
                } else {
                    FileUtils.writeTextAtomic(file.path, content)
                    FileUtils.writeTextAtomic(stamp.path, theme.fingerprint)
                }
                if (!userEdit) {
                    ChapterSourceCache.clear(file)
                    Files.deleteIfExists(userEditStamp(file).toPath())
                }
                true
            }
            if (!written) return false
        }
        if (book.isLocalTxt && saveToSource) {
            try {
                saveToLocalTxt(book, bookChapter, content)
                TextFile.clear()
            } catch (e: Exception) {
                AppLog.put("修改本地TXT失败: ${e.localizedMessage}", e)
            }
        }
        onTextSaved(book, bookChapter, content, notifyContentChange)
        return true
    }

    private fun onTextSaved(book: Book, bookChapter: BookChapter, content: String, notifyContentChange: Boolean = true) {
        if (notifyContentChange) ContentProcessor.invalidateSemanticContent(book.bookUrl, bookChapter.index)
        if ((book.isOnLineTxt || book.isEpub || book.isMobi) && readGateway.currentSettings.tocCountWords) {
            // 正文里携带的 <img src="data:base64">、内联 SVG 等富文本源码会把章节字数虚抬
            // 几倍（3 页正文显示 3000+ 字）。这里剔除标签/Base64 后按可读纯文本计数，
            // 取代原先的 StringUtils.wordCountFormat(content.length)。
            val readableLength = HtmlFormatter.countReadableTextLength(content)
            val wordCount = StringUtils.wordCountFormat(readableLength)
            bookChapter.wordCount = wordCount
            appDb.bookChapterDao.update(bookChapter)
        }
    }

    // 文件锁由章名派生。改名与保存还须以 Room 主键串行，且只在写入阶段持锁。
    private fun chapterEditLock(chapter: BookChapter): Any =
        chapterEditLocks[Math.floorMod(31 * chapter.bookUrl.hashCode() + chapter.url.hashCode(), chapterEditLocks.size)]

    private fun refreshChapterTitle(chapter: BookChapter) {
        val stored = appDb.bookChapterDao.getChapter(chapter.bookUrl, chapter.index) ?: return
        if (stored.url == chapter.url && stored.title != chapter.title) {
            chapter.title = stored.title
            chapter.titleMD5 = null
        }
    }

    internal fun applySourceChapterTitle(
        book: Book, chapter: BookChapter, title: String, reviewImg: String?, theme: ChapterCacheTheme?,
    ) {
        synchronized(chapterEditLock(chapter)) {
            if (theme != null && !theme.isCurrent()) return
            refreshChapterTitle(chapter)
            val cached = cachedChapterContentFile(book, chapter)
            if (cached.isFile && userEditStamp(cached).isFile) return
            chapter.title = title
            chapter.titleMD5 = null
            chapter.reviewImg = reviewImg
            appDb.bookChapterDao.update(chapter)
        }
    }

    fun saveEditedText(book: Book, chapter: BookChapter, content: String, saveToSource: Boolean = false, title: String = "") {
        synchronized(chapterEditLock(chapter)) {
            require(content.isNotEmpty()) { "正文为空" }
            val edited = chapter.copy()
            refreshChapterTitle(edited)
            val previousFile = cachedChapterContentFile(book, edited)
            val rename = title.isNotEmpty() && title != edited.title
            val source = if (rename) withChapterContentFileLock(previousFile) {
                ChapterSourceCache.read(previousFile)
            } else null
            if (rename) {
                edited.title = title
                edited.titleMD5 = null
            }
            if (source != null) {
                val destination = getChapterContentFile(book, edited)
                withChapterContentFileLock(destination) {
                    replaceChapterSource(destination, content, source, source.themeFingerprint)
                }
                appDb.bookChapterDao.update(edited)
                if (previousFile != destination) withChapterContentFileLock(previousFile) {
                    ChapterSourceCache.clear(previousFile)
                }
                onTextSaved(book, edited, content)
            } else {
                if (!saveText(book, edited, content, saveToSource, fromSource = false, theme = null, userEdit = true)) {
                    throw IOException("无法保存章节正文")
                }
                if (rename) appDb.bookChapterDao.update(edited)
            }
            chapter.title = edited.title
            chapter.titleMD5 = edited.titleMD5
            chapter.wordCount = edited.wordCount
            chapter.end = edited.end
        }
    }

    fun saveChapterSourceText(
        book: Book, chapter: BookChapter, content: String, origin: String, originName: String,
        themeFingerprint: String? = null,
    ) {
        synchronized(chapterEditLock(chapter)) {
            require(content.isNotBlank()) { "正文为空" }
            require(!book.isLocal && book.origin.isNotBlank() && origin.isNotBlank() && origin != book.origin) {
                "请通过本章恢复默认书源还原原稿"
            }
            refreshChapterTitle(chapter)
            val file = getChapterContentFile(book, chapter)
            withChapterContentFileLock(file) {
                check(appDb.bookChapterDao.getChapter(book.bookUrl, chapter.index)?.url == chapter.url) {
                    "目录已更新，请重新选择章节"
                }
                // A -> B -> C 始终只保留 A。旧版覆盖记录没有快照，也不能把 B 误记成 A。
                val cached = cachedChapterContentFile(book, chapter)
                val previous = ChapterSourceCache.read(cached)
                if (previous != null) {
                    check(previous.visibleSource(book.bookUrl, chapter.url, book.origin, false) != null) {
                        "章节缓存已变更，请刷新章节"
                    }
                    if (previous.hasManualChanges(cached.readText())) throw ChapterSourceEditedException()
                }
                val original = if (!cached.isFile || previous != null) {
                    previous?.defaultText
                } else {
                    val edited = userEditStamp(cached).isFile
                    val limit = ChapterSourceCache.MAX_DEFAULT_CHARS
                    val text = if (cached.length() > 3L * limit) null else {
                        cached.readText().takeIf { it.length <= limit && it.isNotBlank() }
                    }
                    if (edited && text == null) {
                        throw IOException("手改原稿为空或超过 $limit 字，无法备份，已保留原稿并取消换源")
                    }
                    text?.let {
                        DefaultChapterText(it, MD5Utils.md5Encode(it), themeCacheStamp(cached).takeIf(File::isFile)?.readText(), edited)
                    }
                }
                val metadata = ChapterSourceMetadata(
                    bookUrl = book.bookUrl,
                    chapterUrl = chapter.url,
                    defaultOrigin = book.origin,
                    defaultChapterTitle = previous?.defaultChapterTitle ?: chapter.title,
                    origin = origin,
                    originName = originName.ifBlank { origin },
                    contentDigest = MD5Utils.md5Encode(content),
                    defaultText = original,
                    themeFingerprint = themeFingerprint,
                )
                replaceChapterSource(file, content, metadata, themeFingerprint)
            }
            onTextSaved(book, chapter, content)
        }
    }

    fun chapterSource(book: Book, chapter: BookChapter): ChapterSourceOverride? {
        if (book.isLocal || book.origin.isBlank()) return null
        val file = cachedChapterContentFile(book, chapter)
        return withChapterContentFileLock(file) {
            ChapterSourceCache.read(file)?.visibleSource(book.bookUrl, chapter.url, book.origin, book.isLocal)
        }
    }

    internal fun chapterSourceSnapshot(book: Book, chapter: BookChapter): ChapterSourceSnapshot? {
        val file = cachedChapterContentFile(book, chapter)
        return withChapterContentFileLock(file) {
            val metadata = ChapterSourceCache.read(file) ?: return@withChapterContentFileLock null
            metadata.visibleSource(book.bookUrl, chapter.url, book.origin, book.isLocal)
                ?: return@withChapterContentFileLock null
            ChapterSourceSnapshot(metadata, file.readText())
        }
    }

    internal fun restoreChapterSourceText(
        book: Book, chapter: BookChapter, expected: ChapterSourceSnapshot, content: String, themeFingerprint: String?,
        edited: Boolean = false,
    ): Boolean = synchronized(chapterEditLock(chapter)) {
        refreshChapterTitle(chapter)
        val file = getChapterContentFile(book, chapter)
        val restored = withChapterContentFileLock(file) {
            if (chapterSourceSnapshot(book, chapter) != expected) return@withChapterContentFileLock false
            require(content.isNotBlank()) { "正文为空" }
            replaceChapterSource(file, content, null, themeFingerprint, edited)
            true
        }
        if (restored) onTextSaved(book, chapter, content)
        restored
    }

    // 正文最后提交；标记写入或正文替换失败时，保留原正文并撤回已变更的标记。
    private fun replaceChapterSource(
        file: File, content: String, source: ChapterSourceMetadata?, theme: String?, edited: Boolean = false,
    ) {
        val parent = Files.createDirectories(file.toPath().parent)
        val editStamp = userEditStamp(file)
        val themeStamp = themeCacheStamp(file)
        val markers = listOf(ChapterSourceCache.file(file), editStamp, themeStamp)
            .associateWith { if (it.exists()) it.readText() else null }
        val pending = Files.createTempFile(parent, ".chapter-source-", ".tmp")
        try {
            pending.toFile().writeText(content)
            try {
                if (source != null) ChapterSourceCache.write(file, source)
                else Files.deleteIfExists(ChapterSourceCache.file(file).toPath())
                if (source != null || edited) editStamp.createNewFile() else Files.deleteIfExists(editStamp.toPath())
                if (theme == null) Files.deleteIfExists(themeStamp.toPath())
                else FileUtils.writeTextAtomic(themeStamp.path, theme)
                Files.move(pending, file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
            } catch (error: IOException) {
                markers.forEach { (marker, previous) ->
                    if (previous == null) Files.deleteIfExists(marker.toPath())
                    else FileUtils.writeTextAtomic(marker.path, previous)
                }
                throw error
            }
        } finally {
            Files.deleteIfExists(pending)
        }
    }

    fun clearChapterSources(book: Book) = pruneChapterSources(book, emptyList())

    fun pruneChapterSources(book: Book, chapters: List<BookChapter>) {
        val directory = File(cachePath, book.getFolderNameNoCache())
        val valid by lazy { chapters.associateBy { it.index } }
        // 正文目录名就是文件名去掉 .nb；直接定位旁车，避免遍历每章的图片和字体。
        directory.listFiles()?.forEach { entry ->
            val file = when {
                entry.name.endsWith(".nb" + ChapterSourceCache.SUFFIX) ->
                    File(entry.path.removeSuffix(ChapterSourceCache.SUFFIX))
                entry.name.substringBefore('-').toIntOrNull() != null && entry.isDirectory ->
                    File(entry, "${entry.name}.nb")
                else -> return@forEach
            }
            if (!ChapterSourceCache.file(file).isFile) return@forEach
            try {
                withChapterContentFileLock(file) {
                    val metadata = ChapterSourceCache.read(file)
                    val chapter = file.name.substringBefore('-').toIntOrNull()?.let(valid::get)
                    if (metadata != null && chapter != null && chapter.url == metadata.chapterUrl &&
                        chapter.getFileName() == file.name && metadata.defaultOrigin == book.origin &&
                        metadata.bookUrl == book.bookUrl
                    ) return@withChapterContentFileLock
                    metadata?.defaultText?.takeIf { it.edited }?.let { original ->
                        val backup = Files.createTempDirectory(directory.toPath(), beforeSourcePrefix)
                        FileUtils.writeTextAtomic(backup.resolve(file.name).toString(), original.content)
                    }
                    if (file.isFile && (metadata == null || metadata.hasManualChanges(file.readText()))) {
                        // 与旧主题缓存一样，手改稿保留为可由孤立缓存恢复的原件。
                        val backup = Files.createTempDirectory(directory.toPath(), beforeSourcePrefix)
                        Files.move(file.toPath(), backup.resolve(file.name), ATOMIC_MOVE)
                    } else {
                        Files.deleteIfExists(file.toPath())
                    }
                    Files.deleteIfExists(userEditStamp(file).toPath())
                    Files.deleteIfExists(themeCacheStamp(file).toPath())
                    ChapterSourceCache.clear(file)
                }
            } catch (error: IOException) {
                AppLog.put("清理章节来源失败: ${file.name}", error)
            }
        }
    }

    private fun saveToLocalTxt(book: Book, bookChapter: BookChapter, content: String) {
        val start = bookChapter.start ?: return
        val end = bookChapter.end ?: return
        val uri = book.getLocalUri()
        val charset = book.fileCharset()
        val oldTitle = bookChapter.title

        val pfd = if (uri.isContentScheme()) {
            appCtx.contentResolver.openFileDescriptor(uri, "rw")
        } else {
            ParcelFileDescriptor.open(File(uri.path!!), ParcelFileDescriptor.MODE_READ_WRITE)
        }

        pfd?.use {
            val fd = it.fileDescriptor
            try {
                val totalLength = Os.fstat(fd).st_size

                // 尝试保留章节末尾的换行符
                val oldLength = end - start
                val readLen = if (oldLength > 32) 32 else oldLength.toInt()
                var gap = ""
                if (readLen > 0) {
                    val lastBytes = ByteArray(readLen)
                    Os.pread(fd, lastBytes, 0, readLen, end - readLen)
                    val lastString = String(lastBytes, charset)
                    gap = lastString.takeLastWhile { c -> c == '\n' || c == '\r' }
                }

                val newContent = oldTitle + "\n" + content + gap
                val newBytes = newContent.toByteArray(charset)
                val diff = newBytes.size - oldLength

                if (diff != 0L) {
                    val remaining = totalLength - end
                    if (remaining > 0) {
                        val buffer = ByteArray(1024 * 1024)
                        var pos = totalLength
                        while (pos > end) {
                            val readSize =
                                if (pos - end > buffer.size) buffer.size else (pos - end).toInt()
                            Os.pread(fd, buffer, 0, readSize, pos - readSize)
                            Os.pwrite(fd, buffer, 0, readSize, pos - readSize + diff)
                            pos -= readSize
                        }
                    }
                    if (diff < 0) {
                        Os.ftruncate(fd, totalLength + diff)
                    }
                }

                Os.pwrite(fd, newBytes, 0, newBytes.size, start)

                // 更新数据库中的偏移量
                if (diff != 0L) {
                    appDb.bookChapterDao.updateOffsets(book.bookUrl, bookChapter.index, diff)
                }
                bookChapter.end = start + newBytes.size
                appDb.bookChapterDao.update(bookChapter)
            } catch (e: Exception) {
                throw e
            }
        }
    }

    /**
     * 段评气泡在排版时现算，没有远程资源可下载；枚举图片时必须跳过，
     * 否则 `dp:` / `bubble://` 会被当成图片地址去下载并必然失败（#2593）。
     */
    private fun String.isBubbleImageSrc(): Boolean {
        return isParagraphBubbleImageSrc(this) || ParagraphBubbleRenderer.isBubbleSrc(this)
    }

    fun flowImages(bookChapter: BookChapter, content: String): Flow<String> {
        return flow {
            for (m in AppPattern.imgPattern.findAll(content)) {
                val src = m.groupValues[1].takeIf { it.isNotEmpty() } ?: continue
                // 先按原始 src 过滤：气泡地址连 URL 拼接都不该走，避免刷 "unknown protocol" 日志
                if (src.isBubbleImageSrc()) continue
                val mSrc = NetworkUtils.getAbsoluteURL(bookChapter.url, src)
                emit(mSrc)
            }
        }
    }

    fun countImagesInContent(bookChapter: BookChapter, content: String): Int {
        var count = 0
        for (m in AppPattern.imgPattern.findAll(content)) {
            val src = m.groupValues[1].takeIf { it.isNotEmpty() } ?: continue
            // 与 flowImages 同一口径：总数不含气泡，下载进度才能跑满
            if (src.isBubbleImageSrc()) continue
            count++
        }
        return count
    }

    /** 显式下载还需要当前章节的保留引用，不能仅凭在线文件命中跳过升级。 */
    fun hasExplicitImageContent(
        book: Book,
        chapter: BookChapter,
        themeFingerprint: String? = null,
    ): Boolean {
        val reference = "${chapter.index}.${MD5Utils.md5Encode16(chapter.url)}"
        return allChapterImagesCached(book, chapter, themeFingerprint) { src ->
            val image = getImage(book, chapter, src)
            imageMatchesTheme(image, src, themeFingerprint) &&
                imageFiles.hasDownloadChapter(image, reference) && imageFiles.isValid(image)
        }
    }

    /** @return 失败的图片数量（0 表示全部成功或无需下载） */
    suspend fun saveImages(
        bookSource: BookSource,
        book: Book,
        bookChapter: BookChapter,
        content: String,
        concurrency: Int = cacheGateway.currentSettings.threadCount,
        onProgress: (suspend (completed: Int, total: Int) -> Unit)? = null,
        explicitDownload: Boolean = false,
    ): Int = coroutineScope {
        val imageUrls = flowImages(bookChapter, content).toList()
        val total = imageUrls.size
        onProgress?.invoke(0, total)
        if (total == 0) return@coroutineScope 0
        val progressMutex = Mutex()
        var completed = 0
        var failures = 0
        imageUrls.asFlow().onEachParallel(concurrency) { mSrc ->
            val ok = saveImage(
                bookSource, book, mSrc, bookChapter,
                explicitDownloadChapter = if (explicitDownload) {
                    "${bookChapter.index}.${MD5Utils.md5Encode16(bookChapter.url)}"
                } else null,
            )
            progressMutex.withLock {
                if (!ok) failures++
                completed++
                onProgress?.invoke(completed, total)
            }
        }.collect()
        failures
    }

    /** @return true 表示已复用有效图片，或本次获取、校验并原子发布成功。 */
    suspend fun saveImage(
        bookSource: BookSource?,
        book: Book,
        src: String,
        chapter: BookChapter? = null,
        onlineOnly: Boolean = false,
        loadOnlyWifi: Boolean = false,
        onDownload: () -> Unit = {},
        explicitDownloadChapter: String? = null,
    ): Boolean = saveImageFile(
        bookSource = bookSource,
        book = book,
        src = src,
        image = if (chapter != null) getImage(book, chapter, src) else getImage(book, src),
        chapterTitle = chapter?.title,
        onlineOnly = onlineOnly,
        loadOnlyWifi = loadOnlyWifi,
        onDownload = onDownload,
        explicitDownloadChapter = explicitDownloadChapter,
    )

    private suspend fun saveImageFile(
        bookSource: BookSource?,
        book: Book,
        src: String,
        image: File,
        chapterTitle: String?,
        onlineOnly: Boolean,
        loadOnlyWifi: Boolean,
        onDownload: () -> Unit,
        explicitDownloadChapter: String? = null,
        forceRefresh: Boolean = false,
        theme: ChapterCacheTheme? = ChapterCacheTheme.forImage(bookSource, src),
    ): Boolean = withContext(if (theme == null) IO else IO + theme) {
        try {
            // 按实际书籍文件串行获取；等待者重新检查有效性，成功时不重复联网。
            imageFiles.withFileLock(image) {
                explicitDownloadChapter?.let { imageFiles.retainDownload(image, it) }
                val needsRevalidation = theme != null && imageFiles.themeFingerprint(image) != theme.fingerprint
                if (!forceRefresh && !needsRevalidation && imageFiles.isValid(image)) {
                    if (!onlineOnly) imageFiles.setOnline(image, false)
                    imageFiles.touch(image)
                    return@withFileLock true
                }
                onDownload()
                val context = currentCoroutineContext()
                // 本地 Markdown 的图片地址来自书籍内容，是外部数据而不是书源规则：
                // 只按普通资源下载，不能构造 AnalyzeUrl（其 initUrl 会执行地址里的 <js>/@js:/{{}}）。
                val plainSource = if (book.isMarkdown) MarkdownImageSource.parse(src) else null
                val analyzeUrl = if (plainSource == null) {
                    AnalyzeUrl(src, source = bookSource, coroutineContext = context)
                } else null
                if ((forceRefresh || needsRevalidation) && analyzeUrl?.urlNoQuery?.startsWith("http", ignoreCase = true) == true) {
                    // A fixed URL may still be fresh in OkHttp after the chapter image is invalidated.
                    analyzeUrl.headerMap.merge("Cache-Control", "no-cache") { existing, refresh -> "$existing, $refresh" }
                }
                val isDataUri = plainSource is MarkdownImageSource.DataUri ||
                        (analyzeUrl?.urlNoQuery?.startsWith("data:", true) == true)
                if (onlineOnly && loadOnlyWifi && !appCtx.isWifiConnect && !isDataUri
                ) throw IOException("WiFi not available, loadOnlyWifi enabled")
                // 同文件获取互斥，跨图片并发只遵循书源自身的限流配置。
                if (!onlineOnly) imageFiles.setOnline(image, false)
                else if (!image.exists()) imageFiles.setOnline(image, true)
                val openImageStream: suspend () -> InputStream = when (plainSource) {
                    is MarkdownImageSource.DataUri -> {
                        { ByteArrayInputStream(plainSource.bytes) }
                    }

                    is MarkdownImageSource.Http -> {
                        { plainHttpImageInputStream(plainSource.url, src, onlineOnly) }
                    }

                    MarkdownImageSource.Unsupported ->
                        throw IOException("图片地址不受支持: ${src.take(120)}")

                    null -> {
                        val url = analyzeUrl!!
                        { imageInputStream(url, src, onlineOnly) }
                    }
                }
                if (ImageUtils.skipDecode(bookSource, isCover = false)) {
                    openImageStream().use { input ->
                        imageFiles.write(image, input, theme?.fingerprint) { context.ensureActive() }
                    }
                    true
                } else {
                    val bytes = openImageStream().use(InputStream::readBytes)
                    val decoded = runScriptWithContext {
                        ImageUtils.decode(src, bytes, isCover = false, bookSource, book)
                    }
                    if (decoded == null) {
                        AppLog.put("${book.name} ${chapterTitle} 图片 $src 下载失败 解码为空")
                        false
                    } else {
                        decoded.inputStream().use { input ->
                            imageFiles.write(image, input, theme?.fingerprint) { context.ensureActive() }
                        }
                        true
                    }
                }
            }
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            val msg = "${book.name} ${chapterTitle} 图片 $src 下载失败\n${e.localizedMessage}"
            AppLog.put(msg, e)
            false
        }
    }

    /** 在同一文件锁内核对配色并读取，防止并发替换让位图使用错误的缓存键。 */
    internal suspend fun <T> readThemedImage(
        book: Book, src: String, source: BookSource?, theme: ChapterCacheTheme, read: (File) -> T,
    ): T? {
        val file = getImage(book, src)
        fun readIfCurrent(): T? {
            if (!file.isFile || imageFiles.themeFingerprint(file) != theme.fingerprint) return null
            return read(file)
        }
        imageFiles.withFileLock(file) { readIfCurrent() }?.let { return it }
        val saved = saveImageFile(
            source, book, src, file, chapterTitle = null, onlineOnly = false,
            loadOnlyWifi = false, onDownload = {}, theme = theme,
        )
        if (!saved) return null
        return imageFiles.withFileLock(file) { readIfCurrent() }
    }

    /** 强制重取同 URL 的原图，原子更新各章节副本并保留各自的用途索引。 */
    suspend fun refreshImageCopies(bookSource: BookSource?, book: Book, src: String): Set<File> = withContext(IO) {
        val target = getImage(book, src)
        pinImageFile(target).use {
            if (!saveImageFile(
                    bookSource, book, src, target, chapterTitle = null,
                    onlineOnly = false, loadOnlyWifi = false, onDownload = {}, forceRefresh = true,
                )
            ) return@withContext emptySet()
            val legacy = getImageFile(bookImageDir(book), src)
            val copies = legacy.parentFile?.parentFile?.listFiles().orEmpty()
                .filter { it.isDirectory && it.name != cacheImageFolderName }
                .map { File(File(it, cacheImageFolderName), target.name) }
                .plus(legacy)
                .filter { it.isFile && it != target }
            val refreshed = linkedSetOf(target)
            val context = currentCoroutineContext()
            for (copy in copies) {
                try {
                    // 发布使用原子替换。一起取得指纹和打开的文件，复制期间可释放源锁。
                    val (stream, fingerprint) = imageFiles.withFileLock(target) {
                        target.inputStream() to imageFiles.themeFingerprint(target)
                    }
                    stream.use { input ->
                        imageFiles.withFileLock(copy) {
                            imageFiles.write(copy, input, fingerprint) { context.ensureActive() }
                            imageFiles.touch(copy)
                        }
                    }
                    refreshed.add(copy)
                } catch (error: Exception) {
                    currentCoroutineContext().ensureActive()
                    AppLog.put("刷新图片副本失败 ${copy.name}", error)
                }
            }
            refreshed
        }
    }

    private suspend fun imageInputStream(analyzeUrl: AnalyzeUrl, src: String, reportProgress: Boolean): InputStream {
        if (!reportProgress || analyzeUrl.urlNoQuery.startsWith("data:", true)) {
            return analyzeUrl.getInputStreamAwait()
        }
        val response = analyzeUrl.getResponseAwait()
        if (!response.isSuccessful) {
            response.close()
            throw IOException("HTTP ${response.code}")
        }
        return ProgressResponseBody(src, ProgressManager.LISTENER, response.body).byteStream()
    }

    /**
     * 书籍自带图片地址的下载：只发一次普通 GET，UA/连接参数沿用 [okHttpClient]。
     * 地址已在 [MarkdownImageSource.parse] 处校验成普通 http(s) URL，这里不解析任何规则语法。
     * 响应体按 [MarkdownImageSource.MAX_IMAGE_BYTES] 截断，避免外部文档驱动的超大下载。
     */
    private suspend fun plainHttpImageInputStream(
        url: String, src: String, reportProgress: Boolean
    ): InputStream {
        val response = okHttpClient.newCall(Request.Builder().url(url).build()).await()
        if (!response.isSuccessful) {
            response.close()
            throw IOException("HTTP ${response.code}")
        }
        val body = response.body
        if (body.contentLength() > MarkdownImageSource.MAX_IMAGE_BYTES) {
            response.close()
            throw IOException("Markdown image exceeds ${MarkdownImageSource.MAX_IMAGE_BYTES} bytes")
        }
        val stream = if (reportProgress) {
            ProgressResponseBody(src, ProgressManager.LISTENER, body).byteStream()
        } else {
            body.byteStream()
        }
        //chunked 响应没有 contentLength，读取时按字节数兜底
        return BoundedInputStream(stream, MarkdownImageSource.MAX_IMAGE_BYTES.toLong())
    }

    private class BoundedInputStream(
        input: InputStream,
        private val limit: Long,
    ) : FilterInputStream(input) {
        private var read = 0L

        override fun read(): Int {
            val value = super.read()
            if (value >= 0 && ++read > limit) {
                throw IOException("Markdown image exceeds $limit bytes")
            }
            return value
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val count = super.read(b, off, len)
            if (count > 0) {
                read += count
                if (read > limit) {
                    throw IOException("Markdown image exceeds $limit bytes")
                }
            }
            return count
        }
    }

    /** Android 图片适配器使用：先持有租约，再获取文件，避免发布与淘汰之间存在空窗。 */
    suspend fun acquireReadingImage(
        bookSource: BookSource?, book: Book, src: String, loadOnlyWifi: Boolean = false,
        onDownload: () -> Unit = {},
        chapterSubject: String? = null,
    ): Pair<File, Closeable> {
        val file = if (chapterSubject == null) {
            getImage(book, src)
        } else {
            chapterImageFile(book, chapterImageDir(book, chapterSubject), src)
        }
        val lease = pinImageFile(file)
        try {
            if (!saveImageFile(
                    bookSource = bookSource, book = book, src = src, image = file,
                    chapterTitle = null, onlineOnly = true, loadOnlyWifi = loadOnlyWifi,
                    onDownload = onDownload,
                )
            ) {
                throw IOException("图片获取失败")
            }
            imageCleanupRequests.trySend(Unit)
            return file to lease
        } catch (error: Throwable) {
            lease.close()
            throw error
        }
    }

    /** A validated cached original and its lease; this path never downloads or promotes the cache. */
    fun openCachedImage(book: Book, chapter: BookChapter, src: String): java.io.InputStream {
        return openLeasedCachedImage(getImage(book, chapter, src))
    }

    internal fun isRecoveryBubble(src: String): Boolean = src.isBubbleImageSrc()

    internal fun openRecoveryImage(book: Book, subject: String, src: String): java.io.InputStream {
        require(subject.isNotEmpty() && subject !in listOf(".", "..") &&
            subject.none { it == '/' || it == '\\' || it.isISOControl() })
        val dir = chapterImageDir(book, subject)
        val file = chapterImageFile(book, dir, src)
        val bookFolder = File(cachePath, book.getFolderName()).toPath().normalize()
        val path = file.toPath().normalize()
        if (!path.startsWith(bookFolder)) throw IOException("Invalid cached illustration path")
        var parent = path
        while (parent.startsWith(bookFolder)) {
            if (java.nio.file.Files.isSymbolicLink(parent)) throw IOException("Linked cache illustration")
            parent = parent.parent ?: break
        }
        return openLeasedCachedImage(file)
    }

    private fun openLeasedCachedImage(file: File): java.io.InputStream {
        val lease = pinImageFile(file)
        try {
            if (!imageFiles.isValid(file)) throw IOException("Cached comic image is missing or invalid")
            return object : java.io.FilterInputStream(file.inputStream()) {
                override fun close() {
                    try {
                        super.close()
                    } finally {
                        lease.close()
                    }
                }
            }
        } catch (error: Throwable) {
            lease.close()
            throw error
        }
    }

    fun pinImageFile(file: File): Closeable {
        val lease = imageFiles.pin(file)
        val closed = AtomicBoolean()
        return Closeable {
            if (closed.compareAndSet(false, true)) {
                lease.close()
                imageCleanupRequests.trySend(Unit)
            }
        }
    }

    /**
     * 一次 saveImages 批次是否可视为章节图片缓存完成。
     */
    fun isChapterImageCacheComplete(failures: Int, filesCached: Boolean): Boolean {
        return io.legado.app.help.book.isChapterImageCacheComplete(failures, filesCached)
    }

    fun isChapterImageCacheComplete(
        book: Book,
        bookChapter: BookChapter,
        failures: Int,
    ): Boolean {
        return io.legado.app.help.book.isChapterImageCacheComplete(
            failures,
            failures == 0 && hasImageContent(book, bookChapter),
        )
    }

    /** 章节缓存目录：book_cache/<书>/<章节名主体>。 */
    private fun getChapterContentDir(book: Book, bookChapter: BookChapter): File =
        downloadDir.getFile(
            cacheFolderName,
            book.getFolderName(),
            bookChapter.getFileName().substringBeforeLast('.')
        )

    /** 章节正文文件：book_cache/<书>/<章节名主体>/<章节文件名>。 */
    fun getChapterContentFile(
        book: Book,
        bookChapter: BookChapter,
        suffix: String = "nb",
    ): File = File(getChapterContentDir(book, bookChapter), bookChapter.getFileName(suffix))

    // Use the current chapter path as the lock key, including when touching its legacy copy.
    internal fun <T> withChapterContentFileLock(file: File, action: () -> T): T {
        val slot = Math.floorMod(file.absoluteFile.hashCode(), chapterContentFileLocks.size)
        return synchronized(chapterContentFileLocks[slot], action)
    }

    private fun legacyChapterContentFile(book: Book, chapter: BookChapter, suffix: String = "nb") =
        File(downloadDir.getFile(cacheFolderName, book.getFolderName()), chapter.getFileName(suffix))

    private fun rubyCacheStamp(file: File) = File(file.path + ".ruby-v1")

    private fun themeCacheStamp(file: File) = File(file.path + ".theme-fp")

    private fun userEditStamp(file: File) = File(file.path + ".user-edit-v1")

    // A 的主题参数可能为空，B 仍可能按配色生成正文。手改稿永远不能因配色变化而丢失。
    private fun matchesChapterSource(
        file: File, book: Book, chapter: BookChapter, theme: String? = null,
    ): Boolean {
        val source = ChapterSourceCache.read(file) ?: return true
        if (source.visibleSource(book.bookUrl, chapter.url, book.origin, book.isLocal) == null) return false
        val fingerprint = source.themeFingerprint ?: return true
        if (fingerprint == (theme ?: ChapterCacheTheme.capture().fingerprint)) return true
        if (source.hasManualChanges(file.readText())) return true
        val original = source.defaultText
        if (original != null && original.edited && original.isValid()) {
            replaceChapterSource(file, original.content, null, null, edited = true)
            return true
        }
        return false
    }

    /** 调用者持有章节锁。在恢复正文或提交章名失败时一并撤销本次新建的标记。 */
    internal fun <T> withRestoredContentStamp(file: File, keepSource: Boolean = false, restore: () -> T): T {
        val stamp = userEditStamp(file)
        val created = stamp.createNewFile()
        if (!Files.isRegularFile(stamp.toPath(), NOFOLLOW_LINKS)) {
            throw IOException("无效的章节编辑标记: $stamp")
        }
        try {
            return restore().also { if (!keepSource) ChapterSourceCache.clear(file) }
        } catch (error: Throwable) {
            if (created) stamp.delete()
            throw error
        }
    }

    private fun preserveBeforeThemeCache(previous: File, bookDir: File) {
        val dir = File(bookDir, beforeThemeCacheFolder)
        if (!dir.mkdir() && !Files.isDirectory(dir.toPath(), NOFOLLOW_LINKS)) {
            throw IOException("无法创建旧正文备份目录: $dir")
        }
        val backup = File(dir, previous.name).toPath()
        if (Files.isRegularFile(backup, NOFOLLOW_LINKS)) return
        val pending = Files.createTempFile(dir.toPath(), ".backup-", ".tmp")
        try {
            Files.newOutputStream(pending).use { output -> previous.inputStream().use { it.copyTo(output) } }
            Files.move(pending, backup, ATOMIC_MOVE)
        } finally {
            Files.deleteIfExists(pending)
        }
    }

    private fun writeEditedCache(file: File, content: String) {
        val parent = Files.createDirectories(file.toPath().parent)
        val pending = Files.createTempFile(parent, ".edit-", ".tmp")
        try {
            pending.toFile().writeText(content)
            withRestoredContentStamp(file, keepSource = true) {
                Files.move(pending, file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
            }
        } finally {
            Files.deleteIfExists(pending)
        }
    }

    private fun <T> withThemedChapterCache(
        book: Book,
        chapter: BookChapter,
        themeFingerprint: String,
        action: (File) -> T,
    ): T? {
        val file = getChapterContentFile(book, chapter)
        return withChapterContentFileLock(file) {
            if (!file.isFile) {
                val legacy = legacyChapterContentFile(book, chapter)
                return@withChapterContentFileLock if (legacy.isFile && userEditStamp(legacy).isFile &&
                    matchesChapterSource(legacy, book, chapter, themeFingerprint)
                ) action(legacy) else null
            }
            if (!matchesChapterSource(file, book, chapter, themeFingerprint)) return@withChapterContentFileLock null
            if (userEditStamp(file).isFile) return@withChapterContentFileLock action(file)
            val stamp = themeCacheStamp(file)
            val matches = stamp.isFile && try {
                stamp.readText() == themeFingerprint
            } catch (_: IOException) {
                false
            }
            if (matches && file.length() > 0L) action(file) else null
        }
    }

    private fun writeCheckedRubyCache(file: File, content: String) {
        FileUtils.writeTextAtomic(file.path, content)
        rubyCacheStamp(file).createNewFile()
    }

    /** 新缓存优先；历史缓存保留原位，避免升级时搬动仍在读取的文件。 */
    private fun cachedChapterContentFile(book: Book, chapter: BookChapter, suffix: String = "nb"): File =
        getChapterContentFile(book, chapter, suffix).let { current ->
            if (current.isFile) current else legacyChapterContentFile(book, chapter, suffix)
        }

    /** 文本渲染/图片查看/Web 等旧调用方只有 URL，也必须能复用章节下载的原图。 */
    fun getImage(book: Book, src: String): File {
        val legacy = getImageFile(bookImageDir(book), src)
        if (legacy.isFile) return legacy
        val cached = locatedChapterImages[legacy.absolutePath]
        if (cached?.isFile == true) return cached
        val bookDir = legacy.parentFile?.parentFile
        val located = bookDir?.listFiles()?.asSequence()
            ?.filter { it.isDirectory && it.name != cacheImageFolderName }
            ?.map { File(File(it, cacheImageFolderName), legacy.name) }
            ?.firstOrNull { it.isFile }
        if (located != null) {
            locatedChapterImages.put(legacy.absolutePath, located)
            return located
        }
        // 刷新仅删除原图时沿用原目的地，调用方持有的路径与重下载后的路径保持一致。
        if (cached?.parentFile?.isDirectory == true) return cached
        locatedChapterImages.remove(legacy.absolutePath)
        return legacy
    }

    fun getImage(book: Book, bookChapter: BookChapter, src: String): File =
        chapterImageFile(book, chapterImageDir(book, bookChapter), src)

    private fun chapterImageFile(book: Book, dir: File, src: String): File {
        val current = getImageFile(dir, src)
        val legacy = getImageFile(bookImageDir(book), src)
        // 历史原图及其 .online/.downloads 索引一起保留，不能搬走共享章或活动租约的文件。
        return if (!current.isFile && legacy.isFile) legacy else current
    }

    private fun getImageFile(dir: File, src: String): File =
        File(dir, "${MD5Utils.md5Encode16(src)}.${getImageSuffix(src)}")

    private fun bookImageDir(book: Book): File =
        downloadDir.getFile(cacheFolderName, book.getFolderName(), cacheImageFolderName)

    private fun chapterImageDir(book: Book, bookChapter: BookChapter): File =
        File(getChapterContentDir(book, bookChapter), cacheImageFolderName)

    private fun chapterImageDir(book: Book, chapterSubject: String): File =
        File(
            downloadDir.getFile(cacheFolderName, book.getFolderName(), chapterSubject),
            cacheImageFolderName,
        )

    @Synchronized
    fun writeImage(book: Book, src: String, bytes: ByteArray) {
        bytes.inputStream().use { imageFiles.write(getImage(book, src), it) }
    }

    @Synchronized
    fun writeImage(book: Book, bookChapter: BookChapter, src: String, bytes: ByteArray) {
        bytes.inputStream().use { imageFiles.write(getImage(book, bookChapter, src), it) }
    }

    private fun imageMatchesTheme(file: File, src: String, fingerprint: String?): Boolean =
        fingerprint == null || !ChapterCacheTheme.isHttpImage(src) || imageFiles.themeFingerprint(file) == fingerprint

    @Synchronized
    fun isImageExist(book: Book, src: String): Boolean = getImage(book, src).exists()

    @Synchronized
    fun isImageExist(book: Book, bookChapter: BookChapter, src: String): Boolean =
        getImage(book, bookChapter, src).exists()

    fun getImageSuffix(src: String): String {
        return UrlUtil.getSuffix(src, "jpg")
    }

    @Throws(IOException::class, FileNotFoundException::class)
    fun getEpubFile(book: Book): ZipFile {
        val uri = book.getLocalUri()
        if (uri.isContentScheme()) {
            FileUtils.createFolderIfNotExist(downloadDir, cacheEpubFolderName)
            val path = FileUtils.getPath(downloadDir, cacheEpubFolderName, book.originName)
            val file = File(path)
            val doc = DocumentFile.fromSingleUri(appCtx, uri)
                ?: throw IOException("文件不存在")
            if (!file.exists() || doc.lastModified() > book.latestChapterTime) {
                LocalBook.getBookInputStream(book).use { inputStream ->
                    FileOutputStream(file).use { outputStream ->
                        inputStream.copyTo(outputStream)
                    }
                }
            }
            return ZipFile(file)
        }
        return ZipFile(uri.path)
    }

    /**
     * 获取本地书籍文件的ParcelFileDescriptor
     *
     * @param book
     * @return
     */
    @Throws(IOException::class, FileNotFoundException::class)
    fun getBookPFD(book: Book): ParcelFileDescriptor? {
        val uri = book.getLocalUri()
        return if (uri.isContentScheme()) {
            appCtx.contentResolver.openFileDescriptor(uri, "r")
        } else {
            ParcelFileDescriptor.open(File(uri.path!!), ParcelFileDescriptor.MODE_READ_ONLY)
        }
    }

    fun getChapterFiles(book: Book): HashSet<String> {
        val fileNames = hashSetOf<String>()
        if (book.isLocalTxt) {
            return fileNames
        }
        val bookDir = FileUtils.createFolderIfNotExist(
            downloadDir,
            subDirs = arrayOf(cacheFolderName, book.getFolderName())
        )
        bookDir.list()?.forEach { name ->
            if (name == beforeThemeCacheFolder || name.startsWith(beforeSourcePrefix)) return@forEach
            val entry = File(bookDir, name)
            if (entry.isDirectory) {
                // 正文按章分子目录存放：子目录名是章节主体，文件在目录里。
                entry.list()?.let { fileNames.addAll(it) }
            } else {
                fileNames.add(name)
            }
        }
        return fileNames
    }

    fun isChapterCacheComplete(book: Book, bookChapter: BookChapter, themeFingerprint: String? = null): Boolean {
        return if (book.isLocal) {
            hasContent(book, bookChapter)
        } else {
            hasImageFilesCached(book, bookChapter, themeFingerprint)
        }
    }

    fun hasContent(book: Book, bookChapter: BookChapter, themeFingerprint: String? = null): Boolean {
        return if (book.isLocalTxt ||
            (bookChapter.isVolume && bookChapter.url.startsWith(bookChapter.title))
        ) {
            true
        } else if (themeFingerprint != null) {
            withThemedChapterCache(book, bookChapter, themeFingerprint) { true } == true
        } else {
            val file = cachedChapterContentFile(book, bookChapter)
            file.isFile && withChapterContentFileLock(file) { matchesChapterSource(file, book, bookChapter) }
        }
    }

    /**
     * UI/队列用：仅检查图片文件是否都存在，不做 bitmap 解码校验。
     */
    fun hasImageFilesCached(book: Book, bookChapter: BookChapter, themeFingerprint: String? = null): Boolean {
        return allChapterImagesCached(book, bookChapter, themeFingerprint) { src ->
            val image = getImage(book, bookChapter, src)
            image.isFile && imageMatchesTheme(image, src, themeFingerprint)
        }
    }

    /** 实际下载决策还校验图片能否解码。 */
    fun hasImageContent(
        book: Book,
        bookChapter: BookChapter,
        themeFingerprint: String? = null,
    ): Boolean = allChapterImagesCached(book, bookChapter, themeFingerprint) { src ->
        val image = getImage(book, bookChapter, src)
        imageMatchesTheme(image, src, themeFingerprint) && imageFiles.isValid(image)
    }

    private fun allChapterImagesCached(
        book: Book,
        chapter: BookChapter,
        themeFingerprint: String?,
        isCached: (String) -> Boolean,
    ): Boolean {
        fun matches(src: String) = src.isBubbleImageSrc() || isCached(NetworkUtils.getAbsoluteURL(chapter.url, src))
        fun checkFile(file: File): Boolean {
            forEachImageSrc(file) { if (!matches(it)) return false }
            return true
        }

        if (themeFingerprint != null) {
            if (chapter.isVolume && chapter.url.startsWith(chapter.title)) return true
            return withThemedChapterCache(book, chapter, themeFingerprint, ::checkFile) == true
        }
        val file = cachedChapterContentFile(book, chapter)
        if (file.isFile) return withChapterContentFileLock(file) {
            matchesChapterSource(file, book, chapter) && checkFile(file)
        }
        if (!book.isLocalTxt && !(chapter.isVolume && chapter.url.startsWith(chapter.title))) return false
        val content = getContent(book, chapter) ?: return true
        return AppPattern.imgPattern.findAll(content).all { match ->
            val src = match.groupValues[1]
            src.isEmpty() || matches(src)
        }
    }

    private inline fun forEachImageSrc(file: File, action: (String) -> Unit) {
        val chars = CharArray(8192)
        val buffer = StringBuilder()
        file.bufferedReader().use { reader ->
            while (true) {
                val readSize = reader.read(chars)
                if (readSize < 0) break
                buffer.append(chars, 0, readSize)
                consumeImageSrcMatches(buffer, action)
                trimImageScanBuffer(buffer)
            }
            consumeImageSrcMatches(buffer, action)
        }
    }

    private inline fun consumeImageSrcMatches(
        buffer: StringBuilder,
        action: (String) -> Unit
    ) {
        var lastEnd = 0
        for (m in AppPattern.imgPattern.findAll(buffer)) {
            val src = m.groupValues[1].takeIf { it.isNotEmpty() } ?: continue
            action(src)
            lastEnd = m.range.last + 1
        }
        if (lastEnd > 0) {
            buffer.delete(0, lastEnd)
        }
    }

    private fun trimImageScanBuffer(buffer: StringBuilder) {
        val maxBufferSize = 16 * 1024
        if (buffer.length <= maxBufferSize) return
        val partialImgStart = buffer.lastIndexOf("<img")
        val keepFrom = when {
            partialImgStart >= 0 -> partialImgStart
            else -> max(buffer.length - 1024, 0)
        }
        buffer.delete(0, keepFrom)
    }

    private fun checkImage(file: File): Boolean {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        file.inputStream().use { BitmapFactory.decodeStream(it, null, options) }
        if (options.outWidth > 0 && options.outHeight > 0) return true
        // SvgUtils 的路径重载不负责关闭输入流；这里明确拥有并关闭。
        return file.inputStream().use { input ->
            SvgUtils.getSize(input)?.let { it.width > 0 && it.height > 0 } == true
        }
    }

    /**
     * 读取章节内容
     */
    fun getContent(book: Book, bookChapter: BookChapter, themeFingerprint: String? = null): String? {
        if (themeFingerprint != null) {
            return withThemedChapterCache(book, bookChapter, themeFingerprint) { it.readText() }
        }
        return getContent(book, bookChapter) { cached -> LocalBook.upgradeCachedRubyText(book, bookChapter, cached) }
    }

    internal fun resolveCurrentThemeContent(
        book: Book,
        chapter: BookChapter,
        incomingContent: String,
        themeFingerprint: String?,
    ): String? = if (themeFingerprint == null) {
        incomingContent
    } else {
        getContent(book, chapter, themeFingerprint)
    }

    internal fun getContent(
        book: Book,
        bookChapter: BookChapter,
        upgradeRubyCache: (String) -> String?,
    ): String? {
        if (book.isLocalManga) return null
        val localRubyBook = book.isEpub || book.isMobi
        val file = cachedChapterContentFile(book, bookChapter)
        if (file.exists()) {
            if (userEditStamp(file).isFile || ChapterSourceCache.file(file).isFile) {
                return withChapterContentFileLock(file) {
                    if (matchesChapterSource(file, book, bookChapter)) file.readText() else null
                }
            }
            if (localRubyBook && rubyCacheStamp(file).isFile) return file.readText()
            val string = file.readText()
            if (string.isNotEmpty()) {
                if (!localRubyBook) return string
                val upgraded = upgradeRubyCache(string) ?: return string
                return persistRubyCacheUpgrade(book, bookChapter, file, string, upgraded)
            }
            // A stale empty cache (e.g. a title-only chapter cached before blank
            // pages were supported) must not read as a load failure: drop it and
            // reload. Local books reparse to a blank page; online books fall
            // through to null so the caller still triggers a download. EPUB/MOBI
            // may also be upgrading to a valid empty, stamped cache in another reader.
            if (!localRubyBook) {
                withChapterContentFileLock(getChapterContentFile(book, bookChapter)) {
                    if (file.isFile && file.length() == 0L) file.delete()
                }
            }
        }
        if (book.isLocal) {
            val string = LocalBook.getContent(book, bookChapter)
            if (string != null && localRubyBook) {
                saveText(book, bookChapter, string, notifyContentChange = false)
            }
            return string
        }
        return null
    }

    private fun persistRubyCacheUpgrade(
        book: Book,
        chapter: BookChapter,
        file: File,
        cached: String,
        upgraded: String,
    ): String = synchronized(localRubyCacheLock) {
        // The reader may have saved an edit while the original chapter was being extracted.
        val latestFile = cachedChapterContentFile(book, chapter)
        val latest = latestFile.takeIf { it.isFile }?.readText()
        if (latestFile != file || latest != cached || rubyCacheStamp(file).isFile) {
            return@synchronized latest ?: cached
        }
        try {
            if (upgraded == cached) rubyCacheStamp(file).createNewFile()
            else writeCheckedRubyCache(file, upgraded)
        } catch (error: IOException) {
            AppLog.put("本地注音缓存写入失败: chapter=${chapter.index}", error)
        }
        upgraded
    }

    /**
     * 只统计已经落盘的章节缓存，不读取本地书源，也不会触发网络请求。
     */
    fun getCachedContentLength(book: Book, bookChapter: BookChapter): Int? {
        return getCachedContentInfo(book, bookChapter)?.contentLength
    }

    /**
     * 流式读取已落盘正文，只保留用于页数缓存校验的短前缀，不加载本地书源或网络正文。
     */
    fun getCachedContentInfo(book: Book, bookChapter: BookChapter): CachedContentInfo? {
        val file = cachedChapterContentFile(book, bookChapter)
        if (!file.isFile || (book.isEpub || book.isMobi) && !rubyCacheStamp(file).isFile) return null

        return try {
            var length = 0L
            val prefix = StringBuilder(CACHED_CONTENT_PREFIX_LENGTH)
            file.bufferedReader().use { reader ->
                val buffer = CharArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    val readCount = reader.read(buffer)
                    if (readCount < 0) break
                    length += readCount
                    if (prefix.length < CACHED_CONTENT_PREFIX_LENGTH) {
                        prefix.append(
                            buffer,
                            0,
                            min(readCount, CACHED_CONTENT_PREFIX_LENGTH - prefix.length),
                        )
                    }
                    if (length > Int.MAX_VALUE) {
                        return CachedContentInfo(Int.MAX_VALUE, prefix.toString())
                    }
                }
            }
            length.toInt().takeIf { it > 0 }?.let {
                CachedContentInfo(it, prefix.toString())
            }
        } catch (_: IOException) {
            null
        }
    }

    data class CachedContentInfo(
        val contentLength: Int,
        val prefix: String,
    )

    /**
     * 删除章节内容
     */
    fun delContent(book: Book, bookChapter: BookChapter) {
        val file = getChapterContentFile(book, bookChapter)
        val legacyFile = legacyChapterContentFile(book, bookChapter)
        withChapterContentFileLock(file) {
            synchronized(localRubyCacheLock) {
                rubyCacheStamp(file).delete()
                rubyCacheStamp(legacyFile).delete()
                themeCacheStamp(file).delete()
                themeCacheStamp(legacyFile).delete()
                userEditStamp(file).delete()
                userEditStamp(legacyFile).delete()
                ChapterSourceCache.clear(file)
                ChapterSourceCache.clear(legacyFile)
                file.delete()
                legacyFile.delete()
                // 章节目录里可能还有图片，非空时 delete 会失败，不会误删。
                file.parentFile?.delete()
            }
        }
        ContentProcessor.invalidateSemanticContent(book.bookUrl, bookChapter.index)
    }

    /**
     * 设置是否禁用正文的去除重复标题,针对单个章节
     */
    fun setRemoveSameTitle(book: Book, bookChapter: BookChapter, removeSameTitle: Boolean) {
        val fileName = bookChapter.getFileName("nr")
        val contentProcessor = ContentProcessor.get(book)
        if (removeSameTitle) {
            contentProcessor.removeSameTitleCache.remove(fileName)
            getChapterContentFile(book, bookChapter, "nr").delete()
            legacyChapterContentFile(book, bookChapter, "nr").delete()
        } else {
            FileUtils.createFileIfNotExist(getChapterContentFile(book, bookChapter, "nr").absolutePath)
            contentProcessor.removeSameTitleCache.add(fileName)
        }
        ContentProcessor.invalidateSemanticContent(book.bookUrl, bookChapter.index)
    }

    /**
     * 获取是否去除重复标题
     */
    fun removeSameTitle(book: Book, bookChapter: BookChapter): Boolean {
        return !cachedChapterContentFile(book, bookChapter, "nr").isFile
    }

    /**
     * 格式化书名
     */
    fun formatBookName(name: String): String {
        return name
            .replace(AppPattern.nameRegex, "")
            .trim { it <= ' ' }
    }

    /**
     * 格式化作者
     */
    fun formatBookAuthor(author: String): String {
        return author
            .replace(AppPattern.authorRegex, "")
            .trim { it <= ' ' }
    }

    private val jaccardSimilarity by lazy {
        JaccardSimilarity()
    }

    /**
     * 根据目录名获取当前章节。
     *
     * [ChapterMatchMode.TITLE] 会先按当前章节标题在整本目录中模糊匹配（支持数字/汉字章节号），
     * 匹配不到可信章节时回退到原有目录进度规则。
     */
    fun getDurChapter(
        oldDurChapterIndex: Int,
        oldDurChapterName: String?,
        newChapterList: List<BookChapter>,
        oldChapterListSize: Int = 0,
        matchMode: ChapterMatchMode = ChapterMatchMode.PROGRESS,
    ): Int {
        return getDurChapterMatch(
            oldDurChapterIndex,
            oldDurChapterName,
            newChapterList,
            oldChapterListSize,
            matchMode,
        ).index
    }

    fun getDurChapterMatch(
        oldDurChapterIndex: Int,
        oldDurChapterName: String?,
        newChapterList: List<BookChapter>,
        oldChapterListSize: Int = 0,
        matchMode: ChapterMatchMode = ChapterMatchMode.PROGRESS,
    ): ChapterMatchResult {
        if (newChapterList.isEmpty()) {
            return ChapterMatchResult(
                index = oldDurChapterIndex.coerceAtLeast(0),
                score = 0.0,
                matchedByTitle = false,
                chapterNumber = ChapterTitleMatcher.parseChapterNumber(oldDurChapterName),
                matchedTitle = null,
            )
        }
        if (matchMode == ChapterMatchMode.TITLE) {
            ChapterTitleMatcher.matchByTitle(
                oldDurChapterIndex,
                oldDurChapterName,
                newChapterList,
                oldChapterListSize,
            )?.let { return it }
        }
        val legacyIndex = getDurChapterByProgress(
            oldDurChapterIndex,
            oldDurChapterName,
            newChapterList,
            oldChapterListSize,
        ).coerceIn(0, newChapterList.lastIndex)
        return ChapterMatchResult(
            index = legacyIndex,
            score = 0.0,
            matchedByTitle = false,
            chapterNumber = ChapterTitleMatcher.parseChapterNumber(oldDurChapterName),
            matchedTitle = newChapterList.getOrNull(legacyIndex)?.title,
        )
    }

    private fun getDurChapterByProgress(
        oldDurChapterIndex: Int,
        oldDurChapterName: String?,
        newChapterList: List<BookChapter>,
        oldChapterListSize: Int = 0
    ): Int {
        if (oldDurChapterIndex <= 0) return 0
        if (newChapterList.isEmpty()) return oldDurChapterIndex
        val oldChapterNum = getChapterNum(oldDurChapterName)
        val oldName = getPureChapterName(oldDurChapterName)
        val newChapterSize = newChapterList.size
        // 与标题匹配的期望位置一致：将旧目录中的进度投影到新目录。
        val durIndex = if (oldChapterListSize > 0) {
            (oldDurChapterIndex.toLong() * newChapterSize / oldChapterListSize)
                .coerceAtMost(newChapterList.lastIndex.toLong()).toInt()
        } else oldDurChapterIndex.coerceAtMost(newChapterList.lastIndex)
        val min = max(0, min(oldDurChapterIndex, durIndex) - 10)
        val max = min(newChapterSize - 1, max(oldDurChapterIndex, durIndex) + 10)
        var nameSim = 0.0
        var newIndex = durIndex
        if (oldName.isNotEmpty()) {
            for (i in min..max) {
                val newName = getPureChapterName(newChapterList[i].title)
                val temp = jaccardSimilarity.apply(oldName, newName)
                if (temp > nameSim || (temp == nameSim && abs(i - durIndex) < abs(newIndex - durIndex))) {
                    nameSim = temp
                    newIndex = i
                }
            }
        }
        if (nameSim >= 0.96) return newIndex
        newIndex = durIndex
        if (oldChapterNum > 0) {
            var bestDistance = Int.MAX_VALUE
            for (i in min..max) {
                val distance = abs(i - durIndex)
                if (distance < bestDistance && getChapterNum(newChapterList[i].title) == oldChapterNum) {
                    newIndex = i
                    bestDistance = distance
                }
            }
        }
        return newIndex
    }

    fun getDurChapter(
        oldBook: Book,
        newChapterList: List<BookChapter>,
        matchMode: ChapterMatchMode = ChapterMatchMode.PROGRESS,
    ): Int {
        return oldBook.run {
            getDurChapter(
                durChapterIndex,
                durChapterTitle,
                newChapterList,
                totalChapterNum,
                matchMode,
            )
        }
    }

    fun getDurChapterMatch(
        oldBook: Book,
        newChapterList: List<BookChapter>,
        matchMode: ChapterMatchMode = ChapterMatchMode.PROGRESS,
    ): ChapterMatchResult {
        return oldBook.run {
            getDurChapterMatch(
                durChapterIndex,
                durChapterTitle,
                newChapterList,
                totalChapterNum,
                matchMode,
            )
        }
    }

    private val chapterNamePattern1 by lazy {
        Regex(
            ".*?第([\\d零〇一二两三四五六七八九十百千万壹贰叁肆伍陆柒捌玖拾佰仟]+)[章节篇回集话]"
        )
    }

    @Suppress("RegExpSimplifiable")
    private val chapterNamePattern2 by lazy {
        Regex(
            "^(?:[\\d零〇一二两三四五六七八九十百千万壹贰叁肆伍陆柒捌玖拾佰仟]+[,:、])*([\\d零〇一二两三四五六七八九十百千万壹贰叁肆伍陆柒捌玖拾佰仟]+)(?:[,:、]|\\.[^\\d])"
        )
    }

    private val regexA by lazy {
        return@lazy "\\s".toRegex()
    }

    private fun getChapterNum(chapterName: String?): Int {
        chapterName ?: return -1
        val chapterName1 = StringUtils.fullToHalf(chapterName).replace(regexA, "")
        return StringUtils.stringToInt(
            (
                    chapterNamePattern1.find(chapterName1)?.groups?.get(1)?.value
                        ?: chapterNamePattern2.find(chapterName1)?.groups?.get(1)?.value
                    ) ?: "-1"
        )
    }

    private val regexOther by lazy {
        // 所有非字母数字中日韩文字 CJK区+扩展A-F区
        @Suppress("RegExpDuplicateCharacterInClass")
        return@lazy "[^\\w\\u4E00-\\u9FEF〇\\u3400-\\u4DBF\\u20000-\\u2A6DF\\u2A700-\\u2EBEF]".toRegex()
    }

    @Suppress("RegExpUnnecessaryNonCapturingGroup", "RegExpSimplifiable")
    private val regexB by lazy {
        //章节序号，排除处于结尾的状况，避免将章节名替换为空字串
        return@lazy "^.*?第(?:[\\d零〇一二两三四五六七八九十百千万壹贰叁肆伍陆柒捌玖拾佰仟]+)[章节篇回集话](?!$)|^(?:[\\d零〇一二两三四五六七八九十百千万壹贰叁肆伍陆柒捌玖拾佰仟]+[,:、])*(?:[\\d零〇一二两三四五六七八九十百千万壹贰叁肆伍陆柒捌玖拾佰仟]+)(?:[,:、](?!$)|\\.(?=[^\\d]))".toRegex()
    }

    private val regexC by lazy {
        //前后附加内容，整个章节名都在括号中时只剔除首尾括号，避免将章节名替换为空字串
        return@lazy "(?!^)(?:[〖【《〔\\[{(][^〖【《〔\\[{()〕》》】〗\\]}]+)?[)〕》》】〗\\]}]$|^[〖【《〔\\[{(](?:[^〖【《〔\\[{()〕》》】〗\\]}]+[〕》》】〗\\]})])?(?!$)".toRegex()
    }

    private fun getPureChapterName(chapterName: String?): String {
        return if (chapterName == null) "" else StringUtils.fullToHalf(chapterName)
            .replace(regexA, "")
            .replace(regexB, "")
            .replace(regexC, "")
            .replace(regexOther, "")
    }

}
