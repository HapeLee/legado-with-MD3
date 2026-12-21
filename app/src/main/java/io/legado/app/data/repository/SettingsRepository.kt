package io.legado.app.data.repository

import android.content.Context
import androidx.core.content.edit
import androidx.datastore.core.DataMigration
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.SharedPreferencesMigration
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.legado.app.constant.PreferKey
import io.legado.app.data.local.preferences.LocalPreferencesKeys
import io.legado.app.data.local.preferences.localDataStore
import io.legado.app.domain.model.settings.BookshelfHeaderStyle
import io.legado.app.help.config.AppConfigStore
import io.legado.app.help.config.compatDsString
import io.legado.app.help.config.compatDsValue
import io.legado.app.help.config.rawPrefValue
import io.legado.app.help.config.setPrefValue
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException

val Context.dataStore: DataStore<Preferences> by preferencesDataStore(
    name = "settings",
    produceMigrations = { context ->
        listOf(
            SharedPreferencesMigration(
                context,
                "${context.packageName}_preferences"
            ),
            LocalUiStatusMigration(context),
            ShowBrightnessViewMigration,
            BookshelfHeaderStyleMigration,
            LegacyReadButtonPrefsMigration(context),
        )
    }
)

internal object BookshelfHeaderStyleMigration : DataMigration<Preferences> {
    override suspend fun shouldMigrate(currentData: Preferences): Boolean =
        currentData.rawPrefValue(PreferKey.bookshelfHeaderStyle) == null &&
            currentData.legacyBookshelfHeaderStyle() == BookshelfHeaderStyle.Dimensional

    override suspend fun migrate(currentData: Preferences): Preferences =
        currentData.toMutablePreferences().apply {
            setPrefValue(PreferKey.bookshelfHeaderStyle, currentData.legacyBookshelfHeaderStyle().storageValue)
        }

    override suspend fun cleanUp() = Unit
}

internal class LocalUiStatusMigration(
    private val context: Context,
) : DataMigration<Preferences> {

    override suspend fun shouldMigrate(currentData: Preferences): Boolean =
        currentData[LocalPreferencesKeys.MIGRATED_TO_SETTINGS] != true

    override suspend fun migrate(currentData: Preferences): Preferences {
        val localPreferences = context.localDataStore.data
            .catch { if (it is IOException) emit(emptyPreferences()) else throw it }
            .first()
        return mergeMissingLocalPreferences(currentData, localPreferences)
    }

    override suspend fun cleanUp() = Unit
}

internal fun mergeMissingLocalPreferences(
    currentData: Preferences,
    localPreferences: Preferences,
): Preferences = currentData.toMutablePreferences().apply {
    localPreferences.asMap().forEach { (key, value) ->
        if (currentData.rawPrefValue(key.name) == null) {
            setPrefValue(key.name, value)
        }
    }
    this[LocalPreferencesKeys.MIGRATED_TO_SETTINGS] = true
}

internal object ShowBrightnessViewMigration : DataMigration<Preferences> {

    private val booleanKey = booleanPreferencesKey(PreferKey.showBrightnessView)
    private val stringKey = stringPreferencesKey(PreferKey.showBrightnessView)

    override suspend fun shouldMigrate(currentData: Preferences): Boolean =
        currentData.asMap().entries.any { (key, value) ->
            key.name == PreferKey.showBrightnessView && value is Boolean
        }

    override suspend fun migrate(currentData: Preferences): Preferences {
        val oldValue = currentData.asMap().entries
            .firstOrNull { (key, value) ->
                key.name == PreferKey.showBrightnessView && value is Boolean
            }
            ?.value as? Boolean
            ?: return currentData
        return currentData.toMutablePreferences().apply {
            remove(booleanKey)
            this[stringKey] = if (oldValue) "1" else "0"
        }
    }

    override suspend fun cleanUp() = Unit
}

internal data class LegacyReadButtonPrefsSnapshot(
    val titleBarButtons: String?,
    val bottomBarButtons: String?,
    val titleBarActions: String?,
    val hasLegacyEntries: Boolean =
        titleBarButtons != null || bottomBarButtons != null || titleBarActions != null,
)

