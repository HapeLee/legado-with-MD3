package io.legado.app.help.storage

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupManifestCodecTest {

    @Test
    fun `toJson writes readable Chinese fields without internal ids or zero counts`() {
        val document = BackupManifestDocument(
            formatVersion = BACKUP_MANIFEST_FORMAT_VERSION,
            appVersion = "3.26.28",
            createdAt = 1_764_950_400_000L,
            categories = listOf(
                BackupManifestCategory("bookshelf", BACKUP_MANIFEST_STATUS_DATA, 12),
                BackupManifestCategory("homepageSettings", BACKUP_MANIFEST_STATUS_CONFIGURED, 4),
                BackupManifestCategory("bookmark", BACKUP_MANIFEST_STATUS_EMPTY, 0),
                BackupManifestCategory("bubblePackages", BACKUP_MANIFEST_STATUS_DATA, 2),
            ),
        )

        val jsonText = BackupManifestCodec.toJson(document)
        val root = JsonParser.parseString(jsonText).asJsonObject
        val info = root.getAsJsonObject("备份信息")
        assertEquals(1, info.get("备份格式版本").asInt)
        assertEquals("3.26.28", info.get("应用版本").asString)
        assertTrue(info.get("创建时间").asString.matches(Regex("""\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}""")))

        val list = root.getAsJsonArray("数据类别列表")
        assertEquals(4, list.size())

        val bookshelf = list[0].asJsonObject
        assertEquals("书架", bookshelf.get("名称").asString)
        assertEquals("已备份", bookshelf.get("状态").asString)
        assertEquals(12, bookshelf.get("数量").asInt)
        assertFalse(bookshelf.has("id"))
        assertFalse(bookshelf.has("configKeys"))

        val homepage = list[1].asJsonObject
        assertEquals("首页仪表盘与显示设置", homepage.get("名称").asString)
        assertEquals("已配置", homepage.get("状态").asString)
        assertEquals(4, homepage.get("数量").asInt)

        val bookmark = list[2].asJsonObject
        assertEquals("书签与划线", bookmark.get("名称").asString)
        assertEquals("空", bookmark.get("状态").asString)
        assertFalse(bookmark.has("数量"))

        val bubble = list[3].asJsonObject
        assertEquals("段评气泡包", bubble.get("名称").asString)
        assertEquals("已备份", bubble.get("状态").asString)
        assertEquals(2, bubble.get("数量").asInt)

        val parsed = BackupManifestCodec.fromJson(jsonText)
        assertNotNull(parsed)
        assertEquals(1, parsed!!.formatVersion)
        assertEquals("3.26.28", parsed.appVersion)
        assertEquals(
            listOf(
                BackupManifestCategory("bookshelf", BACKUP_MANIFEST_STATUS_DATA, 12),
                BackupManifestCategory("homepageSettings", BACKUP_MANIFEST_STATUS_CONFIGURED, 4),
                BackupManifestCategory("bookmark", BACKUP_MANIFEST_STATUS_EMPTY, 0),
                BackupManifestCategory("bubblePackages", BACKUP_MANIFEST_STATUS_DATA, 2),
            ),
            parsed.categories,
        )
    }

    @Test
    fun `fromJson remains compatible with legacy English manifest format`() {
        val englishJson = """
            {
              "formatVersion": 1,
              "appVersion": "3.26.28",
              "createdAt": 1700000000000,
              "categories": [
                {"id":"bookshelf","status":"data","itemCount":5},
                {"id":"readConfig","status":"configured","itemCount":1}
              ]
            }
        """.trimIndent()

        val parsed = BackupManifestCodec.fromJson(englishJson)
        assertNotNull(parsed)
        assertEquals(1700000000000L, parsed!!.createdAt)
        assertEquals(
            listOf(
                BackupManifestCategory("bookshelf", BACKUP_MANIFEST_STATUS_DATA, 5),
                BackupManifestCategory("readSettings", BACKUP_MANIFEST_STATUS_CONFIGURED, 1),
            ),
            parsed.categories,
        )
    }

    @Test
    fun `fromJson accepts previous homepage Chinese category aliases`() {
        val aliasJson = """
            {
              "备份信息": {
                "备份格式版本": 1,
                "应用版本": "3.26.28",
                "创建时间": "2026-12-06 00:00:00"
              },
              "数据类别列表": [
                {"名称": "首页模块", "状态": "已备份", "数量": 2},
                {"名称": "首页自定义", "状态": "已备份", "数量": 1},
                {"名称": "首页组件与布局设置", "状态": "已配置", "数量": 4}
              ]
            }
        """.trimIndent()

        val parsed = BackupManifestCodec.fromJson(aliasJson)
        assertNotNull(parsed)
        assertEquals(
            listOf(
                BackupManifestCategory("homepageModules", BACKUP_MANIFEST_STATUS_DATA, 2),
                BackupManifestCategory("homepageCustomSets", BACKUP_MANIFEST_STATUS_DATA, 1),
                BackupManifestCategory("homepageSettings", BACKUP_MANIFEST_STATUS_CONFIGURED, 4),
            ),
            parsed!!.categories,
        )
    }
}
