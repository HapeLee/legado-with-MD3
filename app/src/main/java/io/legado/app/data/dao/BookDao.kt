package io.legado.app.data.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import io.legado.app.constant.BookType
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookGroup
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.ShelfBookSummary
import io.legado.app.domain.model.CacheableBook
import io.legado.app.domain.model.PrivateBookFacts
import io.legado.app.help.book.isNotShelf
import io.legado.app.ui.main.bookshelf.BookShelfItem
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

data class GroupBookCount(
    val groupId: Long,
    val count: Int
)

internal const val PRIVATE_GROUP_MASK =
    "(SELECT COALESCE(SUM(groupId), 0) FROM book_groups WHERE groupId > 0 AND isPrivate = 1)"

private const val PUBLIC_GROUP_MASK =
    "(SELECT COALESCE(SUM(groupId), 0) FROM book_groups WHERE groupId > 0 AND isPrivate = 0)"

private const val PUBLIC_BOOK_FILTER =
    "(`group` = 0 OR (`group` & $PRIVATE_GROUP_MASK) = 0)"

@Dao
interface BookDao {

    @Query("UPDATE books SET disableReadRecord = :disabled WHERE bookUrl = :bookUrl")
    fun setReadRecordDisabled(bookUrl: String, disabled: Boolean)

    fun flowByGroup(groupId: Long): Flow<List<Book>> {
        return when (groupId) {
            BookGroup.IdRoot -> flowRoot()
            BookGroup.IdAll -> flowAll()
            BookGroup.IdLocal -> flowLocal()
            BookGroup.IdAudio -> flowAudio()
            BookGroup.IdNetNone -> flowNetNoGroup()
            BookGroup.IdLocalNone -> flowLocalNoGroup()
            BookGroup.IdManga -> flowManga()
            BookGroup.IdVideo -> flowVideo()
            BookGroup.IdText -> flowText()
            BookGroup.IdError -> flowUpdateError()
            BookGroup.IdUnread -> flowUnread()
            BookGroup.IdReading -> flowReading()
            BookGroup.IdReadFinished -> flowReadFinished()
            BookGroup.IdReadFinishedUpdate -> flowReadFinishedUpdate()
            BookGroup.IdReadFinishedComplete -> flowReadFinishedComplete()
            else -> flowByUserGroup(groupId)
        }.map { list ->
            list.filterNot { it.isNotShelf }
        }
    }

    fun flowBookShelfByGroup(groupId: Long): Flow<List<BookShelfItem>> {
        return when (groupId) {
            BookGroup.IdRoot -> flowBookShelfRoot()
            BookGroup.IdAll -> flowBookShelf()
            BookGroup.IdLocal -> flowBookShelfLocal()
            BookGroup.IdAudio -> flowBookShelfAudio()
            BookGroup.IdNetNone -> flowBookShelfNetNoGroup()
            BookGroup.IdLocalNone -> flowBookShelfLocalNoGroup()
            BookGroup.IdManga -> flowBookShelfManga()
            BookGroup.IdVideo -> flowBookShelfVideo()
            BookGroup.IdText -> flowBookShelfText()
            BookGroup.IdError -> flowBookShelfUpdateError()
            BookGroup.IdUnread -> flowBookShelfUnread()
            BookGroup.IdReading -> flowBookShelfReading()
            BookGroup.IdReadFinished -> flowBookShelfReadFinished()
            BookGroup.IdReadFinishedUpdate -> flowBookShelfReadFinishedUpdate()
            BookGroup.IdReadFinishedComplete -> flowBookShelfReadFinishedComplete()
            else -> flowBookShelfByUserGroup(groupId)
        }.map { list ->
            list.filterNot { it.isNotShelf }
        }
    }

    @Query(
        """
        select * from books where type & ${BookType.text} > 0
        and type & ${BookType.local} = 0
        and ($PUBLIC_GROUP_MASK & `group`) = 0
        and $PUBLIC_BOOK_FILTER
        and (select show from book_groups where groupId = ${BookGroup.IdNetNone}) != 1
        """
    )
    fun flowRoot(): Flow<List<Book>>

    @Query(
        """
        SELECT 
            bookUrl,
            name,
            author,
            origin,
            originName,
            coverUrl,
            customCoverUrl,
            durChapterTitle,
            durChapterTime,
            durChapterPos,
            latestChapterTitle,
            latestChapterTime,
            lastCheckCount,
            lastCheckTime,
            totalChapterNum,
            durChapterIndex,
            type,
            `group`,
            `order`,
            canUpdate,
            ifnull(customIntro, ifnull(listIntro, intro)) as intro,
            kind,
            customTag,
            seriesId,
            seriesOrder,
            wordCount
        FROM books 
        where type & ${BookType.text} > 0
        and type & ${BookType.local} = 0
        and ($PUBLIC_GROUP_MASK & `group`) = 0
        and $PUBLIC_BOOK_FILTER
        and (select show from book_groups where groupId = ${BookGroup.IdNetNone}) != 1
        """
    )
    fun flowBookShelfRoot(): Flow<List<BookShelfItem>>

    @Query("SELECT * FROM books order by durChapterTime desc")
    fun flowAll(): Flow<List<Book>>

    @Query("SELECT * FROM books")
    suspend fun getAll(): List<Book>

    @Query(
        """
    SELECT 
        bookUrl,
        name,
        author,
        origin,
        originName,
        coverUrl,
        customCoverUrl,
        durChapterTitle,
        durChapterTime,
        durChapterPos,
        latestChapterTitle,
        latestChapterTime,
        lastCheckCount,
        lastCheckTime,
        totalChapterNum,
        durChapterIndex,
        type,
        `group`,
        `order`,
        canUpdate,
        ifnull(customIntro, ifnull(listIntro, intro)) as intro,
        kind,
        customTag,
        seriesId,
        seriesOrder,
        wordCount
    FROM books
    WHERE $PUBLIC_BOOK_FILTER
    ORDER BY durChapterTime DESC
"""
    )
    fun flowBookShelf(): Flow<List<BookShelfItem>>

    @Query("SELECT * FROM books WHERE type & ${BookType.audio} > 0")
    fun flowAudio(): Flow<List<Book>>

