package io.legado.app.data.repository.manga

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import androidx.core.net.toUri
import androidx.room.Room
import coil3.ImageLoader
import coil3.decode.BitmapFactoryDecoder
import coil3.intercept.Interceptor
import coil3.request.ErrorResult
import coil3.request.ImageResult
import io.legado.app.data.AppDatabase
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.domain.gateway.OtherSettingsGateway
import io.legado.app.domain.gateway.ReadSettingsGateway
import io.legado.app.domain.model.settings.OtherSettings
import io.legado.app.domain.model.settings.ReadSettings
import io.legado.app.help.book.BookHelp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import splitties.init.injectAsAppCtx
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MangaReaderActionRepositoryTest {
    private lateinit var application: Application
    private lateinit var database: AppDatabase
    private val book = Book(
        bookUrl = "https://invalid.example/book/1",
        origin = "https://invalid.example",
        name = "Test Manga",
    )
    private val chapter = BookChapter(
        bookUrl = book.bookUrl,
        url = "https://invalid.example/chapter/1",
        title = "Chapter 1",
        index = 0,
    )

    @Before
    fun setUp() {
        application = RuntimeEnvironment.getApplication()
        application.injectAsAppCtx()
        database = Room.inMemoryDatabaseBuilder(application, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        database.bookDao.insert(book)
    }

    @After
    fun tearDown() {
        BookHelp.clearCache(book)
        database.close()
    }

    /**
     * 命中章节缓存时不应再走解码前的网络请求。
     *
     * 注意：真实下载发生在 `BookHelp → AnalyzeUrl`，不经过下面这个 Coil 拦截器，因此
     * "没有重新下载"由 `invalid.example`（RFC 2606 保留域名，永远不可解析）下载必然失败来
     * 兜底证明；拦截器只负责守住"不要把 URL 重新交给 Coil 联网"。
     */
    @Test
    fun `prepareImageFile reuses cached chapter image without network request`(): Unit = runBlocking {
        val imageUrl = "https://invalid.example/page-1.png"
        BookHelp.writeImage(book, chapter, imageUrl, createPngBytes(Color.BLUE))
        val chapterSubject = chapter.getFileName().substringBeforeLast('.')

        var sawStringRequest = false
        val loader = ImageLoader.Builder(application).components {
            add(BitmapFactoryDecoder.Factory())
            add(
                Interceptor { chain ->
                    if (chain.request.data is String) {
                        sawStringRequest = true
                        throw AssertionError("Unexpected network URL fetch: ${chain.request.data}")
                    }
                    chain.proceed()
                }
            )
        }.build()

        try {
            val repository = createRepository(loader)
            val output = repository.prepareImageFile(
                pages = listOf(MangaImageSource(imageUrl, chapterSubject)),
                bookUrl = book.bookUrl,
                sourceOrigin = book.origin,
            )
            try {
                assertTrue(output.isFile && output.length() > 0L)
                assertEquals(false, sawStringRequest)
            } finally {
                output.delete()
            }
        } finally {
            loader.shutdown()
        }
    }

    @Test
    fun `prepareImageFile decodes local file uri directly`(): Unit = runBlocking {
        val localFile = File(application.cacheDir, "translated-test.png")
        localFile.writeBytes(createPngBytes(Color.GREEN))

        var sawStringRequest = false
        val loader = ImageLoader.Builder(application).components {
            add(BitmapFactoryDecoder.Factory())
            add(
                Interceptor { chain ->
                    if (chain.request.data is String) {
                        sawStringRequest = true
                    }
                    chain.proceed()
                }
            )
        }.build()

        try {
            val repository = createRepository(loader)
            val output = repository.prepareImageFile(
                pages = listOf(MangaImageSource(localFile.toUri().toString())),
                bookUrl = book.bookUrl,
                sourceOrigin = book.origin,
            )
            try {
                assertTrue(output.isFile && output.length() > 0L)
                assertEquals(false, sawStringRequest)
            } finally {
                output.delete()
            }
        } finally {
            localFile.delete()
            loader.shutdown()
        }
    }

    @Test
    fun `prepareImageFile propagates real throwable when image decode fails`(): Unit = runBlocking {
        val imageUrl = "https://invalid.example/broken-page.png"
        BookHelp.writeImage(book, chapter, imageUrl, createPngBytes(Color.RED))
        val chapterSubject = chapter.getFileName().substringBeforeLast('.')

        val loader = ImageLoader.Builder(application).components {
            add(
                object : Interceptor {
                    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
                        return ErrorResult(
                            image = null,
                            request = chain.request,
                            throwable = IOException("Simulated decode failure"),
                        )
                    }
                }
            )
        }.build()

        try {
            val repository = createRepository(loader)
            val failure = runCatching {
                repository.prepareImageFile(
                    pages = listOf(MangaImageSource(imageUrl, chapterSubject)),
                    bookUrl = book.bookUrl,
                    sourceOrigin = book.origin,
                )
            }.exceptionOrNull()

            assertTrue(failure is IOException)
            assertEquals("Simulated decode failure", failure?.message)
        } finally {
            loader.shutdown()
        }
    }

    private fun createRepository(imageLoader: ImageLoader): MangaReaderActionRepository {
        val other = object : OtherSettingsGateway {
            override val settings = MutableStateFlow(OtherSettings())
            override val currentSettings get() = settings.value
            override suspend fun update(transform: (OtherSettings) -> OtherSettings) = Unit
        }
        val read = object : ReadSettingsGateway {
            override val settings = MutableStateFlow(ReadSettings())
            override val currentSettings get() = settings.value
            override suspend fun update(transform: (ReadSettings) -> ReadSettings) = Unit
        }
        return MangaReaderActionRepository(application, database, imageLoader, other, read)
    }

    private fun createPngBytes(color: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(32, 48, Bitmap.Config.ARGB_8888)
        return try {
            bitmap.eraseColor(color)
            ByteArrayOutputStream().use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                out.toByteArray()
            }
        } finally {
            bitmap.recycle()
        }
    }
}
