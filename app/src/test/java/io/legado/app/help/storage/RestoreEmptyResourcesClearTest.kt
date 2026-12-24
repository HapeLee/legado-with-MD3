package io.legado.app.help.storage

import android.app.Application
import io.legado.app.data.repository.SettingsRepository
import io.legado.app.domain.gateway.AppLocaleGateway
import io.legado.app.domain.gateway.AppShellSettingsGateway
import io.legado.app.domain.gateway.ReadSettingsGateway
import io.legado.app.domain.gateway.ReadStyleGateway
import io.legado.app.domain.model.BackupRestoreProgress
import io.legado.app.domain.model.BackupRestoreStage
import io.legado.app.domain.model.RestoreMode
import io.legado.app.domain.model.settings.AppShellSettings
import io.legado.app.domain.model.settings.ReadSettings
import io.legado.app.help.config.AppConfigStore
import io.legado.app.utils.externalFiles
import io.legado.app.utils.getFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import splitties.init.appCtx
import splitties.init.injectAsAppCtx
import java.io.File
import java.lang.reflect.Proxy

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class RestoreEmptyResourcesClearTest {

    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var bgDir: File
    private lateinit var configResourceDir: File
    private var previousHighlightIgnored: Boolean? = null

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Default)
        val app = RuntimeEnvironment.getApplication().also { it.injectAsAppCtx() }
        AppConfigStore.init(app)
        stopKoin()
        val readSettings = MutableStateFlow(ReadSettings())
        val shellSettings = MutableStateFlow(AppShellSettings())
        val locale = MutableStateFlow("auto")
        startKoin {
            modules(
                module {
                    single { SettingsRepository() }
                    single<AppShellSettingsGateway> {
                        object : AppShellSettingsGateway {
                            override val currentSettings: AppShellSettings get() = shellSettings.value
                            override val settings = shellSettings
                            override suspend fun update(transform: (AppShellSettings) -> AppShellSettings) {
                                shellSettings.value = transform(shellSettings.value)
                            }
                        }
                    }
                    single<AppLocaleGateway> {
                        object : AppLocaleGateway {
                            override val currentLanguage: String get() = locale.value
                            override val language = locale
                            override fun setLanguage(language: String) { locale.value = language }
                            override fun synchronizeFromPlatform() {}
                            override fun migrateLegacyLanguage(language: String) {}
                        }
                    }
                    single<ReadSettingsGateway> {
                        object : ReadSettingsGateway {
                            override val currentSettings: ReadSettings get() = readSettings.value
                            override val settings = readSettings
                            override suspend fun update(transform: (ReadSettings) -> ReadSettings) {
                                readSettings.value = transform(readSettings.value)
                            }
                        }
                    }
                    single<ReadStyleGateway> {
                        Proxy.newProxyInstance(
                            ReadStyleGateway::class.java.classLoader,
                            arrayOf(ReadStyleGateway::class.java),
                        ) { _, method, _ ->
                            when (method.name) {
                                "exportConfigsJson" -> "[]"
                                "exportShareConfigJson" -> "{}"
                                "allBackgroundImagePaths" -> emptyList<String>()
                                else -> null
                            }
                        } as ReadStyleGateway
                    }
                }
            )
        }
        previousHighlightIgnored = BackupConfig.dbIgnoreConfig["highlightRule"]
        bgDir = appCtx.externalFiles.getFile("bg").apply {
            deleteRecursively()
            mkdirs()
        }
        configResourceDir = appCtx.externalFiles.getFile("config-resources").apply {
            deleteRecursively()
            mkdirs()
        }
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        val prev = previousHighlightIgnored
        if (prev == null) {
            BackupConfig.dbIgnoreConfig.remove("highlightRule")
        } else {
            BackupConfig.dbIgnoreConfig["highlightRule"] = prev
        }
        stopKoin()
    }

    @Test
    fun `clearThenRestore with explicit empty manifest clears bg and config resources`() = runBlocking {
        val localBg = File(bgDir, "old_bg.png").apply { writeText("bg") }
        val localConfigRes = File(configResourceDir, "theme/old_font.ttf").apply {
            parentFile?.mkdirs()
            writeText("font")
        }
        val backup = folder.newFolder("empty-manifest-backup")
        File(backup, BACKUP_MANIFEST_FILE_NAME).writeText(
            BackupManifestCodec.toJson(
                BackupManifestDocument(
                    appVersion = "3.26.28",
                    createdAt = 1_764_950_400_000L,
                    categories = listOf(
                        BackupManifestCategory("backgroundResources", BACKUP_MANIFEST_STATUS_EMPTY, 0),
                        BackupManifestCategory("configResources", BACKUP_MANIFEST_STATUS_EMPTY, 0),
                    ),
                )
            )
        )

        val bgResult = Restore.restoreUnzipped(
            backup.absolutePath,
            RestoreMode.CLEAR_THEN_RESTORE,
            selectedCategories = setOf("backgroundResources"),
        )
        val configResult = Restore.restoreUnzipped(
            backup.absolutePath,
            RestoreMode.CLEAR_THEN_RESTORE,
            selectedCategories = setOf("configResources"),
        )

        assertTrue(bgResult.success)
        assertTrue(configResult.success)
        assertFalse("显式空背景备份清空恢复应删除本机背景", localBg.exists())
        assertFalse("显式空配置资源备份清空恢复应删除本机配置资源", localConfigRes.exists())
    }

    @Test
    fun `ui path full clearThenRestore clears stale config resources when all non ignored dependents clear`() = runBlocking {
        BackupConfig.dbIgnoreConfig["highlightRule"] = true
        val staleFont = File(configResourceDir, "stale/old_font.ttf").apply {
            parentFile?.mkdirs()
            writeText("stale-font")
        }
        val nonIgnoredDependents = BackupRestoreCategoryCatalog.resourceDependenciesByCategory
            .filterValues { "configResources" in it }
            .keys
            .filter { it != "highlightRule" }
        val backup = folder.newFolder("ui-full-clear-empty-config-res")
        File(backup, BACKUP_MANIFEST_FILE_NAME).writeText(
            BackupManifestCodec.toJson(
                BackupManifestDocument(
                    appVersion = "3.26.28",
                    createdAt = 1_764_950_400_000L,
                    categories = listOf(
                        BackupManifestCategory("configResources", BACKUP_MANIFEST_STATUS_EMPTY, 0),
                    ),
                )
            )
        )

        val result = Restore.restoreUnzipped(
            backup.absolutePath,
            RestoreMode.CLEAR_THEN_RESTORE,
            selectedCategories = (nonIgnoredDependents + "configResources").toSet(),
        )

        assertTrue(result.success)
        assertFalse("全部未忽略依赖类别清空且 manifest 显式为空时应清理旧配置资源", staleFont.exists())
    }

    @Test
    fun `merge restore with explicit empty manifest preserves local resources`() = runBlocking {
        val localBg = File(bgDir, "keep_bg.png").apply { writeText("bg") }
        val localConfigRes = File(configResourceDir, "keep_font.ttf").apply { writeText("font") }
        val backup = folder.newFolder("empty-merge-backup")
        File(backup, BACKUP_MANIFEST_FILE_NAME).writeText(
            BackupManifestCodec.toJson(
                BackupManifestDocument(
                    appVersion = "3.26.28",
                    createdAt = 1_764_950_400_000L,
                    categories = listOf(
                        BackupManifestCategory("backgroundResources", BACKUP_MANIFEST_STATUS_EMPTY, 0),
                        BackupManifestCategory("configResources", BACKUP_MANIFEST_STATUS_EMPTY, 0),
                    ),
                )
            )
        )

        val result = Restore.restoreUnzipped(
            backup.absolutePath,
            RestoreMode.USE_BACKUP,
            selectedCategories = setOf("backgroundResources", "configResources"),
        )

        assertTrue(result.success)
        assertTrue(localBg.isFile)
        assertTrue(localConfigRes.isFile)
    }

    @Test
    fun `legacy backup without manifest or resource dirs does not clear local resources`() = runBlocking {
        val localBg = File(bgDir, "keep_bg.png").apply { writeText("bg") }
        val localConfigRes = File(configResourceDir, "keep_font.ttf").apply { writeText("font") }
        val backup = folder.newFolder("legacy-no-resource-backup")
        File(backup, "bookshelf.json").writeText("[]")

        val bgResult = Restore.restoreUnzipped(
            backup.absolutePath,
            RestoreMode.CLEAR_THEN_RESTORE,
            selectedCategories = setOf("backgroundResources"),
        )
        val configResult = Restore.restoreUnzipped(
            backup.absolutePath,
            RestoreMode.CLEAR_THEN_RESTORE,
            selectedCategories = setOf("configResources"),
        )

        assertTrue(bgResult.success)
        assertTrue(configResult.success)
        assertTrue("旧备份无清单且无背景目录时不得误删本机背景", localBg.isFile)
        assertTrue("旧备份无清单且无资源目录时不得误删本机配置资源", localConfigRes.isFile)
    }

    @Test
    fun `partial clearThenRestore of configResources preserves unselected category resources`() = runBlocking {
        val sharedThemeFont = File(configResourceDir, "appFontPath_keep.ttf").apply { writeText("theme-font") }
        val backup = folder.newFolder("partial-config-backup")
        val resDir = File(backup, "${Backup.configResourceDirName}/mainNav").apply { mkdirs() }
        File(resDir, "custom_icon.png").writeText("new-icon")
        val payload = BackupConfigPayloadCodec.encodeCategory(
            values = mapOf("mainNavCustomIcon" to "backup-resource:mainNav/custom_icon.png"),
        ).json!!
        File(backup, BackupConfigPayloadCodec.mainNavigationSettingsFileName).writeText(payload)

        val result = Restore.restoreUnzipped(
            backup.absolutePath,
            RestoreMode.CLEAR_THEN_RESTORE,
            selectedCategories = setOf("configResources", BackupConfig.configCategoryMainNavigation),
        )

        assertTrue(result.success)
        assertTrue("被选中类别引用的资源应被同步复制", File(configResourceDir, "mainNav/custom_icon.png").isFile)
        assertTrue("部分勾选不得删除未选类别共享的字体资源", sharedThemeFont.isFile)
        assertEquals("theme-font", sharedThemeFont.readText())
    }

    @Test
    fun `restore progress closes with current equal to total`() = runBlocking {
        val backup = folder.newFolder("progress-backup")
        File(backup, BACKUP_MANIFEST_FILE_NAME).writeText(
            BackupManifestCodec.toJson(
                BackupManifestDocument(
                    appVersion = "3.26.28",
                    createdAt = 1_764_950_400_000L,
                    categories = listOf(
                        BackupManifestCategory("backgroundResources", BACKUP_MANIFEST_STATUS_EMPTY, 0),
                        BackupManifestCategory("configResources", BACKUP_MANIFEST_STATUS_EMPTY, 0),
                    ),
                )
            )
        )
        val opId = "progress-test-op"
        val events = mutableListOf<BackupRestoreProgress>()
        val collector = launch {
            BackupRestoreProgressBus.events
                .filter { it.operationId == opId }
                .collect { event -> events += event }
        }
        kotlinx.coroutines.yield()

        Restore.restoreUnzipped(
            path = backup.absolutePath,
            mode = RestoreMode.USE_BACKUP,
            selectedCategories = setOf("backgroundResources", "configResources"),
            operationId = opId,
        )
        withTimeout(5_000L) {
            while (events.none { it.stage == BackupRestoreStage.COMPLETE }) {
                kotlinx.coroutines.yield()
            }
        }
        collector.cancel()

        val last = events.last { it.stage == BackupRestoreStage.COMPLETE }
        assertEquals(BackupRestoreStage.COMPLETE, last.stage)
        assertEquals(2, last.total)
        assertEquals(2, last.current)
    }
}