    @Query(
        """
        SELECT 
            bookUrl,
            name,
            author,
            origin,
            originName,
            coverUrl,
            customCoverUrl,
            durChapterTitle,
            durChapterTime,
            durChapterPos,
            latestChapterTitle,
            latestChapterTime,
            lastCheckCount,
            lastCheckTime,
            totalChapterNum,
            durChapterIndex,
            type,
            `group`,
            `order`,
            canUpdate,
            ifnull(customIntro, ifnull(listIntro, intro)) as intro,
            kind,
            customTag,
            seriesId,
            seriesOrder,
            wordCount
        FROM books
        WHERE type & ${BookType.audio} > 0
        AND $PUBLIC_BOOK_FILTER
        """
    )
    fun flowBookShelfAudio(): Flow<List<BookShelfItem>>

    @Query("SELECT * FROM books WHERE type & ${BookType.local} > 0")
    fun flowLocal(): Flow<List<Book>>

    /** [flowLocal] 的一次性查询（失效信号防抖后由 mapLatest 调用）。 */
    @Query("SELECT * FROM books WHERE type & ${BookType.local} > 0")
    suspend fun getLocal(): List<Book>

    /** 本地书排序指标计算所需的轻量投影（包含私密分组内的本地书，不拉取大文本简介）。 */
    @Query(
        """
        SELECT bookUrl
        FROM books
        WHERE type & ${BookType.local} > 0
          AND type & ${BookType.notShelf} = 0
        """
    )
    suspend fun getLocalShelfBookUrls(): List<String>

    @Query(
        """
        SELECT 
            bookUrl,
            name,
            author,
            origin,
            originName,
            coverUrl,
            customCoverUrl,
            durChapterTitle,
            durChapterTime,
            durChapterPos,
            latestChapterTitle,
            latestChapterTime,
            lastCheckCount,
            lastCheckTime,
            totalChapterNum,
            durChapterIndex,
            type,
            `group`,
            `order`,
            canUpdate,
            ifnull(customIntro, ifnull(listIntro, intro)) as intro,
            kind,
            customTag,
            seriesId,
            seriesOrder,
            wordCount
        FROM books 
        WHERE type & ${BookType.local} > 0
        AND $PUBLIC_BOOK_FILTER
        """
    )
    fun flowBookShelfLocal(): Flow<List<BookShelfItem>>

    @Query(
        """
        select * from books where type & ${BookType.audio} = 0 and type & ${BookType.video} = 0 and type & ${BookType.local} = 0
        and ((SELECT sum(groupId) FROM book_groups where groupId > 0) & `group`) = 0
        """
    )
    fun flowNetNoGroup(): Flow<List<Book>>

    @Query(
        """
        SELECT 
            bookUrl,
            name,
            author,
            origin,
            originName,
            coverUrl,
            customCoverUrl,
            durChapterTitle,
            durChapterTime,
            durChapterPos,
            latestChapterTitle,
            latestChapterTime,
            lastCheckCount,
            lastCheckTime,
            totalChapterNum,
            durChapterIndex,
            type,
            `group`,
            `order`,
            canUpdate,
            ifnull(customIntro, ifnull(listIntro, intro)) as intro,
            kind,
            customTag,
            seriesId,
            seriesOrder,
            wordCount
        FROM books 
        where type & ${BookType.audio} = 0 and type & ${BookType.video} = 0 and type & ${BookType.local} = 0
        and ($PUBLIC_GROUP_MASK & `group`) = 0
        and $PUBLIC_BOOK_FILTER
        """
    )
    fun flowBookShelfNetNoGroup(): Flow<List<BookShelfItem>>

    @Query(
        """
        select * from books where type & ${BookType.local} > 0
        and ((SELECT sum(groupId) FROM book_groups where groupId > 0) & `group`) = 0
        """
    )
    fun flowLocalNoGroup(): Flow<List<Book>>

    @Query(
        """
        SELECT 
            bookUrl,
            name,
            author,
            origin,
            originName,
            coverUrl,
            customCoverUrl,
            durChapterTitle,
            durChapterTime,
            durChapterPos,
            latestChapterTitle,
            latestChapterTime,
            lastCheckCount,
            lastCheckTime,
            totalChapterNum,
            durChapterIndex,
            type,
            `group`,
            `order`,
            canUpdate,
            ifnull(customIntro, ifnull(listIntro, intro)) as intro,
            kind,
            customTag,
            seriesId,
            seriesOrder,
            wordCount
        FROM books 
        where type & ${BookType.local} > 0
        and ($PUBLIC_GROUP_MASK & `group`) = 0
        and $PUBLIC_BOOK_FILTER
        """
    )
    fun flowBookShelfLocalNoGroup(): Flow<List<BookShelfItem>>

    @Query("SELECT * FROM books WHERE (`group` & :group) > 0")
    fun flowByUserGroup(group: Long): Flow<List<Book>>

    @Query(
        """
        SELECT 
            bookUrl,
            name,
            author,
            origin,
            originName,
            coverUrl,
            customCoverUrl,
            durChapterTitle,
            durChapterTime,
            durChapterPos,
            latestChapterTitle,
            latestChapterTime,
            lastCheckCount,
            lastCheckTime,
            totalChapterNum,
            durChapterIndex,
            type,
            `group`,
            `order`,
            canUpdate,
            ifnull(customIntro, ifnull(listIntro, intro)) as intro,
            kind,
            customTag,
            seriesId,
            seriesOrder,
            wordCount
        FROM books 
        WHERE (`group` & :group) > 0
        AND ((SELECT isPrivate FROM book_groups WHERE groupId = :group) = 1 OR $PUBLIC_BOOK_FILTER)
        """
    )
    fun flowBookShelfByUserGroup(group: Long): Flow<List<BookShelfItem>>

    @Query(
        "SELECT * FROM books WHERE name like '%'||:key||'%' or author like '%'||:key||'%' or originName like '%'||:key||'%'"
    )
    fun flowSearch(key: String): Flow<List<Book>>

    @Query(
        """
        SELECT 
            bookUrl,
            name,
            author,
            origin,
            originName,
            coverUrl,
            customCoverUrl,
            durChapterTitle,
            durChapterTime,
            durChapterPos,
            latestChapterTitle,
            latestChapterTime,
            lastCheckCount,
            lastCheckTime,
            totalChapterNum,
            durChapterIndex,
            type,
            `group`,
            `order`,
            canUpdate,
            ifnull(customIntro, ifnull(listIntro, intro)) as intro,
            kind,
            customTag,
            seriesId,
            seriesOrder,
            wordCount
        FROM books 
        WHERE (name like '%'||:key||'%' or author like '%'||:key||'%' or originName like '%'||:key||'%'
            or kind like '%'||:key||'%' or customTag like '%'||:key||'%')
        AND $PUBLIC_BOOK_FILTER
        """
    )
    fun flowBookShelfSearch(key: String): Flow<List<BookShelfItem>>

