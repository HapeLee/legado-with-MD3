package io.legado.app.ui.book.read

import android.content.Context
import android.net.Uri
import io.legado.app.data.repository.ReadSettingsRepository
import io.legado.app.domain.model.settings.ReadSettings
import io.legado.app.help.coroutine.Coroutine
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

/**
 * 阅读菜单按钮配置域（R2.2 续批）。
 *
 * 管顶栏/底栏按钮与「更多操作」菜单项的排序与开关，以及两处自定义图标的落盘。
 * 按钮列表本身仍住在 [ReadMenuConfig] 里（菜单栏各处直读，搬出去要改一大片 UI），
 * 故本 delegate **无自持状态**，和 [ReadConfigUpdateDelegate] 同形：一切读写经 [Host]。
 *
 * 顶栏/底栏按钮与「更多操作」统一存 DataStore（ReadSettings），旧版存在 SharedPreferences
 * 中的配置在首次启动时在 IO 线程按字段判空迁移一次，避免覆盖已恢复或已设置的 DataStore 配置。
 */
class ReadButtonConfigDelegate(
    private val context: Context,
    private val scope: CoroutineScope,
    private val readSettingsRepository: ReadSettingsRepository,
    private val host: Host,
) {

    private var startedCollecting = false
    private val migrationMutex = Mutex()

    interface Host {
        fun updateMenuConfig(transform: (ReadMenuConfig) -> ReadMenuConfig)

        /** 自定义图标落盘后走配置更新分发，通知菜单重读。 */
        fun applyConfigUpdate(update: ConfigUpdate)
    }

    /** 从 DataStore 读回按钮配置并订阅变更，同时在后台把旧 SP 数据按字段判空迁一次。 */
    fun refresh() {
        applySettingsToMenuConfig(readSettingsRepository.currentSettings)
        if (!startedCollecting) {
            startedCollecting = true
            scope.launch {
                readSettingsRepository.settings
                    .distinctUntilChangedBy {
                        Triple(it.titleBarButtons, it.bottomBarButtons, it.titleBarActions)
                    }
                    .collect(::applySettingsToMenuConfig)
            }
        }
        scope.launch(Dispatchers.IO) {
            migrateLegacySharedPrefs()
        }
    }

    private fun applySettingsToMenuConfig(settings: ReadSettings) {
        host.updateMenuConfig {
            it.copy(
                titleBarButtons = parseButtonConfig(
                    raw = settings.titleBarButtons,
                    defaultEnabled = DEFAULT_ENABLED_BUTTON_IDS,
                ).toImmutableList(),
                bottomBarButtons = parseButtonConfig(
                    raw = settings.bottomBarButtons,
                    defaultEnabled = DEFAULT_ENABLED_BUTTON_IDS,
                ).toImmutableList(),
                titleBarActions = parseButtonConfig(
                    raw = settings.titleBarActions,
                    defaultEnabled = DEFAULT_TITLE_BAR_ACTION_IDS,
                ).toImmutableList(),
            )
        }
    }

    fun saveTitleBarButtons(items: List<ReadBookButtonConfigItem>) {
        val normalized = normalizeButtonConfig(items)
        scope.launch {
            readSettingsRepository.update { settings ->
                settings.copy(titleBarButtons = encodeButtonConfig(normalized))
            }
        }
        host.updateMenuConfig { it.copy(titleBarButtons = normalized.toImmutableList()) }
    }

    fun saveMenuButtons(items: List<ReadBookButtonConfigItem>) {
        val normalized = normalizeButtonConfig(items)
        scope.launch {
            readSettingsRepository.update { settings ->
                settings.copy(bottomBarButtons = encodeButtonConfig(normalized))
            }
        }
        host.updateMenuConfig { it.copy(bottomBarButtons = normalized.toImmutableList()) }
    }

    /** 保存顶栏按钮的顺序与开关。 */
    fun saveTitleBarActions(items: List<ReadBookButtonConfigItem>) {
        val normalized = normalizeButtonConfig(items)
        scope.launch {
            readSettingsRepository.update { settings ->
                settings.copy(titleBarActions = encodeButtonConfig(normalized))
            }
        }
        host.updateMenuConfig { it.copy(titleBarActions = normalized.toImmutableList()) }
    }

    /**
     * 「更多操作」菜单项配置。与顶栏/底栏一样存 DataStore（ReadSettings），
     * 未出现在配置串里的项默认**开启**（顶栏/底栏是默认关闭）。
     */
    fun saveMoreActions(items: List<ReadBookButtonConfigItem>) {
        val normalized = normalizeMoreActions(items)
        scope.launch {
            readSettingsRepository.update { settings ->
                settings.copy(
                    moreActionsConfig = normalized.joinToString(";") { "${it.id},${it.enabled}" }
                )
            }
        }
    }

    fun parseMoreActions(raw: String): List<ReadBookButtonConfigItem> {
        if (raw.isBlank()) return MoreActionIds.map { ReadBookButtonConfigItem(it, true) }
        val seen = mutableSetOf<String>()
        val items = raw.split(";").mapNotNull { token ->
            val parts = token.split(",")
            val id = parts.getOrNull(0)?.takeIf { it in MoreActionIds && seen.add(it) }
            val enabled = parts.getOrNull(1)?.toBooleanStrictOrNull()
            if (id != null && enabled != null) ReadBookButtonConfigItem(id, enabled) else null
        }.toMutableList()
        MoreActionIds.forEach { id ->
            if (seen.add(id)) items.add(ReadBookButtonConfigItem(id, true))
        }
        return items
    }

    private fun normalizeMoreActions(
        items: List<ReadBookButtonConfigItem>,
    ): List<ReadBookButtonConfigItem> {
        val seen = mutableSetOf<String>()
        val normalized = items.mapNotNull { item ->
            item.takeIf { it.id in MoreActionIds && seen.add(it.id) }
        }.toMutableList()
        MoreActionIds.forEach { id ->
            if (seen.add(id)) normalized.add(ReadBookButtonConfigItem(id, true))
        }
        return normalized
    }

    fun saveMenuCustomIcon(id: String, uri: Uri) {
        copyCustomIcon(id, uri, "read_menu_icons") { path ->
            ConfigUpdate.MenuCustomIcon(id, path)
        }
    }

    fun saveTitleBarCustomIcon(id: String, uri: Uri) {
        copyCustomIcon(id, uri, "title_bar_icons") { path ->
            ConfigUpdate.TitleBarCustomIcon(id, path)
        }
    }

    private fun copyCustomIcon(
        id: String,
        uri: Uri,
        directoryName: String,
        update: (path: String) -> ConfigUpdate,
    ) {
        Coroutine.async(scope, Dispatchers.IO) {
            val iconFile = File(context.filesDir, "$directoryName/$id.png")
            iconFile.parentFile?.mkdirs()
            context.contentResolver.openInputStream(uri)?.use { input ->
                iconFile.outputStream().use { output -> input.copyTo(output) }
            }
            host.applyConfigUpdate(update(iconFile.absolutePath))
        }
    }

    private fun parseButtonConfig(
        raw: String?,
        ids: List<String> = ReadMenuActionIds,
        defaultEnabled: Set<String> = DEFAULT_ENABLED_BUTTON_IDS,
    ): List<ReadBookButtonConfigItem> = parseReadButtonConfig(
        raw = raw,
        ids = ids,
        defaultEnabled = defaultEnabled,
    )

    private fun encodeButtonConfig(items: List<ReadBookButtonConfigItem>): String =
        items.joinToString(";") { "${it.id},${it.enabled}" }

    /**
     * 旧版顶栏/底栏按钮配置存在 SharedPreferences 中，首次启动在 IO 线程迁到 DataStore。
     * 迁入前等待 DataStore 真实快照，仅对 DataStore 仍为空白的字段写入旧值（防止覆盖已恢复配置），
     * 并等待 DataStore 落盘完成后再写入迁移完成标记。
     */
    private suspend fun migrateLegacySharedPrefs() {
        migrationMutex.withLock {
            val migrationPrefs = context
                .getSharedPreferences(MIGRATED_FLAG_PREFS, Context.MODE_PRIVATE)
            migrateLegacyButtonPrefs(
                isAlreadyMigrated = { migrationPrefs.getBoolean(MIGRATED_FLAG_KEY, false) },
                readLegacy = {
                    LegacyButtonPrefsSnapshot(
                        titleBarButtons = context
                            .getSharedPreferences(TITLE_BAR_ICON_PREFS, Context.MODE_PRIVATE)
                            .getString(TITLE_BAR_ICON_KEY, null),
                        bottomBarButtons = context
                            .getSharedPreferences(TOOL_BUTTON_PREFS, Context.MODE_PRIVATE)
                            .getString(TOOL_BUTTON_KEY, null),
                        titleBarActions = context
                            .getSharedPreferences(TITLE_BAR_ACTION_PREFS, Context.MODE_PRIVATE)
                            .getString(TITLE_BAR_ACTION_KEY, null),
                    )
                },
                awaitSettingsReady = { readSettingsRepository.settings.first() },
                updateAndAwait = { transform -> readSettingsRepository.updateAndAwait(transform) },
                markMigrated = {
                    migrationPrefs.edit().putBoolean(MIGRATED_FLAG_KEY, true).apply()
                },
            )
        }
    }

    private fun normalizeButtonConfig(
        items: List<ReadBookButtonConfigItem>,
        ids: List<String> = ReadMenuActionIds,
    ): List<ReadBookButtonConfigItem> = normalizeReadButtonConfig(items, ids)

    private companion object {
        const val TITLE_BAR_ICON_PREFS = "title_bar_icons"
        const val TITLE_BAR_ICON_KEY = "icons"
        const val TOOL_BUTTON_PREFS = "tool_button_config"
        const val TOOL_BUTTON_KEY = "tool_buttons"
        const val TITLE_BAR_ACTION_PREFS = "title_bar_actions"
        const val TITLE_BAR_ACTION_KEY = "actions"
        const val MIGRATED_FLAG_PREFS = "read_menu_button_migration"
        const val MIGRATED_FLAG_KEY = "done"
        val DEFAULT_ENABLED_BUTTON_IDS = setOf(
            "search",
            "auto_page",
            "catalog",
            "read_aloud",
            "setting",
        )

        /**
         * 顶栏默认：下载、刷新、换源、更多菜单；
         * 目录规则（仅 TXT）与字符编码只对本地书生效，所以本地书默认仍是旧版那套。
         */
        val DEFAULT_TITLE_BAR_ACTION_IDS = setOf(
            "download",
            "refresh",
            "change_source",
            "toc_rule",
            "charset",
            "more_actions",
        )
    }
}

