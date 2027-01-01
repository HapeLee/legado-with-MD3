package io.legado.app.ui.book.read

import android.app.Application
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.repository.BookRepository
import io.legado.app.data.repository.BookSourceRepository
import io.legado.app.data.repository.ReadRecordRepository
import io.legado.app.data.repository.ReadSettingsRepository
import io.legado.app.data.repository.SettingsRepository
import io.legado.app.domain.gateway.ReadingProgressGateway
import io.legado.app.domain.model.ReadingProgress
import io.legado.app.domain.usecase.ChangeBookSourceUseCase
import io.legado.app.domain.usecase.ChangeSourceSearchUseCase
import io.legado.app.domain.usecase.GetReadingProgressUseCase
import io.legado.app.domain.usecase.UploadReadingProgressUseCase
import io.legado.app.help.config.AppConfigStore
import io.legado.app.model.ReadBook
import io.legado.app.service.BaseReadAloudService
import io.legado.app.support.InMemoryAppDatabaseFixture
import io.legado.app.ui.book.changesource.ChangeSourceSearchSessionManager
import io.legado.app.ui.book.changesource.ChangeSourceValidSourceCache
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import splitties.init.injectAsAppCtx
import java.io.IOException
import java.lang.reflect.Proxy

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class ReadBookLoadDelegateProgressUploadTest {
    private lateinit var fixture: InMemoryAppDatabaseFixture
    private val original = Book(
        bookUrl = "https://example.test/book", name = "Book", author = "Author",
        durChapterIndex = 5, durChapterPos = 100, durChapterTime = 1_000, syncTime = 500,
    )
    private val book = original.copy()
    private val requests = mutableListOf<ReadingProgress>()

    @Before
    fun setUp() {
        RuntimeEnvironment.getApplication().injectAsAppCtx()
        AppConfigStore.init(RuntimeEnvironment.getApplication())
        fixture = InMemoryAppDatabaseFixture(RuntimeEnvironment.getApplication())
        BaseReadAloudService.requestStop()
        appDb.bookDao.insert(book)
        ReadBook.replaceCurrentBook(book)
    }

    @After
    fun tearDown() {
        try {
            ReadBook.clearCurrentBook()
        } finally {
            if (::fixture.isInitialized) fixture.close()
        }
    }

    @Test
    fun replacementKeepsNewerProgress() = runBlocking {
        val result = CompletableDeferred<Long>()
        val upload = launch(start = CoroutineStart.UNDISPATCHED) {
            delegate { result.await() }.uploadBookProgress(book)
        }
        assertEquals(5, requests.single().durChapterIndex)
        val newer = original.copy(durChapterIndex = 8, durChapterPos = 850, durChapterTime = 2_000)
        val current = newer.copy()
        appDb.bookDao.update(current)
        ReadBook.replaceCurrentBook(current)
        result.complete(3_000)
        upload.join()

        assertSame(current, ReadBook.book)
        assertProgress(newer.copy(syncTime = 3_000))
        assertEquals(original, book)
    }

    @Test
    fun olderCompletionCannotRollBackSyncTime() = runBlocking {
        val first = CompletableDeferred<Long>()
        val upload = launch(start = CoroutineStart.UNDISPATCHED) {
            delegate { first.await() }.uploadBookProgress(book)
        }
        delegate { 3_000 }.uploadBookProgress(book)
        first.complete(2_500)
        upload.join()
        assertEquals(2, requests.size)
        assertProgress(original.copy(syncTime = 3_000))
    }

    @Test
    fun switchOnlyUpdatesOriginalRow() = runBlocking {
        val other = original.copy(bookUrl = "https://example.test/other")
        appDb.bookDao.insert(other)
        delegate {
            ReadBook.replaceCurrentBook(other.copy())
            3_000
        }.uploadBookProgress(book)
        assertProgress(other)
        assertEquals(original.copy(syncTime = 3_000), appDb.bookDao.getBook(original.bookUrl))
        assertEquals(original, book)
    }

    @Test
    fun nullResultLeavesProgressUnchanged() = runBlocking {
        delegate { null }.uploadBookProgress(book)
        assertProgress(original)
    }

    @Test
    fun failureLeavesProgressUnchanged() = runBlocking {
        val failure = IOException("upload failed")
        val result = runCatching { delegate { throw failure }.uploadBookProgress(book) }
        assertSame(failure, result.exceptionOrNull())
        assertProgress(original)
    }

    @Test
    fun cancellationWhileSuspendedSkipsWriteback() = runBlocking {
        val result = CompletableDeferred<Long>()
        val upload = launch(start = CoroutineStart.UNDISPATCHED) {
            delegate { result.await() }.uploadBookProgress(book)
        }
        upload.cancelAndJoin()
        result.complete(3_000)
        assertEquals(1, requests.size)
        assertProgress(original)
    }

    @Test
    fun successReturnedAfterCancellationSkipsWriteback() = runBlocking {
        launch {
            delegate {
                cancel()
                3_000
            }.uploadBookProgress(book)
        }.join()
        assertEquals(1, requests.size)
        assertProgress(original)
    }

    @Test
    fun successOnlyUpdatesSyncTime() = runBlocking {
        delegate { 3_000 }.uploadBookProgress(book)
        assertEquals(1, requests.size)
        assertProgress(original.copy(syncTime = 3_000))
    }

    private fun assertProgress(expected: Book) {
        assertEquals(expected, appDb.bookDao.getBook(expected.bookUrl))
        assertEquals(expected, ReadBook.book)
    }

    private fun CoroutineScope.delegate(upload: suspend () -> Long?): ReadBookLoadDelegate {
        val gateway = object : ReadingProgressGateway {
            override val isConfigured = true
            override val isConfiguredFlow = flowOf(true)
            override suspend fun ensureConfigured() = Unit
            override suspend fun getProgress(name: String, author: String) = error("Unexpected read")
            override suspend fun pullProgress(name: String, author: String): Result<ReadingProgress?> =
                error("Unexpected read")
            override suspend fun uploadProgress(progress: ReadingProgress): Long? {
                requests += progress
                return upload()
            }
        }
        val settings = SettingsRepository()
        val readSettings = ReadSettingsRepository(settings)
        return ReadBookLoadDelegate(
            context = RuntimeEnvironment.getApplication(),
            orphanRecoveryGateway = unused(),
            scope = this,
            host = unused(),
            bookRepository = BookRepository(appDb.bookDao, appDb.bookChapterDao, appDb),
            bookSourceRepository = BookSourceRepository(appDb.bookSourceDao),
            readSettingsRepository = readSettings,
            backupSettingsGateway = unused(),
            changeSourceSettingsGateway = unused(),
            downloadCacheSettingsGateway = unused(),
            changeBookSourceUseCase = ChangeBookSourceUseCase(
                appDb, appDb.bookDao, appDb.bookChapterDao, unused(), readSettings,
                ReadRecordRepository(appDb.readRecordDao, appDb, settings),
                unused(), unused(),
            ),
            changeSourceSessions = ChangeSourceSearchSessionManager(
                ChangeSourceSearchUseCase(unused(), unused(), unused()),
                unused(), unused(), ChangeSourceValidSourceCache(RuntimeEnvironment.getApplication()),
            ),
            getReadingProgressUseCase = GetReadingProgressUseCase(gateway),
            uploadReadingProgressUseCase = UploadReadingProgressUseCase(gateway),
        )
    }

    private inline fun <reified T> unused(): T = Proxy.newProxyInstance(
        T::class.java.classLoader, arrayOf(T::class.java)
    ) { _, method, _ -> error("Unexpected call: $method") } as T
}