    @Query("SELECT * FROM books where type & ${BookType.updateError} > 0 order by durChapterTime desc")
    fun flowUpdateError(): Flow<List<Book>>

    @Query(
        """
        SELECT 
            bookUrl,
            name,
            author,
            origin,
            originName,
            coverUrl,
            customCoverUrl,
            durChapterTitle,
            durChapterTime,
            durChapterPos,
            latestChapterTitle,
            latestChapterTime,
            lastCheckCount,
            lastCheckTime,
            totalChapterNum,
            durChapterIndex,
            type,
            `group`,
            `order`,
            canUpdate,
            ifnull(customIntro, ifnull(listIntro, intro)) as intro,
            kind,
            customTag,
            seriesId,
            seriesOrder,
            wordCount
        FROM books 
        where type & ${BookType.updateError} > 0 
        and $PUBLIC_BOOK_FILTER
        order by durChapterTime desc
        """
    )
    fun flowBookShelfUpdateError(): Flow<List<BookShelfItem>>

    @Query("""SELECT * FROM books WHERE durChapterIndex = 0 AND durChapterPos = 0""")
    fun flowUnread(): Flow<List<Book>>

    @Query(
        """
        SELECT 
            bookUrl,
            name,
            author,
            origin,
            originName,
            coverUrl,
            customCoverUrl,
            durChapterTitle,
            durChapterTime,
            durChapterPos,
            latestChapterTitle,
            latestChapterTime,
            lastCheckCount,
            lastCheckTime,
            totalChapterNum,
            durChapterIndex,
            type,
            `group`,
            `order`,
            canUpdate,
            ifnull(customIntro, ifnull(listIntro, intro)) as intro,
            kind,
            customTag,
            seriesId,
            seriesOrder,
            wordCount
        FROM books 
        WHERE durChapterIndex = 0 AND durChapterPos = 0
        AND $PUBLIC_BOOK_FILTER
        """
    )
    fun flowBookShelfUnread(): Flow<List<BookShelfItem>>

    @Query("""SELECT * FROM books WHERE totalChapterNum > 0 AND durChapterIndex >= totalChapterNum - 1""")
    fun flowReadFinished(): Flow<List<Book>>

    @Query(
        """
        SELECT 
            bookUrl,
            name,
            author,
            origin,
            originName,
            coverUrl,
            customCoverUrl,
            durChapterTitle,
            durChapterTime,
            durChapterPos,
            latestChapterTitle,
            latestChapterTime,
            lastCheckCount,
            lastCheckTime,
            totalChapterNum,
            durChapterIndex,
            type,
            `group`,
            `order`,
            canUpdate,
            ifnull(customIntro, ifnull(listIntro, intro)) as intro,
            kind,
            customTag,
            seriesId,
            seriesOrder,
            wordCount
        FROM books 
        WHERE totalChapterNum > 0 AND durChapterIndex >= totalChapterNum - 1
        AND $PUBLIC_BOOK_FILTER
        """
    )
    fun flowBookShelfReadFinished(): Flow<List<BookShelfItem>>

    @Query(
        """SELECT * FROM books WHERE totalChapterNum > 0 AND durChapterIndex >= totalChapterNum - 1 AND canUpdate = 1"""
    )
    fun flowReadFinishedUpdate(): Flow<List<Book>>

    @Query(
        """
        SELECT 
            bookUrl,
            name,
            author,
            origin,
            originName,
            coverUrl,
            customCoverUrl,
            durChapterTitle,
            durChapterTime,
            durChapterPos,
            latestChapterTitle,
            latestChapterTime,
            lastCheckCount,
            lastCheckTime,
            totalChapterNum,
            durChapterIndex,
            type,
            `group`,
            `order`,
            canUpdate,
            ifnull(customIntro, ifnull(listIntro, intro)) as intro,
            kind,
            customTag,
            seriesId,
            seriesOrder,
            wordCount
        FROM books 
        WHERE totalChapterNum > 0 AND durChapterIndex >= totalChapterNum - 1 AND canUpdate = 1
        AND $PUBLIC_BOOK_FILTER
        """
    )
    fun flowBookShelfReadFinishedUpdate(): Flow<List<BookShelfItem>>

    @Query(
        """SELECT * FROM books WHERE totalChapterNum > 0 AND durChapterIndex >= totalChapterNum - 1 AND canUpdate = 0"""
    )
    fun flowReadFinishedComplete(): Flow<List<Book>>

    @Query(
        """
        SELECT 
            bookUrl,
            name,
            author,
            origin,
            originName,
            coverUrl,
            customCoverUrl,
            durChapterTitle,
            durChapterTime,
            durChapterPos,
            latestChapterTitle,
            latestChapterTime,
            lastCheckCount,
            lastCheckTime,
            totalChapterNum,
            durChapterIndex,
            type,
            `group`,
            `order`,
            canUpdate,
            ifnull(customIntro, ifnull(listIntro, intro)) as intro,
            kind,
            customTag,
            seriesId,
            seriesOrder,
            wordCount
        FROM books 
        WHERE totalChapterNum > 0 AND durChapterIndex >= totalChapterNum - 1 AND canUpdate = 0
        AND $PUBLIC_BOOK_FILTER
        """
    )
    fun flowBookShelfReadFinishedComplete(): Flow<List<BookShelfItem>>

    @Query("""SELECT * FROM books WHERE totalChapterNum > 0 AND durChapterIndex > 0 AND durChapterIndex < totalChapterNum - 1""")
    fun flowReading(): Flow<List<Book>>

    @Query(
        """
        SELECT 
            bookUrl,
            name,
            author,
            origin,
            originName,
            coverUrl,
            customCoverUrl,
            durChapterTitle,
            durChapterTime,
            durChapterPos,
            latestChapterTitle,
            latestChapterTime,
            lastCheckCount,
            lastCheckTime,
            totalChapterNum,
            durChapterIndex,
            type,
            `group`,
            `order`,
            canUpdate,
            ifnull(customIntro, ifnull(listIntro, intro)) as intro,
            kind,
            customTag,
            seriesId,
            seriesOrder,
            wordCount
        FROM books 
        WHERE totalChapterNum > 0 AND durChapterIndex > 0 AND durChapterIndex < totalChapterNum - 1
        AND $PUBLIC_BOOK_FILTER
        """
    )
    fun flowBookShelfReading(): Flow<List<BookShelfItem>>

    @Query("SELECT * FROM books WHERE type & ${BookType.image} > 0")
    fun flowManga(): Flow<List<Book>>

    @Query("SELECT * FROM books WHERE type & ${BookType.video} > 0")
    fun flowVideo(): Flow<List<Book>>

