package io.legado.app.help.storage

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import com.google.gson.JsonParser
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class BackupRestorePayloadPolicyTest {

    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `complete non-empty payload group can clear`() {
        val root = folder.root
        File(root, BackupConfigPayloadCodec.themeConfigPayloadFileName).writeText(
            BackupConfigPayloadCodec.encodeCategory(
                values = mapOf("appTheme" to "1"),
                extras = mapOf("themes" to JsonParser.parseString("[{}]")),
            ).json!!,
        )

        assertTrue(
            BackupRestorePayloadPolicy.hasCompleteRestorablePayloadGroup(
                BackupConfig.configCategoryTheme,
                root,
            ),
        )
    }

    @Test
    fun `missing payload prevents clear`() {
        val root = folder.root
        File(root, BackupConfigPayloadCodec.themeConfigPayloadFileName).writeText(
            """{"formatVersion":1,"themes":[]}""",
        )

        assertFalse(
            BackupRestorePayloadPolicy.hasCompleteRestorablePayloadGroup(
                BackupConfig.configCategoryTheme,
                root,
            ),
        )
    }

    @Test
    fun `explicit empty payload group can clear to empty`() {
        val root = folder.root
        File(root, BackupConfigPayloadCodec.themeConfigPayloadFileName).writeText(
            BackupConfigPayloadCodec.encodeCategory(
                values = emptyMap<String, Any?>(),
                extras = mapOf("themes" to JsonParser.parseString("[]")),
            ).json!!,
        )

        assertTrue(
            BackupRestorePayloadPolicy.hasCompleteRestorablePayloadGroup(
                BackupConfig.configCategoryTheme,
                root,
            ),
        )
    }

    @Test
    fun `unparseable payload prevents clear`() {
        val root = folder.root
        File(root, BackupConfigPayloadCodec.coverConfigPayloadFileName).writeText("{")
        File(root, "coverRule.json").writeText("[]")

        assertFalse(
            BackupRestorePayloadPolicy.hasCompleteRestorablePayloadGroup(
                BackupConfig.configCategoryCover,
                root,
            ),
        )
    }
    @Test
    fun `complete main legacy reader payload group can clear`() {
        val root = folder.root
        File(root, BackupRestoreCategoryCatalog.legacyReadConfigFileName).writeText("[]")
        File(root, BackupRestoreCategoryCatalog.legacyShareReadConfigFileName).writeText("{}")

        assertTrue(
            BackupRestorePayloadPolicy.hasCompleteRestorablePayloadGroup("readSettings", root),
        )
    }

    @Test
    fun `partial main legacy reader payload group prevents clear`() {
        val root = folder.root
        File(root, BackupRestoreCategoryCatalog.legacyReadConfigFileName).writeText("[]")

        assertFalse(
            BackupRestorePayloadPolicy.hasCompleteRestorablePayloadGroup("readSettings", root),
        )
    }

    @Test
    fun `main legacy theme and cover payload files can clear without transitional json`() {
        val root = folder.root
        File(root, "themeConfig.json").writeText("[]")
        File(root, "coverRule.json").writeText("[]")

        assertTrue(
            BackupRestorePayloadPolicy.hasCompleteRestorablePayloadGroup(
                BackupConfig.configCategoryTheme,
                root,
            ),
        )
        assertTrue(
            BackupRestorePayloadPolicy.hasCompleteRestorablePayloadGroup(
                BackupConfig.configCategoryCover,
                root,
            ),
        )
    }
}