/**
 * 将旧版独立 SharedPreferences（`title_bar_icons` / `tool_button_config` / `title_bar_actions`）
 * 中的阅读菜单按钮配置在 DataStore 初始化阶段迁入 `settings` DataStore，并在落盘确认后由
 * DataStore 的 [cleanUp] 清理旧键，避免升级后首次开书前备份遗漏或 UI 首帧闪烁默认布局。
 */
internal class LegacyReadButtonPrefsMigration(
    private val readLegacy: () -> LegacyReadButtonPrefsSnapshot,
    private val clearLegacy: () -> Unit,
) : DataMigration<Preferences> {

    constructor(context: Context) : this(
        readLegacy = { readLegacyReadButtonPrefs(context) },
        clearLegacy = { clearLegacyReadButtonPrefs(context) },
    )

    override suspend fun shouldMigrate(currentData: Preferences): Boolean =
        readLegacy().hasLegacyEntries

    override suspend fun migrate(currentData: Preferences): Preferences =
        mergeLegacyReadButtonPrefs(currentData, readLegacy())

    override suspend fun cleanUp() {
        clearLegacy()
    }

    internal companion object {
        const val TITLE_BAR_ICON_PREFS = "title_bar_icons"
        const val TITLE_BAR_ICON_KEY = "icons"
        const val TOOL_BUTTON_PREFS = "tool_button_config"
        const val TOOL_BUTTON_KEY = "tool_buttons"
        const val TITLE_BAR_ACTION_PREFS = "title_bar_actions"
        const val TITLE_BAR_ACTION_KEY = "actions"
        const val LEGACY_MIGRATED_FLAG_PREFS = "read_menu_button_migration"

        fun readLegacyReadButtonPrefs(context: Context): LegacyReadButtonPrefsSnapshot {
            val titleBarPrefs = context.getSharedPreferences(TITLE_BAR_ICON_PREFS, Context.MODE_PRIVATE)
            val toolButtonPrefs = context.getSharedPreferences(TOOL_BUTTON_PREFS, Context.MODE_PRIVATE)
            val titleBarActionPrefs = context.getSharedPreferences(TITLE_BAR_ACTION_PREFS, Context.MODE_PRIVATE)
            val hasEntries =
                titleBarPrefs.contains(TITLE_BAR_ICON_KEY) ||
                    toolButtonPrefs.contains(TOOL_BUTTON_KEY) ||
                    titleBarActionPrefs.contains(TITLE_BAR_ACTION_KEY)
            return LegacyReadButtonPrefsSnapshot(
                titleBarButtons = titleBarPrefs.all[TITLE_BAR_ICON_KEY] as? String,
                bottomBarButtons = toolButtonPrefs.all[TOOL_BUTTON_KEY] as? String,
                titleBarActions = titleBarActionPrefs.all[TITLE_BAR_ACTION_KEY] as? String,
                hasLegacyEntries = hasEntries,
            )
        }

        fun clearLegacyReadButtonPrefs(context: Context) {
            removeLegacyKey(context, TITLE_BAR_ICON_PREFS, TITLE_BAR_ICON_KEY)
            removeLegacyKey(context, TOOL_BUTTON_PREFS, TOOL_BUTTON_KEY)
            removeLegacyKey(context, TITLE_BAR_ACTION_PREFS, TITLE_BAR_ACTION_KEY)
            context.deleteSharedPreferences(LEGACY_MIGRATED_FLAG_PREFS)
        }

        private fun removeLegacyKey(context: Context, prefsName: String, key: String) {
            val prefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
            if (prefs.contains(key)) {
                prefs.edit(commit = true) { remove(key) }
            }
            if (prefs.all.isEmpty()) {
                context.deleteSharedPreferences(prefsName)
            }
        }
    }
}