    @Query(
        """
        SELECT 
            bookUrl,
            name,
            author,
            origin,
            originName,
            coverUrl,
            customCoverUrl,
            durChapterTitle,
            durChapterTime,
            durChapterPos,
            latestChapterTitle,
            latestChapterTime,
            lastCheckCount,
            lastCheckTime,
            totalChapterNum,
            durChapterIndex,
            type,
            `group`,
            `order`,
            canUpdate,
            ifnull(customIntro, ifnull(listIntro, intro)) as intro,
            kind,
            customTag,
            seriesId,
            seriesOrder,
            wordCount
        FROM books 
        WHERE type & ${BookType.image} > 0
        AND $PUBLIC_BOOK_FILTER
        """
    )
    fun flowBookShelfManga(): Flow<List<BookShelfItem>>

    @Query(
        """
        SELECT
            bookUrl,
            name,
            author,
            origin,
            originName,
            coverUrl,
            customCoverUrl,
            durChapterTitle,
            durChapterTime,
            durChapterPos,
            latestChapterTitle,
            latestChapterTime,
            lastCheckCount,
            lastCheckTime,
            totalChapterNum,
            durChapterIndex,
            type,
            `group`,
            `order`,
            canUpdate,
            ifnull(customIntro, ifnull(listIntro, intro)) as intro,
            kind,
            customTag,
            seriesId,
            seriesOrder,
            wordCount
        FROM books
        WHERE type & ${BookType.video} > 0
        AND $PUBLIC_BOOK_FILTER
        """
    )
    fun flowBookShelfVideo(): Flow<List<BookShelfItem>>

    @Query("SELECT * FROM books WHERE type & ${BookType.text} > 0")
    fun flowText(): Flow<List<Book>>

    @Query(
        """
        SELECT 
            bookUrl,
            name,
            author,
            origin,
            originName,
            coverUrl,
            customCoverUrl,
            durChapterTitle,
            durChapterTime,
            durChapterPos,
            latestChapterTitle,
            latestChapterTime,
            lastCheckCount,
            lastCheckTime,
            totalChapterNum,
            durChapterIndex,
            type,
            `group`,
            `order`,
            canUpdate,
            ifnull(customIntro, ifnull(listIntro, intro)) as intro,
            kind,
            customTag,
            seriesId,
            seriesOrder,
            wordCount
        FROM books 
        WHERE type & ${BookType.text} > 0
        AND $PUBLIC_BOOK_FILTER
        """
    )
    fun flowBookShelfText(): Flow<List<BookShelfItem>>

    @Query("SELECT * FROM books WHERE (`group` & :group) > 0")
    fun getBooksByGroup(group: Long): List<Book>

    @Query("SELECT * FROM books WHERE `name` in (:names)")
    fun findByName(vararg names: String): List<Book>

    @Query("select * from books where originName = :fileName")
    fun getBookByFileName(fileName: String): Book?

    @Query("SELECT * FROM books WHERE bookUrl = :bookUrl")
    fun getBook(bookUrl: String): Book?

    /**
     * 按 bookUrl 批量取书，供跨分组多选解析选中实体（选中项可能不在当前分组列表里）。
     * 调用方负责分批，避免单次绑定参数超过 SQLite 上限。
     */
    @Query("SELECT * FROM books WHERE bookUrl IN (:bookUrls)")
    suspend fun getBooksByUrls(bookUrls: Set<String>): List<Book>

    @Query(
        """
        SELECT
            bookUrl,
            type & ${BookType.local} > 0 AS isLocal,
            type & ${BookType.audio} > 0 AS isAudio,
            type & ${BookType.video} > 0 AS isVideo,
            durChapterIndex,
            totalChapterNum - 1 AS lastChapterIndex
        FROM books
        WHERE bookUrl IN (:bookUrls)
        """
    )
    fun getCacheableBooks(bookUrls: Set<String>): List<CacheableBook>

    /**
     * 书架作品的轻量快照，供加入书架查重使用。
     *
     * 这是一次全表行扫描（未下架的作品），省掉的只是 `intro` / `variable` 等重字段，不是扫描行数。
     * 规范化后的重名判定（全角半角、空白折叠）必须在 Kotlin 侧做，因此无法再用 `name` 等值条件
     * 预筛；书架量级下这个代价可以接受，真要到需要预筛的规模，应先把规范化结果落成持久列。
     */
    @Query(
        """
        SELECT bookUrl, name, author, coverUrl, customCoverUrl, origin, originName,
               totalChapterNum, latestChapterTitle, durChapterTime
        FROM books
        WHERE type & ${BookType.notShelf} = 0
        """
    )
    fun getShelfBookSummaries(): List<ShelfBookSummary>

    /**
     * books 表的轻量失效信号（含未上架的书）。
     *
     * 只用于让依赖「书架里有几本同名作品」的 Flow 能在书架增删、改名时重新计算，
     * 调用方不关心具体数值。
     */
    @Query("SELECT COUNT(*) FROM books")
    fun flowBookCount(): Flow<Int>

    @Query("SELECT * FROM books WHERE bookUrl = :bookUrl")
    fun flowGetBook(bookUrl: String): Flow<Book?>

    @Query("SELECT * FROM books WHERE name = :name and author = :author")
    fun getBook(name: String, author: String): Book?

    @Query("""select distinct bs.* from books, book_sources bs 
        where origin == bookSourceUrl and origin not like '${BookType.localTag}%' 
        and origin not like '${BookType.webDavTag}%'""")
    fun getAllUseBookSource(): List<BookSource>

    @Query("SELECT * FROM books WHERE name = :name and origin = :origin")
    fun getBookByOrigin(name: String, origin: String): Book?

    @get:Query("select count(bookUrl) from books where (SELECT sum(groupId) FROM book_groups)")
    val noGroupSize: Int

    @get:Query("SELECT * FROM books where type & ${BookType.local} = 0")
    val webBooks: List<Book>

    @get:Query("SELECT * FROM books where type & ${BookType.local} = 0 and canUpdate = 1")
    val hasUpdateBooks: List<Book>

    @get:Query("SELECT * FROM books")
    val all: List<Book>

    @Query("SELECT * FROM books where type & :type > 0 and type & ${BookType.local} = 0")
    fun getByTypeOnLine(type: Int): List<Book>

    @get:Query("SELECT * FROM books where type & ${BookType.text} > 0 ORDER BY durChapterTime DESC limit 1")
    val lastReadBook: Book?

