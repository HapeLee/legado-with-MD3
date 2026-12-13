package io.legado.app.ui.config.backupConfig


import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.domain.model.BackupCategoryResult
import io.legado.app.domain.model.BackupCategoryStatus


import io.legado.app.domain.model.BackupOperationResult
import io.legado.app.domain.model.RestoreFailureReason
import io.legado.app.domain.model.RestoreMode
import io.legado.app.domain.model.RestoreWarningReason
import io.legado.app.domain.model.RestoreCategoryResult
import io.legado.app.domain.model.RestoreOperationResult
import io.legado.app.domain.model.RestoreCategoryStatus
import io.legado.app.help.messageRes
import io.legado.app.help.storage.BackupRestoreCategoryCatalog
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.components.alert.AppAlertDialog
import io.legado.app.ui.widget.components.card.GlassCard
import io.legado.app.ui.widget.components.text.AppText

internal val backupConfigCategoryIds: Set<String>
    get() = BackupRestoreCategoryCatalog.configGroupCategoryIds

internal val backupResourceCategoryIds: Set<String>
    get() = BackupRestoreCategoryCatalog.standaloneResourceCategoryIds

internal val associatedResourceCategoryIds: Set<String>
    get() = BackupRestoreCategoryCatalog.associatedResourceCategoryIds

internal val allBackupResourceCategoryIds: Set<String>
    get() = BackupRestoreCategoryCatalog.resourceGroupCategoryIds

@Composable
internal fun userVisibleCountSummary(items: List<Pair<String, Int>>): String =
    items.filter { it.second > 0 }
        .joinToString(", ") { (label, count) -> "$label $count" }

internal fun backupCategoryStatusTitle(status: BackupCategoryStatus): Int = when (status) {
    BackupCategoryStatus.WRITTEN,
    BackupCategoryStatus.CONFIGURED -> R.string.backup_category_status_backed_up
    BackupCategoryStatus.EMPTY -> R.string.backup_manifest_status_empty
    BackupCategoryStatus.FAILED -> R.string.restore_result_status_failed
}

@Composable
internal fun ManifestStatusRow(
    name: String,
    status: String,
    detail: String,
    statusColorOverride: Color? = null,
    muted: Boolean = false,
    detailColorOverride: Color? = null,
) {
    val nameColor = if (muted) {
        LegadoTheme.colorScheme.onSurfaceVariant
    } else {
        LegadoTheme.colorScheme.onSurface
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 5.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth()) {
            AppText(
                text = name,
                color = nameColor,
                modifier = Modifier.weight(0.62f),
                fontSize = 18.sp,
            )
            AppText(
                text = status,
                color = statusColorOverride ?: LegadoTheme.colorScheme.onSurface,
                modifier = Modifier.weight(0.38f),
                fontSize = 18.sp,
            )
        }
        if (detail.isNotBlank()) {
            AppText(
                text = detail,
                color = detailColorOverride ?: LegadoTheme.colorScheme.onSurfaceVariant,
                fontSize = 14.sp,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp),
            )
        }
    }
}
@Composable
internal fun BackupRestoreSummaryCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    GlassCard(
        modifier = modifier,
        cornerRadius = 12.dp,
        containerColor = LegadoTheme.colorScheme.surfaceContainer,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            content = content,
        )
    }
}