internal fun mergeLegacyReadButtonPrefs(
    currentData: Preferences,
    legacy: LegacyReadButtonPrefsSnapshot,
): Preferences = currentData.toMutablePreferences().apply {
    if (currentData.compatDsString(PreferKey.titleBarButtons).isNullOrBlank()) {
        legacy.titleBarButtons?.takeIf { it.isNotBlank() }?.let {
            setPrefValue(PreferKey.titleBarButtons, it)
        }
    }
    if (currentData.compatDsString(PreferKey.bottomBarButtons).isNullOrBlank()) {
        legacy.bottomBarButtons?.takeIf { it.isNotBlank() }?.let {
            setPrefValue(PreferKey.bottomBarButtons, it)
        }
    }
    if (currentData.compatDsString(PreferKey.titleBarActions).isNullOrBlank()) {
        legacy.titleBarActions?.takeIf { it.isNotBlank() }?.let {
            setPrefValue(PreferKey.titleBarActions, it)
        }
    }
}

/**
 * 设置仓储
 * 以 DataStore 为唯一持久化源，通过 [AppConfigStore] 的有效快照统一读写。
 */
class SettingsRepository {

    // 快照层每次写入会发射两次（pending 立即生效、落盘回灌确认），值未变化时不应让
    // 所有订阅方重算一遍，因此按值去重。
    fun <T : Any> getPreference(key: Preferences.Key<T>, defaultValue: T): Flow<T> =
        AppConfigStore.preferencesFlow
            .map { it.compatDsValue(key, defaultValue) }
            .distinctUntilChanged()

    suspend fun <T : Any> updatePreference(key: Preferences.Key<T>, value: T) {
        when (value) {
            is String -> AppConfigStore.putString(key.name, value)
            is Int -> AppConfigStore.putInt(key.name, value)
            is Boolean -> AppConfigStore.putBoolean(key.name, value)
            is Long -> AppConfigStore.putLong(key.name, value)
            is Float -> AppConfigStore.putFloat(key.name, value)
            is Set<*> -> @Suppress("UNCHECKED_CAST") {
                AppConfigStore.putStringSet(key.name, value as Set<String>)
            }
        }
    }

    // String 类型的快捷访问
    fun getString(key: String, defaultValue: String = ""): Flow<String> =
        getPreference(stringPreferencesKey(key), defaultValue)

    suspend fun putString(key: String, value: String) =
        AppConfigStore.putString(key, value)

    suspend fun putStrings(values: Map<String, String>) {
        AppConfigStore.putAll(values)
    }

    // Int 类型的快捷访问
    fun getInt(key: String, defaultValue: Int = 0): Flow<Int> =
        getPreference(intPreferencesKey(key), defaultValue)

    suspend fun putInt(key: String, value: Int) =
        updatePreference(intPreferencesKey(key), value)

    // Boolean 类型的快捷访问
    fun getBoolean(key: String, defaultValue: Boolean = false): Flow<Boolean> =
        getPreference(booleanPreferencesKey(key), defaultValue)

    suspend fun putBoolean(key: String, value: Boolean) =
        updatePreference(booleanPreferencesKey(key), value)

    // Long 类型的快捷访问
    fun getLong(key: String, defaultValue: Long = 0L): Flow<Long> =
        getPreference(longPreferencesKey(key), defaultValue)

    suspend fun putLong(key: String, value: Long) =
        updatePreference(longPreferencesKey(key), value)

    // Float 类型的快捷访问
    fun getFloat(key: String, defaultValue: Float = 0f): Flow<Float> =
        getPreference(floatPreferencesKey(key), defaultValue)

    suspend fun putFloat(key: String, value: Float) =
        updatePreference(floatPreferencesKey(key), value)

    // Set<String> 类型的快捷访问
    fun getStringSet(key: String, defaultValue: Set<String> = emptySet()): Flow<Set<String>> =
        getPreference(stringSetPreferencesKey(key), defaultValue)

    suspend fun putStringSet(key: String, value: Set<String>) =
        updatePreference(stringSetPreferencesKey(key), value)

    // 移除配置
    suspend fun remove(key: String) {
        AppConfigStore.remove(key)
    }
}
