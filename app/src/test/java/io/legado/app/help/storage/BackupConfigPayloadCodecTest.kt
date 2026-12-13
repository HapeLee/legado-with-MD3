package io.legado.app.help.storage

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import io.legado.app.constant.PreferKey
import io.legado.app.data.local.preferences.LocalPreferencesKeys
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class BackupConfigPayloadCodecTest {

    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `declared category preference sets do not overlap`() {
        val sets = BackupConfig.configCategoryPreferenceKeys.values
        val total = sets.sumOf { it.size }
        val distinct = sets.flatten().toSet().size

        assertEquals(total, distinct)
    }
    @Test
    fun `typed values round trip without Gson numeric widening`() {
        val values = linkedMapOf<String, Any?>(
            "string" to "text",
            "int" to 1,
            "long" to 2L,
            "float" to 3.5f,
            "boolean" to true,
            "stringSet" to setOf("b", "a"),
        )

        val encoded = BackupConfigPayloadCodec.encode(values)
        val decoded = BackupConfigPayloadCodec.decode(encoded.json!!)

        assertEquals(emptySet<String>(), encoded.unsupportedKeys)
        assertEquals(values["string"], decoded["string"])
        assertEquals(values["int"], decoded["int"])
        assertEquals(values["long"], decoded["long"])
        assertEquals(values["float"], decoded["float"])
        assertEquals(values["boolean"], decoded["boolean"])
        assertEquals(values["stringSet"], decoded["stringSet"])
    }

    @Test
    fun `every specialized key has exactly one physical owner`() {
        val values = mapOf<String, Any?>(
            "ordinarySetting" to "value",
            PreferKey.appTheme to "2",
            "useDefaultCover" to true,
            "showHome" to true,
            LocalPreferencesKeys.HOME_DASHBOARD_SECTIONS.name to "recent_book,webdav_backup",
            LocalPreferencesKeys.HOME_SOURCE_SET_URL.name to "custom://1",
            LocalPreferencesKeys.DAILY_READING_GOAL_MINUTES.name to 45,
            "homepageSourceHidden" to "[]",
            "bookshelfSort" to 1,
            "showMangaUi" to true,
        )

        val split = BackupConfigPayloadCodec.split(values) {
            BackupConfig.configCategoryForKey(it)
        }

        assertEquals(setOf("ordinarySetting"), split.getValue("settings").keys)
        assertEquals(setOf(PreferKey.appTheme), split.getValue("themeConfig").keys)
        assertEquals(setOf("useDefaultCover"), split.getValue("coverConfig").keys)
        assertEquals(setOf("showHome"), split.getValue("mainNavigation").keys)
        assertEquals(
            setOf(
                LocalPreferencesKeys.HOME_DASHBOARD_SECTIONS.name,
                LocalPreferencesKeys.HOME_SOURCE_SET_URL.name,
                LocalPreferencesKeys.DAILY_READING_GOAL_MINUTES.name,
                "homepageSourceHidden",
            ),
            split.getValue("homepageSettings").keys,
        )
        assertEquals(setOf("bookshelfSort"), split.getValue("bookshelfSettings").keys)
        assertEquals(setOf("showMangaUi"), split.getValue("mangaSettings").keys)
        assertEquals(values.size, split.values.sumOf { it.size })
    }

    @Test
    fun `new physical payload wins over duplicate legacy config key`() {
        val root = folder.root
        File(root, BackupConfigPayloadCodec.themeConfigPayloadFileName).writeText(
            BackupConfigPayloadCodec.encodeCategory(mapOf(PreferKey.appTheme to "new")).json!!,
        )
        File(root, "config.xml").writeText(
            """
            <map>
                <string name="appTheme">old</string>
                <string name="ordinarySetting">kept</string>
            </map>
            """.trimIndent(),
        )
        val legacyValues = mapOf(
            PreferKey.appTheme to "old",
            "ordinarySetting" to "kept",
        )

        val themeValues = BackupConfigPayloadCodec.readCategoryValues(
            root = root,
            category = BackupConfig.configCategoryTheme,
            legacyValues = legacyValues,
            categoryForKey = { BackupConfig.configCategoryForKey(it) },
        )
        val settingsValues = BackupConfigPayloadCodec.readCategoryValues(
            root = root,
            category = BackupConfig.configCategorySettings,
            legacyValues = legacyValues,
            categoryForKey = { BackupConfig.configCategoryForKey(it) },
        )

        assertEquals(mapOf(PreferKey.appTheme to "new"), themeValues)
        assertEquals(mapOf("ordinarySetting" to "kept"), settingsValues)
        assertNull(settingsValues[PreferKey.appTheme])
    }

    @Test
    fun `legacy specialized keys normalize out of general settings`() {
        val legacyValues = mapOf<String, Any?>(
            "ordinarySetting" to "kept",
            PreferKey.appTheme to "old",
            "showMangaUi" to true,
        )

        val settingsValues = BackupConfigPayloadCodec.readCategoryValues(
            root = folder.root,
            category = BackupConfig.configCategorySettings,
            legacyValues = legacyValues,
            categoryForKey = { BackupConfig.configCategoryForKey(it) },
        )

        assertEquals(mapOf("ordinarySetting" to "kept"), settingsValues)
    }

    @Test
    fun `encodeCategory and decodeCategory preserve extras and reject unsupported versions or types`() {
        val encoded = BackupConfigPayloadCodec.encodeCategory(
            values = mapOf(
                PreferKey.appTheme to "3",
                "unsupportedPair" to ("a" to "b"),
            ),
            extras = mapOf("themes" to JsonParser.parseString("""[{"themeName":"Mochi"}]""")),
        )
        assertEquals(setOf("unsupportedPair"), encoded.unsupportedKeys)

        val file = File(folder.root, BackupConfigPayloadCodec.themeConfigPayloadFileName)
        file.writeText(encoded.json!!)
        val loaded = BackupConfigPayloadCodec.readCategoryPayload(
            folder.root,
            BackupConfigPayloadCodec.themeConfigPayloadFileName,
        )
        assertNotNull(loaded)
        assertEquals(mapOf(PreferKey.appTheme to "3"), loaded!!.values)
        assertTrue(loaded.extras.containsKey("themes"))
        assertEquals("Mochi", loaded.extras["themes"]!!.asJsonArray[0].asJsonObject.get("themeName").asString)

        assertThrows(IllegalArgumentException::class.java) {
            BackupConfigPayloadCodec.decodeCategory("""{"formatVersion":2,"values":{}}""")
        }
        assertThrows(IllegalStateException::class.java) {
            BackupConfigPayloadCodec.decodeCategory("""{"values":{}}""")
        }
    }
}