@Composable
internal fun BackupManifestCategoryRow(
    item: BackupCategoryResult,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth()) {
            AppText(
                text = restoreCategoryTitle(item.categoryId),
                modifier = Modifier.weight(0.64f),
                color = LegadoTheme.colorScheme.onSurfaceVariant,
                fontSize = 18.sp,
            )
            AppText(
                text = stringResource(backupCategoryStatusTitle(item.status)),
                modifier = Modifier.weight(0.36f),
                color = backupCategoryStatusColor(item.status),
                fontSize = 18.sp,
            )
        }
        if (item.status != BackupCategoryStatus.EMPTY && item.itemCount > 0) {
            AppText(
                text = if (item.categoryId == "settings") {
                    stringResource(R.string.backup_app_settings_detail, item.itemCount)
                } else {
                    stringResource(R.string.backup_manifest_category_count, item.itemCount)
                },
                modifier = Modifier.padding(start = 16.dp),
                fontSize = 14.sp,
                color = LegadoTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
internal fun stableRestoreErrorColor(): Color =
    if (LegadoTheme.isDark) Color(0xFFFFB4AB) else Color(0xFFBA1A1A)

@Composable
internal fun restoreFailureReasonTitle(reason: RestoreFailureReason?): String = stringResource(
    when (reason) {
        RestoreFailureReason.INVALID_BACKUP -> R.string.restore_failure_invalid_backup
        RestoreFailureReason.INVALID_CATEGORY_DATA -> R.string.restore_failure_invalid_category_data
        RestoreFailureReason.DECRYPTION -> R.string.restore_failure_decryption
        RestoreFailureReason.MISSING_PAYLOAD -> R.string.restore_failure_missing_payload
        RestoreFailureReason.FILE_ACCESS -> R.string.restore_failure_file_access
        RestoreFailureReason.STORAGE -> R.string.restore_failure_storage
        RestoreFailureReason.DATABASE -> R.string.restore_failure_database
        RestoreFailureReason.CONFIG -> R.string.restore_failure_config
        RestoreFailureReason.RESOURCE -> R.string.restore_failure_resource
        RestoreFailureReason.WEBDAV_NOT_CONFIGURED -> R.string.webdav_restore_reason_not_configured
        RestoreFailureReason.WEBDAV_INVALID_ADDRESS -> R.string.webdav_restore_reason_invalid_url
        RestoreFailureReason.WEBDAV_AUTHENTICATION -> R.string.webdav_restore_reason_auth_failed
        RestoreFailureReason.NETWORK -> R.string.webdav_restore_reason_network
        RestoreFailureReason.REMOTE_SERVICE -> R.string.webdav_restore_reason_server
        RestoreFailureReason.WEBDAV_UNKNOWN -> R.string.webdav_restore_reason_unknown
        RestoreFailureReason.UNKNOWN,
        null -> R.string.restore_failure_unknown
    },
)

@Composable
internal fun restoreWarningTitle(reason: RestoreWarningReason): String = stringResource(
    when (reason) {
        RestoreWarningReason.MISSING_RESOURCE -> R.string.restore_warning_missing_resource
    },
)

@Composable
internal fun restoreCategoryStatusColor(status: RestoreCategoryStatus): Color = when (status) {
    RestoreCategoryStatus.RESTORED -> LegadoTheme.colorScheme.primary
    RestoreCategoryStatus.FAILED -> stableRestoreErrorColor()
    RestoreCategoryStatus.EMPTY -> LegadoTheme.colorScheme.onSurface
    RestoreCategoryStatus.UNCHANGED,
    RestoreCategoryStatus.IGNORED,
    RestoreCategoryStatus.NOT_SELECTED -> LegadoTheme.colorScheme.onSurfaceVariant
}

@Composable
internal fun backupCategoryStatusColor(status: BackupCategoryStatus): Color = when (status) {
    BackupCategoryStatus.WRITTEN,
    BackupCategoryStatus.CONFIGURED -> LegadoTheme.colorScheme.primary
    BackupCategoryStatus.EMPTY -> LegadoTheme.colorScheme.onSurface
    BackupCategoryStatus.FAILED -> stableRestoreErrorColor()
}

@Composable
internal fun restoreSourceText(isWebDav: Boolean, detail: String?): String = when {
    isWebDav && detail != null ->
        stringResource(R.string.restore_result_source_webdav_detail, detail)
    isWebDav -> stringResource(R.string.restore_result_source_webdav)
    else -> stringResource(R.string.restore_result_source_local)
}
internal data class RestoreResultSummary(
    val text: String,
    val hasFailure: Boolean,
    val isPartial: Boolean,
    val isPreconditionFailed: Boolean,
)

@Composable
internal fun restoreResultSummary(result: RestoreOperationResult): RestoreResultSummary {
    val restoredCount = result.categories.count { it.status == RestoreCategoryStatus.RESTORED }
    val unchangedCount = result.categories.count { it.status == RestoreCategoryStatus.UNCHANGED }
    val failedCount = result.categories.count { it.status == RestoreCategoryStatus.FAILED }
    val skippedCount = result.categories.count {
        it.status == RestoreCategoryStatus.EMPTY ||
            it.status == RestoreCategoryStatus.IGNORED ||
            it.status == RestoreCategoryStatus.NOT_SELECTED
    }
    val hasFailure = !result.success || failedCount > 0
    val successfulCount = restoredCount + unchangedCount
    val isPartial = hasFailure && successfulCount > 0
    val isPreconditionFailed = hasFailure &&
        result.categories.isEmpty() &&
        result.failureReason != null
    val outcome = stringResource(
        when {
            isPreconditionFailed -> R.string.restore_result_precondition_failed
            isPartial -> R.string.restore_result_partial
            hasFailure -> R.string.restore_result_failed_summary
            restoredCount > 0 -> R.string.restore_success
            unchangedCount > 0 -> R.string.restore_result_status_unchanged
            skippedCount > 0 -> R.string.restore_result_status_ignored
            else -> R.string.restore_success
        },
    )
    val detail = if (result.categories.isNotEmpty()) {
        userVisibleCountSummary(
            listOf(
                stringResource(R.string.restore_result_status_success) to restoredCount,
                stringResource(R.string.restore_result_status_unchanged) to unchangedCount,
                stringResource(R.string.restore_result_status_failed) to failedCount,
                stringResource(R.string.restore_result_ignored_categories_count) to skippedCount,
            ),
        )
    } else {
        ""
    }
    return RestoreResultSummary(
        text = listOf(outcome, detail).filter { it.isNotBlank() }.joinToString("\n"),
        hasFailure = hasFailure,
        isPartial = isPartial,
        isPreconditionFailed = isPreconditionFailed,
    )
}

internal fun restoreModeTitle(mode: RestoreMode): Int = when (mode) {
    RestoreMode.USE_BACKUP -> R.string.restore_strategy_merge
    RestoreMode.KEEP_APPLICATION -> R.string.restore_mode_keep_application
    RestoreMode.BY_CATEGORY -> R.string.restore_strategy_by_category
    RestoreMode.CLEAR_THEN_RESTORE -> R.string.restore_mode_clear_then_restore
}

internal fun restoreStatusTitle(status: RestoreCategoryStatus): Int = when (status) {
    RestoreCategoryStatus.RESTORED -> R.string.restore_result_status_success
    RestoreCategoryStatus.UNCHANGED -> R.string.restore_result_status_unchanged
    RestoreCategoryStatus.EMPTY -> R.string.restore_result_status_empty
    RestoreCategoryStatus.NOT_SELECTED -> R.string.restore_result_status_not_selected
    RestoreCategoryStatus.IGNORED -> R.string.restore_result_status_ignored
    RestoreCategoryStatus.FAILED -> R.string.restore_result_status_failed
}

/**
 * 项目下方说明：状态已表达“已恢复/无变化/失败”，这里补充恢复后数量和实际变更。
 * 变更数字统一带“项”单位；无变化、跳过、未选择保留“保持 N 项”，与上一版方案一致。
 */
@Composable
internal fun restoreCategoryDetailText(item: RestoreCategoryResult): String {
    val changes = buildList {
        if (item.changes.addedCount > 0) add(stringResource(R.string.restore_result_added_count, item.changes.addedCount))
        if (item.changes.updatedCount > 0) add(stringResource(R.string.restore_result_updated_count, item.changes.updatedCount))
        if (item.changes.deletedCount > 0) add(stringResource(R.string.restore_result_deleted_count, item.changes.deletedCount))
    }
    val warnings = item.warnings.map { restoreWarningTitle(it) }
    val mainDetail = when (item.status) {
        RestoreCategoryStatus.RESTORED -> stringResource(R.string.restore_result_after_count, item.afterCount)
        RestoreCategoryStatus.UNCHANGED -> stringResource(R.string.restore_result_unchanged_count, item.afterCount)
        RestoreCategoryStatus.EMPTY -> stringResource(R.string.restore_result_empty_after_count, item.afterCount)
        RestoreCategoryStatus.NOT_SELECTED -> stringResource(R.string.restore_result_kept_count, item.beforeCount)
        RestoreCategoryStatus.IGNORED -> stringResource(R.string.restore_result_kept_count, item.beforeCount)
        RestoreCategoryStatus.FAILED -> stringResource(R.string.restore_result_failed_kept_count, item.beforeCount)
    }
    return (listOf(mainDetail) + changes + warnings).filter { it.isNotBlank() }.joinToString(" · ")
}

@Composable
internal fun restoreCategoryTitle(categoryId: String): String = when (categoryId) {
    "bookshelf" -> stringResource(R.string.bookshelf)
    "bookmark" -> stringResource(R.string.backup_bookmark)
    "bookGroup" -> stringResource(R.string.book_group)
    "bookSeries" -> stringResource(R.string.bookshelf_series)
    "bookSource" -> stringResource(R.string.book_source)
    "rssSource" -> stringResource(R.string.rss_source)
    "rssStar" -> stringResource(R.string.rss_star)
    "replaceRule" -> stringResource(R.string.replace_rule)
    "readRecord" -> stringResource(R.string.read_record)
    "searchHistory" -> stringResource(R.string.search_history)
    "sourceSub" -> stringResource(R.string.source_sub)
    "txtTocRule" -> stringResource(R.string.txt_toc_rule)
    "httpTTS" -> stringResource(R.string.http_tts)
    "keyboardAssists" -> stringResource(R.string.keyboard_assists)
    "dictRule" -> stringResource(R.string.dict_rule)
    "homepageModules" -> stringResource(R.string.backup_homepage_modules)
    "homepageCustomSets" -> stringResource(R.string.backup_homepage_custom_sets)
    "highlightRule" -> stringResource(R.string.highlight_rule_config)
    "highlightTagRule" -> stringResource(R.string.highlight_tag_config)
    "tagGroupRule" -> stringResource(R.string.tag_group_rules)
    "server" -> stringResource(R.string.server_config)
    "directLinkUploadRule" -> stringResource(R.string.direct_link_upload_config)
    "readSettings" -> stringResource(R.string.restore_read_settings)
    "themeConfig" -> stringResource(R.string.backup_theme_settings)
    "coverConfig" -> stringResource(R.string.backup_cover_settings)
    "mainNavigation" -> stringResource(R.string.backup_main_navigation_settings)
    "homepageSettings" -> stringResource(R.string.backup_homepage_settings)
    "bookshelfSettings" -> stringResource(R.string.backup_bookshelf_settings)
    "mangaSettings" -> stringResource(R.string.backup_manga_settings)
    "settings" -> stringResource(R.string.backup_app_settings)
    "bubblePackages" -> stringResource(R.string.backup_bubble_packages)
    "backgroundResources" -> stringResource(R.string.restore_background_resources)
    "configResources" -> stringResource(R.string.restore_config_resources)
    else -> categoryId
}

@Composable
internal fun BackupResultDialog(
    state: BackupConfigUiState,
    onIntent: (BackupConfigIntent) -> Unit,
) {
    val result = state.backupResult ?: return
    val hasFailure = !result.success
    val hasPartial = result.success &&
        (result.webDavFailureKind != null || result.localBackupError != null)
    val hasWarning = result.success && result.message?.isNotBlank() == true
    val hasDetails = result.success && result.categories.isNotEmpty()
    val resultTitle = when {
        hasFailure -> stringResource(R.string.backup_result_failed)
        hasPartial -> stringResource(R.string.backup_result_partial)
        hasWarning -> stringResource(R.string.backup_result_warning)
        else -> stringResource(R.string.backup_success)
    }
    val categorySummary = stringResource(R.string.backup_result_summary, result.categories.size)
    val resultText = if (result.categories.isNotEmpty()) {
        "$resultTitle\n$categorySummary"
    } else {
        resultTitle
    }
    val statusColor = when {
        hasFailure -> stableRestoreErrorColor()
        hasPartial || hasWarning -> LegadoTheme.colorScheme.tertiary
        else -> LegadoTheme.colorScheme.onSurfaceVariant
    }
    AppAlertDialog(
        show = state.activeDialog is BackupConfigDialog.BackupResult,
        contentMaxHeight = adaptiveBackupDialogHeight(fraction = 0.40f),
        onDismissRequest = { onIntent(BackupConfigIntent.DismissBackupResult) },
        title = stringResource(R.string.backup_result),
        content = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                BackupTargetStatus(result = result)
                AppText(
                    text = resultText,
                    color = statusColor,
                    fontSize = 18.sp,
                )
                if (result.webDavFailureKind != null && !result.webDavUploadSucceeded) {
                    AppText(
                        text = stringResource(result.webDavFailureKind.messageRes()),
                        color = stableRestoreErrorColor(),
                        fontSize = 14.sp,
                    )
                }
                if (!result.message.isNullOrBlank() &&
                    (hasWarning || (hasFailure && result.webDavFailureKind == null))
                ) {
                    AppText(
                        text = result.message,
                        color = if (hasFailure) {
                            stableRestoreErrorColor()
                        } else {
                            LegadoTheme.colorScheme.tertiary
                        },
                        fontSize = 14.sp,
                    )
                }
            }
        },
        confirmText = stringResource(R.string.ok),
        onConfirm = { onIntent(BackupConfigIntent.DismissBackupResult) },
        dismissText = if (hasDetails) stringResource(R.string.backup_manifest_view) else "",
        onDismiss = if (hasDetails) {
            { onIntent(BackupConfigIntent.OpenBackupManifest) }
        } else null,
    )
}

