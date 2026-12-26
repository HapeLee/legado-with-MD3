package io.legado.app.help.storage

import android.app.Application
import com.google.gson.JsonParser
import io.legado.app.constant.PreferKey
import io.legado.app.data.local.preferences.LocalPreferencesKeys
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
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
    fun `malformed independent config payload is reported invalid`() {
        val root = folder.root
        File(root, BackupConfigPayloadCodec.coverConfigPayloadFileName).writeText("{")
        File(root, "coverRule.json").writeText("[]")

        val category = BackupManifestScanner.scanConfigCategories(root)
            .first { it.id == BackupConfig.configCategoryCover }

        assertEquals(BACKUP_MANIFEST_STATUS_INVALID, category.status)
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
    fun `duplicate manifest categories collapse to one`() {
        val root = folder.root
        File(root, BackupRestoreCategoryCatalog.readSettingsFileName).writeText("{}")
        File(root, BACKUP_MANIFEST_FILE_NAME).writeText(
            """
            {
              "备份信息": {
                "备份格式版本": 1,
                "创建时间": "2026-12-07 00:00:00"
              },
              "配置与设置": [
                {"名称":"阅读界面、菜单与操作设置","状态":"已备份","数量":1},
                {"名称":"阅读界面、菜单与操作设置","状态":"已备份","数量":1}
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
    fun `main legacy reader config merges xml read keys with legacy style payloads`() {
        val root = folder.root
        File(root, BackupRestoreCategoryCatalog.legacyReadConfigFileName).writeText("[]")
        File(root, BackupRestoreCategoryCatalog.legacyShareReadConfigFileName).writeText("{}")
        File(root, "config.xml").writeText(
            """
            <?xml version='1.0' encoding='utf-8' standalone='yes' ?>
            <map>
                <boolean name="hideStatusBar" value="true" />
                <int name="autoReadSpeed" value="12" />
            </map>
            """.trimIndent(),
        )

        val scan = BackupManifestScanner.scan(root)
        val readSettings = scan.categories.single { it.id == "readSettings" }

        assertEquals(BACKUP_MANIFEST_STATUS_CONFIGURED, readSettings.status)
        assertEquals(2, readSettings.itemCount)
        assertTrue(readSettings.files.contains("config.xml"))
        assertTrue(readSettings.files.contains(BackupRestoreCategoryCatalog.legacyReadConfigFileName))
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

    @Test
    fun `chinese manifest scans categories and detects explicit empty and missing payloads`() {
        val root = folder.root
        File(root, "bookshelf.json").writeText("[{}]")
        File(root, BACKUP_MANIFEST_FILE_NAME).writeText(
            BackupManifestCodec.toJson(
                BackupManifestDocument(
                    appVersion = "3.26.28",
                    createdAt = 1_764_950_400_000L,
                    categories = listOf(
                        BackupManifestCategory("bookshelf", BACKUP_MANIFEST_STATUS_DATA, 1),
                        BackupManifestCategory("bookmark", BACKUP_MANIFEST_STATUS_EMPTY, 0),
                        BackupManifestCategory("bookSource", BACKUP_MANIFEST_STATUS_DATA, 3),
                    ),
                ),
            ),
        )

        val scan = BackupManifestScanner.scan(root)
        val byId = scan.categories.associateBy { it.id }

        assertTrue(scan.hasManifest)
        assertEquals(BACKUP_MANIFEST_STATUS_DATA, byId.getValue("bookshelf").status)
        assertEquals(1, byId.getValue("bookshelf").itemCount)
        assertEquals(BACKUP_MANIFEST_STATUS_EMPTY, byId.getValue("bookmark").status)
        assertEquals(0, byId.getValue("bookmark").itemCount)
        assertEquals(BACKUP_MANIFEST_STATUS_MISSING, byId.getValue("bookSource").status)
    }

    @Test
    fun `readerSettings counts concrete setting keys and styles and encrypted server falls back to manifest count`() {
        val root = folder.root
        File(root, BackupRestoreCategoryCatalog.readSettingsFileName).writeText(
            """{"formatVersion":1,"settings":{"a":1,"b":true,"c":"x"},"styles":[{},{}],"shareStyle":{"fontSize":18}}""",
        )
        File(root, "servers.json").writeText("ZW5jcnlwdGVk")
        File(root, BACKUP_MANIFEST_FILE_NAME).writeText(
            BackupManifestCodec.toJson(
                BackupManifestDocument(
                    appVersion = "3.26.28",
                    createdAt = 1_764_950_400_000L,
                    categories = listOf(
                        BackupManifestCategory("readSettings", BACKUP_MANIFEST_STATUS_CONFIGURED, 6),
                        BackupManifestCategory("server", BACKUP_MANIFEST_STATUS_DATA, 3),
                    ),
                ),
            ),
        )

        val scan = BackupManifestScanner.scan(root)
        val byId = scan.categories.associateBy { it.id }

        assertEquals(6, byId.getValue("readSettings").itemCount)
        assertEquals(BACKUP_MANIFEST_STATUS_DATA, byId.getValue("server").status)
        assertEquals(3, byId.getValue("server").itemCount)
    }

    @Test
    fun `legacy encrypted server payload without manifest reports non-zero count`() {
        val root = folder.root
        File(root, "servers.json").writeText("ZW5jcnlwdGVk")

        val scan = BackupManifestScanner.scan(root)
        val server = scan.categories.first { it.id == "server" }

        assertEquals(BACKUP_MANIFEST_STATUS_DATA, server.status)
        assertEquals(1, server.itemCount)
    }

    @Test
    fun `legacy config xml supports string sets skips unknown tags and rejects doctype and entity`() {
        val xmlFile = File(folder.root, "config.xml")
        xmlFile.writeText(
            """
            <?xml version='1.0' encoding='utf-8' standalone='yes' ?>
            <map>
                <string name="webDavDir">legado</string>
                <set name="readAloudContentSplitSymbols">
                    <string>。</string>
                    <unknownChild><string>ignoredInSet</string></unknownChild>
                    <string>！</string>
                </set>
                <futureTag name="unknown"><child><string name="nestedNamed">ignored</string></child></futureTag>
                <unknownWithoutName><string name="leaked">secret</string></unknownWithoutName>
                <string>orphanWithoutName</string>
            </map>
            """.trimIndent(),
        )

        val values = readBackupConfigXml(xmlFile)
        assertEquals("legado", values["webDavDir"])
        assertEquals(setOf("。", "！"), values["readAloudContentSplitSymbols"])
        assertFalse(values.containsKey("unknown"))
        assertFalse(values.containsKey("nestedNamed"))
        assertFalse(values.containsKey("leaked"))

        val doctypeFile = File(folder.root, "xxe.xml")
        doctypeFile.writeText("""<?xml version="1.0"?><!DOCTYPE foo [<!ENTITY xxe SYSTEM "file:///etc/passwd">]><map/>""")
        assertThrows(IllegalArgumentException::class.java) {
            readBackupConfigXml(doctypeFile)
        }

        val entityOnlyFile = File(folder.root, "entity.xml")
        entityOnlyFile.writeText("""<?xml version="1.0"?><!ENTITY xxe SYSTEM "file:///etc/passwd"><map/>""")
        assertThrows(IllegalArgumentException::class.java) {
            readBackupConfigXml(entityOnlyFile)
        }
    }

    @Test
    fun `unknown manifest display name does not become missing and disk payload still scans`() {
        val root = folder.root
        File(root, "bookshelf.json").writeText("[{},{}]")
        File(root, BACKUP_MANIFEST_FILE_NAME).writeText(
            """
            {
              "备份信息": { "备份格式版本": 1 },
              "数据内容": [
                { "名称": "未来微调名称", "状态": "已备份", "数量": 2 }
              ]
            }
            """.trimIndent(),
        )

        val scan = BackupManifestScanner.scan(root)
        val byId = scan.categories.associateBy { it.id }

        assertFalse(byId.containsKey("未来微调名称"))
        assertEquals(BACKUP_MANIFEST_STATUS_DATA, byId.getValue("bookshelf").status)
        assertEquals(2, byId.getValue("bookshelf").itemCount)
    }

    @Test
    fun `corrupt config xml does not taint independent json config categories`() {
        val root = folder.root
        File(root, "config.xml").writeText("<map><broken")
        val encoded = BackupConfigPayloadCodec.encodeCategory(
            values = mapOf(io.legado.app.constant.PreferKey.themeMode to "1"),
        ).json!!
        File(root, BackupConfigPayloadCodec.themeConfigPayloadFileName).writeText(encoded)

        val scan = BackupManifestScanner.scan(root)
        val byId = scan.categories.associateBy { it.id }

        assertEquals(BACKUP_MANIFEST_STATUS_CONFIGURED, byId.getValue("themeConfig").status)
        assertEquals(BACKUP_MANIFEST_STATUS_INVALID, byId.getValue("settings").status)
    }

    @Test
    fun `cross version preference removal does not mark config category as missing`() {
        val root = folder.root
        File(root, "config.xml").writeText(
            """<map><string name="webDavDir">legado</string></map>""",
        )
        File(root, BACKUP_MANIFEST_FILE_NAME).writeText(
            BackupManifestCodec.toJson(
                BackupManifestDocument(
                    appVersion = "3.26.28",
                    createdAt = 1_764_950_400_000L,
                    categories = listOf(
                        BackupManifestCategory("settings", BACKUP_MANIFEST_STATUS_CONFIGURED, 5),
                    ),
                ),
            ),
        )

        val scan = BackupManifestScanner.scan(root)
        val settings = scan.categories.first { it.id == "settings" }

        assertEquals(BACKUP_MANIFEST_STATUS_CONFIGURED, settings.status)
        assertEquals(1, settings.itemCount)
    }

    @Test
    fun `corrupt config xml marks legacy theme backup invalid even with themeConfig json`() {
        val root = folder.root
        File(root, "config.xml").writeText("<map><broken")
        File(root, "themeConfig.json").writeText("""[{"themeName":"Day"}]""")

        val scan = BackupManifestScanner.scan(root)
        val byId = scan.categories.associateBy { it.id }

        assertEquals(BACKUP_MANIFEST_STATUS_INVALID, byId.getValue("themeConfig").status)
        assertEquals(BACKUP_MANIFEST_STATUS_INVALID, byId.getValue("settings").status)
    }

    @Test
    fun `corrupt data payload is reported invalid separately from absent payload`() {
        val root = folder.root
        File(root, "bookshelf.json").writeText("{broken_json")
        File(root, BACKUP_MANIFEST_FILE_NAME).writeText(
            BackupManifestCodec.toJson(
                BackupManifestDocument(
                    appVersion = "3.26.28",
                    createdAt = 1_764_950_400_000L,
                    categories = listOf(
                        BackupManifestCategory("bookshelf", BACKUP_MANIFEST_STATUS_DATA, 1),
                        BackupManifestCategory("bookSource", BACKUP_MANIFEST_STATUS_DATA, 2),
                    ),
                ),
            ),
        )

        val scan = BackupManifestScanner.scan(root)
        val byId = scan.categories.associateBy { it.id }

        assertEquals(BACKUP_MANIFEST_STATUS_INVALID, byId.getValue("bookshelf").status)
        assertEquals(null, byId.getValue("bookshelf").itemCount)
        assertEquals(BACKUP_MANIFEST_STATUS_MISSING, byId.getValue("bookSource").status)
    }

    @Test
    fun `explicit empty resource categories in manifest are preserved when directories are absent`() {
        val root = folder.root
        File(root, BACKUP_MANIFEST_FILE_NAME).writeText(
            BackupManifestCodec.toJson(
                BackupManifestDocument(
                    appVersion = "3.26.28",
                    createdAt = 1_764_950_400_000L,
                    categories = listOf(
                        BackupManifestCategory("bubblePackages", BACKUP_MANIFEST_STATUS_EMPTY, 0),
                        BackupManifestCategory("backgroundResources", BACKUP_MANIFEST_STATUS_EMPTY, 0),
                        BackupManifestCategory("configResources", BACKUP_MANIFEST_STATUS_EMPTY, 0),
                    ),
                ),
            ),
        )

        val byId = BackupManifestScanner.scan(root).categories.associateBy { it.id }

        listOf("bubblePackages", "backgroundResources", "configResources").forEach { id ->
            assertEquals(BACKUP_MANIFEST_STATUS_EMPTY, byId.getValue(id).status)
            assertEquals(0, byId.getValue(id).itemCount)
            assertTrue(byId.getValue(id).files.isEmpty())
        }
    }

    @Test
    fun `legacy backup without manifest omits missing resource directories`() {
        val root = folder.root
        File(root, "bookshelf.json").writeText("[]")

        val byId = BackupManifestScanner.scan(root).categories.associateBy { it.id }

        assertFalse("bubblePackages" in byId)
        assertFalse("backgroundResources" in byId)
        assertFalse("configResources" in byId)
    }
}