internal data class LegacyButtonPrefsSnapshot(
    val titleBarButtons: String?,
    val bottomBarButtons: String?,
    val titleBarActions: String?,
) {
    fun hasAnyValue(): Boolean =
        !titleBarButtons.isNullOrBlank() ||
            !bottomBarButtons.isNullOrBlank() ||
            !titleBarActions.isNullOrBlank()
}

internal suspend fun migrateLegacyButtonPrefs(
    isAlreadyMigrated: () -> Boolean,
    readLegacy: () -> LegacyButtonPrefsSnapshot,
    awaitSettingsReady: suspend () -> ReadSettings,
    updateAndAwait: suspend ((ReadSettings) -> ReadSettings) -> Unit,
    markMigrated: () -> Unit,
): Boolean {
    if (isAlreadyMigrated()) return false
    val legacy = readLegacy()
    if (!legacy.hasAnyValue()) {
        markMigrated()
        return true
    }
    try {
        awaitSettingsReady()
        updateAndAwait { current ->
            mergeLegacyButtonPrefsIntoSettings(current, legacy)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        return false
    }
    markMigrated()
    return true
}

internal fun mergeLegacyButtonPrefsIntoSettings(
    current: ReadSettings,
    legacy: LegacyButtonPrefsSnapshot,
): ReadSettings = current.copy(
    titleBarButtons = current.titleBarButtons.ifBlank {
        legacy.titleBarButtons?.takeIf { it.isNotBlank() }.orEmpty()
    },
    bottomBarButtons = current.bottomBarButtons.ifBlank {
        legacy.bottomBarButtons?.takeIf { it.isNotBlank() }.orEmpty()
    },
    titleBarActions = current.titleBarActions.ifBlank {
        legacy.titleBarActions?.takeIf { it.isNotBlank() }.orEmpty()
    },
)

internal fun parseReadButtonConfig(
    raw: String?,
    ids: List<String> = ReadMenuActionIds,
    defaultEnabled: Set<String> = setOf("search", "auto_page", "catalog", "read_aloud", "setting"),
): List<ReadBookButtonConfigItem> {
    val items = raw?.split(";")?.mapNotNull { token ->
        val parts = token.split(",")
        val id = parts.getOrNull(0)?.takeIf { it in ids }
        val enabled = parts.getOrNull(1)?.toBooleanStrictOrNull()
        if (id != null && enabled != null) ReadBookButtonConfigItem(id, enabled) else null
    } ?: emptyList()
    return if (items.isEmpty()) {
        ids.map { id -> ReadBookButtonConfigItem(id = id, enabled = id in defaultEnabled) }
    } else {
        normalizeReadButtonConfig(items, ids)
    }
}

internal fun normalizeReadButtonConfig(
    items: List<ReadBookButtonConfigItem>,
    ids: List<String> = ReadMenuActionIds,
): List<ReadBookButtonConfigItem> {
    val seen = mutableSetOf<String>()
    val normalized = items.mapNotNull { item ->
        val id = item.id
        if (id in ids && seen.add(id)) {
            ReadBookButtonConfigItem(id, item.enabled)
        } else {
            null
        }
    }.toMutableList()
    ids.forEach { id ->
        if (seen.add(id)) {
            normalized.add(ReadBookButtonConfigItem(id, false))
        }
    }
    return normalized
}
