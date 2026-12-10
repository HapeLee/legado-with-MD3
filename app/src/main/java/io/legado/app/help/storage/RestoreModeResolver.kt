package io.legado.app.help.storage

import io.legado.app.domain.model.RestoreMode

/** 恢复策略解析，保持全局策略和逐类别策略的优先级可独立验证。 */
internal object RestoreModeResolver {
    fun resolve(
        globalMode: RestoreMode,
        category: String,
        categoryModes: Map<String, RestoreMode>,
    ): RestoreMode = when (globalMode) {
        RestoreMode.CLEAR_THEN_RESTORE -> RestoreMode.CLEAR_THEN_RESTORE
        RestoreMode.BY_CATEGORY -> categoryModes[category]
            ?.takeUnless { it == RestoreMode.CLEAR_THEN_RESTORE }
            ?: RestoreMode.KEEP_APPLICATION
        RestoreMode.KEEP_APPLICATION,
        RestoreMode.USE_BACKUP -> globalMode
    }
}
