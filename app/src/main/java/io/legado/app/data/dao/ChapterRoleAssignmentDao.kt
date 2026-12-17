package io.legado.app.data.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import io.legado.app.data.entities.ChapterRoleAssignment
import kotlinx.coroutines.flow.Flow

@Dao
interface ChapterRoleAssignmentDao {

    @Query(
        """
        SELECT * FROM chapter_role_assignments
        WHERE bookUrl = :bookUrl AND chapterIndex = :chapterIndex
        ORDER BY quoteOrdinal
        """
    )
    suspend fun getForChapter(bookUrl: String, chapterIndex: Int): List<ChapterRoleAssignment>

    @Query(
        """
        SELECT * FROM chapter_role_assignments
        WHERE bookUrl = :bookUrl
        ORDER BY chapterIndex, quoteOrdinal
        """
    )
    suspend fun getForBook(bookUrl: String): List<ChapterRoleAssignment>

    /** 这本书里**分配过角色**的章节号（目录页那枚多角色图标用）。 */
    @Query(
        """
        SELECT DISTINCT chapterIndex FROM chapter_role_assignments
        WHERE bookUrl = :bookUrl
        """
    )
    suspend fun getAssignedChapters(bookUrl: String): List<Int>

    /**
     * 每个角色在 [chapterIndex] **之前**最后一次说话的章号。
     *
     * AI 分配要靠它认出「主角熟悉但一时想不起名字」的旧人物：久未出场 + 性别吻合的那个人就是答案。
     * `characterId` 存的是两套 id（角色行 id 或档案 id），所以按 id、按名字各分组一次，消费侧兜底。
     */
    @Query(
        """
        SELECT characterId AS characterId, characterName AS characterName,
          max(chapterIndex) AS lastChapterIndex
        FROM chapter_role_assignments
        WHERE bookUrl = :bookUrl AND chapterIndex < :chapterIndex
        GROUP BY characterId, characterName
        """
    )
    suspend fun getLastSeenBefore(bookUrl: String, chapterIndex: Int): List<CastLastSeen>

    /** 订阅式：目录页的状态图标要在分配完当场亮起来。 */
    @Query(
        """
        SELECT DISTINCT chapterIndex FROM chapter_role_assignments
        WHERE bookUrl = :bookUrl
        """
    )
    fun flowAssignedChapters(bookUrl: String): Flow<List<Int>>

    @Query(
        """
        SELECT * FROM chapter_role_assignments
        WHERE bookUrl = :bookUrl AND chapterIndex = :chapterIndex AND quoteOrdinal = :ordinal
        """
    )
    suspend fun getOne(
        bookUrl: String,
        chapterIndex: Int,
        ordinal: Int,
    ): ChapterRoleAssignment?

    @Upsert
    suspend fun upsert(assignment: ChapterRoleAssignment)

    /** 角色改名/换池后同步所有引用它的分配行冗余字段（胶囊与标记全局更新）。 */
    @Query(
        """
        UPDATE chapter_role_assignments
        SET characterName = :name, voicePoolLabel = :poolLabel, updatedAt = :now
        WHERE bookUrl = :bookUrl AND characterId = :characterId
        """
    )
    suspend fun updateForCharacter(
        bookUrl: String,
        characterId: String,
        name: String,
        poolLabel: String,
        now: Long,
    )

    /** 重新分配前清空本章既有分配。 */
    @Query(
        """
        DELETE FROM chapter_role_assignments
        WHERE bookUrl = :bookUrl AND chapterIndex = :chapterIndex
        """
    )
    suspend fun deleteChapter(bookUrl: String, chapterIndex: Int)

    @Query(
        """
        DELETE FROM chapter_role_assignments
        WHERE bookUrl = :bookUrl AND chapterIndex = :chapterIndex AND quoteOrdinal = :ordinal
        """
    )
    suspend fun deleteOne(bookUrl: String, chapterIndex: Int, ordinal: Int)

    @Query("DELETE FROM chapter_role_assignments WHERE bookUrl = :bookUrl AND characterId = :characterId")
    suspend fun deleteForCharacter(bookUrl: String, characterId: String)

    /** 分配表 tab：每个角色被分配的句子数。 */
    @Query(
        """
        SELECT characterId AS characterId, COUNT(*) AS count
        FROM chapter_role_assignments
        GROUP BY characterId
        """
    )
    suspend fun countByCharacter(): List<CharacterAssignmentCount>

    /**
     * 本书真正被分配过台词的角色：主名 id 与当时写下的名字各算一份。
     *
     * `characterId` 这一列存的是两套 id（配音角色行 id 或官方档案 id），只按 id 认会把
     * 说过话的人判成「从没被分配过」；名字那一列是把档案与角色行认成同一个人的兜底。
     */
    @Query(
        """
        SELECT DISTINCT characterId AS characterId, characterName AS characterName
        FROM chapter_role_assignments
        WHERE bookUrl = :bookUrl
        """
    )
    suspend fun getCastRefsForBook(bookUrl: String): List<CastRef>

    /** 删书级联：残留分配会在同 URL 重导入后命中新书，表现为角色配错音。 */
    @Query("DELETE FROM chapter_role_assignments WHERE bookUrl = :bookUrl")
    suspend fun deleteForBook(bookUrl: String)
}

/** countByCharacter 投影行。 */
data class CharacterAssignmentCount(
    val characterId: String,
    val count: Int,
)

/** getCastRefsForBook 投影行。 */
data class CastRef(
    val characterId: String,
    val characterName: String,
)

/** getLastSeenBefore 投影行。 */
data class CastLastSeen(
    val characterId: String,
    val characterName: String,
    val lastChapterIndex: Int,
)
