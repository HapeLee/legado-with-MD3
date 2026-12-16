package io.legado.app.service

import android.app.Application
import android.support.v4.media.session.MediaSessionCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.exoplayer.ExoPlayer
import com.sun.net.httpserver.HttpServer
import io.legado.app.data.entities.HttpTTS
import io.legado.app.data.repository.HttpTtsRepository
import io.legado.app.data.repository.ReadAloudVoiceRepository
import io.legado.app.domain.gateway.DownloadCacheSettingsGateway
import io.legado.app.domain.gateway.OtherSettingsGateway
import io.legado.app.domain.gateway.ReadAloudSettingsGateway
import io.legado.app.domain.gateway.ReadAloudVoiceGateway
import io.legado.app.domain.gateway.ReadSettingsGateway
import io.legado.app.domain.model.readaloud.ReadAloudPlaybackCue
import io.legado.app.domain.model.readaloud.ReadAloudVoice
import io.legado.app.domain.model.settings.DownloadCacheSettings
import io.legado.app.domain.model.settings.OtherSettings
import io.legado.app.domain.model.settings.ReadAloudSettings
import io.legado.app.domain.model.settings.ReadSettings
import io.legado.app.domain.usecase.SyncHttpTtsCatalogUseCase
import io.legado.app.domain.usecase.SyncReadAloudVoicesUseCase
import io.legado.app.model.ReadAloud
import io.legado.app.model.ReadAloudSessionStore
import io.legado.app.model.ReadBook
import io.legado.app.support.InMemoryAppDatabaseFixture
import java.io.File
import java.lang.reflect.Proxy
import java.net.InetSocketAddress
import kotlin.coroutines.Continuation
import kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn
import kotlin.jvm.functions.Function1
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import splitties.init.injectAsAppCtx

