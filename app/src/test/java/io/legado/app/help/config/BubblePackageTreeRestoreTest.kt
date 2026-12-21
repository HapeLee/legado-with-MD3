package io.legado.app.help.config

import android.app.Application
import io.legado.app.R
import io.legado.app.help.storage.Backup
import io.legado.app.help.storage.Restore
import io.legado.app.model.BookCover
import io.legado.app.utils.compress.ZipUtils
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import splitties.init.injectAsAppCtx
import java.io.File
import java.util.UUID

/**
 * 备份恢复的整树替换路径（[BubblePackageManager.replacePackageTree]）。
 *
 * 只覆盖「备份内容本身决定成败」的场景：整树替换、坏包整体拒绝、空备份拒绝。
 * 事务失败注入由 [BubbleDirectoryTransactionTest] 负责；「当前生效包回落到内置」需要设置网关，
 * 不在本类覆盖。
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class BubblePackageTreeRestoreTest {

    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var root: File

    @Before
    fun setUp() {
        RuntimeEnvironment.getApplication().injectAsAppCtx()
        root = folder.newFolder("bubblePackages")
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
        val backup = folder.newFolder("backup")
        assertTrue(Restore.restoreAppearance(backup).isEmpty())
        val original = File(ThemeConfigStore.configFilePath).apply { writeText("[]") }
        File(backup, ThemeConfigStore.configFileName).writeText("[{}]")
        File(backup, BookCover.configFileName).writeText("{}")
        File(backup, ReadBookConfig.configFileName).writeText("[]")
        File(backup, ReadBookConfig.shareConfigFileName).writeText("broken")
        File(backup, Backup.bubblePackagesDirName + "/demo").mkdirs()

        val failed = Restore.restoreAppearance(backup)

        assertEquals(
            setOf(R.string.theme_config, R.string.cover_rule, R.string.read_config, R.string.bubble_config),
            failed
        )
        assertEquals("[]", original.readText())
    }

    @Test
    fun rejectsDamagedLegacyZipAndUnstructuredBubbleDirectory() = runBlocking {
        val legacy = folder.newFolder("legacy")
        File(legacy, Backup.legacyBubblePackagesFileName).writeText("broken")
        assertEquals(setOf(R.string.bubble_config), Restore.restoreAppearance(legacy))

        val current = folder.newFolder("current")
        val tree = File(current, Backup.bubblePackagesDirName).apply { mkdirs() }
        File(tree, "stray.txt").writeText("broken")
        assertEquals(setOf(R.string.bubble_config), Restore.restoreAppearance(current))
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

        assertEquals(setOf(R.string.bubble_config), Restore.restoreAppearance(backup))
        assertTrue(File(BubblePackageManager.rootDir, "valid/bubble.json").isFile)
        assertFalse(File(BubblePackageManager.rootDir, "broken").exists())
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