    /** The reader shortcut can also open local comics, including older CBZ records. */
    @get:Query(
        """
        SELECT * FROM books
        WHERE type & ${BookType.text} > 0
           OR (
               (type & ${BookType.local} > 0 OR
                   (type = 0 AND (origin = '${BookType.localTag}' OR instr(origin, '${BookType.webDavTag}') = 1)))
               AND (type & ${BookType.image} > 0 OR lower(originName) LIKE '%.cbz')
           )
        ORDER BY durChapterTime DESC
        LIMIT 1
        """
    )
    val lastReadBookForReader: Book?

    @get:Query("SELECT bookUrl FROM books")
    val allBookUrls: List<String>

    @get:Query("SELECT COUNT(*) FROM books")
    val allBookCount: Int

    @get:Query("select min(`order`) from books")
    val minOrder: Int

    @get:Query("select max(`order`) from books")
    val maxOrder: Int

    @Query("select exists(select 1 from books where bookUrl = :bookUrl)")
    fun has(bookUrl: String): Boolean

    @Query("select exists(select 1 from books where name = :name and author = :author)")
    fun has(name: String, author: String): Boolean

    @Query(
        """select exists(select 1 from books where type & ${BookType.local} > 0 
        and (originName = :fileName or (origin != '${BookType.localTag}' and origin like '%' || :fileName)))"""
    )
    fun hasFile(fileName: String): Boolean

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insert(vararg book: Book)

    @Update
    fun update(vararg book: Book)

    /**
     * 只回写字数列，且仅当该字段当前仍为空时才写。
     *
     * 不能用 [update]：它是 Room 的 @Update，按主键做**全字段**写入，
     * 会用这里的内存快照盖掉 `ReadBook` 并发写回的阅读进度。
     * 「当前为空」条件是必要的：是否允许汇总取决于批次开始时读到的快照，
     * 若书源在重算期间写入了整书字数，无条件 UPDATE 会把新值覆盖掉。
     * @return 实际更新行数；0 表示期间已有值，调用方不应计入「已更新」。
     */
    @Query(
        """update books set wordCount = :wordCount
           where bookUrl = :bookUrl and (wordCount is null or trim(wordCount) = '')"""
    )
    fun upWordCount(bookUrl: String, wordCount: String): Int

    @Delete
    fun delete(vararg book: Book)

    @Query("DELETE FROM books")
    fun deleteAll()

    @Transaction
    fun replace(oldBook: Book, newBook: Book) {
        delete(oldBook)
        insert(newBook)
    }

    @Transaction
    fun replaceAll(books: List<Book>) {
        deleteAll()
        if (books.isNotEmpty()) {
            insert(*books.toTypedArray())
        }
    }

    @Query("update books set durChapterPos = :pos where bookUrl = :bookUrl")
    fun upProgress(bookUrl: String, pos: Int)

    @Query(
        """update books set lastCheckCount = 0, durChapterIndex = :durChapterIndex, durChapterPos = :durChapterPos, durChapterTime = :durChapterTime where bookUrl = :bookUrl"""
    )
    fun upReadProgress(bookUrl: String, durChapterIndex: Int, durChapterPos: Int, durChapterTime: Long)

    @Query("""UPDATE books SET lastCheckCount = 0, durChapterIndex = :chapterIndex,
        durChapterPos = :chapterPosition, durChapterTitle = :chapterTitle, durChapterTime = :updatedAt
        WHERE bookUrl = :bookUrl""")
    fun upReadAloudProgress(bookUrl: String, chapterIndex: Int, chapterPosition: Int,
        chapterTitle: String?, updatedAt: Long)

    @Query("""UPDATE books SET lastCheckCount = 0, durChapterIndex = :index, durChapterPos = :pos,
        durChapterTitle = :chapterTitle, durChapterTime = :time
        WHERE bookUrl = :bookUrl""")
    suspend fun upVideoPlayProgress(
        bookUrl: String,
        index: Int,
        pos: Int,
        chapterTitle: String?,
        time: Long,
    )

    @Query("UPDATE books SET syncTime = :syncTime WHERE bookUrl = :bookUrl AND syncTime < :syncTime")
    fun upSyncTime(bookUrl: String, syncTime: Long)

    @Query("update books set `group` = :newGroupId where `group` = :oldGroupId")
    fun upGroup(oldGroupId: Long, newGroupId: Long)

    @Query("update books set `group` = `group` - :group where `group` & :group > 0")
    fun removeGroup(group: Long)

    // ── 书架折叠收纳（同系列多卷）的归属与卷序 ──

    @Query("update books set seriesId = :seriesId, seriesOrder = :seriesOrder where bookUrl = :bookUrl")
    suspend fun upSeries(bookUrl: String, seriesId: String, seriesOrder: Int)

    @Query("update books set seriesId = :newName where seriesId = :oldName")
    suspend fun renameSeries(oldName: String, newName: String)

    @Query("update books set seriesId = null, seriesOrder = 0 where seriesId = :seriesName")
    suspend fun clearSeries(seriesName: String)

    @Query("update books set seriesId = null, seriesOrder = 0 where bookUrl in (:bookUrls)")
    suspend fun clearSeriesForBooks(bookUrls: List<String>)

    @Query("select distinct seriesId from books where seriesId != '' and seriesId is not null")
    suspend fun getAllSeriesNames(): List<String>

    @Query("select ifnull(max(seriesOrder), -1) from books where seriesId = :seriesName")
    suspend fun maxSeriesOrder(seriesName: String): Int

    /** 按传入顺序连续写入卷序，供「收纳为系列 / 移入系列」使用。 */
    @Transaction
    suspend fun assignSeries(bookUrls: List<String>, seriesId: String, startOrder: Int) {
        bookUrls.forEachIndexed { index, bookUrl ->
            upSeries(bookUrl, seriesId, startOrder + index)
        }
    }

    @Query("delete from books where type & ${BookType.notShelf} > 0")
    fun deleteNotShelfBook()

    // ── Group preview / count queries (DB-level, replaces in-memory buildGroupPreviewState) ──

    @Query("SELECT COUNT(*) FROM books WHERE $PUBLIC_BOOK_FILTER")
    fun flowAllBookShelfCount(): Flow<Int>

