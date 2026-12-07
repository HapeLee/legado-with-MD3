package io.legado.app.ui.book.read

import io.legado.app.domain.model.settings.ReadSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class ReadButtonConfigMigrationTest {

    @Test
    fun `旧 SP 迁移不会覆盖 DataStore 中已恢复的非空配置`() {
        val restored = ReadSettings(
            titleBarButtons = "search,true;catalog,false",
            bottomBarButtons = "read_aloud,true",
            titleBarActions = "download,true;refresh,false",
        )
        val legacy = LegacyButtonPrefsSnapshot(
            titleBarButtons = "setting,true",
            bottomBarButtons = "auto_page,true",
            titleBarActions = "charset,true",
        )

        val merged = mergeLegacyButtonPrefsIntoSettings(restored, legacy)

        assertEquals(restored, merged)
    }

    @Test
    fun `旧 SP 仅补全 DataStore 中仍为空白的字段且不写入纯空白旧值`() {
        val current = ReadSettings(
            titleBarButtons = "search,true",
            bottomBarButtons = "",
            titleBarActions = "   ",
        )
        val legacy = LegacyButtonPrefsSnapshot(
            titleBarButtons = "legacy_ignored,true",
            bottomBarButtons = "   ",
            titleBarActions = "download,true",
        )

        val merged = mergeLegacyButtonPrefsIntoSettings(current, legacy)

        assertEquals("search,true", merged.titleBarButtons)
        assertEquals("", merged.bottomBarButtons)
        assertEquals("download,true", merged.titleBarActions)
    }

    @Test
    fun `旧 SP 为空或空白时保持原样`() {
        val current = ReadSettings(titleBarButtons = "search,true")
        val merged = mergeLegacyButtonPrefsIntoSettings(
            current,
            LegacyButtonPrefsSnapshot(null, "  ", ""),
        )
        assertEquals(current, merged)
    }

    @Test
    fun `迁移必须等待 DataStore 真正落盘完成后再置完成标记`() = runTest {
        val persistGate = CompletableDeferred<Unit>()
        var stored = ReadSettings(titleBarButtons = "restored,true")
        var migrated = false

        val job = async {
            migrateLegacyButtonPrefs(
                isAlreadyMigrated = { migrated },
                readLegacy = {
                    LegacyButtonPrefsSnapshot(
                        titleBarButtons = "legacy_ignored,true",
                        bottomBarButtons = "catalog,true",
                        titleBarActions = "download,true",
                    )
                },
                awaitSettingsReady = { stored },
                updateAndAwait = { transform ->
                    stored = transform(stored)
                    persistGate.await()
                },
                markMigrated = { migrated = true },
            )
        }

        runCurrent()
        assertFalse("DataStore 尚未落盘完成时不得提前置迁移完成标记", migrated)
        assertEquals("restored,true", stored.titleBarButtons)
        assertEquals("catalog,true", stored.bottomBarButtons)
        assertEquals("download,true", stored.titleBarActions)

        persistGate.complete(Unit)
        assertTrue(job.await())
        assertTrue("DataStore 落盘完成后应写入迁移完成标记", migrated)
    }

    @Test
    fun `DataStore 落盘抛异常时不置迁移完成标记以允许下次重试`() = runTest {
        var migrated = false

        val completed = migrateLegacyButtonPrefs(
            isAlreadyMigrated = { migrated },
            readLegacy = {
                LegacyButtonPrefsSnapshot(
                    titleBarButtons = "search,true",
                    bottomBarButtons = null,
                    titleBarActions = null,
                )
            },
            awaitSettingsReady = { ReadSettings() },
            updateAndAwait = { throw IOException("disk full") },
            markMigrated = { migrated = true },
        )

        assertFalse(completed)
        assertFalse(migrated)
    }

    @Test
    fun `协程取消时继续向上抛出 CancellationException 且不置完成标记`() = runTest {
        var migrated = false

        try {
            migrateLegacyButtonPrefs(
                isAlreadyMigrated = { migrated },
                readLegacy = {
                    LegacyButtonPrefsSnapshot(
                        titleBarButtons = "search,true",
                        bottomBarButtons = null,
                        titleBarActions = null,
                    )
                },
                awaitSettingsReady = { ReadSettings() },
                updateAndAwait = { throw CancellationException("scope cancelled") },
                markMigrated = { migrated = true },
            )
            fail("预期应继续抛出 CancellationException")
        } catch (_: CancellationException) {
            // expected
        }

        assertFalse(migrated)
    }

    @Test
    fun `已迁移或旧 SP 全为空白时跳过无效写入`() = runTest {
        var readCalled = false
        var updateCalled = false
        var markCalled = false

        val skipped = migrateLegacyButtonPrefs(
            isAlreadyMigrated = { true },
            readLegacy = {
                readCalled = true
                LegacyButtonPrefsSnapshot("search,true", null, null)
            },
            awaitSettingsReady = { ReadSettings() },
            updateAndAwait = { updateCalled = true },
            markMigrated = { markCalled = true },
        )
        assertFalse(skipped)
        assertFalse(readCalled)
        assertFalse(updateCalled)
        assertFalse(markCalled)

        val markedEmpty = migrateLegacyButtonPrefs(
            isAlreadyMigrated = { false },
            readLegacy = { LegacyButtonPrefsSnapshot(null, "", "   ") },
            awaitSettingsReady = { ReadSettings() },
            updateAndAwait = { updateCalled = true },
            markMigrated = { markCalled = true },
        )
        assertTrue(markedEmpty)
        assertFalse(updateCalled)
        assertTrue(markCalled)
    }

    @Test
    fun `parseReadButtonConfig 在空串时使用默认启用项并规范化已知配置`() {
        val defaults = parseReadButtonConfig(
            raw = "",
            defaultEnabled = setOf("search", "catalog"),
        )
        assertTrue(defaults.first { it.id == "search" }.enabled)
        assertTrue(defaults.first { it.id == "catalog" }.enabled)
        assertFalse(defaults.first { it.id == "auto_page" }.enabled)

        val parsed = parseReadButtonConfig(
            raw = "catalog,true;unknown,true;search,false",
            defaultEnabled = setOf("search"),
        )
        assertEquals("catalog", parsed[0].id)
        assertTrue(parsed[0].enabled)
        assertEquals("search", parsed[1].id)
        assertFalse(parsed[1].enabled)
    }
}
