package io.legado.app.help.storage

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
        assertFalse(root.has("数据类别列表"))

        val dataList = root.getAsJsonArray("数据内容")
        assertEquals(2, dataList.size())

        val bookshelf = dataList[0].asJsonObject
        assertEquals("书架", bookshelf.get("名称").asString)
        assertEquals("已备份", bookshelf.get("状态").asString)
        assertEquals(12, bookshelf.get("数量").asInt)
        assertFalse(bookshelf.has("id"))
        assertFalse(bookshelf.has("configKeys"))

        val bookmark = dataList[1].asJsonObject
        assertEquals("书签与划线", bookmark.get("名称").asString)
        assertEquals("空", bookmark.get("状态").asString)
        assertFalse(bookmark.has("数量"))

        val configList = root.getAsJsonArray("配置与设置")
        assertEquals(1, configList.size())
        val homepage = configList[0].asJsonObject
        assertEquals("首页仪表盘与显示设置", homepage.get("名称").asString)
        assertEquals("已备份", homepage.get("状态").asString)
        assertEquals(4, homepage.get("数量").asInt)

        val resourceList = root.getAsJsonArray("资源文件")
        assertEquals(1, resourceList.size())
        val bubble = resourceList[0].asJsonObject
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
                BackupManifestCategory("bookmark", BACKUP_MANIFEST_STATUS_EMPTY, 0),
                BackupManifestCategory("homepageSettings", BACKUP_MANIFEST_STATUS_CONFIGURED, 4),
                BackupManifestCategory("bubblePackages", BACKUP_MANIFEST_STATUS_DATA, 2),
            ),
            parsed.categories,
        )
    }

    @Test
    fun `toJson omits empty manifest groups`() {
        val document = BackupManifestDocument(
            formatVersion = BACKUP_MANIFEST_FORMAT_VERSION,
            appVersion = "3.26.28",
            createdAt = 1_764_950_400_000L,
            categories = listOf(
                BackupManifestCategory("bookshelf", BACKUP_MANIFEST_STATUS_DATA, 3),
            ),
        )

        val root = JsonParser.parseString(BackupManifestCodec.toJson(document)).asJsonObject
        assertTrue(root.has("数据内容"))
        assertFalse(root.has("配置与设置"))
        assertFalse(root.has("资源文件"))
    }

    @Test
    fun `missing status, stable id fallback, and malformed json are handled properly`() {
        val document = BackupManifestDocument(
            formatVersion = BACKUP_MANIFEST_FORMAT_VERSION,
            appVersion = "3.26.28",
            createdAt = 1_764_950_400_000L,
            categories = listOf(
                BackupManifestCategory("bookSource", BACKUP_MANIFEST_STATUS_MISSING, null),
            ),
        )
        val parsed = BackupManifestCodec.fromJson(BackupManifestCodec.toJson(document))
        assertNotNull(parsed)
        assertEquals(
            listOf(BackupManifestCategory("bookSource", BACKUP_MANIFEST_STATUS_MISSING, null)),
            parsed!!.categories,
        )

        assertEquals("bookSource", BackupManifestCodec.categoryIdForDisplayName("bookSource"))
        assertEquals("unknownDisplayName", BackupManifestCodec.categoryIdForDisplayName("unknownDisplayName"))

        val withExplicitId = BackupManifestCodec.fromJson(
            """{"备份信息":{"备份格式版本":1},"数据内容":[{"id":"bookshelf","名称":"微调后的书架名称","状态":"已备份","数量":5}]}"""
        )
        assertEquals(
            listOf(BackupManifestCategory("bookshelf", BACKUP_MANIFEST_STATUS_DATA, 5)),
            withExplicitId!!.categories,
        )

        assertNull(BackupManifestCodec.fromJson("{bad json"))
        assertNull(BackupManifestCodec.fromJson("""{"unrelated":true}"""))
    }
}
