package io.legado.app.help.storage

import android.app.Application
import io.legado.app.data.entities.ReadAloudVoiceEntity
import io.legado.app.data.repository.ReadAloudBackup
import io.legado.app.data.repository.ReadAloudBackupRepository
import io.legado.app.support.InMemoryAppDatabaseFixture
import io.legado.app.utils.GSON
import java.io.File
import java.lang.reflect.InvocationTargetException
import kotlin.coroutines.Continuation
import kotlin.coroutines.intrinsics.COROUTINE_SUSPENDED
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import splitties.init.injectAsAppCtx

/**
 * 朗读配置备份恢复的失败边界。
 *
 * 缺文件代表旧备份没有这张表，跳过；文件存在但内容损坏则不能当成旧备份静默跳过，
 * 否则同一批成员里其余表照常写入，形成“半套恢复”且上层只看到一个成功结果。
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [26])
class ReadAloudConfigRestoreCorruptMemberTest {

    private lateinit var app: Application
    private lateinit var fixture: InMemoryAppDatabaseFixture

    @Before
    fun setUp() {
        stopKoin()
        app = RuntimeEnvironment.getApplication().also { it.injectAsAppCtx() }
        fixture = InMemoryAppDatabaseFixture(app)
        startKoin {
            modules(module { single { ReadAloudBackupRepository(fixture.database) } })
        }
    }

    @After
    fun tearDown() {
        stopKoin()
        fixture.close()
    }

    @Test
    fun `存在但损坏的成员让朗读配置恢复整体失败而不写入其余表`() = runBlocking {
        val dir = File(app.cacheDir, "read-aloud-restore-corrupt").apply {
            deleteRecursively()
            mkdirs()
        }
        File(dir, ReadAloudBackup.FILE_VOICES).writeText(
            GSON.toJson(
                listOf(
                    ReadAloudVoiceEntity(
                        id = "voice-valid",
                        engineType = "system",
                        engineId = "sys",
                        speakerId = "s1",
                        displayName = "有效音色",
                    )
                )
            )
        )
        File(dir, ReadAloudBackup.FILE_BINDINGS).writeText("{ broken json")

        val error = runCatching { invokeRestoreReadAloudConfig(dir.absolutePath) }.exceptionOrNull()

        assertNotNull("损坏成员必须让恢复失败，而不是静默跳过", error)
        assertEquals(
            "解析失败时不能把同批的有效成员写入库中",
            0,
            fixture.database.readAloudVoiceDao.getVoices().size,
        )
    }

    @Test
    fun `旧备份缺少成员时仍按缺省跳过并恢复其余有效表`() = runBlocking {
        val dir = File(app.cacheDir, "read-aloud-restore-legacy").apply {
            deleteRecursively()
            mkdirs()
        }
        File(dir, ReadAloudBackup.FILE_VOICES).writeText(
            GSON.toJson(
                listOf(
                    ReadAloudVoiceEntity(
                        id = "voice-legacy",
                        engineType = "system",
                        engineId = "sys",
                        speakerId = "s1",
                        displayName = "旧备份音色",
                    )
                )
            )
        )

        invokeRestoreReadAloudConfig(dir.absolutePath)

        assertEquals(
            listOf("voice-legacy"),
            fixture.database.readAloudVoiceDao.getVoices().map { it.id },
        )
    }

    /** 私有 suspend 方法通过真实 Continuation 调用，不依赖 Kotlin 反射额外依赖。 */
    @Suppress("UNCHECKED_CAST")
    private suspend fun invokeRestoreReadAloudConfig(path: String) {
        val method = Restore::class.java.getDeclaredMethod(
            "restoreReadAloudConfig",
            String::class.java,
            Continuation::class.java,
        ).apply { isAccessible = true }
        suspendCoroutine<Unit> { continuation ->
            try {
                val result = method.invoke(Restore, path, continuation)
                if (result !== COROUTINE_SUSPENDED) continuation.resume(Unit)
            } catch (error: InvocationTargetException) {
                continuation.resumeWithException(error.targetException)
            }
        }
    }
}