    @Query(
        """
        SELECT ${BookGroup.IdAll} AS groupId, COUNT(*) AS count FROM books WHERE $PUBLIC_BOOK_FILTER
        UNION ALL SELECT ${BookGroup.IdRoot}, COUNT(*) FROM books
            WHERE type & ${BookType.text} > 0 AND type & ${BookType.local} = 0
            AND ($PUBLIC_GROUP_MASK & `group`) = 0
            AND $PUBLIC_BOOK_FILTER
            AND (SELECT show FROM book_groups WHERE groupId = ${BookGroup.IdNetNone}) != 1
        UNION ALL SELECT ${BookGroup.IdLocal}, COUNT(*) FROM books WHERE type & ${BookType.local} > 0 AND $PUBLIC_BOOK_FILTER
        UNION ALL SELECT ${BookGroup.IdAudio}, COUNT(*) FROM books WHERE type & ${BookType.audio} > 0 AND $PUBLIC_BOOK_FILTER
        UNION ALL SELECT ${BookGroup.IdVideo}, COUNT(*) FROM books WHERE type & ${BookType.video} > 0 AND $PUBLIC_BOOK_FILTER
        UNION ALL SELECT ${BookGroup.IdNetNone}, COUNT(*) FROM books
            WHERE type & ${BookType.audio} = 0 AND type & ${BookType.video} = 0 AND type & ${BookType.local} = 0
            AND ($PUBLIC_GROUP_MASK & `group`) = 0
            AND $PUBLIC_BOOK_FILTER
        UNION ALL SELECT ${BookGroup.IdLocalNone}, COUNT(*) FROM books
            WHERE type & ${BookType.local} > 0
            AND ($PUBLIC_GROUP_MASK & `group`) = 0
            AND $PUBLIC_BOOK_FILTER
        UNION ALL SELECT ${BookGroup.IdManga}, COUNT(*) FROM books WHERE type & ${BookType.image} > 0 AND $PUBLIC_BOOK_FILTER
        UNION ALL SELECT ${BookGroup.IdText}, COUNT(*) FROM books WHERE type & ${BookType.text} > 0 AND $PUBLIC_BOOK_FILTER
        UNION ALL SELECT ${BookGroup.IdError}, COUNT(*) FROM books WHERE type & ${BookType.updateError} > 0 AND $PUBLIC_BOOK_FILTER
        UNION ALL SELECT ${BookGroup.IdUnread}, COUNT(*) FROM books WHERE durChapterIndex = 0 AND durChapterPos = 0 AND $PUBLIC_BOOK_FILTER
        UNION ALL SELECT ${BookGroup.IdReading}, COUNT(*) FROM books WHERE totalChapterNum > 0 AND durChapterIndex > 0 AND durChapterIndex < totalChapterNum - 1 AND $PUBLIC_BOOK_FILTER
        UNION ALL SELECT ${BookGroup.IdReadFinished}, COUNT(*) FROM books WHERE totalChapterNum > 0 AND durChapterIndex >= totalChapterNum - 1 AND $PUBLIC_BOOK_FILTER
        UNION ALL SELECT ${BookGroup.IdReadFinishedUpdate}, COUNT(*) FROM books WHERE totalChapterNum > 0 AND durChapterIndex >= totalChapterNum - 1 AND canUpdate = 1 AND $PUBLIC_BOOK_FILTER
        UNION ALL SELECT ${BookGroup.IdReadFinishedComplete}, COUNT(*) FROM books WHERE totalChapterNum > 0 AND durChapterIndex >= totalChapterNum - 1 AND canUpdate = 0 AND $PUBLIC_BOOK_FILTER
        """
    )
    fun flowSystemGroupCounts(): Flow<List<GroupBookCount>>

    @Query(
        """
        SELECT COUNT(*) FROM books
        WHERE (`group` & :groupId) > 0
        AND ((SELECT isPrivate FROM book_groups WHERE groupId = :groupId) = 1 OR $PUBLIC_BOOK_FILTER)
        """
    )
    fun flowUserGroupBookCount(groupId: Long): Flow<Int>

    fun flowGroupPreview(groupId: Long): Flow<List<BookShelfItem>> {
        return when (groupId) {
            BookGroup.IdRoot -> flowBookShelfRootPreview()
            BookGroup.IdAll -> flowBookShelfPreview()
            BookGroup.IdLocal -> flowBookShelfLocalPreview()
            BookGroup.IdAudio -> flowBookShelfAudioPreview()
            BookGroup.IdNetNone -> flowBookShelfNetNoGroupPreview()
            BookGroup.IdLocalNone -> flowBookShelfLocalNoGroupPreview()
            BookGroup.IdManga -> flowBookShelfMangaPreview()
            BookGroup.IdVideo -> flowBookShelfVideoPreview()
            BookGroup.IdText -> flowBookShelfTextPreview()
            BookGroup.IdError -> flowBookShelfUpdateErrorPreview()
            BookGroup.IdUnread -> flowBookShelfUnreadPreview()
            BookGroup.IdReading -> flowBookShelfReadingPreview()
            BookGroup.IdReadFinished -> flowBookShelfReadFinishedPreview()
            BookGroup.IdReadFinishedUpdate -> flowBookShelfReadFinishedUpdatePreview()
            BookGroup.IdReadFinishedComplete -> flowBookShelfReadFinishedCompletePreview()
            else -> flowBookShelfPreviewByUserGroup(groupId)
        }.map { list ->
            list.filterNot { it.isNotShelf }
        }
    }

    @Query(
        """
        SELECT bookUrl, name, author, origin, originName,
            coverUrl, customCoverUrl, durChapterTitle, durChapterTime,
            durChapterPos, latestChapterTitle, latestChapterTime,
            lastCheckCount,
            lastCheckTime, totalChapterNum, durChapterIndex,
            type, `group`, `order`, canUpdate,
            ifnull(customIntro, ifnull(listIntro, intro)) as intro, kind, customTag, seriesId, seriesOrder, wordCount
        FROM books
        WHERE $PUBLIC_BOOK_FILTER
        ORDER BY durChapterTime DESC
        LIMIT 10
        """
    )
    fun flowBookShelfPreview(): Flow<List<BookShelfItem>>

    @Query(
        """
        SELECT bookUrl, name, author, origin, originName,
            coverUrl, customCoverUrl, durChapterTitle, durChapterTime,
            durChapterPos, latestChapterTitle, latestChapterTime,
            lastCheckCount,
            lastCheckTime, totalChapterNum, durChapterIndex,
            type, `group`, `order`, canUpdate,
            ifnull(customIntro, ifnull(listIntro, intro)) as intro, kind, customTag, seriesId, seriesOrder, wordCount
        FROM books
        WHERE type & ${BookType.text} > 0 AND type & ${BookType.local} = 0
            AND ($PUBLIC_GROUP_MASK & `group`) = 0
            AND $PUBLIC_BOOK_FILTER
            AND (SELECT show FROM book_groups WHERE groupId = ${BookGroup.IdNetNone}) != 1
        ORDER BY durChapterTime DESC
        LIMIT 10
        """
    )
    fun flowBookShelfRootPreview(): Flow<List<BookShelfItem>>

