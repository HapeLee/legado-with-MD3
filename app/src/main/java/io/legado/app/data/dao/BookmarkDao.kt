package io.legado.app.data.dao

import androidx.room.*
import io.legado.app.data.entities.Bookmark
import kotlinx.coroutines.flow.Flow


/**
 * 「书签所属书籍可确认为公开」的过滤条件。
 *
 * 书名+作者或 bookUrl 能匹配到 books 里任意一行、且这些行都不是私密（单本标记或私密分组）
 * 才算公开；匹配不到书籍的孤儿书签同样排除（子查询为 NULL，`= 0` 不成立）。
 */
private const val PUBLIC_BOOKMARK_FILTER = """(
    SELECT MAX(CASE WHEN book.isPrivate = 1 OR (book.`group` & $PRIVATE_GROUP_MASK) <> 0
        THEN 1 ELSE 0 END)
    FROM books AS book
    WHERE (book.name = bookmarks.bookName AND book.author = bookmarks.bookAuthor)
        OR (bookmarks.bookUrl <> '' AND book.bookUrl = bookmarks.bookUrl)
) = 0"""

@Dao
interface BookmarkDao {

    @get:Query(
        """
        select * from bookmarks order by bookName collate localized, bookAuthor collate localized, chapterIndex, chapterPos
    """
    )
    val all: List<Bookmark>

    @Query(
        "SELECT bookmarks.* FROM bookmarks WHERE $PUBLIC_BOOKMARK_FILTER ORDER BY time DESC LIMIT 1"
    )
    suspend fun getLatestForHomepageTemplate(): Bookmark?

    @Query("SELECT COUNT(*) FROM bookmarks WHERE $PUBLIC_BOOKMARK_FILTER")
    suspend fun countForHomepageTemplate(): Int

    @Query("select * from bookmarks order by bookName collate localized, bookAuthor collate localized, chapterIndex, chapterPos")
    fun flowAll(): Flow<List<Bookmark>>

    @Query(
        """select * from bookmarks 
        where bookName = :bookName and bookAuthor = :bookAuthor 
        order by chapterIndex"""
    )
    fun flowByBook(bookName: String, bookAuthor: String): Flow<List<Bookmark>>

    @Query(
        """SELECT * FROM bookmarks 
        where bookName = :bookName and bookAuthor = :bookAuthor 
        and chapterName like '%'||:key||'%' or content like '%'||:key||'%'
        order by chapterIndex"""
    )
    fun flowSearch(bookName: String, bookAuthor: String, key: String): Flow<List<Bookmark>>

    @Query(
        """select * from bookmarks 
        where bookName = :bookName and bookAuthor = :bookAuthor 
        order by chapterIndex"""
    )
    fun getByBook(bookName: String, bookAuthor: String): List<Bookmark>

    @Query(
        """SELECT * FROM bookmarks 
        where bookName = :bookName and bookAuthor = :bookAuthor 
        and chapterName like '%'||:key||'%' or content like '%'||:key||'%'
        order by chapterIndex"""
    )
    fun search(bookName: String, bookAuthor: String, key: String): List<Bookmark>

    // 模糊搜索
    @Query("""
        SELECT * FROM bookmarks 
        WHERE (bookName LIKE '%'||:query||'%' 
           OR bookText LIKE '%'||:query||'%' 
           OR chapterName LIKE '%'||:query||'%' 
           OR content LIKE '%'||:query||'%')
        ORDER BY bookName COLLATE LOCALIZED, bookAuthor COLLATE LOCALIZED, chapterIndex, chapterPos
    """)
    fun flowSearchAll(query: String): Flow<List<Bookmark>>

    /** 落在某章某段位置区间内的书签，供「本页是否已有书签」判定使用。 */
    @Query(
        """select * from bookmarks
        where bookName = :bookName and bookAuthor = :bookAuthor
        and chapterIndex = :chapterIndex
        and chapterPos >= :startPos and chapterPos < :endPos"""
    )
    fun getByChapterRange(
        bookName: String,
        bookAuthor: String,
        chapterIndex: Int,
        startPos: Int,
        endPos: Int,
    ): List<Bookmark>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insert(vararg bookmark: Bookmark)

    @Update
    fun update(bookmark: Bookmark)

    @Delete
    fun delete(vararg bookmark: Bookmark)

}