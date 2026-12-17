package io.legado.app.data

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import io.legado.app.support.InMemoryAppDatabaseFixture
import java.io.File
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import splitties.init.injectAsAppCtx

/**
 * 137→138 迁移回归（切片 3 的测试落点）。
 *
 * 用 137 的导出 schema 原样建旧库、写入旧记录，再交给真实的 Room 打开：
 * 升级走的是生产同一个 AutoMigration，打开成功本身就通过了 138 全量 schema 校验。
 * 断言三件：新列默认值为 0、旧记录逐字可读、版本号落到 138。
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class AppDatabaseMigration137To138Test {

    private lateinit var fixture: InMemoryAppDatabaseFixture
    private lateinit var dbFile: File

    @Before fun setUp() {
        val app = RuntimeEnvironment.getApplication()
        app.injectAsAppCtx()
        // 只为接管顶层 appDb 缓存值；迁移用的文件库在下面单独建
        fixture = InMemoryAppDatabaseFixture(app)
        dbFile = File(app.cacheDir, "migration-137-to-138.db")
        dbFile.delete()
    }

    @After fun tearDown() {
        fixture.close()
        dbFile.delete()
    }

    private fun schemaFile(name: String): File {
        var dir = File(System.getProperty("user.dir") ?: ".")
        repeat(4) {
            listOf(
                File(dir, "schemas/io.legado.app.data.AppDatabase/$name"),
                File(dir, "app/schemas/io.legado.app.data.AppDatabase/$name"),
            ).firstOrNull { it.isFile }?.let { return it }
            dir = dir.parentFile ?: return@repeat
        }
        error("找不到 schema 文件：$name")
    }

    /** 按 137 导出 schema 建旧库：建表、建索引、写 identity hash，与旧版本安装后的库一致。 */
    private fun create137Database() {
        val schema = JSONObject(schemaFile("137.json").readText()).getJSONObject("database")
        val db = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        try {
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                val tableName = entity.getString("tableName")
                db.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", tableName))
                val indices = entity.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) {
                    db.execSQL(
                        indices.getJSONObject(j).getString("createSql")
                            .replace("\${TABLE_NAME}", tableName),
                    )
                }
            }
            schema.optJSONArray("views")?.let { views ->
                for (i in 0 until views.length()) {
                    val view = views.getJSONObject(i)
                    db.execSQL(
                        view.getString("createSql").replace("\${VIEW_NAME}", view.getString("viewName")),
                    )
                }
            }
            val setup = schema.getJSONArray("setupQueries")
            for (i in 0 until setup.length()) db.execSQL(setup.getString(i))
            db.execSQL("PRAGMA user_version = 137")
        } finally {
            db.close()
        }
    }

    @Test fun `旧库升级到138后三列默认为0且旧记录可读`() {
        create137Database()
        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { db ->
            db.execSQL(
                "INSERT INTO read_aloud_audio_downloads " +
                    "(bookUrl, chapterIndex, title, files, createTime, expectedSentenceCount) " +
                    "VALUES ('https://example.com/book/1', 3, '第三章', 'a.mp3,b.mp3', 123, 2)",
            )
            db.execSQL(
                "INSERT INTO cloud_tts_engines " +
                    "(id, name, provider, apiKey, createdAt, updatedAt) " +
                    "VALUES ('eng-1', '引擎一', 'mimo', 'enc:v1:opaque', 100, 200)",
            )
        }

        val app = RuntimeEnvironment.getApplication()
        val room = Room.databaseBuilder(app, AppDatabase::class.java, dbFile.absolutePath)
            .allowMainThreadQueries()
            .build()
        try {
            room.openHelper.readableDatabase.query(
                "SELECT totalBytes, totalDurationMs, title, files, createTime, expectedSentenceCount " +
                    "FROM read_aloud_audio_downloads",
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(0L, cursor.getLong(0))
                assertEquals(0L, cursor.getLong(1))
                assertEquals("第三章", cursor.getString(2))
                assertEquals("a.mp3,b.mp3", cursor.getString(3))
                assertEquals(123L, cursor.getLong(4))
                assertEquals(2, cursor.getInt(5))
            }
            room.openHelper.readableDatabase.query(
                "SELECT maxConcurrency, apiKey, name, enabled FROM cloud_tts_engines",
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(0, cursor.getInt(0))
                assertEquals("enc:v1:opaque", cursor.getString(1))
                assertEquals("引擎一", cursor.getString(2))
                assertEquals(1, cursor.getInt(3))
            }
            room.openHelper.readableDatabase.query("PRAGMA user_version").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(138, cursor.getInt(0))
            }
            // 新列升级后可写可读：不只是默认值摆在那
            room.openHelper.writableDatabase.execSQL(
                "UPDATE read_aloud_audio_downloads SET totalBytes = 2048, totalDurationMs = 9000",
            )
            room.openHelper.readableDatabase.query(
                "SELECT totalBytes, totalDurationMs FROM read_aloud_audio_downloads",
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(2048L, cursor.getLong(0))
                assertEquals(9000L, cursor.getLong(1))
            }
        } finally {
            room.close()
        }
    }
}