package io.legado.app.data.repository

import android.app.Application
import io.legado.app.data.entities.Book
import io.legado.app.support.InMemoryAppDatabaseFixture
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [26])
class BookRepositoryReadingProgressTest {

    @Test
    fun detailsSavePreservesThePersistedProgressOfTheSameCopy() = runBlocking {
        InMemoryAppDatabaseFixture(RuntimeEnvironment.getApplication()).use { fixture ->
            val db = fixture.database
            val repository = BookRepository(db.bookDao, db.bookChapterDao, db)
            val first = Book(
                bookUrl = "https://example.test/first",
                name = "Same title",
                author = "Same author",
                durChapterIndex = 7,
                durChapterPos = 210,
                durChapterTitle = "First copy chapter",
                durChapterTime = 200L,
            )
            val second = first.copy(
                bookUrl = "https://example.test/second",
                durChapterIndex = 2,
                durChapterPos = 45,
                durChapterTitle = "Second copy chapter",
                durChapterTime = 100L,
            )
            db.bookDao.insert(first, second)
            val details = second.copy(
                durChapterIndex = 0,
                durChapterPos = 0,
                durChapterTitle = null,
                durChapterTime = 0L,
                remark = "Updated details",
            )

            repository.savePreservingReadingProgress(details)

            val saved = requireNotNull(db.bookDao.getBook(second.bookUrl))
            assertEquals(second.durChapterIndex, saved.durChapterIndex)
            assertEquals(second.durChapterPos, saved.durChapterPos)
            assertEquals(second.durChapterTitle, saved.durChapterTitle)
            assertEquals(second.durChapterTime, saved.durChapterTime)
            assertEquals("Updated details", saved.remark)
            assertEquals(first.durChapterPos, db.bookDao.getBook(first.bookUrl)?.durChapterPos)
        }
    }

    @Test
    fun savingANewCopyKeepsItsOwnInitialProgress() = runBlocking {
        InMemoryAppDatabaseFixture(RuntimeEnvironment.getApplication()).use { fixture ->
            val db = fixture.database
            val repository = BookRepository(db.bookDao, db.bookChapterDao, db)
            val existing = Book(
                bookUrl = "https://example.test/existing",
                name = "Same title",
                durChapterIndex = 7,
                durChapterPos = 210,
                durChapterTitle = "Existing copy chapter",
                durChapterTime = 200L,
            )
            db.bookDao.insert(existing)
            val newCopy = Book(
                bookUrl = "file:///another.txt",
                name = existing.name,
                durChapterIndex = 1,
                durChapterPos = 30,
                durChapterTitle = "New copy chapter",
                durChapterTime = 100L,
            )

            repository.savePreservingReadingProgress(newCopy)

            val saved = requireNotNull(db.bookDao.getBook(newCopy.bookUrl))
            assertEquals(1, saved.durChapterIndex)
            assertEquals(30, saved.durChapterPos)
            assertEquals("New copy chapter", saved.durChapterTitle)
            assertEquals(100L, saved.durChapterTime)
        }
    }
}
