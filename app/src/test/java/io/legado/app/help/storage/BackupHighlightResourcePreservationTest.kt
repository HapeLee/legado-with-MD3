package io.legado.app.help.storage

import android.app.Application
import io.legado.app.constant.PreferKey
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import splitties.init.injectAsAppCtx
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class BackupHighlightResourcePreservationTest {

    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `backupConfigResources preserves previously copied highlightRule resources`() = runBlocking {
        RuntimeEnvironment.getApplication().injectAsAppCtx()
        val backupDir = folder.newFolder("backup")
        val highlightDir = File(backupDir, "${Backup.configResourceDirName}/highlightRule").apply {
            mkdirs()
        }
        val highlightFont = File(highlightDir, "rule1_fontPath_demo.ttf").apply {
            writeText("font-data")
        }
        val appFontSource = folder.newFile("app_font.ttf").apply {
            writeText("app-font")
        }

        // Case 1: configMap has no config resources -> must NOT delete highlightRule resources.
        val emptyConfigMap = mutableMapOf<String, Any>()
        Backup.backupConfigResources(emptyConfigMap, backupDir.absolutePath)
        assertTrue("highlight font must survive when configMap has no resources", highlightFont.isFile)
        assertEquals("font-data", highlightFont.readText())

        // Case 2: configMap copies its own font -> both resources coexist under resources/.
        val withAppFont = mutableMapOf<String, Any>(PreferKey.appFontPath to appFontSource.absolutePath)
        Backup.backupConfigResources(withAppFont, backupDir.absolutePath)
        assertTrue("highlight font must survive when configMap copies resources", highlightFont.isFile)
        assertEquals("backup-resource:${PreferKey.appFontPath}_${appFontSource.name}", withAppFont[PreferKey.appFontPath])
        assertTrue(
            File(backupDir, "${Backup.configResourceDirName}/${PreferKey.appFontPath}_${appFontSource.name}").isFile
        )
    }
}
