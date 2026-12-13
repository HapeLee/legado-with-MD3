package io.legado.app.ui.config.backupConfig

import androidx.activity.compose.BackHandler

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.domain.model.BackupCategoryStatus

import io.legado.app.domain.model.BackupOperationResult
import io.legado.app.help.messageRes
import io.legado.app.ui.main.SubPageBackSuppression
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.theme.LocalBottomOverlayPadding
import io.legado.app.ui.theme.adaptiveContentPadding
import io.legado.app.ui.widget.components.AppScaffold
import io.legado.app.ui.widget.components.CollapsibleHeader
import io.legado.app.ui.widget.components.button.series.MediumTonalButton
import io.legado.app.ui.widget.components.text.AppText
import io.legado.app.ui.widget.components.topbar.GlassMediumFlexibleTopAppBar
import io.legado.app.ui.widget.components.topbar.GlassTopAppBarDefaults
import io.legado.app.ui.widget.components.topbar.TopBarNavigationButton

@Composable
internal fun BackupManifestScreen(
    result: BackupOperationResult,
    onBackClick: () -> Unit,
) {
    SubPageBackSuppression()
    BackHandler(onBack = onBackClick)
    val categoryGroups = listOf(
        R.string.backup_manifest_data_title to result.categories.filterNot {
            it.categoryId in backupConfigCategoryIds || it.categoryId in allBackupResourceCategoryIds
        },
        R.string.backup_manifest_config_title to result.categories.filter {
            it.categoryId in backupConfigCategoryIds
        },
        R.string.backup_manifest_resource_title to result.categories.filter {
            it.categoryId in allBackupResourceCategoryIds
        },
    ).filter { it.second.isNotEmpty() }
    var expandedGroups by rememberSaveable(result) {
        mutableStateOf(emptySet<Int>())
    }
    var showEmpty by rememberSaveable(result) { mutableStateOf(false) }
    val hasEmptyCategories = result.categories.any { it.status == BackupCategoryStatus.EMPTY }
    val visibleCategoryGroups = categoryGroups.map { (title, categories) ->
        title to categories.filter { item ->
            showEmpty || item.status != BackupCategoryStatus.EMPTY
        }
    }.filter { it.second.isNotEmpty() }
    val bottomOverlayPadding = LocalBottomOverlayPadding.current
    val scrollBehavior = GlassTopAppBarDefaults.defaultScrollBehavior()
    AppScaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            GlassMediumFlexibleTopAppBar(
                title = stringResource(R.string.backup_manifest_title),
                scrollBehavior = scrollBehavior,
                navigationIcon = { TopBarNavigationButton(onClick = onBackClick) },
            )
        },
    ) { paddingValues ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = adaptiveContentPadding(
                top = paddingValues.calculateTopPadding(),
                bottom = (paddingValues.calculateBottomPadding() + 24.dp)
                    .coerceAtLeast(bottomOverlayPadding),
            ),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                BackupRestoreSummaryCard(modifier = Modifier.padding(horizontal = 16.dp)) {
                    BackupTargetStatus(result = result)
                    val hasPartialFailure = result.webDavFailureKind != null || result.localBackupError != null
                    AppText(
                        text = when {
                            !result.success -> stringResource(R.string.backup_result_failed)
                            result.webDavFailureKind != null -> stringResource(
                                R.string.backup_result_webdav_failed,
                                result.categories.size,
                            )
                            result.localBackupError != null -> stringResource(R.string.backup_result_partial)
                            else -> stringResource(R.string.backup_result_summary, result.categories.size)
                        },
                        color = if (!result.success || hasPartialFailure) {
                            stableRestoreErrorColor()
                        } else {
                            LegadoTheme.colorScheme.onSurfaceVariant
                        },
                        fontSize = 18.sp,
                    )
                    if (result.webDavFailureKind != null && !result.webDavUploadSucceeded) {
                        AppText(
                            text = stringResource(result.webDavFailureKind.messageRes()),
                            color = stableRestoreErrorColor(),
                            fontSize = 14.sp,
                        )
                    }
                    if (result.success && !result.message.isNullOrBlank()) {
                        AppText(
                            text = result.message,
                            color = LegadoTheme.colorScheme.tertiary,
                            fontSize = 14.sp,
                        )
                    }
                }
            }
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MediumTonalButton(
                        onClick = { expandedGroups = visibleCategoryGroups.map { it.first }.toSet() },
                        text = stringResource(R.string.backup_manifest_expand_all),
                        textStyle = LegadoTheme.typography.labelLarge,
                        modifier = Modifier.weight(1f),
                    )
                    MediumTonalButton(
                        onClick = { expandedGroups = emptySet() },
                        text = stringResource(R.string.backup_manifest_collapse_all),
                        textStyle = LegadoTheme.typography.labelLarge,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            if (hasEmptyCategories) {
                item {
                    MediumTonalButton(
                        text = stringResource(
                            if (showEmpty) R.string.backup_manifest_hide_empty
                            else R.string.backup_manifest_show_empty,
                        ),
                        textStyle = LegadoTheme.typography.labelLarge,
                        onClick = { showEmpty = !showEmpty },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                    )
                }
            }
            item {
                AppText(
                    text = stringResource(R.string.backup_manifest_non_empty_categories_title),
                    color = LegadoTheme.colorScheme.primary,
                    modifier = Modifier
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                        .semantics { heading() },
                )
            }
            visibleCategoryGroups.forEach { (titleRes, categories) ->
                item(key = "group:$titleRes") {
                    CollapsibleHeader(
                        isCollapsed = titleRes !in expandedGroups,
                        title = stringResource(titleRes),
                        onToggle = {
                            expandedGroups = expandedGroups.toMutableSet().apply {
                                if (!add(titleRes)) remove(titleRes)
                            }
                        },
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
                if (titleRes in expandedGroups) {
                    items(
                        items = categories,
                        key = { "category:${it.categoryId}" },
                    ) { item ->
                        BackupManifestCategoryRow(item = item)
                    }
                }
            }
        }
    }
}
