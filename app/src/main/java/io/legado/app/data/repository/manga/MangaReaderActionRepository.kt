package io.legado.app.data.repository.manga

import android.app.Application
import android.graphics.Bitmap
import androidx.core.net.toUri
import coil3.ImageLoader
import coil3.request.CachePolicy
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import io.legado.app.R
import io.legado.app.constant.BookType
import io.legado.app.constant.EventBus
import io.legado.app.data.AppDatabase
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.Book.ReadConfig
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.domain.gateway.OtherSettingsGateway
import io.legado.app.domain.gateway.ReadSettingsGateway
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.isLocal
import io.legado.app.help.book.removeType
import io.legado.app.help.coil.CoverExtras
import io.legado.app.help.source.getSourceType
import io.legado.app.model.analyzeRule.AnalyzeRule
import io.legado.app.model.analyzeRule.AnalyzeRule.Companion.setChapter
import io.legado.app.model.analyzeRule.AnalyzeRule.Companion.setCoroutineContext
import io.legado.app.model.localBook.LocalBook
import io.legado.app.model.webBook.WebBook
import io.legado.app.utils.ImageSaveUtils
import io.legado.app.utils.isAbsUrl
import io.legado.app.utils.isTrue
import io.legado.app.utils.postEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream

data class MangaImageSource(
    val url: String,
    val chapterSubject: String? = null,
)

sealed interface MangaReaderActionPaymentResult {
    data class OpenUrl(
        val url: String,
        val sourceOrigin: String?,
        val sourceName: String?,
        val sourceType: Int?,
    ) : MangaReaderActionPaymentResult

    data object Refreshed : MangaReaderActionPaymentResult
}

data class MangaSourceCustomButtonPayload(
    val source: BookSource,
    val book: Book,
    val chapter: BookChapter?,
)

