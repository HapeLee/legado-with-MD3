package io.legado.app.ui.config.backupConfig

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.automirrored.filled.CallMerge
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.domain.model.RestoreMode
import io.legado.app.domain.model.RestorePreview
import io.legado.app.ui.main.SubPageBackSuppression
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.theme.LocalBottomOverlayPadding
import io.legado.app.ui.theme.adaptiveContentPadding
import io.legado.app.ui.widget.components.AppScaffold
import io.legado.app.ui.widget.components.button.PrimaryButton
import io.legado.app.ui.widget.components.button.SecondaryButton
import io.legado.app.ui.widget.components.button.series.MediumTonalButton
import io.legado.app.ui.widget.components.checkBox.CheckboxItem
import io.legado.app.ui.widget.components.text.AppText
import io.legado.app.ui.widget.components.topbar.GlassMediumFlexibleTopAppBar
import io.legado.app.ui.widget.components.topbar.GlassTopAppBarDefaults
import io.legado.app.ui.widget.components.modalBottomSheet.OptionCard
import io.legado.app.ui.widget.components.modalBottomSheet.OptionSheet
import io.legado.app.ui.widget.components.topbar.TopBarNavigationButton

@Composable
internal fun RestorePreviewScreen(
    state: RestorePreviewState,
    onIntent: (BackupConfigIntent) -> Unit,
) {
    SubPageBackSuppression()
    BackHandler { onIntent(BackupConfigIntent.CloseRestorePreview) }
    val preview = state.preview
    val displayCategories = if (state.mode == RestoreMode.CLEAR_THEN_RESTORE) {
        (preview.categories.keys - preview.missingCategories) + preview.invalidCategories
    } else {
        preview.categories.keys + preview.missingCategories + preview.invalidCategories
    }.distinct().filterNot { it in associatedResourceCategoryIds }
    val visibleSelectedCount = state.selectedCategories.count { it !in associatedResourceCategoryIds }
    val selectedBatchMode = state.batchRestoreMode
    val categoryGroups = listOf(
        R.string.backup_manifest_data_title to displayCategories.filterNot {
            it in backupConfigCategoryIds || it in allBackupResourceCategoryIds
        },
        R.string.backup_manifest_config_title to displayCategories.filter {
            it in backupConfigCategoryIds
        },
        R.string.restore_resource_title to displayCategories.filter {
            it in backupResourceCategoryIds
        },
    ).filter { it.second.isNotEmpty() }
    var showRestoreModeSheet by rememberSaveable { mutableStateOf(false) }
    val bottomOverlayPadding = LocalBottomOverlayPadding.current
    val scrollBehavior = GlassTopAppBarDefaults.defaultScrollBehavior()
    AppScaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            GlassMediumFlexibleTopAppBar(
                title = stringResource(R.string.restore_preview_title),
                scrollBehavior = scrollBehavior,
                navigationIcon = {
                    TopBarNavigationButton(onClick = {
                        onIntent(BackupConfigIntent.CloseRestorePreview)
                    })
                },
            )
        },
        bottomBar = {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = LegadoTheme.colorScheme.surface,
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    HorizontalDivider(color = LegadoTheme.colorScheme.outlineVariant)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .let {
                                if (bottomOverlayPadding > 0.dp) {
                                    it.padding(bottom = bottomOverlayPadding)
                                } else {
                                    it.navigationBarsPadding()
                                }
                            }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        PrimaryButton(
                            text = stringResource(
                                when (state.mode) {
                                    RestoreMode.BY_CATEGORY -> R.string.restore_selected_contents
                                    RestoreMode.CLEAR_THEN_RESTORE -> R.string.restore_clear_restore
                                    RestoreMode.KEEP_APPLICATION,
                                    RestoreMode.USE_BACKUP -> R.string.restore_start_merge
                                },
                            ),
                            enabled = visibleSelectedCount > 0,
                            onClick = {
                                if (state.mode == RestoreMode.CLEAR_THEN_RESTORE) {
                                    onIntent(BackupConfigIntent.RequestClearRestore)
                                } else {
                                    onIntent(BackupConfigIntent.ConfirmRestorePreview)
                                }
                            },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        )
                        SecondaryButton(
                            text = stringResource(R.string.restore_change_mode),
                            onClick = { showRestoreModeSheet = true },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        )
                    }
                }
            }
        },
    ) { paddingValues ->
        RestoreModeSheet(
            show = showRestoreModeSheet,
            selectedMode = state.mode,
            onDismissRequest = { showRestoreModeSheet = false },
            onModeSelected = { mode ->
                showRestoreModeSheet = false
                onIntent(BackupConfigIntent.SetRestoreMode(mode))
            },
        )
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = adaptiveContentPadding(
                top = paddingValues.calculateTopPadding(),
                bottom = paddingValues.calculateBottomPadding() + 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                RestorePreviewSummaryCard(
                    sourceText = restoreSourceText(
                        isWebDav = state.networkName != null,
                        detail = state.networkName,
                    ),
                    preview = preview,
                    selectedCount = visibleSelectedCount,
                    displayCount = displayCategories.size,
                    mode = state.mode,
                )
            }
            item {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MediumTonalButton(
                            text = stringResource(R.string.restore_preview_select_all),
                            onClick = { onIntent(BackupConfigIntent.SelectAllRestoreCategories) },
                            modifier = Modifier.weight(1f),
                            textStyle = LegadoTheme.typography.labelLarge,
                        )
                        MediumTonalButton(
                            text = stringResource(R.string.restore_preview_clear_all),
                            onClick = { onIntent(BackupConfigIntent.ClearRestoreCategories) },
                            modifier = Modifier.weight(1f),
                            textStyle = LegadoTheme.typography.labelLarge,
                        )
                    }
                    if (state.mode == RestoreMode.BY_CATEGORY) {
                        AppText(
                            text = stringResource(R.string.restore_mode_batch_title),
                            color = LegadoTheme.colorScheme.primary,
                            style = LegadoTheme.typography.bodyLarge,
                            modifier = Modifier
                                .padding(top = 4.dp)
                                .semantics { heading() },
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            MediumTonalButton(
                                text = stringResource(R.string.restore_category_keep_application),
                                selected = selectedBatchMode == RestoreMode.KEEP_APPLICATION,
                                onClick = {
                                    onIntent(
                                        BackupConfigIntent.SetAllRestoreCategoryModes(
                                            RestoreMode.KEEP_APPLICATION
                                        )
                                    )
                                },
                                modifier = Modifier.weight(1f),
                                textStyle = LegadoTheme.typography.labelLarge,
                            )
                            MediumTonalButton(
                                text = stringResource(R.string.restore_category_use_backup),
                                selected = selectedBatchMode == RestoreMode.USE_BACKUP,
                                onClick = {
                                    onIntent(
                                        BackupConfigIntent.SetAllRestoreCategoryModes(
                                            RestoreMode.USE_BACKUP
                                        )
                                    )
                                },
                                modifier = Modifier.weight(1f),
                                textStyle = LegadoTheme.typography.labelLarge,
                            )
                        }
                    }
                }
            }
            if (state.mode != RestoreMode.USE_BACKUP && state.mode != RestoreMode.KEEP_APPLICATION) item {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    AppText(
                        text = stringResource(R.string.restore_mode_title),
                        color = LegadoTheme.colorScheme.primary,
                        style = LegadoTheme.typography.bodyLarge,
                        fontSize = 18.sp,
                        modifier = Modifier.semantics { heading() },
                    )
                    val description = when {
                        state.mode == RestoreMode.CLEAR_THEN_RESTORE ->
                            stringResource(R.string.restore_mode_clear_then_restore_desc)
                        selectedBatchMode == RestoreMode.KEEP_APPLICATION ->
                            stringResource(R.string.restore_mode_keep_application_desc)
                        selectedBatchMode == RestoreMode.USE_BACKUP ->
                            stringResource(R.string.restore_mode_use_backup_desc)
                        else -> stringResource(R.string.restore_mode_batch_mixed_hint)
                    }
                    AppText(
                        text = description,
                        color = LegadoTheme.colorScheme.onSurfaceVariant,
                        fontSize = 14.sp,
                    )
                    val example = when {
                        state.mode == RestoreMode.CLEAR_THEN_RESTORE ->
                            stringResource(R.string.restore_mode_clear_then_restore_example)
                        selectedBatchMode == RestoreMode.KEEP_APPLICATION ->
                            stringResource(R.string.restore_mode_keep_application_example)
                        selectedBatchMode == RestoreMode.USE_BACKUP ->
                            stringResource(R.string.restore_mode_use_backup_example)
                        else -> null
                    }
                    example?.let {
                        AppText(
                            text = it,
                            color = LegadoTheme.colorScheme.onSurfaceVariant,
                            fontSize = 14.sp,
                        )
                    }
                }
            }
            item {
                AppText(
                    text = stringResource(R.string.restore_preview_contents_title),
                    modifier = Modifier
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .semantics { heading() },
                    color = LegadoTheme.colorScheme.primary,
                    style = LegadoTheme.typography.bodyLarge,
                    fontSize = 18.sp,
                )
            }
            categoryGroups.forEach { (titleRes, categories) ->
                item(key = "preview-group:$titleRes") {
                    AppText(
                        text = stringResource(titleRes),
                        modifier = Modifier
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                            .semantics { heading() },
                        color = LegadoTheme.colorScheme.primary,
                        style = LegadoTheme.typography.bodyLarge,
                        fontSize = 18.sp,
                    )
                }
                items(
                    items = categories,
                    key = { "preview-category:$it" },
                ) { category ->
                    val isInvalid = category in preview.invalidCategories
                    val isMissing = !isInvalid &&
                        (category in preview.missingCategories || category !in preview.categories)
                    val isIgnored = category in preview.ignoredCategories
                    val available = !isInvalid && !isMissing && !isIgnored
                    val count = preview.categories[category] ?: 0
                    val categoryMode = state.categoryModes[category] ?: RestoreMode.KEEP_APPLICATION
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        CheckboxItem(
                            title = restoreCategoryTitle(category),
                            checked = available && category in state.selectedCategories,
                            enabled = available,
                            description = when {
                                isInvalid -> stringResource(R.string.restore_preview_invalid_category_short)
                                isMissing -> stringResource(R.string.restore_preview_missing_category_short)
                                isIgnored -> stringResource(R.string.restore_preview_ignored_category_short)
                                else -> stringResource(
                                    R.string.restore_category_counts,
                                    preview.applicationCounts[category] ?: 0,
                                    count,
                                )
                            },
                            titleStyle = LegadoTheme.typography.bodyLarge,
                            descriptionStyle = LegadoTheme.typography.bodyMedium,
                            onCheckedChange = {
                                onIntent(BackupConfigIntent.ToggleRestoreCategory(category, it))
                            },
                        )
                        if (state.mode == RestoreMode.BY_CATEGORY && available) {
                            val categoryTitle = restoreCategoryTitle(category)
                            val keepLabel = stringResource(R.string.restore_category_keep_application)
                            val useBackupLabel = stringResource(R.string.restore_category_use_backup)
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(start = 40.dp, end = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                MediumTonalButton(
                                    text = keepLabel,
                                    selected = categoryMode == RestoreMode.KEEP_APPLICATION,
                                    onClick = {
                                        onIntent(
                                            BackupConfigIntent.SetRestoreCategoryMode(
                                                category,
                                                RestoreMode.KEEP_APPLICATION,
                                            )
                                        )
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .semantics {
                                            contentDescription = "$categoryTitle: $keepLabel"
                                        },
                                    textStyle = LegadoTheme.typography.labelLarge,
                                )
                                MediumTonalButton(
                                    text = useBackupLabel,
                                    selected = categoryMode == RestoreMode.USE_BACKUP,
                                    onClick = {
                                        onIntent(
                                            BackupConfigIntent.SetRestoreCategoryMode(
                                                category,
                                                RestoreMode.USE_BACKUP,
                                            )
                                        )
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .semantics {
                                            contentDescription = "$categoryTitle: $useBackupLabel"
                                        },
                                    textStyle = LegadoTheme.typography.labelLarge,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RestoreModeSheet(
    show: Boolean,
    selectedMode: RestoreMode,
    onDismissRequest: () -> Unit,
    onModeSelected: (RestoreMode) -> Unit,
) {
    OptionSheet(
        show = show,
        onDismissRequest = onDismissRequest,
        title = stringResource(R.string.restore_change_mode),
        scrollable = true,
    ) {
        OptionCard(
            icon = Icons.AutoMirrored.Filled.CallMerge,
            text = stringResource(R.string.restore_strategy_merge),
            description = stringResource(R.string.restore_merge_desc),
            selected = selectedMode == RestoreMode.USE_BACKUP || selectedMode == RestoreMode.KEEP_APPLICATION,
            onClick = { onModeSelected(RestoreMode.USE_BACKUP) },
        )
        OptionCard(
            icon = Icons.Default.Tune,
            text = stringResource(R.string.restore_custom_content),
            description = stringResource(R.string.restore_custom_desc),
            selected = selectedMode == RestoreMode.BY_CATEGORY,
            onClick = { onModeSelected(RestoreMode.BY_CATEGORY) },
        )
        OptionCard(
            icon = Icons.Default.DeleteSweep,
            text = stringResource(R.string.restore_clear_restore),
            description = stringResource(R.string.restore_mode_clear_then_restore_desc),
            selected = selectedMode == RestoreMode.CLEAR_THEN_RESTORE,
            onClick = { onModeSelected(RestoreMode.CLEAR_THEN_RESTORE) },
        )
    }
}

@Composable
private fun RestorePreviewSummaryCard(
    sourceText: String,
    preview: RestorePreview,
    selectedCount: Int,
    displayCount: Int,
    mode: RestoreMode,
) {
    val visibleCategories = preview.categories.filterKeys { it !in associatedResourceCategoryIds }
    BackupRestoreSummaryCard {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            AppText(
                text = stringResource(R.string.restore_result_source, sourceText),
                color = LegadoTheme.colorScheme.onSurfaceVariant,
                fontSize = 18.sp,
            )
            AppText(
                text = stringResource(
                    R.string.restore_preview_summary,
                    visibleCategories.size,
                    visibleCategories.values.sum(),
                ),
                color = LegadoTheme.colorScheme.onSurfaceVariant,
                fontSize = 18.sp,
            )
            if (preview.legacyFormat) {
                AppText(
                    text = stringResource(R.string.restore_preview_legacy),
                    color = LegadoTheme.colorScheme.tertiary,
                    fontSize = 14.sp,
                )
            }
            AppText(
                text = stringResource(
                    R.string.restore_preview_selected_summary,
                    selectedCount,
                    displayCount,
                ),
                color = LegadoTheme.colorScheme.primary,
                fontSize = 18.sp,
            )
            AppText(
                text = stringResource(
                    R.string.restore_preview_mode,
                    stringResource(restoreModeTitle(mode)),
                ),
                color = LegadoTheme.colorScheme.onSurfaceVariant,
                fontSize = 18.sp,
            )
            if (mode == RestoreMode.CLEAR_THEN_RESTORE) {
                AppText(
                    text = stringResource(R.string.restore_strategy_replace_desc),
                    color = stableRestoreErrorColor(),
                    fontSize = 14.sp,
                )
            }
        }
    }
}