/** 备份清单页和结果弹窗共用的用户可见目标状态；底层错误细节只进日志。 */
@Composable
internal fun BackupTargetStatus(
    result: BackupOperationResult,
    modifier: Modifier = Modifier,
) {
    if (!result.localBackupAttempted && !result.webDavUploadAttempted) return
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        AppText(
            text = stringResource(R.string.backup_result_targets_title),
            color = LegadoTheme.colorScheme.primary,
            fontSize = 18.sp,
        )
        if (result.localBackupAttempted) {
            AppText(
                text = stringResource(
                    if (result.localBackupCreated) R.string.backup_local_result_success
                    else R.string.backup_local_result_failed,
                ),
                color = if (result.localBackupCreated) LegadoTheme.colorScheme.onSurfaceVariant
                else stableRestoreErrorColor(),
                fontSize = 18.sp,
            )
        }
        if (result.webDavUploadAttempted) {
            val webDavText = result.webDavName?.let { name ->
                stringResource(
                    if (result.webDavUploadSucceeded) {
                        R.string.backup_webdav_result_success_named
                    } else {
                        R.string.backup_webdav_result_failed_named
                    },
                    name,
                )
            } ?: stringResource(
                if (result.webDavUploadSucceeded) {
                    R.string.backup_webdav_result_success
                } else {
                    R.string.backup_webdav_result_failed
                },
            )
            AppText(
                text = webDavText,
                color = if (result.webDavUploadSucceeded) LegadoTheme.colorScheme.onSurfaceVariant
                else stableRestoreErrorColor(),
                fontSize = 18.sp,
            )
        }
    }
}

