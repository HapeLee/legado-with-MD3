package io.legado.app.data.repository

import android.app.Application
import com.google.gson.JsonParser
import androidx.room.Room
import androidx.room.withTransaction
import io.legado.app.data.AppDatabase
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookGroup
import io.legado.app.data.entities.Bookmark
import io.legado.app.data.entities.readRecord.ReadRecord
import io.legado.app.data.entities.readRecord.ReadRecordDetail
import io.legado.app.data.entities.readRecord.ReadRecordSession
import io.legado.app.data.local.preferences.LocalPreferencesKeys
import io.legado.app.domain.model.HomeDashboardSection
import io.legado.app.help.config.AppConfigStore
import io.legado.app.ui.main.homepage.HtmlTemplatePayloadBuilder
import io.legado.app.ui.main.homepage.htmlReadingDataAllowed
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.ZoneId
import java.time.ZonedDateTime

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class ReadRecordRepositoryTest {
    private lateinit var database: AppDatabase
    private lateinit var repository: ReadRecordRepository

    @Before
    fun setUp() {
        // ReadRecordRepository 构造即求值 readRecordEnabled，会访问 AppConfigStore；
        // 生产环境由 App.onCreate 首行 init() 完成，测试里在 Robolectric 应用上下文中补上。
        AppConfigStore.init(RuntimeEnvironment.getApplication())
        database = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), AppDatabase::class.java)
            .allowMainThreadQueries().build()
        repository = ReadRecordRepository(database.readRecordDao, database, SettingsRepository())
    }

    @After
    fun tearDown() = database.close()

    @Test
    fun `home history identifies private books without losing history rows`() = runBlocking {
        val publicBook = Book(bookUrl = "public", name = "Public")
        val privateBook = Book(bookUrl = "private", name = "Private", isPrivate = true)
        val groupBook = Book(bookUrl = "group-book", name = "Group book", group = 2L)
        database.bookGroupDao.insert(BookGroup(groupId = 2L, isPrivate = true))
        database.bookDao.insert(publicBook, privateBook, groupBook)
        database.readRecordDao.insert(
            ReadRecord(bookName = publicBook.name, lastRead = 1),
            ReadRecord(bookName = privateBook.name, lastRead = 2),
            ReadRecord(bookName = groupBook.name, lastRead = 3),
            ReadRecord(bookName = "Removed book", lastRead = 4),
        )

        val dashboard = HomeDashboardRepository(database.readRecordDao, SettingsRepository())
        val recent = dashboard.observeRecentBooks(7).first()

        assertEquals(
            listOf(null to false, groupBook.bookUrl to true, privateBook.bookUrl to true, publicBook.bookUrl to false),
            recent.map { it.bookUrl to it.isPrivate },
        )
    }

    @Test
    fun `homepage template uses configured goal and aggregates reading time by day`() = runBlocking {
        val dashboard = HomeDashboardRepository(database.readRecordDao, SettingsRepository())
        dashboard.updateDailyGoal(55)
        database.readRecordDao.insertDetail(
            ReadRecordDetail("phone", "First", "", "2026-10-09", readTime = 20 * 60_000L),
        )
        database.readRecordDao.insertDetail(
            ReadRecordDetail("phone", "Second", "", "2026-10-09", readTime = 35 * 60_000L),
        )
        database.readRecordDao.insertDetail(
            ReadRecordDetail("phone", "First", "", "2026-10-10", readTime = 40 * 60_000L),
        )
        val builder = HtmlTemplatePayloadBuilder(dashboard, repository, BookmarkRepository(database.bookmarkDao))
        val payload = JsonParser.parseString(builder.build()).asJsonObject
        val statistics = payload.getAsJsonObject("statistics")

        assertEquals(55, payload.getAsJsonObject("goal").get("goalMinutes").asInt)
        assertEquals(55, statistics.get("maxDayReadMinutes").asInt)
        assertEquals("2026-10-09", statistics.get("maxDayReadSecondsDate").asString)
    }

    @Test
    fun `homepage template notes only include bookmarks from confirmed public books`() = runBlocking {
        val dashboard = HomeDashboardRepository(database.readRecordDao, SettingsRepository())
        database.bookGroupDao.insert(BookGroup(groupId = 2L, isPrivate = true))
        database.bookDao.insert(
            Book(bookUrl = "public", name = "Public", author = "Author"),
            Book(bookUrl = "private", name = "Private", author = "Author", isPrivate = true),
            Book(bookUrl = "group-private", name = "Group private", group = 2L),
            Book(bookUrl = "shared-name", name = "Ambiguous", author = "Author"),
            Book(bookUrl = "shared-name-private", name = "Ambiguous", author = "Author", isPrivate = true),
        )
        database.bookmarkDao.insert(
            Bookmark(time = 1, bookName = "Public", bookAuthor = "Author", content = "Visible"),
            Bookmark(time = 2, bookName = "Private", bookAuthor = "Author", content = "Private note"),
            Bookmark(time = 3, bookUrl = "group-private", bookName = "Old title", content = "Group note"),
            Bookmark(time = 4, bookName = "Former book", content = "Unknown note"),
            Bookmark(time = 5, bookUrl = "shared-name", bookName = "Ambiguous", bookAuthor = "Author"),
        )
        val bookmarks = BookmarkRepository(database.bookmarkDao)
        val builder = HtmlTemplatePayloadBuilder(dashboard, repository, bookmarks)
        val payload = JsonParser.parseString(builder.build()).asJsonObject

        assertEquals(1L, bookmarks.getLatestForHomepageTemplate()?.time)
        assertEquals(1, bookmarks.countForHomepageTemplate())
        assertEquals("Visible", payload.getAsJsonObject("note").get("content").asString)
        assertEquals(1, payload.getAsJsonObject("statistics").get("noteCount").asInt)
    }

    @Test
    fun `homepage HTML requires explicit boolean consent`() {
        assertEquals(false, htmlReadingDataAllowed(null))
        assertEquals(false, htmlReadingDataAllowed("invalid"))
        assertEquals(false, htmlReadingDataAllowed("""{"allowReadingData":"true"}"""))
        assertEquals(true, htmlReadingDataAllowed("""{"allowReadingData":true}"""))
    }

    @Test
    fun `legacy bookshelf section does not change the other dashboard selections`() = runBlocking {
        val settings = SettingsRepository()
        val dashboard = HomeDashboardRepository(database.readRecordDao, settings)
        val existing = setOf(HomeDashboardSection.RecentBook, HomeDashboardSection.RecentBooks)
        dashboard.updateVisibleSections(existing)
        assertEquals(existing, dashboard.observeVisibleSections().first())

        settings.updatePreference(
            LocalPreferencesKeys.HOME_DASHBOARD_SECTIONS,
            "recent_book,recent_books,dimensional_bookshelf",
        )
        assertEquals(existing, dashboard.observeVisibleSections().first())

        settings.updatePreference(LocalPreferencesKeys.HOME_DASHBOARD_SECTIONS, "dimensional_bookshelf")
        assertEquals(emptySet<HomeDashboardSection>(), dashboard.observeVisibleSections().first())
    }

    @Test
    fun `per book recording switch persists without changing progress or affecting another copy`() = runBlocking {
        repository.setReadRecordEnabled(true)
        val first = Book(bookUrl = "https://first.example/book", name = targetName, author = author,
            durChapterIndex = 7, durChapterPos = 43)
        val second = first.copy(bookUrl = "https://second.example/book")
        database.bookDao.insert(first, second)
        val books = BookRepository(database.bookDao, database.bookChapterDao, database)
        val disabled = books.setReadRecordDisabled(first.bookUrl, true)!!
        assertEquals(true, disabled.disableReadRecord)
        assertEquals(7, disabled.durChapterIndex)
        assertEquals(43, disabled.durChapterPos)
        repository.saveReadSession(session(first.bookUrl, 1_000, 1_200))
        repository.saveReadSession(session(second.bookUrl, 2_000, 2_300))
        assertEquals(listOf(second.bookUrl), database.readRecordDao.allSession.map { it.bookUrl })
        assertEquals(false, books.setReadRecordDisabled(first.bookUrl, false)!!.disableReadRecord)
        repository.saveReadSession(session(first.bookUrl, 3_000, 3_200))
        assertEquals(2, database.readRecordDao.allSession.size)
        assertEquals(500L, repository.getBookReadTime(targetName, author).first())
    }

    @Test
    fun `merge accumulates target and source sessions`() = runBlocking {
        mergeAndAssert(targetSessionDuration = 100, sourceSessionDuration = 200)
    }

    @Test
    fun `merge keeps source legacy duration`() = runBlocking {
        mergeAndAssert(targetSessionDuration = 100, sourceLegacyTime = 200)
    }

    @Test
    fun `merge keeps target legacy duration`() = runBlocking {
        mergeAndAssert(targetLegacyTime = 100, sourceSessionDuration = 200)
    }

    @Test
    fun `repeating an independent merge does not add time again`() = runBlocking {
        val source = insertRecord(sourceName, 200)
        insertRecord(targetName, 100)

        repository.mergeIndependentReadRecordsInto(targetRecord(), listOf(source))
        repository.mergeIndependentReadRecordsInto(targetRecord(), listOf(source))

        assertEquals(300L, targetReadTime())
        assertNull(database.readRecordDao.getReadRecord(deviceId, sourceName, author))
    }

    @Test
    fun `cross device merge moves sessions and removes source records`() = runBlocking {
        val targetDevice = "target-device"
        val sourceDevice = "source-device"
        database.readRecordDao.insert(ReadRecord(targetDevice, targetName, author, 100, 2_000))
        val source = ReadRecord(sourceDevice, sourceName, author, 200, 1_000)
        database.readRecordDao.insert(source)
        database.readRecordDao.insertSession(ReadRecordSession(deviceId = sourceDevice, bookName = sourceName, bookAuthor = author, startTime = 3_000, endTime = 3_200, words = 10))

        repository.mergeIndependentReadRecordsInto(ReadRecord("", targetName, author), listOf(source))

        assertEquals(300L, database.readRecordDao.getReadRecord(targetDevice, targetName, author)?.readTime)
        assertEquals(1, database.readRecordDao.getSessionsByBook(targetDevice, targetName, author).size)
        assertNull(database.readRecordDao.getReadRecord(sourceDevice, sourceName, author))
    }

    @Test
    fun `synchronized session copies are only counted once in details`() = runBlocking {
        val targetDevice = "target-device"
        val sourceDevice = "source-device"
        val date = "1970-01-01"
        database.readRecordDao.insert(ReadRecord(targetDevice, targetName, author, 200, 2_000))
        database.readRecordDao.insert(ReadRecord(sourceDevice, sourceName, author, 200, 1_000))
        database.readRecordDao.insertSession(ReadRecordSession(deviceId = targetDevice, bookName = targetName, bookAuthor = author, startTime = 3_000, endTime = 3_200, words = 10))
        database.readRecordDao.insertSession(ReadRecordSession(deviceId = sourceDevice, bookName = sourceName, bookAuthor = author, startTime = 3_000, endTime = 3_200, words = 10))
        database.readRecordDao.insertDetail(ReadRecordDetail(targetDevice, targetName, author, date, 200, 10, 3_000, 3_200))
        database.readRecordDao.insertDetail(ReadRecordDetail(sourceDevice, sourceName, author, date, 200, 10, 3_000, 3_200))

        repository.mergeIndependentReadRecordsInto(ReadRecord("", targetName, author), listOf(ReadRecord(sourceDevice, sourceName, author)))

        val detail = database.readRecordDao.getDetail(targetDevice, targetName, author, date)
        assertEquals(200L, detail?.readTime)
        assertEquals(10L, detail?.readWords)
        assertEquals(1, database.readRecordDao.getSessionsByBook(targetDevice, targetName, author).size)
        assertNull(database.readRecordDao.getDetail(sourceDevice, sourceName, author, date))
    }

    @Test
    fun `repair duplicate sessions removes orphaned duplicate totals`() = runBlocking {
        val targetDevice = "target-device"
        val sourceDevice = "source-device"
        val date = "1970-01-01"
        val session = ReadRecordSession(
            deviceId = targetDevice,
            bookName = targetName,
            bookAuthor = author,
            startTime = 3_000,
            endTime = 3_200,
            words = 10,
        )
        database.readRecordDao.insert(ReadRecord(targetDevice, targetName, author, 200, 2_000))
        database.readRecordDao.insert(ReadRecord(sourceDevice, targetName, author, 200, 2_000))
        database.readRecordDao.insertSession(session)
        database.readRecordDao.insertSession(session.copy(deviceId = sourceDevice))
        database.readRecordDao.insertDetail(ReadRecordDetail(targetDevice, targetName, author, date, 200, 10, 3_000, 3_200))
        database.readRecordDao.insertDetail(ReadRecordDetail(sourceDevice, targetName, author, date, 200, 10, 3_000, 3_200))

        assertEquals(1, repository.repairDuplicateSessions())

        assertEquals(200L, database.readRecordDao.getReadRecord(targetDevice, targetName, author)?.readTime)
        assertNull(database.readRecordDao.getReadRecord(sourceDevice, targetName, author))
        assertEquals(200L, database.readRecordDao.getDetail(targetDevice, targetName, author, date)?.readTime)
        assertNull(database.readRecordDao.getDetail(sourceDevice, targetName, author, date))
    }

    @Test
    fun `repair duplicate sessions keeps legacy duration on orphaned device`() = runBlocking {
        val targetDevice = "target-device"
        val sourceDevice = "source-device"
        val date = "1970-01-01"
        val session = ReadRecordSession(
            deviceId = targetDevice,
            bookName = targetName,
            bookAuthor = author,
            startTime = 3_000,
            endTime = 3_200,
            words = 10,
        )
        // sourceDevice 的汇总时长 = 副本 session 200 + 旧版历史 legacy 100，
        // 修复去重后 session 副本被保留在 targetDevice，sourceDevice 应只剩 legacy。
        database.readRecordDao.insert(ReadRecord(targetDevice, targetName, author, 200, 2_000))
        database.readRecordDao.insert(ReadRecord(sourceDevice, targetName, author, 300, 2_000))
        database.readRecordDao.insertSession(session)
        database.readRecordDao.insertSession(session.copy(deviceId = sourceDevice))
        database.readRecordDao.insertDetail(ReadRecordDetail(targetDevice, targetName, author, date, 200, 10, 3_000, 3_200))
        database.readRecordDao.insertDetail(ReadRecordDetail(sourceDevice, targetName, author, date, 300, 10, 3_000, 3_200))

        assertEquals(1, repository.repairDuplicateSessions())

        assertEquals(200L, database.readRecordDao.getReadRecord(targetDevice, targetName, author)?.readTime)
        assertEquals(100L, database.readRecordDao.getReadRecord(sourceDevice, targetName, author)?.readTime)
        assertEquals(200L, database.readRecordDao.getDetail(targetDevice, targetName, author, date)?.readTime)
        assertEquals(100L, database.readRecordDao.getDetail(sourceDevice, targetName, author, date)?.readTime)
    }

    @Test
    fun `deleting the last aggregate detail removes session-backed total`() = runBlocking {
        val date = "1970-01-01"
        val record = ReadRecord(deviceId, targetName, author, 200, 1_200)
        val session = ReadRecordSession(
            deviceId = deviceId,
            bookName = targetName,
            bookAuthor = author,
            startTime = 1_000,
            endTime = 1_200,
            words = 10,
        )
        database.readRecordDao.insert(record)
        database.readRecordDao.insertSession(session)
        database.readRecordDao.insertDetail(ReadRecordDetail(deviceId, targetName, author, date, 200, 10, 1_000, 1_200))

        repository.deleteDetail(database.readRecordDao.getDetail(deviceId, targetName, author, date)!!)

        assertNull(database.readRecordDao.getReadRecord(deviceId, targetName, author))
        assertNull(database.readRecordDao.getDetail(deviceId, targetName, author, date))
        assertEquals(0, database.readRecordDao.getSessionsByBook(deviceId, targetName, author).size)
    }

    @Test
    fun `deleting the last session preserves legacy total only`() = runBlocking {
        val date = "1970-01-01"
        val record = ReadRecord(deviceId, targetName, author, 300, 1_200)
        val session = ReadRecordSession(
            deviceId = deviceId,
            bookName = targetName,
            bookAuthor = author,
            startTime = 1_000,
            endTime = 1_200,
            words = 10,
        )
        database.readRecordDao.insert(record)
        database.readRecordDao.insertSession(session)
        database.readRecordDao.insertDetail(ReadRecordDetail(deviceId, targetName, author, date, 200, 10, 1_000, 1_200))

        repository.deleteSession(session)

        assertEquals(100L, database.readRecordDao.getReadRecord(deviceId, targetName, author)?.readTime)
        assertNull(database.readRecordDao.getDetail(deviceId, targetName, author, date))
        assertEquals(0, database.readRecordDao.getSessionsByBook(deviceId, targetName, author).size)
    }

    @Test
    fun `deleting one timeline session keeps other sessions for the same book`() = runBlocking {
        val first = session(bookUrl = "https://book.example", start = 1_000, end = 11_000)
        val second = session(bookUrl = "https://book.example", start = 1_311_000, end = 1_321_000)
        val third = session(bookUrl = "https://book.example", start = 2_621_000, end = 2_631_000)
        repository.saveReadSession(first)
        repository.saveReadSession(second)
        repository.saveReadSession(third)

        assertEquals(true, repository.deleteSession(first))

        val remaining = database.readRecordDao.getSessionsByBook(deviceId, targetName, author)
        assertEquals(2, remaining.size)
        assertEquals(setOf(1_311_000L, 2_621_000L), remaining.map { it.startTime }.toSet())
    }

    @Test
    fun `deleting a merged timeline item removes only its continuous session group`() = runBlocking {
        val first = session(bookUrl = "https://book.example", start = 1_000, end = 11_000)
        val second = session(bookUrl = "https://book.example", start = 21_000, end = 31_000)
        val separate = session(bookUrl = "https://book.example", start = 1_431_000, end = 1_441_000)
        repository.saveReadSession(first)
        repository.saveReadSession(second)
        repository.saveReadSession(separate)

        val mergedDisplayItem = database.readRecordDao.allSession.first { it.startTime == first.startTime }
            .copy(endTime = second.endTime)
        // 时间线保留首段的行 ID，但展示用 endTime 与数据库首段不同。
        assertEquals(true, mergedDisplayItem.id > 0L)
        assertEquals(true, mergedDisplayItem.endTime != first.endTime)
        assertEquals(true, repository.deleteSession(mergedDisplayItem))

        val remaining = database.readRecordDao.getSessionsByBook(deviceId, targetName, author)
        assertEquals(listOf(1_431_000L), remaining.map { it.startTime })
    }

    @Test
    fun `cross midnight session splits daily read time without splitting the session`() = runBlocking {
        val zone = ZoneId.systemDefault()
        val midnight = ZonedDateTime.of(2026, 9, 23, 0, 0, 0, 0, zone).toInstant().toEpochMilli()
        val record = session(bookUrl = "https://book.example", start = midnight - 120_000, end = midnight + 480_000)

        repository.saveReadSession(record)

        val previousDay = java.time.Instant.ofEpochMilli(record.startTime).atZone(zone).toLocalDate().toString()
        val nextDay = java.time.Instant.ofEpochMilli(record.endTime).atZone(zone).toLocalDate().toString()
        assertEquals(120_000L, database.readRecordDao.getDetail(deviceId, targetName, author, previousDay)?.readTime)
        assertEquals(480_000L, database.readRecordDao.getDetail(deviceId, targetName, author, nextDay)?.readTime)
        assertEquals(midnight, database.readRecordDao.getDetail(deviceId, targetName, author, nextDay)?.firstReadTime)
        assertEquals(record.endTime, database.readRecordDao.getDetail(deviceId, targetName, author, nextDay)?.lastReadTime)
        assertEquals(1, database.readRecordDao.getSessionsByBook(deviceId, targetName, author).size)
    }

    @Test
    fun `deleting cross midnight session clears both daily details`() = runBlocking {
        val zone = ZoneId.systemDefault()
        val midnight = ZonedDateTime.of(2026, 9, 24, 0, 0, 0, 0, zone).toInstant().toEpochMilli()
        val record = session(bookUrl = "https://book.example", start = midnight - 120_000, end = midnight + 480_000)
        repository.saveReadSession(record)

        assertEquals(true, repository.deleteSession(database.readRecordDao.allSession.single()))

        assertEquals(0, database.readRecordDao.allDetail.size)
        assertEquals(0, database.readRecordDao.allSession.size)
    }

    @Test
    fun `coexisting copies are timed independently while the work total is their sum`() =
        runBlocking {
            val copyA = "https://a.example/book"
            val copyB = "https://b.example/book"
            repository.saveReadSession(session(bookUrl = copyA, start = 1_000, end = 1_200))
            repository.saveReadSession(session(bookUrl = copyB, start = 2_000, end = 2_300))

            assertEquals(200L, repository.getBookCopyReadTime(copyA, targetName, author).first())
            assertEquals(300L, repository.getBookCopyReadTime(copyB, targetName, author).first())
            // 作品维度 = 两个副本之和
            assertEquals(500L, repository.getBookReadTime(targetName, author).first())
        }

    @Test
    fun `copy without owned session falls back to unowned legacy sessions`() = runBlocking {
        val copyA = "https://a.example/book"
        database.readRecordDao.insertSession(session(bookUrl = "", start = 1_000, end = 1_200))

        assertEquals(200L, repository.getBookCopyReadTime(copyA, targetName, author).first())
    }

    @Test
    fun `unowned legacy sessions leave both copies once a second copy exists`() = runBlocking {
        val copyA = "https://a.example/book"
        val copyB = "https://b.example/book"
        // 走 saveReadSession，让汇总记录（作品维度）与会话一起建立
        repository.saveReadSession(session(bookUrl = "", start = 1_000, end = 1_200))
        database.bookDao.insert(Book(bookUrl = copyA, name = targetName, author = author))

        // 作品只有一个副本时，未归属的历史时长算在它头上，避免升级后凭空消失
        assertEquals(200L, repository.getBookCopyReadTime(copyA, targetName, author).first())

        // 共存出第二个副本后，谁都不再显示，避免同一段历史在两个副本里各出现一次
        database.bookDao.insert(Book(bookUrl = copyB, name = targetName, author = author))
        assertEquals(0L, repository.getBookCopyReadTime(copyA, targetName, author).first())
        assertEquals(0L, repository.getBookCopyReadTime(copyB, targetName, author).first())
        // 作品维度始终保留这段历史
        assertEquals(200L, repository.getBookReadTime(targetName, author).first())
    }

    @Test
    fun `migrating a copy moves its sessions without doubling the total`() = runBlocking {
        val oldBook = Book(bookUrl = "https://old.example/book", name = targetName, author = author)
        val newBook = Book(bookUrl = "https://new.example/book", name = targetName, author = author)
        database.readRecordDao.insertSession(
            session(
                bookUrl = oldBook.bookUrl,
                start = 1_000,
                end = 1_200
            )
        )
        database.readRecordDao.insert(ReadRecord(deviceId, targetName, author, 200, 1_200))

        database.withTransaction { repository.reassignBookReadSessions(oldBook, newBook) }

        assertEquals(
            200L,
            repository.getBookCopyReadTime(newBook.bookUrl, targetName, author).first()
        )
        assertEquals(
            0L,
            repository.getBookCopyReadTime(oldBook.bookUrl, targetName, author).first()
        )
        assertEquals(
            200L,
            database.readRecordDao.getReadRecord(deviceId, targetName, author)?.readTime
        )
    }

    @Test
    fun `migrating to a renamed book moves the total instead of keeping an orphan`() = runBlocking {
        val oldBook = Book(bookUrl = "https://old.example/book", name = targetName, author = author)
        val newBook = Book(bookUrl = "https://new.example/book", name = sourceName, author = author)
        val date = "1970-01-01"
        database.readRecordDao.insertSession(
            session(
                bookUrl = oldBook.bookUrl,
                start = 1_000,
                end = 1_200
            )
        )
        database.readRecordDao.insert(ReadRecord(deviceId, targetName, author, 200, 1_200))
        database.readRecordDao.insertDetail(
            ReadRecordDetail(deviceId, targetName, author, date, 200, 10, 1_000, 1_200)
        )

        database.withTransaction { repository.reassignBookReadSessions(oldBook, newBook) }

        assertEquals(
            200L,
            repository.getBookCopyReadTime(newBook.bookUrl, sourceName, author).first()
        )
        assertNull(database.readRecordDao.getReadRecord(deviceId, targetName, author))
        assertNull(database.readRecordDao.getDetail(deviceId, targetName, author, date))
        assertEquals(
            200L,
            database.readRecordDao.getReadRecord(deviceId, sourceName, author)?.readTime
        )
        assertEquals(
            200L,
            database.readRecordDao.getDetail(deviceId, sourceName, author, date)?.readTime
        )
    }

    private fun session(
        bookUrl: String,
        start: Long,
        end: Long,
    ) = ReadRecordSession(
        deviceId = deviceId,
        bookName = targetName,
        bookAuthor = author,
        bookUrl = bookUrl,
        startTime = start,
        endTime = end,
        words = 10,
    )

    private suspend fun mergeAndAssert(targetSessionDuration: Long = 0, sourceSessionDuration: Long = 0, targetLegacyTime: Long = 0, sourceLegacyTime: Long = 0) {
        val source = insertRecord(sourceName, sourceSessionDuration + sourceLegacyTime, sourceSessionDuration)
        insertRecord(targetName, targetSessionDuration + targetLegacyTime, targetSessionDuration)
        repository.mergeIndependentReadRecordsInto(targetRecord(), listOf(source))
        assertEquals(300L, targetReadTime())
        assertNull(database.readRecordDao.getReadRecord(deviceId, sourceName, author))
    }

    private suspend fun insertRecord(name: String, readTime: Long, sessionDuration: Long = 0): ReadRecord {
        val record = ReadRecord(deviceId, name, author, readTime, 1_000)
        database.readRecordDao.insert(record)
        if (sessionDuration > 0) {
            val start = if (name == sourceName) 2_000L else 1_000L
            database.readRecordDao.insertSession(ReadRecordSession(deviceId = deviceId, bookName = name, bookAuthor = author, startTime = start, endTime = start + sessionDuration, words = 10))
        }
        return record
    }

    private suspend fun targetReadTime() = database.readRecordDao.getReadRecord(deviceId, targetName, author)?.readTime ?: -1
    private fun targetRecord() = ReadRecord(deviceId, targetName, author)

    private companion object {
        const val deviceId = "device"
        const val author = "author"
        const val targetName = "target"
        const val sourceName = "source"
    }
}
