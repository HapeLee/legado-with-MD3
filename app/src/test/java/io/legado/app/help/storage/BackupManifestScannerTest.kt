package io.legado.app.help.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import com.google.gson.JsonParser
import io.legado.app.constant.PreferKey
import io.legado.app.data.local.preferences.LocalPreferencesKeys
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class BackupManifestScannerTest {

    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `new physical preference payload owns keys`() {
        val root = folder.root
        File(root, BackupConfigPayloadCodec.themeConfigPayloadFileName).writeText(
            BackupConfigPayloadCodec.encodeCategory(
                values = mapOf(PreferKey.appTheme to "new"),
                extras = mapOf("themes" to JsonParser.parseString("[{}]")),
            ).json!!,
        )
        val categories = BackupManifestScanner.scanConfigCategories(root)
            .associateBy { it.id }

        assertEquals(listOf(PreferKey.appTheme), categories.getValue("themeConfig").configKeys)
        assertEquals(2, categories.getValue("themeConfig").itemCount)
    }

    @Test
    fun `malformed independent config payload is reported missing`() {
        val root = folder.root
        File(root, BackupConfigPayloadCodec.coverConfigPayloadFileName).writeText("{")
        File(root, "coverRule.json").writeText("[]")

        val category = BackupManifestScanner.scanConfigCategories(root)
            .first { it.id == BackupConfig.configCategoryCover }

        assertEquals(BACKUP_MANIFEST_STATUS_MISSING, category.status)
        assertTrue(category.files.contains(BackupConfigPayloadCodec.coverConfigPayloadFileName))
    }
    @Test
    fun `new reader settings payload stays a single category`() {
        val root = folder.root
        File(root, BackupRestoreCategoryCatalog.readSettingsFileName).writeText("{}")

        val categories = BackupManifestScanner.scan(root).categories.filter { it.id == "readSettings" }

        assertEquals(1, categories.size)
    }

    @Test
    fun `duplicate normalized manifest categories collapse to one`() {
        val root = folder.root
        File(root, BackupRestoreCategoryCatalog.readSettingsFileName).writeText("{}")
        File(root, "manifest.json").writeText(
            """
            {
              "createdAt": 1,
              "categories": [
                {"id":"readSettings","status":"configured","itemCount":1},
                {"id":"readConfig","status":"configured","itemCount":1}
              ]
            }
            """.trimIndent(),
        )

        val categories = BackupManifestScanner.scan(root).categories.filter { it.id == "readSettings" }

        assertEquals(1, categories.size)
    }

    @Test
    fun `main legacy reader payloads normalize to one readSettings category`() {
        val root = folder.root
        File(root, BackupRestoreCategoryCatalog.legacyReadConfigFileName).writeText("[]")
        File(root, BackupRestoreCategoryCatalog.legacyShareReadConfigFileName).writeText("{}")

        val scan = BackupManifestScanner.scan(root)
        val categories = scan.categories.filter { it.id == "readSettings" }

        assertEquals(1, categories.size)
        assertEquals(0, scan.categories.count { it.id == "readConfig" })
        assertTrue(categories.single().files.contains(BackupRestoreCategoryCatalog.legacyReadConfigFileName))
        assertTrue(categories.single().files.contains(BackupRestoreCategoryCatalog.legacyShareReadConfigFileName))
    }

    @Test
    fun `homepage settings payload scans as configured category with item count`() {
        val root = folder.root
        File(root, BackupConfigPayloadCodec.homepageSettingsFileName).writeText(
            BackupConfigPayloadCodec.encodeCategory(
                values = mapOf(
                    LocalPreferencesKeys.HOME_DASHBOARD_SECTIONS.name to "recent_book,webdav_backup",
                    LocalPreferencesKeys.HOME_SOURCE_SET_URL.name to "",
                    LocalPreferencesKeys.DAILY_READING_GOAL_MINUTES.name to 30,
                    "homepageSourceHidden" to "[]",
                ),
            ).json!!,
        )

        val categories = BackupManifestScanner.scanConfigCategories(root).associateBy { it.id }
        val homepage = categories.getValue(BackupConfig.configCategoryHomepage)

        assertEquals(BACKUP_MANIFEST_STATUS_CONFIGURED, homepage.status)
        assertEquals(4, homepage.itemCount)
        assertTrue(homepage.configKeys.contains(LocalPreferencesKeys.HOME_DASHBOARD_SECTIONS.name))
    }
}