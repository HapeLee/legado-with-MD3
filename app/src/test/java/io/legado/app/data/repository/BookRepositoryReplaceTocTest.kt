package io.legado.app.data.repository

import android.app.Application
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.support.InMemoryAppDatabaseFixture
import kotlinx.coroutines.runBlocking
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

/**
 * 目录整表替换的事务语义。
 *
 * 这是 F01 的核心理由：以前每个刷新入口各写一遍 delete + insert，进程死在中间就会留下
 * 「书还在、章节一条不剩」。这里不模拟杀进程，而是让 insert 在事务里抛错——效果等价，
 * 且可重复。
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [26])
class BookRepositoryReplaceTocTest {

    private lateinit var fixture: InMemoryAppDatabaseFixture
    private lateinit var repository: BookRepository
    private val db get() = fixture.database

    @Before
    fun setUp() {
        fixture = InMemoryAppDatabaseFixture(RuntimeEnvironment.getApplication())
        repository = BookRepository(db.bookDao, db.bookChapterDao, db)
    }

    @After
    fun tearDown() {
        fixture.close()
    }

    private fun book(url: String, name: String = "书") = Book(
        bookUrl = url,
        name = name,
        author = "作者",
        origin = "https://example.com/source",
        totalChapterNum = 3,
    )

    private fun chapters(url: String, count: Int = 3, tag: String = "") =
        (1..count).map { index ->
            BookChapter(
                url = "$url/$tag$index",
                title = "$tag$index 章",
                bookUrl = url,
                index = index - 1,
            )
        }

    /** 事务里抛错必须整段回滚：旧章节与书籍行都保持原样。 */
    @Test
    fun insertFailureRollsBackChaptersAndBook() = runBlocking {
        val old = book("u1")
        db.bookDao.insert(old)
        db.bookChapterDao.insert(*chapters("u1").toTypedArray())

        // 一条挂在不存在书籍上的章节：外键冲突，insert 抛错
        val broken = chapters("u1") +
            BookChapter(url = "orphan", title = "孤儿", bookUrl = "missing", index = 9)
        val result = runCatching {
            repository.replaceToc(old.copy(), old.copy(name = "改名"), broken)
        }

        assertTrue("外键冲突应当让事务失败", result.isFailure)
        assertEquals(3, db.bookChapterDao.getChapterCount("u1"))
        assertEquals("书", db.bookDao.getBook("u1")?.name)
    }

    /** URL 变了：旧 URL 的书籍行与章节一起清掉，新 URL 挂上新行与新目录。 */
    @Test
    fun urlChangeMovesBookAndChapters() = runBlocking {
        val old = book("u1")
        db.bookDao.insert(old)
        db.bookChapterDao.insert(*chapters("u1").toTypedArray())

        val new = old.copy(bookUrl = "u2", name = "新书", totalChapterNum = 2)
        repository.replaceToc(old, new, chapters("u2", count = 2))

        assertNull(db.bookDao.getBook("u1"))
        assertEquals("新书", db.bookDao.getBook("u2")?.name)
        assertEquals(0, db.bookChapterDao.getChapterCount("u1"))
        assertEquals(2, db.bookChapterDao.getChapterCount("u2"))
    }

    /** 书籍字段没变时不写 books 表：一次刷新不该让书架整屏重查重排。 */
    @Test
    fun unchangedBookDoesNotRewriteBooksRow() = runBlocking {
        val inMemory = book("u1", name = "内存里的名")
        db.bookDao.insert(inMemory.copy(name = "库里的名"))

        repository.replaceToc(inMemory.copy(), inMemory, chapters("u1"))

        assertEquals("库里的名", db.bookDao.getBook("u1")?.name)
    }

    /** 字段有变化时照常写回，但不动 URL。 */
    @Test
    fun changedBookUpdatesRowInPlace() = runBlocking {
        val old = book("u1")
        db.bookDao.insert(old)

        repository.replaceToc(old, old.copy(name = "新名"), chapters("u1"))

        val stored = db.bookDao.getBook("u1")
        assertEquals("新名", stored?.name)
        assertEquals("u1", stored?.bookUrl)
        assertEquals(3, db.bookChapterDao.getChapterCount("u1"))
    }
}
