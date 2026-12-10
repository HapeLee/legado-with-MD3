package io.legado.app.ui.config.backupConfig

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R

import io.legado.app.domain.model.RestoreCategoryStatus
import io.legado.app.domain.model.RestoreOperationResult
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
internal fun RestoreResultScreen(
    result: RestoreOperationResult,
    source: RestoreSource?,
    onBackClick: () -> Unit,
) {
    SubPageBackSuppression()
    BackHandler(onBack = onBackClick)
    // Miuix 主题下 error 色可能接近普通文本，失败结果必须保持稳定的红色。
    val restoreErrorColor = stableRestoreErrorColor()
    val groupedCategories = result.categories.groupBy { it.status }
    val orderedStatuses = listOf(
        RestoreCategoryStatus.RESTORED,
        RestoreCategoryStatus.UNCHANGED,
        RestoreCategoryStatus.FAILED,
        RestoreCategoryStatus.EMPTY,
        RestoreCategoryStatus.IGNORED,
        RestoreCategoryStatus.NOT_SELECTED,
    )
    // 普通分组默认收起，失败分组默认展开，用户进入详情即可看到失败原因。

    var expandedGroups by rememberSaveable(result) {
        mutableStateOf(setOf(RestoreCategoryStatus.FAILED))
    }
    val bottomOverlayPadding = LocalBottomOverlayPadding.current
    val scrollBehavior = GlassTopAppBarDefaults.defaultScrollBehavior()
    AppScaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            GlassMediumFlexibleTopAppBar(
                title = stringResource(R.string.restore_result),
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
                    source?.let {
                        AppText(
                            text = stringResource(
                                R.string.restore_result_source,
                                restoreSourceText(it.isWebDav, it.detail),
                            ),
                            color = LegadoTheme.colorScheme.onSurfaceVariant,
                            fontSize = 18.sp,
                        )
                    }
                    val summary = restoreResultSummary(result)
                    AppText(
                        text = summary.text,
                        color = if (summary.hasFailure) restoreErrorColor
                        else LegadoTheme.colorScheme.onSurfaceVariant,
                        fontSize = 18.sp,
                    )
                    if (summary.hasFailure && result.failureReason != null && result.categories.isEmpty()) {
                        AppText(
                            text = restoreFailureReasonTitle(result.failureReason),
                            color = restoreErrorColor,
                            fontSize = 18.sp,
                        )
                    }
                }
            }
            item {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MediumTonalButton(
                        text = stringResource(R.string.restore_result_expand_all),
                        textStyle = LegadoTheme.typography.labelLarge,
                        onClick = { expandedGroups = groupedCategories.keys },
                        modifier = Modifier.weight(1f),
                    )
                    MediumTonalButton(
                        text = stringResource(R.string.restore_result_collapse_all),
                        textStyle = LegadoTheme.typography.labelLarge,
                        onClick = { expandedGroups = emptySet() },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            orderedStatuses.forEach { status ->
                val categories = groupedCategories[status].orEmpty()
                if (categories.isNotEmpty()) {
                    item(key = "group:$status") {
                        val groupTitle = when (status) {
                            RestoreCategoryStatus.RESTORED ->
                                stringResource(R.string.restore_result_success_categories)
                            RestoreCategoryStatus.UNCHANGED ->
                                stringResource(R.string.restore_result_unchanged_categories_title)
                            RestoreCategoryStatus.FAILED ->
                                stringResource(R.string.restore_result_failures_title)
                            RestoreCategoryStatus.EMPTY ->
                                stringResource(R.string.restore_result_empty_categories_title)
                            RestoreCategoryStatus.IGNORED ->
                                stringResource(R.string.restore_result_ignored_categories_count)
                            RestoreCategoryStatus.NOT_SELECTED ->
                                stringResource(R.string.restore_result_not_selected_title)
                        }
                        val title = stringResource(
                            R.string.restore_result_group_title,
                            groupTitle,
                            categories.size,
                        )
                        CollapsibleHeader(
                            isCollapsed = status !in expandedGroups,
                            title = title,
                            onToggle = {
                                expandedGroups = expandedGroups.toMutableSet().apply {
                                    if (!add(status)) remove(status)
                                }
                            },
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                    }
                    if (status in expandedGroups) {
                        items(categories, key = { "category:${status}:${it.categoryId}" }) { item ->
                            val details = buildList {
                                add(restoreCategoryDetailText(item))
                                if (item.status == RestoreCategoryStatus.FAILED) {
                                    add(restoreFailureReasonTitle(item.failureReason))
                                }
                            }.joinToString(" · ")
                            ManifestStatusRow(
                                name = restoreCategoryTitle(item.categoryId),
                                status = stringResource(restoreStatusTitle(item.status)),
                                detail = details,
                                statusColorOverride = restoreCategoryStatusColor(item.status),
                                detailColorOverride = if (item.status == RestoreCategoryStatus.FAILED) {
                                    restoreErrorColor
                                } else {
                                    LegadoTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}
