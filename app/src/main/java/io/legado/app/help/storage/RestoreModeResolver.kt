package io.legado.app.help.storage

import io.legado.app.domain.model.RestoreCategoryStatus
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

    /**
     * 在逐类恢复模式下，隐藏关联资源类别由依赖它的可见类别联动触发：
     * 只要有依赖它的类别需要恢复（或未显式设置为保留），就不被默认 KEEP_APPLICATION 静默吞掉。
     */
    fun resolveAssociatedResourceMode(
        globalMode: RestoreMode,
        resourceCategory: String,
        categoryModes: Map<String, RestoreMode>,
        dependentCategoryNeedsRestore: Boolean,
    ): RestoreMode {
        val direct = resolve(globalMode, resourceCategory, categoryModes)
        return if (globalMode == RestoreMode.BY_CATEGORY &&
            direct == RestoreMode.KEEP_APPLICATION &&
            dependentCategoryNeedsRestore
        ) {
            RestoreMode.USE_BACKUP
        } else {
            direct
        }
    }

    /**
     * 计算恢复预览默认选中的类别集合：
     * - 合并/保留/逐类模式下默认跳过显式空类别；
     * - 清空并恢复模式下默认纳入显式空类别（以便真正清空本机对应数据）；
     * - 自动联动选中存在的隐藏关联资源类别。
     */
    fun selectDefaultRestoreCategories(
        categories: Map<String, Int>,
        emptyCategories: Set<String>,
        missingCategories: Set<String>,
        ignoredCategories: Set<String>,
        associatedResourceCategoryIds: Set<String>,
        resourceDependencies: Map<String, Set<String>>,
        mode: RestoreMode,
    ): Set<String> {
        val allowEmpty = mode == RestoreMode.CLEAR_THEN_RESTORE
        val visibleSelected = categories.asSequence()
            .filter { (category, count) ->
                category !in associatedResourceCategoryIds &&
                    category !in missingCategories &&
                    category !in ignoredCategories &&
                    (allowEmpty || (count > 0 && category !in emptyCategories))
            }
            .mapTo(linkedSetOf()) { it.key }
        val resolved = linkedSetOf<String>()
        visibleSelected.forEach { category ->
            resolved += category
            resourceDependencies[category]?.forEach { dependency ->
                if (dependency in categories.keys) resolved += dependency
            }
        }
        return resolved
    }
}

internal fun resolveRestoreCategoryStatus(
    isSelected: Boolean,
    isIgnored: Boolean,
    hasFailure: Boolean,
    manifestStatus: String,
    backupCount: Int,
    unchanged: Boolean,
    afterCount: Int,
): RestoreCategoryStatus = when {
    !isSelected -> RestoreCategoryStatus.NOT_SELECTED
    isIgnored -> RestoreCategoryStatus.IGNORED
    hasFailure -> RestoreCategoryStatus.FAILED
    (manifestStatus == BACKUP_MANIFEST_STATUS_EMPTY || backupCount == 0) &&
        unchanged -> if (afterCount == 0) {
        RestoreCategoryStatus.EMPTY
    } else {
        RestoreCategoryStatus.UNCHANGED
    }
    unchanged -> RestoreCategoryStatus.UNCHANGED
    else -> RestoreCategoryStatus.RESTORED
}
