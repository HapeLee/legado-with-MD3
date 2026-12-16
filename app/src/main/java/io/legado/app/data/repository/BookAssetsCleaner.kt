package io.legado.app.data.repository

import androidx.room.withTransaction
import io.legado.app.data.AppDatabase
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.help.readaloud.playback.ReadAloudAudioStore
import io.legado.app.model.ReadBook

/**
 * 删书级联：把带 `bookUrl` 的书级派生表一次性清干净。
 *
 * 背景：删书原先只删 `books` 与 `chapters`，其余表靠 `bookUrl` 关联，残留会在同 URL 重导入后
 * 命中新书（典型表现是角色分配沿用了旧书，读到某个角色时声音不对）。
 *
 * 事务边界：所有表在同一个 [androidx.room.withTransaction] 里删完，中途失败整体回滚，
 * 不留「书删了、分配还在」的半截状态。事务内只调挂起查询——阻塞 DAO 会被 Room 的
 * `assertNotSuspendingTransaction` 直接拒绝。
 */
class BookAssetsCleaner(
    private val database: AppDatabase,
) {

    /** 自带事务，给不在事务里的调用方用。 */
    suspend fun deleteWithTransaction(bookUrls: Collection<String>) {
        if (bookUrls.isEmpty()) return
        database.withTransaction { deleteInTransaction(bookUrls) }
    }

    /** 调用方已持有事务时用这个。 */
    suspend fun deleteInTransaction(bookUrls: Collection<String>) {
        bookUrls.forEach { bookUrl ->
            database.bookChapterDao.delByBook(bookUrl)
            database.aiArtifactDao.deleteForBook(bookUrl)
            database.bgmSceneDao.deleteForBook(bookUrl)
            database.bookCastMemoryDao.delete(bookUrl)
            database.bookContentProcessDao.deleteForBook(bookUrl)
            database.bookKnowledgeDao.deleteProfilesForBook(bookUrl)
            database.bookKnowledgeDao.deleteEventsForBook(bookUrl)
            database.bookKnowledgeDao.deleteRelationsForBook(bookUrl)
            database.bookKnowledgeDao.deleteKnowledgeForBook(bookUrl)
            database.bookKnowledgeDao.deleteOutlineForBook(bookUrl)
            database.bookmarkDao.deleteForBook(bookUrl)
            database.bookMarkingDao.deleteForBook(bookUrl)
            database.castCharacterDao.deleteForBook(bookUrl)
            database.chapterRoleAssignmentDao.deleteForBook(bookUrl)
            database.chapterSpeechDao.deleteSegmentsForBook(bookUrl)
            database.chapterSpeechDao.deleteAnalysesForBook(bookUrl)
            database.readAloudAudioDownloadDao.deleteForBook(bookUrl)
            database.readAloudVoiceDao.deleteBindingsForBook(bookUrl)
        }
    }
}

/**
 * 删除一本书的完整持久数据：章节、`books` 行、全部 `bookUrl` 派生表，以及下载区音频目录。
 *
 * 所有删书路径（书架多选、书籍详情、阅读页移除、Web API、漫画临时书、备份恢复清理等）
 * 都应该走这里或 [DeleteBooksUseCase]；只有「同一 bookUrl 的书替换」（换源/同步）
 * 才直接删行 [Book.delete]，因为派生数据要留给替换后的新行继续用。
 */
suspend fun deleteBooksCompletely(
    books: Collection<Book>,
    database: AppDatabase = appDb,
) {
    if (books.isEmpty()) return
    books.forEach { book ->
        if (ReadBook.isCurrentBook(book.bookUrl)) {
            ReadBook.clearCurrentBook()
        }
    }
    val urls = books.map { it.bookUrl }
    database.withTransaction {
        BookAssetsCleaner(database).deleteInTransaction(urls)
        database.bookDao.delete(*books.toTypedArray())
    }
    urls.forEach { ReadAloudAudioStore.deleteAudioDir(it) }
}