    @Query(
        """
        SELECT bookUrl, name, author, origin, originName,
            coverUrl, customCoverUrl, durChapterTitle, durChapterTime,
            durChapterPos, latestChapterTitle, latestChapterTime,
            lastCheckCount,
            lastCheckTime, totalChapterNum, durChapterIndex,
            type, `group`, `order`, canUpdate,
            ifnull(customIntro, ifnull(listIntro, intro)) as intro, kind, customTag, seriesId, seriesOrder, wordCount
        FROM books
        WHERE type & ${BookType.local} > 0
            AND $PUBLIC_BOOK_FILTER
        ORDER BY durChapterTime DESC
        LIMIT 10
        """
    )
    fun flowBookShelfLocalPreview(): Flow<List<BookShelfItem>>

    @Query(
        """
        SELECT bookUrl, name, author, origin, originName,
            coverUrl, customCoverUrl, durChapterTitle, durChapterTime,
            durChapterPos, latestChapterTitle, latestChapterTime,
            lastCheckCount,
            lastCheckTime, totalChapterNum, durChapterIndex,
            type, `group`, `order`, canUpdate,
            ifnull(customIntro, ifnull(listIntro, intro)) as intro, kind, customTag, seriesId, seriesOrder, wordCount
        FROM books
        WHERE type & ${BookType.audio} > 0
            AND $PUBLIC_BOOK_FILTER
        ORDER BY durChapterTime DESC
        LIMIT 10
        """
    )
    fun flowBookShelfAudioPreview(): Flow<List<BookShelfItem>>

    @Query(
        """
        SELECT bookUrl, name, author, origin, originName,
            coverUrl, customCoverUrl, durChapterTitle, durChapterTime,
            durChapterPos, latestChapterTitle, latestChapterTime,
            lastCheckCount,
            lastCheckTime, totalChapterNum, durChapterIndex,
            type, `group`, `order`, canUpdate,
            ifnull(customIntro, ifnull(listIntro, intro)) as intro, kind, customTag, seriesId, seriesOrder, wordCount
        FROM books
        WHERE type & ${BookType.audio} = 0 AND type & ${BookType.video} = 0 AND type & ${BookType.local} = 0
            AND ($PUBLIC_GROUP_MASK & `group`) = 0
            AND $PUBLIC_BOOK_FILTER
        ORDER BY durChapterTime DESC
        LIMIT 10
        """
    )
    fun flowBookShelfNetNoGroupPreview(): Flow<List<BookShelfItem>>

    @Query(
        """
        SELECT bookUrl, name, author, origin, originName,
            coverUrl, customCoverUrl, durChapterTitle, durChapterTime,
            durChapterPos, latestChapterTitle, latestChapterTime,
            lastCheckCount,
            lastCheckTime, totalChapterNum, durChapterIndex,
            type, `group`, `order`, canUpdate,
            ifnull(customIntro, ifnull(listIntro, intro)) as intro, kind, customTag, seriesId, seriesOrder, wordCount
        FROM books
        WHERE type & ${BookType.local} > 0
            AND ($PUBLIC_GROUP_MASK & `group`) = 0
            AND $PUBLIC_BOOK_FILTER
        ORDER BY durChapterTime DESC
        LIMIT 10
        """
    )
    fun flowBookShelfLocalNoGroupPreview(): Flow<List<BookShelfItem>>

    @Query(
        """
        SELECT bookUrl, name, author, origin, originName,
            coverUrl, customCoverUrl, durChapterTitle, durChapterTime,
            durChapterPos, latestChapterTitle, latestChapterTime,
            lastCheckCount,
            lastCheckTime, totalChapterNum, durChapterIndex,
            type, `group`, `order`, canUpdate,
            ifnull(customIntro, ifnull(listIntro, intro)) as intro, kind, customTag, seriesId, seriesOrder, wordCount
        FROM books
        WHERE type & ${BookType.image} > 0
            AND $PUBLIC_BOOK_FILTER
        ORDER BY durChapterTime DESC
        LIMIT 10
        """
    )
    fun flowBookShelfMangaPreview(): Flow<List<BookShelfItem>>

    @Query(
        """
        SELECT bookUrl, name, author, origin, originName,
            coverUrl, customCoverUrl, durChapterTitle, durChapterTime,
            durChapterPos, latestChapterTitle, latestChapterTime,
            lastCheckCount,
            lastCheckTime, totalChapterNum, durChapterIndex,
            type, `group`, `order`, canUpdate,
            ifnull(customIntro, ifnull(listIntro, intro)) as intro, kind, customTag, seriesId, seriesOrder, wordCount
        FROM books
        WHERE type & ${BookType.video} > 0
            AND $PUBLIC_BOOK_FILTER
        ORDER BY durChapterTime DESC
        LIMIT 10
        """
    )
    fun flowBookShelfVideoPreview(): Flow<List<BookShelfItem>>

    @Query(
        """
        SELECT bookUrl, name, author, origin, originName,
            coverUrl, customCoverUrl, durChapterTitle, durChapterTime,
            durChapterPos, latestChapterTitle, latestChapterTime,
            lastCheckCount,
            lastCheckTime, totalChapterNum, durChapterIndex,
            type, `group`, `order`, canUpdate,
            ifnull(customIntro, ifnull(listIntro, intro)) as intro, kind, customTag, seriesId, seriesOrder, wordCount
        FROM books
        WHERE type & ${BookType.text} > 0
            AND $PUBLIC_BOOK_FILTER
        ORDER BY durChapterTime DESC
        LIMIT 10
        """
    )
    fun flowBookShelfTextPreview(): Flow<List<BookShelfItem>>

    @Query(
        """
        SELECT bookUrl, name, author, origin, originName,
            coverUrl, customCoverUrl, durChapterTitle, durChapterTime,
            durChapterPos, latestChapterTitle, latestChapterTime,
            lastCheckCount,
            lastCheckTime, totalChapterNum, durChapterIndex,
            type, `group`, `order`, canUpdate,
            ifnull(customIntro, ifnull(listIntro, intro)) as intro, kind, customTag, seriesId, seriesOrder, wordCount
        FROM books
        WHERE type & ${BookType.updateError} > 0
            AND $PUBLIC_BOOK_FILTER
        ORDER BY durChapterTime DESC
        LIMIT 10
        """
    )
    fun flowBookShelfUpdateErrorPreview(): Flow<List<BookShelfItem>>

