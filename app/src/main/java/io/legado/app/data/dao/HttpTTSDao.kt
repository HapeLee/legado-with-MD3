package io.legado.app.data.dao

import androidx.room.*
import io.legado.app.data.entities.HttpTTS
import kotlinx.coroutines.flow.Flow

@Dao
interface HttpTTSDao {

    val all: List<HttpTTS> get() = getAllSources()

    @Transaction
    @Query("select * from httpTTS order by name")
    fun getAllSources(): List<HttpTTS>

    @Transaction
    @Query("select * from httpTTS order by name")
    fun flowAll(): Flow<List<HttpTTS>>

    /**
     * 与 [all] 同义，但走协程查询。
     *
     * 阻塞版在 `withTransaction` 里调用会被 Room 的 `assertNotSuspendingTransaction`
     * 直接拒绝（「Cannot access database on a different coroutine context inherited
     * from a suspending transaction」），事务内的读必须用挂起查询。
     */
    @Transaction
    @Query("select * from httpTTS order by name")
    suspend fun getAllSourcesSuspend(): List<HttpTTS>

    @Query("select * from httpTTS where id = :id")
    suspend fun getSuspend(id: Long): HttpTTS?

    @Transaction
    @Query("select id from httpTTS")
    fun getIds(): List<Long>

    @get:Query("select count(*) from httpTTS")
    val count: Int

    @Query("select * from httpTTS where id = :id")
    fun get(id: Long): HttpTTS?

    @Query("select name from httpTTS where id = :id")
    fun getName(id: Long): String?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insert(vararg httpTTS: HttpTTS)

    @Delete
    fun delete(vararg httpTTS: HttpTTS)

    @Update
    fun update(vararg httpTTS: HttpTTS)

    @Query("delete from httpTTS where id < 0")
    fun deleteDefault()
}