@Composable
internal fun RestoreResultDialog(
    state: BackupConfigUiState,
    onIntent: (BackupConfigIntent) -> Unit,
) {
    val result = state.restoreResult ?: return
    val hasDetails = result.categories.isNotEmpty()
    val restoreErrorColor = stableRestoreErrorColor()
    val summary = restoreResultSummary(result)
    AppAlertDialog(
        show = state.activeDialog is BackupConfigDialog.RestoreResult,
        contentMaxHeight = adaptiveBackupDialogHeight(fraction = 0.40f),
        onDismissRequest = { onIntent(BackupConfigIntent.DismissRestoreResult) },
        title = stringResource(R.string.restore_result),
        content = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                state.restoreSource?.let {
                    AppText(
                        text = stringResource(
                            R.string.restore_result_source,
                            restoreSourceText(it.isWebDav, it.detail),
                        ),
                        color = LegadoTheme.colorScheme.onSurfaceVariant,
                        fontSize = 18.sp,
                    )
                }
                AppText(
                    text = summary.text,
                    color = if (summary.hasFailure) restoreErrorColor
                    else LegadoTheme.colorScheme.onSurfaceVariant,
                    fontSize = 18.sp,
                )
                if (summary.hasFailure) {
                    val failedCategories = result.categories.filter {
                        it.status == RestoreCategoryStatus.FAILED
                    }
                    val detailText = when {
                        result.categories.isEmpty() ->
                            restoreFailureReasonTitle(result.failureReason)
                        failedCategories.size == 1 -> {
                            val failed = failedCategories.first()
                            "${restoreCategoryTitle(failed.categoryId)}：${restoreFailureReasonTitle(failed.failureReason)}"
                        }
                        failedCategories.size > 1 ->
                            stringResource(R.string.restore_result_partial_failure_hint)
                        else -> restoreFailureReasonTitle(result.failureReason)
                    }
                    AppText(
                        text = detailText,
                        color = restoreErrorColor,
                        fontSize = 18.sp,
                    )
                }
            }
        },
        confirmText = stringResource(R.string.ok),
        onConfirm = { onIntent(BackupConfigIntent.DismissRestoreResult) },
        dismissText = stringResource(R.string.restore_result_details),
        onDismiss = if (hasDetails) {
            { onIntent(BackupConfigIntent.OpenRestoreDetails) }
        } else null,
    )
}

@Composable
internal fun adaptiveBackupDialogHeight(
    fraction: Float,
    chromeReserve: Dp = 0.dp,
    minHeight: Dp = 160.dp,
): Dp {
    val screenHeight = LocalConfiguration.current.screenHeightDp.dp
    // Miuix 在横屏/宽屏（width >= 600dp）将弹窗总高度上限压至 2/3 屏高；
    // 预留标题、内外边距与底部双按钮高度，避免 minHeight 在横屏时反向撑爆弹窗裁切按钮。
    val maxSafeHeight = (screenHeight * 0.62f - 172.dp).coerceAtLeast(72.dp)
    return (screenHeight * fraction - chromeReserve)
        .coerceAtLeast(minHeight)
        .coerceAtMost(maxSafeHeight)
}