/**
 * 跨引擎回落成功后，音频必须落在回落音色自己的缓存键上。
 *
 * 如果仍写原路由音色的键，原引擎恢复后同一句按旧键命中，播放器会读到回落音色的音频，
 * 且按原音色的合成倍速能力补偿播放倍速；听书下载固化的副本也会长期复用错音色。
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class HttpReadAloudFallbackCacheKeyTest {
    private lateinit var fixture: InMemoryAppDatabaseFixture
    private lateinit var service: HttpReadAloudService
    private lateinit var server: HttpServer
    private lateinit var ttsDir: File
    private val dispatcher = StandardTestDispatcher()

    private lateinit var failingSource: HttpTTS
    private lateinit var workingSource: HttpTTS
    private lateinit var routedVoice: ReadAloudVoice
    private lateinit var fallbackVoice: ReadAloudVoice

    @Before
    fun setUp() {
        stopKoin()
        Dispatchers.setMain(dispatcher)
        val app = RuntimeEnvironment.getApplication()
        app.injectAsAppCtx()
        fixture = InMemoryAppDatabaseFixture(app)
        val db = fixture.database
        val voices = ReadAloudVoiceRepository(db.readAloudVoiceDao, db)
        startKoin { modules(module {
            single { ReadAloudSessionStore() }
            single { HttpTtsRepository(db.httpTTSDao, db,
                SyncHttpTtsCatalogUseCase(SyncReadAloudVoicesUseCase(voices))) }
            single<ReadAloudVoiceGateway> { voices }
            single<DownloadCacheSettingsGateway> { object : DownloadCacheSettingsGateway {
                override val settings = MutableStateFlow(DownloadCacheSettings(cronetEnabled = false))
                override val currentSettings get() = settings.value
                override suspend fun update(transform: (DownloadCacheSettings) -> DownloadCacheSettings) {
                    settings.value = transform(settings.value)
                }
            } }
            single<ReadAloudSettingsGateway> { object : ReadAloudSettingsGateway {
                override val settings = MutableStateFlow(ReadAloudSettings(
                    ignoreAudioFocus = true, readAloudWakeLock = false,
                    streamReadAloudAudio = false, ttsParagraphInterval = 0,
                ))
                override val currentSettings get() = settings.value
                override suspend fun update(transform: (ReadAloudSettings) -> ReadAloudSettings) {
                    settings.value = transform(settings.value)
                }
            } }
            single<ReadSettingsGateway> { object : ReadSettingsGateway {
                override val settings = MutableStateFlow(ReadSettings())
                override val currentSettings get() = settings.value
                override suspend fun update(transform: (ReadSettings) -> ReadSettings) {
                    settings.value = transform(settings.value)
                }
            } }
            single<OtherSettingsGateway> { object : OtherSettingsGateway {
                override val settings = MutableStateFlow(OtherSettings())
                override val currentSettings get() = settings.value
                override suspend fun update(transform: (OtherSettings) -> OtherSettings) {
                    settings.value = transform(settings.value)
                }
            } }
        }) }

        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/fail") { exchange ->
            exchange.responseHeaders.add("Content-Type", "text/plain")
            val body = "source down".toByteArray()
            exchange.sendResponseHeaders(404, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/ok") { exchange ->
            exchange.responseHeaders.add("Content-Type", "audio/mpeg")
            exchange.sendResponseHeaders(200, 3)
            exchange.responseBody.use { it.write(byteArrayOf(1, 2, 3)) }
        }
        server.start()
        val base = "http://127.0.0.1:${server.address.port}"
        failingSource = HttpTTS(
            id = 101, name = "failing", url = "$base/fail", synthesisThreadCount = 1,
        )
        workingSource = HttpTTS(
            id = 102, name = "working", url = "$base/ok", synthesisThreadCount = 1,
        )
        db.httpTTSDao.insert(failingSource)
        db.httpTTSDao.insert(workingSource)
        routedVoice = ReadAloudVoice(
            id = "http-routed", engineType = ReadAloudVoice.ENGINE_HTTP,
            engineId = failingSource.id.toString(), speakerId = "orig", displayName = "原音色",
        )
        fallbackVoice = ReadAloudVoice(
            id = "http-fallback", engineType = ReadAloudVoice.ENGINE_HTTP,
            engineId = workingSource.id.toString(), speakerId = "other", displayName = "回落音色",
        )
        runBlocking {
            voices.upsertVoice(routedVoice)
            voices.upsertVoice(fallbackVoice)
        }

        setStatic("isRun", false)
        ReadBook.clearCurrentBook()
        setStatic("stopRequested", false)
        setStatic("pause", false)
        ReadAloud.httpTTS = failingSource
        service = Robolectric.buildService(HttpReadAloudService::class.java).get()
        val player = Proxy.newProxyInstance(
            ExoPlayer::class.java.classLoader,
            arrayOf(ExoPlayer::class.java),
        ) { _, method, _ ->
            when (method.returnType) {
                java.lang.Boolean.TYPE -> false
                java.lang.Integer.TYPE -> 0
                java.lang.Long.TYPE -> 0L
                java.lang.Float.TYPE -> 0f
                else -> null
            }
        } as ExoPlayer
        setField("exoPlayer\$delegate", lazyOf(player))
        ttsDir = File(app.cacheDir, "fallback-cache-test").apply {
            deleteRecursively()
            mkdirs()
        }
        setField("ttsFolderPath\$delegate", lazyOf(ttsDir.absolutePath + File.separator))
    }

    @After
    fun tearDown() {
        server.stop(0)
        if (::service.isInitialized) {
            service.playStop()
            service.lifecycleScope.cancel()
            BaseReadAloudService::class.java.getDeclaredMethod("getMediaSessionCompat").apply {
                isAccessible = true
                (invoke(service) as MediaSessionCompat).release()
            }
        }
        ReadAloud.httpTTS = null
        BaseReadAloudService.requestStop()
        ReadBook.stopAutoSaveSession()
        fixture.close()
        stopKoin()
        Dispatchers.resetMain()
    }

    @Test
    fun fallbackAudioIsStoredUnderFallbackVoiceKeyNotRoutedVoiceKey() {
        val content = "回落后的这一句"
        val routedFileName = md5Name(content, routedVoice)
        val fallbackFileName = md5Name(content, fallbackVoice)
        assertTrue(routedFileName != fallbackFileName)

        val result = runBlocking {
            invokeSynthesizeFileWithRetry(
                routedVoice = routedVoice,
                speakText = content,
                fileName = routedFileName,
                httpTts = failingSource,
                fallbackFileName = { voice -> md5Name(content, voice) },
            )
        }

        assertNotNull(result)
        assertEquals("Success", result!!.javaClass.simpleName)
        val actualName = result.javaClass.getDeclaredMethod("getFileName")
            .apply { isAccessible = true }.invoke(result) as String
        val actualVoice = result.javaClass.getDeclaredMethod("getVoice")
            .apply { isAccessible = true }.invoke(result) as ReadAloudVoice
        assertEquals("音频必须记在回落音色自己的键下", fallbackFileName, actualName)
        assertEquals(fallbackVoice, actualVoice)
        assertTrue("回落产物必须落在回落键", File(ttsDir, "$fallbackFileName.mp3").isFile)
        assertFalse("原音色的缓存槽位不能被回落产物污染", File(ttsDir, "$routedFileName.mp3").exists())
        assertTrue(
            File(ttsDir, "$fallbackFileName.mp3").readBytes().contentEquals(byteArrayOf(1, 2, 3))
        )
    }

    private fun sourceKeyOf(voice: ReadAloudVoice): String {
        val method = HttpReadAloudService::class.java.getDeclaredMethod(
            "sourceKeyForCue",
            ReadAloudVoice::class.java,
            ReadAloudPlaybackCue::class.java,
            HttpTTS::class.java,
        ).apply { isAccessible = true }
        return method.invoke(service, voice, null, failingSource) as String
    }

    private fun md5Name(content: String, voice: ReadAloudVoice): String {
        val method = HttpReadAloudService::class.java.getDeclaredMethod(
            "md5SpeakFileName",
            String::class.java,
            String::class.java,
            HttpTTS::class.java,
            String::class.java,
        ).apply { isAccessible = true }
        return method.invoke(service, content, "", null, sourceKeyOf(voice)) as String
    }

    private suspend fun invokeSynthesizeFileWithRetry(
        routedVoice: ReadAloudVoice,
        speakText: String,
        fileName: String,
        httpTts: HttpTTS,
        fallbackFileName: (ReadAloudVoice) -> String,
    ): Any? = suspendCoroutineUninterceptedOrReturn { cont ->
        val method = HttpReadAloudService::class.java.getDeclaredMethod(
            "synthesizeFileWithRetry",
            ReadAloudVoice::class.java,
            ReadAloudPlaybackCue::class.java,
            String::class.java,
            String::class.java,
            HttpTTS::class.java,
            Function1::class.java,
            Continuation::class.java,
        ).apply { isAccessible = true }
        method.invoke(
            service, routedVoice, null, speakText, fileName, httpTts, fallbackFileName, cont,
        )
    }

    private fun setStatic(name: String, value: Any) {
        BaseReadAloudService::class.java.getDeclaredField(name).apply {
            isAccessible = true
            set(null, value)
        }
    }

    private fun setField(name: String, value: Any) {
        HttpReadAloudService::class.java.getDeclaredField(name).apply {
            isAccessible = true
            set(service, value)
        }
    }
}