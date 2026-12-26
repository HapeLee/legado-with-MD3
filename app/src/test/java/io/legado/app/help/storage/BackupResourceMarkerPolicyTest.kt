package io.legado.app.help.storage

import com.google.gson.JsonParser
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class BackupResourceMarkerPolicyTest {

    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `resolves backup resource markers and escapes target paths`() {
        val result = BackupResourceMarkerPolicy.resolveMarkers(
            """{"icon":"backup-resource:read_menu_icons/a.png"}""",
        ) { "C:\\resources\\$it" }

        assertEquals("""{"icon":"C:\\resources\\read_menu_icons/a.png"}""", result)
    }

    @Test
    fun `backup markers preserve current local resource paths`() {
        val result = BackupResourceMarkerPolicy.mergeLocalMarkers(
            backupJson = """{"a":"backup-resource:a.png","b":"custom"}""",
            currentJson = """{"a":"/local/a.png","b":"/local/b.png"}""",
        )

        assertEquals(
            mapOf("a" to "/local/a.png", "b" to "custom"),
            GSON.fromJsonObject<Map<String, String>>(result).getOrThrow(),
        )
    }

    @Test
    fun `collects only referenced resource marker paths`() {
        val paths = BackupResourceMarkerPolicy.resourceMarkerPaths(
            """{"a":"backup-resource:theme/bg.png","b":"plain","c":"backup-resource:read_menu_icons/id"}"""
        )

        assertEquals(setOf("theme/bg.png", "read_menu_icons/id"), paths)
    }

    @Test
    fun `invalid marker map is returned unchanged`() {
        val json = "not-json"

        assertEquals(json, BackupResourceMarkerPolicy.mergeLocalMarkers(json, "{}"))
    }

    @Test
    fun `rewrites and resolves highlight rule resource fields`() {
        val json = """[{"id":"rule-1","fontPath":"/fonts/a.ttf","bgImage":"content://images/bg"}]"""
        val rewritten = BackupResourceMarkerPolicy.rewriteHighlightRuleResources(json) { field, _, _, _ ->
            "highlightRule/rule-1_$field.bin"
        }

        val rewrittenRule = JsonParser.parseString(rewritten).asJsonArray[0].asJsonObject
        assertEquals("backup-resource:highlightRule/rule-1_fontPath.bin", rewrittenRule.get("fontPath").asString)
        assertEquals("backup-resource:highlightRule/rule-1_bgImage.bin", rewrittenRule.get("bgImage").asString)

        val resolved = BackupResourceMarkerPolicy.resolveHighlightRuleResources(rewritten) {
            "/data/config-resources/$it"
        }
        val resolvedRule = JsonParser.parseString(resolved).asJsonArray[0].asJsonObject
        assertEquals("/data/config-resources/highlightRule/rule-1_fontPath.bin", resolvedRule.get("fontPath").asString)
        assertEquals("/data/config-resources/highlightRule/rule-1_bgImage.bin", resolvedRule.get("bgImage").asString)
        assertTrue(resolvedRule.get("fontPath").asString.endsWith(".bin"))
    }

    @Test
    fun `nested escaped json markers do not capture trailing backslash`() {
        val raw = """{"readMenuCustomIcons":"{\"catalog\":\"backup-resource:read_menu_icons/catalog\"}","bookmarkBadgeImage":"backup-resource:bookmark_badge/star.png"}"""

        assertEquals(
            setOf("read_menu_icons/catalog", "bookmark_badge/star.png"),
            BackupResourceMarkerPolicy.resourceMarkerPaths(raw),
        )

        val resolved = BackupResourceMarkerPolicy.resolveReadSettingsMarkers(raw) {
            "/data/config-resources/$it"
        }
        val parsed = JsonParser.parseString(resolved).asJsonObject
        val icons = GSON.fromJsonObject<Map<String, String>>(parsed.get("readMenuCustomIcons").asString)
            .getOrThrow()
        assertEquals("/data/config-resources/read_menu_icons/catalog", icons["catalog"])
        assertEquals(
            "/data/config-resources/bookmark_badge/star.png",
            parsed.get("bookmarkBadgeImage").asString,
        )
    }

    @Test
    fun `rejects unsafe relative resource paths and directory traversal`() {
        val root = folder.newFolder("config-resources")
        val outsideFile = File(folder.root, "secret.txt").apply { writeText("secret") }
        val insideFile = File(root, "read_menu_icons/ok.png").apply {
            parentFile?.mkdirs()
            writeText("ok")
        }

        val unsafePaths = listOf(
            "",
            "   ",
            ".",
            "..",
            "../secret.txt",
            "a/../b.png",
            "/etc/passwd",
            "\\windows\\system32",
            "a\\b.png",
            "C:drive.png",
            "content:evil",
            "a//b.png",
            "a/b/",
            "bad\u0000.png",
            "a".repeat(513),
        )
        unsafePaths.forEach { path ->
            assertFalse("expected unsafe: $path", BackupResourceMarkerPolicy.isSafeRelativeResourcePath(path))
            assertNull("expected null file: $path", BackupResourceMarkerPolicy.resolveSafeResourceFile(root, path))
        }

        val resolved = BackupResourceMarkerPolicy.resolveSafeResourceFile(root, "read_menu_icons/ok.png")
        assertEquals(insideFile.canonicalFile, resolved)
        assertTrue(outsideFile.isFile)

        val extracted = BackupResourceMarkerPolicy.resourceMarkerPaths(
            """{"a":"backup-resource:../secret.txt","b":"backup-resource:read_menu_icons/ok.png","c":"backup-resource:C:foo"}"""
        )
        assertEquals(setOf("read_menu_icons/ok.png"), extracted)
    }

    @Test
    fun `rewriteReadSettingsResources updates icon maps and badge without prefix collisions`() {
        val raw = """
            {
              "formatVersion": 1,
              "settings": {
                "readMenuCustomIcons": "{\"a\":\"/icons/a\",\"a2\":\"/icons/a_2\"}",
                "titleBarCustomIcons": "{\"t\":\"/icons/t\"}",
                "bookmarkBadgeImage": "/icons/a"
              }
            }
        """.trimIndent()

        val rewritten = BackupResourceMarkerPolicy.rewriteReadSettingsResources(
            json = raw,
            readMenuIconMarkers = mapOf("a" to "read_menu_icons/a"),
            titleBarIconMarkers = emptyMap(),
            bookmarkBadgeMarker = "bookmark_badge/badge.png",
        )

        val settings = JsonParser.parseString(rewritten).asJsonObject.getAsJsonObject("settings")
        val menuIcons = GSON.fromJsonObject<Map<String, String>>(settings.get("readMenuCustomIcons").asString)
            .getOrThrow()
        assertEquals("backup-resource:read_menu_icons/a", menuIcons["a"])
        assertEquals("/icons/a_2", menuIcons["a2"])
        assertEquals("{\"t\":\"/icons/t\"}", settings.get("titleBarCustomIcons").asString)
        assertEquals("backup-resource:bookmark_badge/badge.png", settings.get("bookmarkBadgeImage").asString)
    }

    @Test
    fun `config xml resource markers do not swallow closing tag and reject angle brackets`() {
        val xml = """
            <map>
                <string name="bgImage">backup-resource:bgImage_a.png</string>
                <string name="navIconHome">backup-resource:navIconHome_icon.png</string>
            </map>
        """.trimIndent()

        assertEquals(
            setOf("bgImage_a.png", "navIconHome_icon.png"),
            BackupResourceMarkerPolicy.resourceMarkerPaths(xml),
        )
        assertFalse(BackupResourceMarkerPolicy.isSafeRelativeResourcePath("bgImage_a.png</string>"))
        assertFalse(BackupResourceMarkerPolicy.isSafeRelativeResourcePath("a<b.png"))
        assertFalse(BackupResourceMarkerPolicy.isSafeRelativeResourcePath("a>b.png"))
        assertEquals(".._.._a_b.png", BackupResourceMarkerPolicy.sanitizeResourceFileName("../../a/b.png"))
        assertNull(BackupResourceMarkerPolicy.sanitizeResourceFileName(".."))
        assertNull(BackupResourceMarkerPolicy.sanitizeResourceFileName("   "))
    }

    @Test
    fun `sanitizeBackgroundFileName preserves unicode and spaces while rejecting traversal`() {
        assertEquals("护眼绿.jpg", BackupResourceMarkerPolicy.sanitizeBackgroundFileName(" 护眼绿.jpg "))
        assertEquals("my paper.png", BackupResourceMarkerPolicy.sanitizeBackgroundFileName("my paper.png"))
        assertNull(BackupResourceMarkerPolicy.sanitizeBackgroundFileName("../a.jpg"))
        assertNull(BackupResourceMarkerPolicy.sanitizeBackgroundFileName("a/b.jpg"))
        assertNull(BackupResourceMarkerPolicy.sanitizeBackgroundFileName("a\\b.jpg"))
        assertNull(BackupResourceMarkerPolicy.sanitizeBackgroundFileName("."))
        assertNull(BackupResourceMarkerPolicy.sanitizeBackgroundFileName(".."))
        assertNull(BackupResourceMarkerPolicy.sanitizeBackgroundFileName("   "))
    }

    @Test
    fun `rewriteReadStyleBackgroundPaths rebinds cross package bg paths in style array`() {
        val raw = """
            [
              {
                "name": "预设Color",
                "bgType": 0,
                "bgStr": "#EEEEEE"
              },
              {
                "name": "自定义",
                "bgType": 2,
                "bgStr": "/storage/emulated/0/Android/data/io.legato.kazusa.debug/files/bg/10291_1797467549530.heif",
                "bgTypeNight": 2,
                "bgStrNight": "/data/user/0/other/bg/护眼绿.jpg",
                "bgTypeEInk": 2,
                "bgStrEInk": "/data/missing.png"
              }
            ]
        """.trimIndent()

        val rewritten = BackupResourceMarkerPolicy.rewriteReadStyleBackgroundPaths(raw) { fileName ->
            when (fileName) {
                "10291_1797467549530.heif" -> "/new/app/files/bg/10291_1797467549530.heif"
                "护眼绿.jpg" -> "/new/app/files/bg/护眼绿.jpg"
                else -> null
            }
        }

        val array = JsonParser.parseString(rewritten).asJsonArray
        assertEquals("#EEEEEE", array[0].asJsonObject.get("bgStr").asString)
        val custom = array[1].asJsonObject
        assertEquals("/new/app/files/bg/10291_1797467549530.heif", custom.get("bgStr").asString)
        assertEquals("/new/app/files/bg/护眼绿.jpg", custom.get("bgStrNight").asString)
        assertEquals("/data/missing.png", custom.get("bgStrEInk").asString)
    }

    @Test
    fun `rewriteReadStyleBackgroundPaths rebinds shareStyle object and rejects traversal`() {
        val raw = """
            {
              "name": "共享样式",
              "bgType": 2,
              "bgStr": "C:\\backup\\bg\\paper.png",
              "bgTypeNight": 2,
              "bgStrNight": "../"
            }
        """.trimIndent()

        val rewritten = BackupResourceMarkerPolicy.rewriteReadStyleBackgroundPaths(raw) { fileName ->
            "/new/app/files/bg/$fileName"
        }

        val obj = JsonParser.parseString(rewritten).asJsonObject
        assertEquals("/new/app/files/bg/paper.png", obj.get("bgStr").asString)
        assertEquals("../", obj.get("bgStrNight").asString)
    }
}
