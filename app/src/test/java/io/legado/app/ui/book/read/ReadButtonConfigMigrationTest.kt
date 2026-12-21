package io.legado.app.ui.book.read

import android.app.Application
import android.content.Context
import androidx.core.content.edit
import androidx.datastore.core.DataMigration
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import io.legado.app.constant.PreferKey
import io.legado.app.data.repository.LegacyReadButtonPrefsMigration
import io.legado.app.data.repository.LegacyReadButtonPrefsSnapshot
import io.legado.app.data.repository.ReadSettingsRepository
import io.legado.app.data.repository.SettingsRepository
import io.legado.app.data.repository.mergeLegacyReadButtonPrefs
import io.legado.app.help.config.rawPrefValue
import io.legado.app.help.storage.BackupConfig
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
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
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class ReadButtonConfigMigrationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Application

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication().also { it.injectAsAppCtx() }
        listOf(
            LegacyReadButtonPrefsMigration.TITLE_BAR_ICON_PREFS,
            LegacyReadButtonPrefsMigration.TOOL_BUTTON_PREFS,
            LegacyReadButtonPrefsMigration.TITLE_BAR_ACTION_PREFS,
            LegacyReadButtonPrefsMigration.LEGACY_MIGRATED_FLAG_PREFS,
        ).forEach { prefsName ->
            context.getSharedPreferences(prefsName, Context.MODE_PRIVATE).edit(commit = true) {
                clear()
            }
            context.deleteSharedPreferences(prefsName)
        }
    }

    @Test
    fun `旧 SP 迁移不会覆盖 DataStore 中已存在的非空配置`() {
        val current = mutablePreferencesOf(
            stringPreferencesKey(PreferKey.titleBarButtons) to "search,true;catalog,false",
            stringPreferencesKey(PreferKey.bottomBarButtons) to "read_aloud,true",
            stringPreferencesKey(PreferKey.titleBarActions) to "download,true;refresh,false",
        )
        val legacy = LegacyReadButtonPrefsSnapshot(
            titleBarButtons = "setting,true",
            bottomBarButtons = "auto_page,true",
            titleBarActions = "charset,true",
        )

        val merged = mergeLegacyReadButtonPrefs(current, legacy)

        assertEquals("search,true;catalog,false", merged.rawPrefValue(PreferKey.titleBarButtons))
        assertEquals("read_aloud,true", merged.rawPrefValue(PreferKey.bottomBarButtons))
        assertEquals("download,true;refresh,false", merged.rawPrefValue(PreferKey.titleBarActions))
    }

    @Test
    fun `旧 SP 仅补全 DataStore 中仍为空白的字段且不写入纯空白旧值`() {
        val current = mutablePreferencesOf(
            stringPreferencesKey(PreferKey.titleBarButtons) to "search,true",
            stringPreferencesKey(PreferKey.bottomBarButtons) to "",
            stringPreferencesKey(PreferKey.titleBarActions) to "   ",
        )
        val legacy = LegacyReadButtonPrefsSnapshot(
            titleBarButtons = "legacy_ignored,true",
            bottomBarButtons = "   ",
            titleBarActions = "download,true",
        )

        val merged = mergeLegacyReadButtonPrefs(current, legacy)

        assertEquals("search,true", merged.rawPrefValue(PreferKey.titleBarButtons))
        assertEquals("", merged.rawPrefValue(PreferKey.bottomBarButtons))
        assertEquals("download,true", merged.rawPrefValue(PreferKey.titleBarActions))
    }

    @Test
    fun `真实 DataStore 首次初始化自动迁入旧 SP 并在落盘后清理旧键且重启不回弹`() = runBlocking {
        withTimeout(15_000) {
            writeLegacyPrefs(
                titleBarButtons = "search,true;catalog,true",
                bottomBarButtons = "read_aloud,true",
                titleBarActions = "download,true;refresh,false",
            )
            val dataStoreFile = File(tempFolder.newFolder(), "settings.preferences_pb")

            val scope1 = CoroutineScope(Dispatchers.IO + SupervisorJob())
            try {
                val dataStore1 = PreferenceDataStoreFactory.create(
                    migrations = listOf(LegacyReadButtonPrefsMigration(context)),
                    scope = scope1,
                ) { dataStoreFile }

                val initial = dataStore1.data.first()
                assertEquals("search,true;catalog,true", initial.rawPrefValue(PreferKey.titleBarButtons))
                assertEquals("read_aloud,true", initial.rawPrefValue(PreferKey.bottomBarButtons))
                assertEquals("download,true;refresh,false", initial.rawPrefValue(PreferKey.titleBarActions))

                assertFalse(
                    context.getSharedPreferences(
                        LegacyReadButtonPrefsMigration.TITLE_BAR_ICON_PREFS,
                        Context.MODE_PRIVATE,
                    ).contains(LegacyReadButtonPrefsMigration.TITLE_BAR_ICON_KEY),
                )
                assertFalse(
                    context.getSharedPreferences(
                        LegacyReadButtonPrefsMigration.TOOL_BUTTON_PREFS,
                        Context.MODE_PRIVATE,
                    ).contains(LegacyReadButtonPrefsMigration.TOOL_BUTTON_KEY),
                )
                assertFalse(
                    context.getSharedPreferences(
                        LegacyReadButtonPrefsMigration.TITLE_BAR_ACTION_PREFS,
                        Context.MODE_PRIVATE,
                    ).contains(LegacyReadButtonPrefsMigration.TITLE_BAR_ACTION_KEY),
                )

                // 用户后续显式清空一项配置，重启重新打开 DataStore 时不得由旧 SP 回弹覆盖
                dataStore1.edit { prefs ->
                    prefs[stringPreferencesKey(PreferKey.titleBarButtons)] = ""
                }
            } finally {
                scope1.coroutineContext.job.cancelAndJoin()
            }

            val scope2 = CoroutineScope(Dispatchers.IO + SupervisorJob())
            try {
                val dataStore2 = PreferenceDataStoreFactory.create(
                    migrations = listOf(LegacyReadButtonPrefsMigration(context)),
                    scope = scope2,
                ) { dataStoreFile }

                val reopened = dataStore2.data.first()
                assertEquals("", reopened.rawPrefValue(PreferKey.titleBarButtons))
                assertEquals("read_aloud,true", reopened.rawPrefValue(PreferKey.bottomBarButtons))
            } finally {
                scope2.coroutineContext.job.cancelAndJoin()
            }
        }
    }

    @Test
    fun `真实 DataStore 已有非空配置时不被旧 SP 覆盖且旧键仍被清理`() = runBlocking {
        withTimeout(15_000) {
            val dataStoreFile = File(tempFolder.newFolder(), "settings.preferences_pb")

            val scope1 = CoroutineScope(Dispatchers.IO + SupervisorJob())
            try {
                val dataStore1 = PreferenceDataStoreFactory.create(scope = scope1) { dataStoreFile }
                dataStore1.edit { prefs ->
                    prefs[stringPreferencesKey(PreferKey.titleBarButtons)] = "restored,true"
                }
            } finally {
                scope1.coroutineContext.job.cancelAndJoin()
            }

            writeLegacyPrefs(
                titleBarButtons = "legacy_ignored,true",
                bottomBarButtons = "catalog,true",
                titleBarActions = "download,true",
            )

            val scope2 = CoroutineScope(Dispatchers.IO + SupervisorJob())
            try {
                val dataStore2 = PreferenceDataStoreFactory.create(
                    migrations = listOf(LegacyReadButtonPrefsMigration(context)),
                    scope = scope2,
                ) { dataStoreFile }

                val migrated = dataStore2.data.first()
                assertEquals("restored,true", migrated.rawPrefValue(PreferKey.titleBarButtons))
                assertEquals("catalog,true", migrated.rawPrefValue(PreferKey.bottomBarButtons))
                assertEquals("download,true", migrated.rawPrefValue(PreferKey.titleBarActions))
                assertFalse(
                    context.getSharedPreferences(
                        LegacyReadButtonPrefsMigration.TITLE_BAR_ICON_PREFS,
                        Context.MODE_PRIVATE,
                    ).contains(LegacyReadButtonPrefsMigration.TITLE_BAR_ICON_KEY),
                )
            } finally {
                scope2.coroutineContext.job.cancelAndJoin()
            }
        }
    }

    @Test
    fun `真实 DataStore 迁移落盘前失败时不触发 cleanUp 且下次初始化可重试`() = runBlocking {
        withTimeout(15_000) {
            writeLegacyPrefs(
                titleBarButtons = "search,true",
                bottomBarButtons = "catalog,true",
                titleBarActions = "download,true",
            )
            val dataStoreFile = File(tempFolder.newFolder(), "settings.preferences_pb")

            val failingMigration = object : DataMigration<Preferences> {
                override suspend fun shouldMigrate(currentData: Preferences): Boolean = true
                override suspend fun migrate(currentData: Preferences): Preferences {
                    throw IOException("disk full")
                }

                override suspend fun cleanUp() = Unit
            }

            val scope1 = CoroutineScope(Dispatchers.IO + SupervisorJob())
            try {
                val dataStore1 = PreferenceDataStoreFactory.create(
                    migrations = listOf(LegacyReadButtonPrefsMigration(context), failingMigration),
                    scope = scope1,
                ) { dataStoreFile }

                try {
                    dataStore1.data.first()
                    fail("预期应抛出 IOException")
                } catch (_: IOException) {
                    // expected
                }

                assertTrue(
                    "迁移事务失败时不应提前清理旧 SP，以便下次重试",
                    context.getSharedPreferences(
                        LegacyReadButtonPrefsMigration.TITLE_BAR_ICON_PREFS,
                        Context.MODE_PRIVATE,
                    ).contains(LegacyReadButtonPrefsMigration.TITLE_BAR_ICON_KEY),
                )
            } finally {
                scope1.coroutineContext.job.cancelAndJoin()
            }

            val scope2 = CoroutineScope(Dispatchers.IO + SupervisorJob())
            try {
                val dataStore2 = PreferenceDataStoreFactory.create(
                    migrations = listOf(LegacyReadButtonPrefsMigration(context)),
                    scope = scope2,
                ) { dataStoreFile }

                val retried = dataStore2.data.first()
                assertEquals("search,true", retried.rawPrefValue(PreferKey.titleBarButtons))
                assertEquals("catalog,true", retried.rawPrefValue(PreferKey.bottomBarButtons))
                assertEquals("download,true", retried.rawPrefValue(PreferKey.titleBarActions))
                assertFalse(
                    context.getSharedPreferences(
                        LegacyReadButtonPrefsMigration.TITLE_BAR_ICON_PREFS,
                        Context.MODE_PRIVATE,
                    ).contains(LegacyReadButtonPrefsMigration.TITLE_BAR_ICON_KEY),
                )
            } finally {
                scope2.coroutineContext.job.cancelAndJoin()
            }
        }
    }

    @Test
    fun `真实 DataStore 迁移挂起期间协程取消时不触发 cleanUp 以保留旧 SP`() = runBlocking {
        withTimeout(15_000) {
            writeLegacyPrefs(
                titleBarButtons = "search,true",
                bottomBarButtons = "catalog,true",
                titleBarActions = null,
            )
            val dataStoreFile = File(tempFolder.newFolder(), "settings.preferences_pb")
            val enteredGate = CompletableDeferred<Unit>()
            val releaseGate = CompletableDeferred<Unit>()

            val suspendingGateMigration = object : DataMigration<Preferences> {
                override suspend fun shouldMigrate(currentData: Preferences): Boolean = true
                override suspend fun migrate(currentData: Preferences): Preferences {
                    enteredGate.complete(Unit)
                    releaseGate.await()
                    return currentData
                }

                override suspend fun cleanUp() = Unit
            }

            val dataStoreJob = SupervisorJob()
            val dataStoreScope = CoroutineScope(Dispatchers.IO + dataStoreJob)
            var readJob: Job? = null
            try {
                val dataStore = PreferenceDataStoreFactory.create(
                    migrations = listOf(LegacyReadButtonPrefsMigration(context), suspendingGateMigration),
                    scope = dataStoreScope,
                ) { dataStoreFile }

                readJob = launch(Dispatchers.IO) {
                    runCatching { dataStore.data.first() }
                }
                enteredGate.await()
                readJob.cancel()
                dataStoreJob.cancel()
                readJob.join()
                dataStoreJob.join()

                assertTrue(
                    "挂起迁移被取消时不得清理旧 SP",
                    context.getSharedPreferences(
                        LegacyReadButtonPrefsMigration.TITLE_BAR_ICON_PREFS,
                        Context.MODE_PRIVATE,
                    ).contains(LegacyReadButtonPrefsMigration.TITLE_BAR_ICON_KEY),
                )
                assertTrue(
                    context.getSharedPreferences(
                        LegacyReadButtonPrefsMigration.TOOL_BUTTON_PREFS,
                        Context.MODE_PRIVATE,
                    ).contains(LegacyReadButtonPrefsMigration.TOOL_BUTTON_KEY),
                )
            } finally {
                releaseGate.complete(Unit)
                readJob?.cancel()
                dataStoreJob.cancel()
            }
        }
    }

    @Test
    fun `旧 SP 仅含空白值或非字符串脏数据时不崩溃且不写入空白并清理旧键`() = runBlocking {
        withTimeout(15_000) {
            context.getSharedPreferences(
                LegacyReadButtonPrefsMigration.TITLE_BAR_ICON_PREFS,
                Context.MODE_PRIVATE,
            ).edit(commit = true) {
                putString(LegacyReadButtonPrefsMigration.TITLE_BAR_ICON_KEY, "")
            }
            context.getSharedPreferences(
                LegacyReadButtonPrefsMigration.TOOL_BUTTON_PREFS,
                Context.MODE_PRIVATE,
            ).edit(commit = true) {
                putString(LegacyReadButtonPrefsMigration.TOOL_BUTTON_KEY, "   ")
            }
            context.getSharedPreferences(
                LegacyReadButtonPrefsMigration.TITLE_BAR_ACTION_PREFS,
                Context.MODE_PRIVATE,
            ).edit(commit = true) {
                putInt(LegacyReadButtonPrefsMigration.TITLE_BAR_ACTION_KEY, 42)
            }

            val dataStoreFile = File(tempFolder.newFolder(), "settings.preferences_pb")
            val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
            try {
                val dataStore = PreferenceDataStoreFactory.create(
                    migrations = listOf(LegacyReadButtonPrefsMigration(context)),
                    scope = scope,
                ) { dataStoreFile }

                val migrated = dataStore.data.first()
                assertNull(migrated.rawPrefValue(PreferKey.titleBarButtons))
                assertNull(migrated.rawPrefValue(PreferKey.bottomBarButtons))
                assertNull(migrated.rawPrefValue(PreferKey.titleBarActions))
                assertFalse(
                    context.getSharedPreferences(
                        LegacyReadButtonPrefsMigration.TITLE_BAR_ICON_PREFS,
                        Context.MODE_PRIVATE,
                    ).contains(LegacyReadButtonPrefsMigration.TITLE_BAR_ICON_KEY),
                )
                assertFalse(
                    context.getSharedPreferences(
                        LegacyReadButtonPrefsMigration.TOOL_BUTTON_PREFS,
                        Context.MODE_PRIVATE,
                    ).contains(LegacyReadButtonPrefsMigration.TOOL_BUTTON_KEY),
                )
                assertFalse(
                    context.getSharedPreferences(
                        LegacyReadButtonPrefsMigration.TITLE_BAR_ACTION_PREFS,
                        Context.MODE_PRIVATE,
                    ).contains(LegacyReadButtonPrefsMigration.TITLE_BAR_ACTION_KEY),
                )
            } finally {
                scope.coroutineContext.job.cancelAndJoin()
            }
        }
    }

    @Test
    fun `新安装无旧 SP 时 shouldMigrate 返回 false`() = runBlocking {
        val migration = LegacyReadButtonPrefsMigration(context)
        assertFalse(migration.shouldMigrate(emptyPreferences()))
    }

    @Test
    fun `BackupConfig 勾选忽略阅读配置时同时过滤按钮配置与更多操作键`() {
        val prevRestoreIgnore = BackupConfig.ignoreConfig["readConfig"]
        val prevBackupIgnore = BackupConfig.backupIgnoreConfig["readConfig"]
        val targetKeys = listOf(
            PreferKey.titleBarButtons,
            PreferKey.bottomBarButtons,
            PreferKey.titleBarActions,
            PreferKey.moreActionsConfig,
        )
        try {
            BackupConfig.ignoreConfig["readConfig"] = true
            BackupConfig.backupIgnoreConfig["readConfig"] = true
            targetKeys.forEach { key ->
                assertFalse("恢复忽略阅读配置时应过滤 $key", BackupConfig.keyIsNotIgnore(key, isBackup = false))
                assertFalse("备份忽略阅读配置时应过滤 $key", BackupConfig.keyIsNotIgnore(key, isBackup = true))
            }

            BackupConfig.ignoreConfig["readConfig"] = false
            BackupConfig.backupIgnoreConfig["readConfig"] = false
            targetKeys.forEach { key ->
                assertTrue("未忽略阅读配置时应保留 $key", BackupConfig.keyIsNotIgnore(key, isBackup = false))
                assertTrue("未忽略阅读配置时应保留 $key", BackupConfig.keyIsNotIgnore(key, isBackup = true))
            }
        } finally {
            restoreFlag(BackupConfig.ignoreConfig, "readConfig", prevRestoreIgnore)
            restoreFlag(BackupConfig.backupIgnoreConfig, "readConfig", prevBackupIgnore)
        }
    }

    @Test
    fun `parseReadButtonConfig 复用默认启用常量并在空串与已知配置下正确规范化`() {
        val defaults = parseReadButtonConfig(raw = "")
        val enabledIds = defaults.filter { it.enabled }.map { it.id }.toSet()
        assertEquals(DEFAULT_ENABLED_READ_BUTTON_IDS, enabledIds)

        val parsed = parseReadButtonConfig(
            raw = "catalog,true;unknown,true;search,false",
            defaultEnabled = setOf("search"),
        )
        assertEquals("catalog", parsed[0].id)
        assertTrue(parsed[0].enabled)
        assertEquals("search", parsed[1].id)
        assertFalse(parsed[1].enabled)
    }

    @Test
    fun `ReadButtonConfigDelegate refresh 立即应用当前快照并响应后续变更且不重复订阅`() = runTest {
        val prefsFlow = MutableStateFlow(
            mutablePreferencesOf(
                stringPreferencesKey(PreferKey.titleBarButtons) to "catalog,true",
            ),
        )
        val repository = ReadSettingsRepository(
            settingsRepository = SettingsRepository(),
            preferencesFlow = prefsFlow,
        )
        var menuConfig = ReadMenuConfig()
        var updateCalls = 0
        val delegate = ReadButtonConfigDelegate(
            context = context,
            scope = backgroundScope,
            readSettingsRepository = repository,
            host = object : ReadButtonConfigDelegate.Host {
                override fun updateMenuConfig(transform: (ReadMenuConfig) -> ReadMenuConfig) {
                    updateCalls++
                    menuConfig = transform(menuConfig)
                }

                override fun applyConfigUpdate(update: ConfigUpdate) = Unit
            },
        )

        delegate.refresh()
        assertEquals("catalog", menuConfig.titleBarButtons.first().id)
        assertTrue(menuConfig.titleBarButtons.first().enabled)

        // 二次 refresh 不得重复开启 collect 协程
        delegate.refresh()
        runCurrent()
        val callsBeforeEmit = updateCalls

        prefsFlow.value = mutablePreferencesOf(
            stringPreferencesKey(PreferKey.titleBarButtons) to "catalog,true",
            stringPreferencesKey(PreferKey.bottomBarButtons) to "setting,true",
        )
        runCurrent()

        assertEquals(callsBeforeEmit + 1, updateCalls)
        assertEquals("setting", menuConfig.bottomBarButtons.first().id)
        assertTrue(menuConfig.bottomBarButtons.first().enabled)
    }

    private fun writeLegacyPrefs(
        titleBarButtons: String?,
        bottomBarButtons: String?,
        titleBarActions: String?,
    ) {
        if (titleBarButtons != null) {
            context.getSharedPreferences(
                LegacyReadButtonPrefsMigration.TITLE_BAR_ICON_PREFS,
                Context.MODE_PRIVATE,
            ).edit(commit = true) {
                putString(LegacyReadButtonPrefsMigration.TITLE_BAR_ICON_KEY, titleBarButtons)
            }
        }
        if (bottomBarButtons != null) {
            context.getSharedPreferences(
                LegacyReadButtonPrefsMigration.TOOL_BUTTON_PREFS,
                Context.MODE_PRIVATE,
            ).edit(commit = true) {
                putString(LegacyReadButtonPrefsMigration.TOOL_BUTTON_KEY, bottomBarButtons)
            }
        }
        if (titleBarActions != null) {
            context.getSharedPreferences(
                LegacyReadButtonPrefsMigration.TITLE_BAR_ACTION_PREFS,
                Context.MODE_PRIVATE,
            ).edit(commit = true) {
                putString(LegacyReadButtonPrefsMigration.TITLE_BAR_ACTION_KEY, titleBarActions)
            }
        }
    }

    private fun restoreFlag(map: HashMap<String, Boolean>, key: String, previous: Boolean?) {
        if (previous == null) {
            map.remove(key)
        } else {
            map[key] = previous
        }
    }
}