    @Query(
        """
        SELECT bookUrl, name, author, origin, originName,
            coverUrl, customCoverUrl, durChapterTitle, durChapterTime,
            durChapterPos, latestChapterTitle, latestChapterTime,
            lastCheckCount,
            lastCheckTime, totalChapterNum, durChapterIndex,
            type, `group`, `order`, canUpdate,
            ifnull(customIntro, ifnull(listIntro, intro)) as intro, kind, customTag, seriesId, seriesOrder, wordCount
        FROM books
        WHERE durChapterIndex = 0 AND durChapterPos = 0
            AND $PUBLIC_BOOK_FILTER
        ORDER BY durChapterTime DESC
        LIMIT 10
        """
    )
    fun flowBookShelfUnreadPreview(): Flow<List<BookShelfItem>>

    @Query(
        """
        SELECT bookUrl, name, author, origin, originName,
            coverUrl, customCoverUrl, durChapterTitle, durChapterTime,
            durChapterPos, latestChapterTitle, latestChapterTime,
            lastCheckCount,
            lastCheckTime, totalChapterNum, durChapterIndex,
            type, `group`, `order`, canUpdate,
            ifnull(customIntro, ifnull(listIntro, intro)) as intro, kind, customTag, seriesId, seriesOrder, wordCount
        FROM books
        WHERE totalChapterNum > 0 AND durChapterIndex > 0 AND durChapterIndex < totalChapterNum - 1
            AND $PUBLIC_BOOK_FILTER
        ORDER BY durChapterTime DESC
        LIMIT 10
        """
    )
    fun flowBookShelfReadingPreview(): Flow<List<BookShelfItem>>

    @Query(
        """
        SELECT bookUrl, name, author, origin, originName,
            coverUrl, customCoverUrl, durChapterTitle, durChapterTime,
            durChapterPos, latestChapterTitle, latestChapterTime,
            lastCheckCount,
            lastCheckTime, totalChapterNum, durChapterIndex,
            type, `group`, `order`, canUpdate,
            ifnull(customIntro, ifnull(listIntro, intro)) as intro, kind, customTag, seriesId, seriesOrder, wordCount
        FROM books
        WHERE totalChapterNum > 0 AND durChapterIndex >= totalChapterNum - 1
            AND $PUBLIC_BOOK_FILTER
        ORDER BY durChapterTime DESC
        LIMIT 10
        """
    )
    fun flowBookShelfReadFinishedPreview(): Flow<List<BookShelfItem>>

    @Query(
        """
        SELECT bookUrl, name, author, origin, originName,
            coverUrl, customCoverUrl, durChapterTitle, durChapterTime,
            durChapterPos, latestChapterTitle, latestChapterTime,
            lastCheckCount,
            lastCheckTime, totalChapterNum, durChapterIndex,
            type, `group`, `order`, canUpdate,
            ifnull(customIntro, ifnull(listIntro, intro)) as intro, kind, customTag, seriesId, seriesOrder, wordCount
        FROM books
        WHERE totalChapterNum > 0 AND durChapterIndex >= totalChapterNum - 1 AND canUpdate = 1
            AND $PUBLIC_BOOK_FILTER
        ORDER BY durChapterTime DESC
        LIMIT 10
        """
    )
    fun flowBookShelfReadFinishedUpdatePreview(): Flow<List<BookShelfItem>>

    @Query(
        """
        SELECT bookUrl, name, author, origin, originName,
            coverUrl, customCoverUrl, durChapterTitle, durChapterTime,
            durChapterPos, latestChapterTitle, latestChapterTime,
            lastCheckCount,
            lastCheckTime, totalChapterNum, durChapterIndex,
            type, `group`, `order`, canUpdate,
            ifnull(customIntro, ifnull(listIntro, intro)) as intro, kind, customTag, seriesId, seriesOrder, wordCount
        FROM books
        WHERE totalChapterNum > 0 AND durChapterIndex >= totalChapterNum - 1 AND canUpdate = 0
            AND $PUBLIC_BOOK_FILTER
        ORDER BY durChapterTime DESC
        LIMIT 10
        """
    )
    fun flowBookShelfReadFinishedCompletePreview(): Flow<List<BookShelfItem>>

    @Query(
        """
        SELECT bookUrl, name, author, origin, originName,
            coverUrl, customCoverUrl, durChapterTitle, durChapterTime,
            durChapterPos, latestChapterTitle, latestChapterTime,
            lastCheckCount,
            lastCheckTime, totalChapterNum, durChapterIndex,
            type, `group`, `order`, canUpdate,
            ifnull(customIntro, ifnull(listIntro, intro)) as intro, kind, customTag, seriesId, seriesOrder, wordCount
        FROM books
        WHERE (`group` & :groupId) > 0
            AND ((SELECT isPrivate FROM book_groups WHERE groupId = :groupId) = 1 OR $PUBLIC_BOOK_FILTER)
        ORDER BY durChapterTime DESC
        LIMIT 10
        """
    )
    fun flowBookShelfPreviewByUserGroup(groupId: Long): Flow<List<BookShelfItem>>

    // ---------- 私密书籍标记 ----------
    // 私密判定取并集：books.isPrivate = 1（单本标记）∪ 所属私密分组。
    // 分组那一半由 PRIVATE_GROUP_MASK 在内存侧按位与得出，避免改动上面十几处投影。

    @Query("SELECT bookUrl FROM books WHERE isPrivate = 1")
    fun flowPrivateBookUrls(): Flow<List<String>>

    /**
     * 私密判定取并集：单本标记 ∪ 所属私密分组；顺带取回分组掩码供分组授权复用。
     *
     * 刻意**不挂起**：AI 工具是同步拼字符串返回的，等不了挂起调用；调用方负责不在主线程调用。
     */
    @Query(
        """
        SELECT
            CASE WHEN
                COALESCE((SELECT isPrivate FROM books WHERE bookUrl = :bookUrl), 0) = 1
                OR ($PRIVATE_GROUP_MASK
                    & COALESCE((SELECT `group` FROM books WHERE bookUrl = :bookUrl), 0)) <> 0
            THEN 1 ELSE 0 END AS isPrivate,
            COALESCE((SELECT `group` FROM books WHERE bookUrl = :bookUrl), 0) AS groupMask
        """
    )
    fun privateFacts(bookUrl: String): PrivateBookFacts

    @Query("UPDATE books SET isPrivate = :isPrivate WHERE bookUrl IN (:bookUrls)")
    suspend fun setBooksPrivate(bookUrls: Set<String>, isPrivate: Boolean)
}
