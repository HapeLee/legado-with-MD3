package io.legado.app.ui.book.read

import io.legado.app.data.entities.BookProgress
import io.legado.app.domain.gateway.ReadingProgressGateway
import io.legado.app.domain.model.ReadingProgress
import io.legado.app.domain.model.WebDavFailureException
import io.legado.app.domain.model.WebDavFailureKind
import io.legado.app.domain.usecase.GetReadingProgressUseCase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ReadingProgressSyncDelegateTest {

    @Test
    fun `start observes isConfiguredFlow updates`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val collectScope = CoroutineScope(SupervisorJob() + dispatcher)
        try {
            val gateway = FakeReadingProgressGateway(initialConfigured = false)
            val host = RecordingHost()
            val delegate = createDelegate(collectScope, dispatcher, gateway, host)

            delegate.start()
            advanceUntilIdle()
            assertEquals(listOf(false), host.configuredEvents)

            gateway.configuredFlow.value = true
            advanceUntilIdle()
            assertEquals(listOf(false, true), host.configuredEvents)
        } finally {
            collectScope.cancel()
        }
    }

    @Test
    fun `ensureConfiguredNow delegates to gateway`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val gateway = FakeReadingProgressGateway()
        val host = RecordingHost()
        val delegate = createDelegate(this, dispatcher, gateway, host)

        delegate.ensureConfiguredNow()
        assertEquals(1, gateway.ensureConfiguredCalls)
    }

    @Test
    fun `pullCloudProgress shows empty toast when cloud returns null`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val gateway = FakeReadingProgressGateway(
            pullResult = Result.success(null),
        )
        val host = RecordingHost()
        val delegate = createDelegate(this, dispatcher, gateway, host)

        delegate.pullCloudProgress("BookA", "AuthorA", localChapterIndex = 5, localChapterPos = 100)
        advanceUntilIdle()

        assertEquals(listOf("empty"), host.toasts)
        assertNull(host.confirmDialogProgress)
        assertNull(host.appliedProgress)
    }

    @Test
    fun `pullCloudProgress applies directly when cloud is ahead or equal to local`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val remote = ReadingProgress(
            name = "BookA",
            author = "AuthorA",
            durChapterIndex = 8,
            durChapterPos = 200,
            durChapterTime = 1234L,
            durChapterTitle = "Chapter 8",
        )
        val gateway = FakeReadingProgressGateway(pullResult = Result.success(remote))
        val host = RecordingHost()
        val delegate = createDelegate(this, dispatcher, gateway, host)

        delegate.pullCloudProgress("BookA", "AuthorA", localChapterIndex = 5, localChapterPos = 999)
        advanceUntilIdle()

        assertEquals(8, host.appliedProgress?.durChapterIndex)
        assertEquals(200, host.appliedProgress?.durChapterPos)
        assertNull(host.confirmDialogProgress)
        assertEquals(listOf("success"), host.toasts)

        // Same chapter and same position should also apply directly.
        val equalHost = RecordingHost()
        val equalDelegate = createDelegate(this, dispatcher, gateway, equalHost)
        equalDelegate.pullCloudProgress("BookA", "AuthorA", localChapterIndex = 8, localChapterPos = 200)
        advanceUntilIdle()
        assertEquals(8, equalHost.appliedProgress?.durChapterIndex)
        assertNull(equalHost.confirmDialogProgress)
        assertEquals(listOf("success"), equalHost.toasts)
    }

    @Test
    fun `pullCloudProgress shows confirmation dialog when local is ahead by chapter or pos`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val remote = ReadingProgress(
            name = "BookA",
            author = "AuthorA",
            durChapterIndex = 5,
            durChapterPos = 100,
            durChapterTime = 1234L,
            durChapterTitle = "Chapter 5",
        )
        val gateway = FakeReadingProgressGateway(pullResult = Result.success(remote))

        // Local ahead by chapter
        val chapterHost = RecordingHost()
        createDelegate(this, dispatcher, gateway, chapterHost)
            .pullCloudProgress("BookA", "AuthorA", localChapterIndex = 6, localChapterPos = 0)
        advanceUntilIdle()
        assertEquals(5, chapterHost.confirmDialogProgress?.durChapterIndex)
        assertNull(chapterHost.appliedProgress)
        assertTrue(chapterHost.toasts.isEmpty())

        // Local ahead by position in same chapter
        val posHost = RecordingHost()
        createDelegate(this, dispatcher, gateway, posHost)
            .pullCloudProgress("BookA", "AuthorA", localChapterIndex = 5, localChapterPos = 150)
        advanceUntilIdle()
        assertEquals(5, posHost.confirmDialogProgress?.durChapterIndex)
        assertEquals(100, posHost.confirmDialogProgress?.durChapterPos)
        assertNull(posHost.appliedProgress)
        assertTrue(posHost.toasts.isEmpty())
    }

    @Test
    fun `pullCloudProgress surfaces structured failure reason instead of empty toast`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val logged = mutableListOf<Throwable>()
        val authError = WebDavFailureException(WebDavFailureKind.AUTHENTICATION)
        val gateway = FakeReadingProgressGateway(pullResult = Result.failure(authError))
        val host = RecordingHost()
        val delegate = createDelegate(this, dispatcher, gateway, host, onLog = { _, e -> logged += e })

        delegate.pullCloudProgress("BookA", "AuthorA", localChapterIndex = 1, localChapterPos = 0)
        advanceUntilIdle()

        assertEquals(listOf("failed:AUTHENTICATION"), host.toasts)
        assertNull(host.appliedProgress)
        assertNull(host.confirmDialogProgress)
        assertEquals(listOf<Throwable>(authError), logged)
    }

    @Test
    fun `pullCloudProgress handles network failure without reporting empty progress`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val networkError = WebDavFailureException(WebDavFailureKind.NETWORK)
        val gateway = FakeReadingProgressGateway(pullResult = Result.failure(networkError))
        val host = RecordingHost()
        val delegate = createDelegate(this, dispatcher, gateway, host)

        delegate.pullCloudProgress("BookA", "AuthorA", localChapterIndex = 1, localChapterPos = 0)
        advanceUntilIdle()

        assertEquals(listOf("failed:NETWORK"), host.toasts)
        assertNull(host.appliedProgress)
        assertNull(host.confirmDialogProgress)
    }

    private fun createDelegate(
        scope: kotlinx.coroutines.CoroutineScope,
        dispatcher: kotlinx.coroutines.CoroutineDispatcher,
        gateway: ReadingProgressGateway,
        host: RecordingHost,
        onLog: (String, Throwable) -> Unit = { _, _ -> },
    ): ReadingProgressSyncDelegate = ReadingProgressSyncDelegate(
        scope = scope,
        getReadingProgressUseCase = GetReadingProgressUseCase(gateway),
        host = host,
        messages = FakeMessages,
        ioDispatcher = dispatcher,
        onLogError = onLog,
    )

    private object FakeMessages : ReadingProgressSyncDelegate.Messages {
        override fun empty(): String = "empty"
        override fun success(): String = "success"
        override fun failed(error: Throwable): String = when (error) {
            is WebDavFailureException -> "failed:${error.kind.name}"
            else -> "failed:${error.message}"
        }
    }

    private class RecordingHost : ReadingProgressSyncDelegate.Host {
        val configuredEvents = mutableListOf<Boolean>()
        val toasts = mutableListOf<String>()
        var confirmDialogProgress: BookProgress? = null
        var appliedProgress: BookProgress? = null

        override fun setSyncConfigured(configured: Boolean) {
            configuredEvents += configured
        }

        override fun showConfirmSyncDialog(progress: BookProgress) {
            confirmDialogProgress = progress
        }

        override fun applyProgress(progress: BookProgress) {
            appliedProgress = progress
        }

        override fun showToast(message: String) {
            toasts += message
        }
    }

    private class FakeReadingProgressGateway(
        initialConfigured: Boolean = true,
        private val pullResult: Result<ReadingProgress?> = Result.success(null),
    ) : ReadingProgressGateway {
        val configuredFlow = MutableStateFlow(initialConfigured)
        var ensureConfiguredCalls = 0

        override val isConfigured: Boolean get() = configuredFlow.value
        override val isConfiguredFlow: Flow<Boolean> = configuredFlow

        override suspend fun ensureConfigured() {
            ensureConfiguredCalls++
        }

        override suspend fun getProgress(name: String, author: String): ReadingProgress? =
            pullResult.getOrNull()

        override suspend fun pullProgress(name: String, author: String): Result<ReadingProgress?> =
            pullResult

        override suspend fun uploadProgress(progress: ReadingProgress): Long? = null
    }
}
