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
        invalidCategories: Set<String> = emptySet(),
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
                    category !in invalidCategories &&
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

    /**
     * 解析无预览快捷恢复（`selectedCategories` 为空，如引导页 / 启动自动检测弹窗）的有效恢复类别：
     * - 与预览页默认勾选一致：跳过忽略项，非清空模式下跳过显式空类别（避免空加密载荷误报解密失败）；
     * - 存在可用类别时跳过部分缺失类别，避免单个非关键缺失阻断其余正常数据恢复；
     * - 仅当全部非忽略类别均缺失时保留缺失类别，确保彻底损坏的备份仍如实报告 `MISSING_PAYLOAD`。
     */
    fun resolveDirectRestoreCategories(
        categories: Map<String, Int>,
        emptyCategories: Set<String>,
        missingCategories: Set<String>,
        invalidCategories: Set<String> = emptySet(),
        ignoredCategories: Set<String>,
        associatedResourceCategoryIds: Set<String>,
        resourceDependencies: Map<String, Set<String>>,
        mode: RestoreMode,
    ): Set<String> {
        val defaultSelected = selectDefaultRestoreCategories(
            categories = categories,
            emptyCategories = emptyCategories,
            missingCategories = missingCategories,
            invalidCategories = invalidCategories,
            ignoredCategories = ignoredCategories,
            associatedResourceCategoryIds = associatedResourceCategoryIds,
            resourceDependencies = resourceDependencies,
            mode = mode,
        )
        if (defaultSelected.isNotEmpty()) return defaultSelected
        val unavailable = missingCategories + invalidCategories
        val nonIgnoredUnavailable = unavailable - ignoredCategories
        val hasAvailable = categories.keys.any {
            it !in unavailable && it !in ignoredCategories
        }
        return if (!hasAvailable && nonIgnoredUnavailable.isNotEmpty()) {
            nonIgnoredUnavailable
        } else {
            emptySet()
        }
    }

    /**
     * 计算「批量恢复方式」应作用的类别集合：
     * - 未勾选或已全选全部非空可用类别时，覆盖所有可见可用类别（含 0 项类别），避免全选状态下 0 项类别无法切换策略；
     * - 仅勾选部分子集时，只更新当前勾选类别，且排除隐藏关联资源/缺失/忽略类别。
     */
    fun resolveBatchRestoreModeTargets(
        availableCategories: Set<String>,
        selectedCategories: Set<String>,
        emptyCategories: Set<String>,
        missingCategories: Set<String>,
        invalidCategories: Set<String> = emptySet(),
        ignoredCategories: Set<String>,
        associatedResourceCategoryIds: Set<String>,
    ): Set<String> {
        val visibleAvailable = availableCategories.filterNotTo(linkedSetOf()) {
            it in associatedResourceCategoryIds ||
                it in missingCategories ||
                it in invalidCategories ||
                it in ignoredCategories
        }
        val visibleSelected = selectedCategories.filterTo(linkedSetOf()) {
            it in visibleAvailable
        }
        val selectableNonEmpty = visibleAvailable.filterNotTo(linkedSetOf()) {
            it in emptyCategories
        }
        return if (visibleSelected.isEmpty() ||
            (selectableNonEmpty.isNotEmpty() && visibleSelected.containsAll(selectableNonEmpty))
        ) {
            visibleAvailable
        } else {
            visibleSelected
        }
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