/** One-shot reader operations. Every operation receives explicit session identity. */
class MangaReaderActionRepository(
    private val application: Application,
    private val database: AppDatabase,
    private val imageLoader: ImageLoader,
    private val otherSettingsGateway: OtherSettingsGateway,
    private val readSettingsGateway: ReadSettingsGateway,
) {
    suspend fun getBook(bookUrl: String): Book? = database.bookDao.getBook(bookUrl)

    suspend fun refreshSource(sourceOrigin: String?) =
        sourceOrigin?.let { database.bookSourceDao.getBookSource(it) }

    suspend fun getSourceCustomButtonPayload(
        bookUrl: String,
        chapterIndex: Int,
    ): MangaSourceCustomButtonPayload? {
        val book = database.bookDao.getBook(bookUrl) ?: return null
        val source = database.bookSourceDao.getBookSource(book.origin)
            ?.takeIf { it.customButton } ?: return null
        return MangaSourceCustomButtonPayload(
            source = source,
            book = book,
            chapter = database.bookChapterDao.getChapter(bookUrl, chapterIndex),
        )
    }

    suspend fun disableSource(sourceOrigin: String?) {
        val source = sourceOrigin?.let { database.bookSourceDao.getBookSource(it) } ?: return
        source.enabled = false
        database.bookSourceDao.update(source)
    }

    suspend fun changeSource(currentBookUrl: String, book: Book, toc: List<BookChapter>) {
        database.bookDao.getBook(currentBookUrl)?.migrateTo(
            newBook = book,
            toc = toc,
            defaultReplaceEnabled = otherSettingsGateway.currentSettings.replaceEnableDefault,
            chineseConverterType = readSettingsGateway.currentSettings.chineseConverterType,
        )
        book.removeType(BookType.updateError)
        database.bookDao.getBook(currentBookUrl)?.delete()
        database.bookDao.insert(book)
        database.bookChapterDao.insert(*toc.toTypedArray())
        postEvent(EventBus.SOURCE_CHANGED, book.bookUrl)
    }

    suspend fun removeTemporaryBook(bookUrl: String) {
        database.bookDao.getBook(bookUrl)?.delete()
    }

    suspend fun addCurrentBookToShelf(bookUrl: String) {
        val book = database.bookDao.getBook(bookUrl)
            ?: throw NoStackTraceException(application.getString(R.string.no_book))
        persistOnShelf(book, database.bookChapterDao.getChapterList(book.bookUrl))
    }

    suspend fun addToShelf(book: Book, toc: List<BookChapter>) = persistOnShelf(book, toc)

    private suspend fun persistOnShelf(book: Book, toc: List<BookChapter>) {
        book.removeType(BookType.notShelf)
        if (book.order == 0) book.order = database.bookDao.minOrder - 1
        database.bookDao.insert(book)
        database.bookChapterDao.insert(*toc.toTypedArray())
    }

    suspend fun updateReadConfig(bookUrl: String, update: ReadConfig.() -> Unit) {
        val book = database.bookDao.getBook(bookUrl) ?: return
        book.readConfig = (book.readConfig ?: ReadConfig()).apply(update)
        database.bookDao.update(book)
    }

    suspend fun invalidateChapter(bookUrl: String, chapterIndex: Int) {
        val book = database.bookDao.getBook(bookUrl) ?: return
        database.bookChapterDao.getChapter(bookUrl, chapterIndex)?.let {
            BookHelp.delContent(book, it)
        }
    }

    suspend fun saveImage(
        url: String,
        bookUrl: String,
        sourceOrigin: String?,
        folderName: String = "Legado",
        chapterSubject: String? = null,
    ): Boolean = saveImages(
        pages = listOf(MangaImageSource(url, chapterSubject)),
        bookUrl = bookUrl,
        sourceOrigin = sourceOrigin,
        folderName = folderName,
        quality = 100,
    )

    suspend fun prepareImageFile(
        pages: List<MangaImageSource>,
        bookUrl: String,
        sourceOrigin: String?,
    ): File {
        val bytes = renderJpegBytes(pages, bookUrl, sourceOrigin, quality = 95)
        return withContext(Dispatchers.IO) {
            val directory = File(application.cacheDir, "manga-actions").apply { mkdirs() }
            File(directory, "manga-${System.currentTimeMillis()}.jpg").also { file ->
                FileOutputStream(file).use { it.write(bytes) }
            }
        }
    }

    suspend fun saveImages(
        pages: List<MangaImageSource>,
        bookUrl: String,
        sourceOrigin: String?,
        folderName: String = "Legado",
        quality: Int = 95,
    ): Boolean {
        val bytes = renderJpegBytes(pages, bookUrl, sourceOrigin, quality = quality)
        withContext(Dispatchers.IO) {
            ImageSaveUtils.saveImageToGalleryOrThrow(application, bytes, folderName = folderName)
        }
        return true
    }

    suspend fun setBookCover(
        bookUrl: String,
        imageUrl: String,
        chapterSubject: String? = null,
    ) {
        val book = withContext(Dispatchers.IO) { database.bookDao.getBook(bookUrl) } ?: return
        val sourceFile = prepareImageFile(
            pages = listOf(MangaImageSource(imageUrl, chapterSubject)),
            bookUrl = book.bookUrl,
            sourceOrigin = book.origin,
        )
        withContext(Dispatchers.IO) {
            val coverFile = File(LocalBook.getCoverPath(book)).apply { parentFile?.mkdirs() }
            sourceFile.copyTo(coverFile, overwrite = true)
            book.customCoverUrl = coverFile.toURI().toString()
            database.bookDao.update(book)
        }
    }

    private suspend fun renderJpegBytes(
        pages: List<MangaImageSource>,
        bookUrl: String,
        sourceOrigin: String?,
        quality: Int,
    ): ByteArray {
        require(pages.isNotEmpty())
        val bitmaps = pages.map { loadBitmap(it.url, bookUrl, sourceOrigin, it.chapterSubject) }
        val combined = if (bitmaps.size == 1) null else combineHorizontally(bitmaps)
        val outputBitmap = combined ?: bitmaps.single()
        return try {
            withContext(Dispatchers.IO) {
                ByteArrayOutputStream().use { output ->
                    check(outputBitmap.compress(Bitmap.CompressFormat.JPEG, quality, output)) {
                        "Failed to encode image"
                    }
                    output.toByteArray()
                }
            }
        } finally {
            combined?.recycle()
        }
    }

    private suspend fun loadBitmap(
        url: String,
        bookUrl: String,
        sourceOrigin: String?,
        chapterSubject: String?,
    ): Bitmap {
        val uri = url.toUri()
        val localData: Any? = when {
            uri.scheme.equals("file", ignoreCase = true) -> uri.path?.let(::File) ?: uri
            uri.scheme.equals("content", ignoreCase = true) ||
                uri.scheme.equals("android.resource", ignoreCase = true) -> uri
            uri.scheme == null && !url.isAbsUrl() && !url.startsWith("data:", true) -> File(url)
            else -> null
        }
        if (localData != null) {
            return decodeBitmapFromRequest(
                ImageRequest.Builder(application)
                    .data(localData)
                    .diskCachePolicy(CachePolicy.DISABLED)
                    .allowHardware(false)
                    .build()
            )
        }
        val book = withContext(Dispatchers.IO) { database.bookDao.getBook(bookUrl) }
        if (book != null) {
            val source = withContext(Dispatchers.IO) {
                database.bookSourceDao.getBookSource(sourceOrigin ?: book.origin)
            }
            val (file, lease) = BookHelp.acquireReadingImage(
                bookSource = source,
                book = book,
                src = url,
                chapterSubject = chapterSubject,
            )
            return try {
                decodeBitmapFromRequest(
                    ImageRequest.Builder(application)
                        .data(file)
                        .diskCachePolicy(CachePolicy.DISABLED)
                        .allowHardware(false)
                        .build()
                )
            } finally {
                lease.close()
            }
        }
        return decodeBitmapFromRequest(
            ImageRequest.Builder(application)
                .data(url)
                .allowHardware(false)
                .apply {
                    extras[CoverExtras.Manga] = true
                    extras[CoverExtras.MangaBookUrl] = bookUrl
                    extras[CoverExtras.SourceOrigin] = sourceOrigin
                    if (chapterSubject != null) {
                        extras[CoverExtras.MangaChapterSubject] = chapterSubject
                    }
                }
                .build()
        )
    }

    private suspend fun decodeBitmapFromRequest(request: ImageRequest): Bitmap {
        return when (val result = imageLoader.execute(request)) {
            is SuccessResult -> result.image.toBitmap()
            is ErrorResult -> throw result.throwable
        }
    }

    private fun combineHorizontally(bitmaps: List<Bitmap>): Bitmap {
        val height = bitmaps.maxOf(Bitmap::getHeight)
        val widths = bitmaps.map { it.width * height / it.height }
        return Bitmap.createBitmap(widths.sum(), height, Bitmap.Config.ARGB_8888).also { output ->
            val canvas = android.graphics.Canvas(output)
            var left = 0f
            bitmaps.forEachIndexed { index, bitmap ->
                val width = widths[index]
                canvas.drawBitmap(
                    bitmap,
                    null,
                    android.graphics.RectF(left, 0f, left + width, height.toFloat()),
                    null
                )
                left += width
            }
        }
    }

    suspend fun payCurrentChapter(
        bookUrl: String,
        chapterIndex: Int,
    ): MangaReaderActionPaymentResult {
        val book = database.bookDao.getBook(bookUrl)
            ?: throw NoStackTraceException(application.getString(R.string.no_book))
        if (book.isLocal) throw NoStackTraceException("local book")
        val chapter = database.bookChapterDao.getChapter(bookUrl, chapterIndex)
            ?: throw NoStackTraceException("no chapter")
        val source = database.bookSourceDao.getBookSource(book.origin)
            ?: throw NoStackTraceException("no book source")
        val payAction = source.getContentRule().payAction
        if (payAction.isNullOrBlank()) throw NoStackTraceException("no pay action")
        val analyzeRule = AnalyzeRule(book, source).apply {
            setCoroutineContext(currentCoroutineContext())
            setBaseUrl(chapter.url)
            setChapter(chapter)
        }
        val result = analyzeRule.evalJS(payAction).toString()
        return when {
            result.isAbsUrl() -> MangaReaderActionPaymentResult.OpenUrl(
                result, source.bookSourceUrl, source.bookSourceName, source.getSourceType(),
            )
            result.isTrue() -> {
                BookHelp.delContent(book, chapter)
                val chapters = WebBook.getChapterListAwait(source, book, true).getOrThrow()
                database.bookChapterDao.delByBook(book.bookUrl)
                database.bookChapterDao.insert(*chapters.toTypedArray())
                MangaReaderActionPaymentResult.Refreshed
            }
            else -> throw NoStackTraceException("pay action returned $result")
        }
    }
}
