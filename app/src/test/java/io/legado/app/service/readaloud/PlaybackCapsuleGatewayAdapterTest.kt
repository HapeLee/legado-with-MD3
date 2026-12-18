package io.legado.app.service.readaloud

import android.app.Application
import io.legado.app.constant.Status
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.domain.model.PlaybackCapsuleSource
import io.legado.app.help.config.AppConfigStore
import io.legado.app.model.AudioPlay
import io.legado.app.model.ReadAloudSessionStore
import io.legado.app.model.ReadBook
import io.legado.app.model.ReadAloud
import io.legado.app.service.AudioPlayService
import io.legado.app.service.BaseReadAloudService
import io.legado.app.service.playback.PlaybackCapsuleGatewayAdapter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class PlaybackCapsuleGatewayAdapterTest {
    private val dispatcher = StandardTestDispatcher()
    private var previousBook: Book? = null
    private var previousChapter: BookChapter? = null
    private var previousChapterIndex = 0
    private var previousStatus = Status.STOP
    private var previousReadBook: Book? = null

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        AppConfigStore.init(RuntimeEnvironment.getApplication())
        previousChapter = AudioPlay.durChapter
        previousChapterIndex = AudioPlay.durChapterIndex
        previousBook = AudioPlay.book
        previousStatus = AudioPlay.status
        previousReadBook = ReadBook.book
        assertTrue(!AudioPlayService.isRun)
        assertTrue(!BaseReadAloudService.isRun)
        AudioPlay.book = Book(bookUrl = "audio-a", name = "有声书")
        AudioPlay.status = Status.STOP
    }

    @After
    fun tearDown() {
        AudioPlay.durChapter = previousChapter
        AudioPlay.durChapterIndex = previousChapterIndex
        AudioPlay.book = previousBook
        AudioPlay.status = previousStatus
        setReadBook(previousReadBook)
        BaseReadAloudService::class.java.getDeclaredField("isRun").apply {
            isAccessible = true
            setBoolean(null, false)
        }
        Dispatchers.resetMain()
    }

    private fun gateway() = PlaybackCapsuleGatewayAdapter(
        RuntimeEnvironment.getApplication(), ReadAloudSessionStore(),
    )

    private fun setReadBook(book: Book?) {
        ReadBook::class.java.getDeclaredField("book").apply {
            isAccessible = true
            set(null, book)
        }
    }

    @Test
    fun runningReadAloudServiceKeepsCapsuleWhenAvailabilitySignalIsStale() = runTest(dispatcher) {
        setReadBook(Book(bookUrl = "read-a", name = "正在朗读"))
        ReadAloud.bookSession.adopt(ReadAloudBookSession.Snapshot(book = ReadBook.book, chapterIndex = 0))
        BaseReadAloudService::class.java.getDeclaredField("isRun").apply {
            isAccessible = true
            setBoolean(null, true)
        }
        val gateway = gateway()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { gateway.state.collect { } }
        gateway.setSessionAvailable(PlaybackCapsuleSource.ReadAloud, false)
        runCurrent()
        assertEquals(PlaybackCapsuleSource.ReadAloud, gateway.state.value.source)
        assertEquals("read-a", gateway.state.value.bookUrl)
    }

    @Test
    fun readingAnotherBookKeepsThePlayingBooksCapsule() = runTest(dispatcher) {
        ReadAloud.bookSession.adopt(ReadAloudBookSession.Snapshot(
            book = Book(bookUrl = "read-a", name = "正在听 A"), chapterIndex = 5,
        ))
        setReadBook(Book(bookUrl = "read-b", name = "正在看 B"))
        BaseReadAloudService::class.java.getDeclaredField("isRun").apply {
            isAccessible = true
            setBoolean(null, true)
        }
        val gateway = gateway()
        assertEquals("read-a", gateway.state.value.bookUrl)
        assertEquals("正在听 A", gateway.state.value.bookName)
    }

    @Test
    fun loadedBookWithoutServiceRemainsAResumablePausedCapsule() = runTest(dispatcher) {
        val gateway = gateway()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { gateway.state.collect { } }
        runCurrent()
        assertNull(gateway.state.value.source)
        // 旧模型可能残留 PLAY；没有服务时不能显示为播放中。
        AudioPlay.status = Status.PLAY
        gateway.prepareAudioBook("audio-a")
        runCurrent()
        assertEquals(PlaybackCapsuleSource.AudioBook, gateway.state.value.source)
        assertEquals("audio-a", gateway.state.value.bookUrl)
        assertTrue(gateway.state.value.isPaused)
        gateway.stop(PlaybackCapsuleSource.AudioBook)
        runCurrent()
        assertNull(gateway.state.value.source)
    }

    @Test
    fun stoppingOldServiceDoesNotClearNewPreparedBook() = runTest(dispatcher) {
        val gateway = gateway()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { gateway.state.collect { } }
        gateway.setSessionAvailable(PlaybackCapsuleSource.AudioBook, true)
        gateway.prepareAudioBook("audio-a")
        runCurrent()
        AudioPlay.book = Book(bookUrl = "audio-b", name = "第二本")
        gateway.prepareAudioBook("audio-b")
        // resetData 停止旧服务的回调可能晚于新书加载。
        gateway.setSessionAvailable(PlaybackCapsuleSource.AudioBook, false)
        runCurrent()
        assertEquals("audio-b", gateway.state.value.bookUrl)
        assertEquals(PlaybackCapsuleSource.AudioBook, gateway.state.value.source)
        assertTrue(gateway.state.value.isPaused)
    }

    @Test
    fun pausedSourceChangeRebindsChapterAndClearsOldMedia() = runTest(dispatcher) {
        val previousSource = AudioPlay.bookSource
        val previousSize = AudioPlay.chapterSize
        val previousSimulatedSize = AudioPlay.simulatedChapterSize
        val previousPosition = AudioPlay.durChapterPos
        val previousAudioSize = AudioPlay.durAudioSize
        val previousUrl = AudioPlay.durPlayUrl
        val previousLyric = AudioPlay.durLyric
        val previousPlayMode = AudioPlay.playMode
        try {
            AudioPlay.status = Status.PAUSE
            AudioPlay.durPlayUrl = "https://old.example/audio"
            AudioPlay.durLyric = "旧歌词"
            val book = Book(bookUrl = "audio-b", durChapterIndex = 1, durChapterPos = 123)
            val source = BookSource(bookSourceUrl = "https://new.example")
            val chapters = List(2) { index ->
                BookChapter(bookUrl = book.bookUrl, index = index, title = "新章$index", end = 456L)
            }

            AudioPlay.changeSource(book, source, chapters)
            val gateway = gateway()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { gateway.state.collect { } }
            gateway.prepareAudioBook(book.bookUrl)
            runCurrent()

            assertEquals(Status.PAUSE, AudioPlay.status)
            assertEquals(source, AudioPlay.bookSource)
            assertEquals(2, AudioPlay.chapterSize)
            assertEquals(2, AudioPlay.simulatedChapterSize)
            assertEquals(123, AudioPlay.durChapterPos)
            assertEquals(456, AudioPlay.durAudioSize)
            assertEquals("", AudioPlay.durPlayUrl)
            assertNull(AudioPlay.durLyric)
            assertEquals(book.bookUrl, gateway.state.value.bookUrl)
            assertEquals(1, gateway.state.value.chapterIndex)
            assertEquals("新章1", gateway.state.value.chapterTitle)
            assertTrue(gateway.state.value.isPaused)
        } finally {
            AudioPlay.bookSource = previousSource
            AudioPlay.chapterSize = previousSize
            AudioPlay.simulatedChapterSize = previousSimulatedSize
            AudioPlay.durChapterPos = previousPosition
            AudioPlay.durAudioSize = previousAudioSize
            AudioPlay.durPlayUrl = previousUrl
            AudioPlay.durLyric = previousLyric
            AudioPlay.playMode = previousPlayMode
        }
    }

    @Test
    fun chapterMetadataFollowsTheLoadedAudioBook() = runTest(dispatcher) {
        AudioPlay.durChapterIndex = 2
        AudioPlay.durChapter = BookChapter(bookUrl = "audio-a", title = "第三章", index = 2)
        val gateway = gateway()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { gateway.state.collect { } }
        gateway.prepareAudioBook("audio-a")
        runCurrent()
        assertEquals("第三章", gateway.state.value.chapterTitle)
        assertEquals(2, gateway.state.value.chapterIndex)
        AudioPlay.book = Book(bookUrl = "audio-b")
        gateway.prepareAudioBook("audio-b")
        runCurrent()
        // 新书目录尚未加载时不能显示上一书的章节标题。
        assertEquals("", gateway.state.value.chapterTitle)
    }

    @Test
    fun destroyingItsOwnServiceClearsPreparedSession() = runTest(dispatcher) {
        val gateway = gateway()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { gateway.state.collect { } }
        gateway.prepareAudioBook("audio-a")
        gateway.setSessionAvailable(PlaybackCapsuleSource.AudioBook, true)
        runCurrent()
        gateway.setSessionAvailable(PlaybackCapsuleSource.AudioBook, false)
        runCurrent()
        assertNull(gateway.state.value.source)
    }
}
