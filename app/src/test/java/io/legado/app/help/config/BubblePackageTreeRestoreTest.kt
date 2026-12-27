package io.legado.app.help.config

import android.app.Application
import io.legado.app.R
import io.legado.app.data.repository.HighlightRuleRepository
import io.legado.app.data.repository.ReadStyleConfigStore
import io.legado.app.data.repository.ReadStyleRepository
import io.legado.app.data.repository.SettingsRepository
import io.legado.app.support.InMemoryAppDatabaseFixture
import io.legado.app.domain.gateway.AppLocaleGateway
import io.legado.app.domain.gateway.AppShellSettingsGateway
import io.legado.app.domain.gateway.ReadSettingsGateway
import io.legado.app.domain.gateway.ReadStyleGateway
import io.legado.app.domain.model.RestoreCategoryStatus
import io.legado.app.domain.model.RestoreMode
import io.legado.app.domain.model.settings.AppShellSettings
import io.legado.app.domain.model.settings.ReadSettings
import io.legado.app.help.config.AppConfigStore
import io.legado.app.help.storage.BACKUP_MANIFEST_FILE_NAME
import io.legado.app.help.storage.BACKUP_MANIFEST_STATUS_EMPTY
import io.legado.app.help.storage.Backup
import io.legado.app.help.storage.BackupManifestCategory
import io.legado.app.help.storage.BackupManifestCodec
import io.legado.app.help.storage.BackupManifestDocument
import io.legado.app.help.storage.Restore
import io.legado.app.model.BookCover
import io.legado.app.utils.compress.ZipUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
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
import splitties.init.injectAsAppCtx
import java.io.File
import java.lang.reflect.Proxy
import java.util.UUID

/**
 * 备份恢复的整树替换路径（[BubblePackageManager.replacePackageTree]）。
 *
 * 只覆盖「备份内容本身决定成败」的场景：整树替换、坏包整体拒绝、空备份拒绝。
 * 事务失败注入由 [BubbleDirectoryTransactionTest] 负责；「当前生效包回落到内置」需要设置网关，
 * 不在本类覆盖。
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class BubblePackageTreeRestoreTest {

    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var root: File
    private lateinit var database: InMemoryAppDatabaseFixture

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Default)
        val app = RuntimeEnvironment.getApplication().also { it.injectAsAppCtx() }
        AppConfigStore.init(app)
        stopKoin()
        val readSettings = MutableStateFlow(ReadSettings())
        val shellSettings = MutableStateFlow(AppShellSettings())
        val locale = MutableStateFlow("auto")
        val readSettingsGateway = object : ReadSettingsGateway {
            override val currentSettings: ReadSettings get() = readSettings.value
            override val settings = readSettings
            override suspend fun update(transform: (ReadSettings) -> ReadSettings) {
                readSettings.value = transform(readSettings.value)
            }
        }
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
                    single<ReadSettingsGateway> { readSettingsGateway }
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
        database = InMemoryAppDatabaseFixture(app)
        val styleRepo = ReadStyleRepository(HighlightRuleRepository(database.database.highlightRuleDao, app))
        ReadBookConfig.initialize(ReadStyleConfigStore(styleRepo), readSettingsGateway)
        root = folder.newFolder("bubblePackages")
    }

    @After
    fun tearDown() {
        database.close()
        Dispatchers.resetMain()
        stopKoin()
    }

    @Test
    fun replacesWholeTreeWithBackupPackages() {
        writePackage(File(root, "old"), "Old")
        val staging = newStaging().also { writePackage(File(it, "demo"), "Demo") }

        val installed = runBlocking { BubblePackageManager.replacePackageTree(staging, root) }

        assertEquals(1, installed)
        assertTrue(File(root, "demo/bubble.json").isFile)
        assertFalse("整树替换应移除本地多出来的包", File(root, "old").exists())
        assertFalse("staging 必须被清理", staging.exists())
        assertTrue("不应留下备份/失败目录", root.listFiles().orEmpty().none { it.name.startsWith('.') })
    }

    @Test
    fun rejectsBackupWithInvalidPackageAndKeepsOldTree() {
        writePackage(File(root, "old"), "Old")
        val staging = newStaging().also {
            writePackage(File(it, "demo"), "Demo")
            File(it, "broken").mkdirs()
        }

        val error = runCatching {
            runBlocking { BubblePackageManager.replacePackageTree(staging, root) }
        }.exceptionOrNull()

        assertTrue(error is IllegalArgumentException)
        assertTrue("坏包必须让整次恢复被拒绝", File(root, "old/bubble.json").isFile)
        assertFalse(File(root, "demo").exists())
        assertTrue(root.listFiles().orEmpty().none { it.name.startsWith('.') })
    }

    @Test
    fun rejectsEmptyBackupTree() {
        writePackage(File(root, "old"), "Old")
        val staging = newStaging()

        val error = runCatching {
            runBlocking { BubblePackageManager.replacePackageTree(staging, root) }
        }.exceptionOrNull()

        assertTrue(error is IllegalArgumentException)
        assertTrue(File(root, "old/bubble.json").isFile)
    }

    @Test
    fun rejectsUnrecognizedAndEmptyFilesBeforeRestoring() = runBlocking {
        val backup = folder.newFolder("backup")
        File(backup, "unrelated.json").writeText("[]")
        File(backup, "bookshelf.json").createNewFile()
        File(backup, "bubblePackages/demo").mkdirs()
        File(backup, "bubblePackages/demo/bubble.json").createNewFile()

        val error = runCatching { Restore.restoreUnzipped(backup.absolutePath) }.exceptionOrNull()

        assertTrue(error is IllegalArgumentException)
        assertEquals(RuntimeEnvironment.getApplication().getString(R.string.invalid_format), error?.message)
    }

    @Test
    fun missingAppearanceFilesAreOptionalButDamagedItemsAreReportedTogether() = runBlocking {
        val emptyBackup = folder.newFolder("empty-backup")
        File(emptyBackup, BACKUP_MANIFEST_FILE_NAME).writeText(
            BackupManifestCodec.toJson(
                BackupManifestDocument(
                    appVersion = "3.26.28",
                    createdAt = 1_764_950_400_000L,
                    categories = emptyList(),
                )
            )
        )
        assertTrue(
            Restore.restoreUnzipped(
                emptyBackup.absolutePath,
                RestoreMode.USE_BACKUP,
                selectedCategories = setOf("themeConfig", "coverConfig", "readSettings", "bubblePackages"),
            ).success
        )

        val backup = folder.newFolder("backup")
        val original = File(ThemeConfigStore.configFilePath).apply { writeText("[]") }
        File(backup, ThemeConfigStore.configFileName).writeText("[{}]")
        File(backup, BookCover.configFileName).writeText("""{"broken""")
        File(backup, ReadBookConfig.configFileName).writeText("[]")
        File(backup, ReadBookConfig.shareConfigFileName).writeText("broken")
        File(backup, Backup.bubblePackagesDirName + "/demo").mkdirs()

        val result = Restore.restoreUnzipped(
            backup.absolutePath,
            RestoreMode.USE_BACKUP,
            selectedCategories = setOf("themeConfig", "coverConfig", "readSettings", "bubblePackages"),
        )
        val byId = result.categories.associateBy { it.categoryId }

        assertFalse(result.success)
        assertEquals(RestoreCategoryStatus.FAILED, byId["themeConfig"]?.status)
        assertEquals(RestoreCategoryStatus.FAILED, byId["coverConfig"]?.status)
        assertEquals(RestoreCategoryStatus.FAILED, byId["readSettings"]?.status)
        assertEquals(RestoreCategoryStatus.FAILED, byId["bubblePackages"]?.status)
        assertEquals("[]", original.readText())
    }

    @Test
    fun rejectsDamagedLegacyZipAndUnstructuredBubbleDirectory() = runBlocking {
        val legacy = folder.newFolder("legacy")
        File(legacy, Backup.legacyBubblePackagesFileName).writeText("broken")
        val legacyResult = Restore.restoreUnzipped(
            legacy.absolutePath,
            RestoreMode.USE_BACKUP,
            selectedCategories = setOf("bubblePackages"),
        )
        assertFalse(legacyResult.success)
        assertEquals(
            RestoreCategoryStatus.FAILED,
            legacyResult.categories.associateBy { it.categoryId }["bubblePackages"]?.status,
        )

        val current = folder.newFolder("current")
        val tree = File(current, Backup.bubblePackagesDirName).apply { mkdirs() }
        File(tree, "stray.txt").writeText("broken")
        val currentResult = Restore.restoreUnzipped(
            current.absolutePath,
            RestoreMode.USE_BACKUP,
            selectedCategories = setOf("bubblePackages"),
        )
        assertFalse(currentResult.success)
        assertEquals(
            RestoreCategoryStatus.FAILED,
            currentResult.categories.associateBy { it.categoryId }["bubblePackages"]?.status,
        )
    }

    @Test
    fun legacyZipStillInstallsValidPackagesWhenOneManifestIsBroken() = runBlocking {
        val backup = folder.newFolder("legacy")
        val archive = File(backup, Backup.legacyBubblePackagesFileName)
        val broken = folder.newFolder("broken")
        File(broken, "bubble.json").writeText("broken")
        val valid = folder.newFolder("valid")
        writePackage(valid, "Valid")
        assertTrue(ZipUtils.zipFiles(listOf(broken.absolutePath, valid.absolutePath), archive.absolutePath))

        val result = Restore.restoreUnzipped(
            backup.absolutePath,
            RestoreMode.USE_BACKUP,
            selectedCategories = setOf("bubblePackages"),
        )
        assertFalse(result.success)
        assertEquals(
            RestoreCategoryStatus.FAILED,
            result.categories.associateBy { it.categoryId }["bubblePackages"]?.status,
        )
        assertTrue(File(BubblePackageManager.rootDir, "valid/bubble.json").isFile)
        assertFalse(File(BubblePackageManager.rootDir, "broken").exists())
    }

    @Test
    fun clearThenRestoreWithExplicitEmptyBubbleManifestClearsLocalPackages() = runBlocking {
        val localDir = File(BubblePackageManager.rootDir, "old")
        writePackage(localDir, "Old")
        val backup = folder.newFolder("empty-bubble-backup")
        File(backup, BACKUP_MANIFEST_FILE_NAME).writeText(
            BackupManifestCodec.toJson(
                BackupManifestDocument(
                    appVersion = "3.26.28",
                    createdAt = 1_764_950_400_000L,
                    categories = listOf(
                        BackupManifestCategory("bubblePackages", BACKUP_MANIFEST_STATUS_EMPTY, 0),
                    ),
                )
            )
        )

        val result = Restore.restoreUnzipped(
            backup.absolutePath,
            RestoreMode.CLEAR_THEN_RESTORE,
            selectedCategories = setOf("bubblePackages"),
        )

        assertTrue(result.success)
        assertFalse("显式空气泡包清空恢复应删除本机旧包", localDir.exists())
    }

    @Test
    fun allowsEmptyTreeWhenExplicitlyRequested() {
        writePackage(File(root, "old"), "Old")
        val staging = newStaging()

        val installed = runBlocking {
            BubblePackageManager.replacePackageTree(staging, root, allowEmpty = true)
        }

        assertEquals(0, installed)
        assertFalse(File(root, "old").exists())
        assertFalse(staging.exists())
        assertTrue(root.listFiles().orEmpty().isEmpty())
    }

    private fun newStaging(): File =
        File(root.parentFile, ".bubble-test-staging-${UUID.randomUUID()}").apply { mkdirs() }

    private fun writePackage(dir: File, name: String) {
        dir.mkdirs()
        File(dir, "bubble.json").writeText(
            """{"name":"$name","dirName":"${dir.name}",""" +
                """"svgTemplate":"<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 24 24\">""" +
                """<path d=\"M0 0h24v24H0z\"/></svg>","formatVersion":1}"""
        )
    }
}
