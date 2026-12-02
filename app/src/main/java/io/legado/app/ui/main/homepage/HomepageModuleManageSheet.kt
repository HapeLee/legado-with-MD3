package io.legado.app.ui.main.homepage

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.domain.model.HomepageModuleType
import io.legado.app.ui.main.homepage.manage.AddCustomModuleDialog
import io.legado.app.ui.main.homepage.manage.AddDialogPrefill
import io.legado.app.ui.main.homepage.manage.BrowseSourcesPage
import io.legado.app.ui.main.homepage.manage.CustomSetAddModulesPage
import io.legado.app.ui.main.homepage.manage.SetDetailPage
import io.legado.app.ui.main.homepage.manage.SetListPage
import io.legado.app.ui.main.homepage.manage.SourceBrowseDetailPage
import io.legado.app.ui.widget.components.AppTextField
import io.legado.app.ui.widget.components.alert.AppAlertDialog
import io.legado.app.ui.widget.components.icon.AppIcon
import io.legado.app.ui.widget.components.modalBottomSheet.AppModalBottomSheet
import io.legado.app.ui.widget.components.modalBottomSheet.SheetAction
import io.legado.app.ui.widget.components.modalBottomSheet.SheetMenuAction
import kotlinx.collections.immutable.toImmutableList

/** 分组筛选项里的「全部」：分组名可能重复，用保留 ID 区分。 */
private const val HOMEPAGE_GROUP_FILTER_ALL = "homepage_group_filter_all"

private data class HtmlAddDialogData(val targetSetId: String?)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun <T> HomepageModuleManageSheet(
    data: T?,
    onDismissRequest: () -> Unit,
    state: HomepageManageUiState,
    actions: HomepageManageActions,
) {
    var selectingSetUrl by remember(data != null) { mutableStateOf<String?>(null) }
    var browsingSourceUrl by remember(data != null) { mutableStateOf<String?>(null) }
    var showSourceBrowser by remember(data != null) { mutableStateOf(false) }
    var renameSetId by remember(data != null) { mutableStateOf<String?>(null) }
    var showCreateSetDialog by remember(data != null) { mutableStateOf(false) }
    var addDialogPrefill by remember(data != null) { mutableStateOf<AddDialogPrefill?>(null) }
    var htmlAddDialog by remember(data != null) { mutableStateOf<HtmlAddDialogData?>(null) }
    var editingModule by remember(data != null) { mutableStateOf<HomepageModuleManageUi?>(null) }
    var deleteConfirmId by remember(data != null) { mutableStateOf<String?>(null) }
    var deleteSetConfirmId by remember(data != null) { mutableStateOf<String?>(null) }
    var customSetTitleEdit: Pair<String, String>? by remember(data != null) { mutableStateOf(null) }

    var groupFilter by remember(data != null) { mutableStateOf<String?>(null) }
    var browsingDetail by remember(data != null) { mutableStateOf(false) }
    var browseTab by remember(data != null) { mutableIntStateOf(0) }
    var browseModuleType by remember(data != null) { mutableStateOf("card") }
    var selectedKindTitles by remember(data != null) { mutableStateOf<Set<String>>(emptySet()) }
    var showCustomSetAddModules by remember(data != null) { mutableStateOf(false) }
    var showAddKindGroupDialog by remember(data != null) { mutableStateOf(false) }
    val defaultQuickActionsTitle = stringResource(R.string.homepage_quick_actions)
    var tempKindGroupTitle by remember(data != null) { mutableStateOf(defaultQuickActionsTitle) }
    val supportsMultipleKinds = browseModuleType == HomepageModuleType.ButtonGroup.key ||
            browseModuleType == HomepageModuleType.Ranking.key ||
            browseModuleType == HomepageModuleType.GridRanking.key

    val effectiveTargetSetId = remember(selectingSetUrl, browsingSourceUrl) {
        val url =
            selectingSetUrl ?: browsingSourceUrl?.let { HomepageViewModel.customSetUrl("src_$it") }
        url?.let { HomepageViewModel.customSetIdFromUrl(it) }
    }

    val infiniteModuleIdInTargetSet = remember(state.allJoinedModules, effectiveTargetSetId) {
        state.allJoinedModules.find {
            it.customSetId == effectiveTargetSetId && HomepageViewModel.isInfinite(
                it.type,
                it.layoutConfig
            )
        }?.id
    }

    val canSelectInfiniteGlobal = infiniteModuleIdInTargetSet == null

    val allGroups = remember(state.browseSources) {
        state.browseSources.flatMap { it.sourceGroup?.split(",") ?: emptyList() }
            .filter { it.isNotBlank() }.distinct().sorted()
    }

    val filteredBrowseSources = remember(state.browseSources, groupFilter) {
        val list = if (groupFilter == null) state.browseSources
        else state.browseSources.filter {
            it.sourceGroup?.split(",")?.contains(groupFilter) == true
        }
        list.toImmutableList()
    }

    AppModalBottomSheet(
        data = data,
        onDismissRequest = {
            onDismissRequest()
            selectingSetUrl = null
            browsingSourceUrl = null
            showSourceBrowser = false
            groupFilter = null
            htmlAddDialog = null
        },
        title = when {
            showCustomSetAddModules -> stringResource(R.string.homepage_add_module)
            browsingSourceUrl != null && browsingDetail ->
                state.browseSources.find { it.sourceUrl == browsingSourceUrl }?.sourceName
                    ?: stringResource(R.string.homepage_module_list)

            showSourceBrowser || browsingSourceUrl != null -> stringResource(R.string.homepage_browse_source_modules)
            selectingSetUrl != null && HomepageViewModel.isCustomSetUrl(selectingSetUrl!!) ->
                (state.sets.find { it.sourceUrl == selectingSetUrl }?.sourceName
                    ?: stringResource(R.string.homepage_set_detail))

            else -> stringResource(R.string.homepage_module_manage)
        },
        startSheetAction = when {
            showCustomSetAddModules -> SheetAction(
                onClick = { showCustomSetAddModules = false },
                icon = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = stringResource(R.string.back),
            )

            browsingSourceUrl != null || showSourceBrowser -> SheetAction(
                onClick = {
                    if (browsingDetail) browsingDetail = false
                    else if (showSourceBrowser) showSourceBrowser = false
                    else browsingSourceUrl = null
                },
                icon = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = stringResource(R.string.back),
            )

            selectingSetUrl != null -> SheetAction(
                onClick = { selectingSetUrl = null },
                icon = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = stringResource(R.string.back),
            )

            else -> null
        },
        endSheetAction = when {
            browsingDetail &&
                browseTab == 2 &&
                supportsMultipleKinds &&
                selectedKindTitles.isNotEmpty() -> SheetAction(
                onClick = { showAddKindGroupDialog = true },
                icon = Icons.Default.Check,
                contentDescription = stringResource(R.string.confirm),
            )

            (showSourceBrowser || browsingSourceUrl != null) && !browsingDetail -> {
                val filterTitle = stringResource(R.string.screen)
                SheetAction(
                    icon = Icons.Default.FilterList,
                    contentDescription = filterTitle,
                    // 分组筛选项：选中项带勾，点击即生效。分组名可能重复，所以「全部」用保留 ID。
                    menu = buildList {
                        add(
                            SheetMenuAction(
                                id = HOMEPAGE_GROUP_FILTER_ALL,
                                label = stringResource(R.string.homepage_all_groups),
                                checked = groupFilter.isNullOrEmpty(),
                                onClick = { groupFilter = null },
                            )
                        )
                        allGroups.forEach { group ->
                            add(
                                SheetMenuAction(
                                    id = group,
                                    label = group,
                                    checked = groupFilter == group,
                                    onClick = { groupFilter = group },
                                )
                            )
                        }
                    }.toImmutableList(),
                )
            }

            selectingSetUrl == null && !showSourceBrowser && browsingSourceUrl == null -> SheetAction(
                onClick = {
                    val set = state.sets.firstOrNull { it.isSelected }
                        ?: state.sets.firstOrNull()
                    htmlAddDialog = HtmlAddDialogData(
                        set?.sourceUrl?.let { HomepageViewModel.customSetIdFromUrl(it) }
                    )
                },
                icon = Icons.Default.Add,
                contentDescription = stringResource(R.string.homepage_add_custom_html),
            )

            else -> null
        }
    ) {
        var backProgress by remember { mutableFloatStateOf(0f) }
        PredictiveBackHandler(
            enabled = showCustomSetAddModules || browsingDetail || showSourceBrowser || browsingSourceUrl != null || selectingSetUrl != null
        ) { progress ->
            try {
                progress.collect { event ->
                    backProgress = event.progress
                }
                when {
                    showCustomSetAddModules -> showCustomSetAddModules = false
                    browsingDetail -> browsingDetail = false
                    showSourceBrowser -> showSourceBrowser = false
                    browsingSourceUrl != null -> browsingSourceUrl = null
                    selectingSetUrl != null -> selectingSetUrl = null
                }
            } finally {
                backProgress = 0f
            }
        }

        val setUrl = selectingSetUrl
        val browseUrl = browsingSourceUrl
        val isBrowsing = showSourceBrowser || browseUrl != null

        LaunchedEffect(browseUrl) {
            browseUrl?.let { actions.onSyncSourceModules(it) }
        }

        val currentLevel = when {
            showCustomSetAddModules || (browseUrl != null && browsingDetail) -> 2
            isBrowsing || (setUrl != null && HomepageViewModel.isCustomSetUrl(setUrl)) -> 1
            else -> 0
        }

        AnimatedContent(
            targetState = currentLevel to (showCustomSetAddModules to browsingDetail),
            transitionSpec = {
                if (targetState.first > initialState.first) {
                    (slideInHorizontally { it } + fadeIn()).togetherWith(slideOutHorizontally { -it / 3 } + fadeOut())
                } else {
                    (slideInHorizontally { -it / 3 } + fadeIn()).togetherWith(slideOutHorizontally { it } + fadeOut())
                }
            },
            modifier = Modifier.graphicsLayer {
                val scale = 1f - (backProgress * 0.08f)
                scaleX = scale
                scaleY = scale
                alpha = 1f - (backProgress * 0.1f)
            },
            label = "PageTransition"
        ) { _ ->
            when {
                browseUrl != null && browsingDetail -> {
                    SourceBrowseDetailPage(
                        browseUrl = browseUrl,
                        selectingSetUrl = selectingSetUrl,
                        allJoinedModules = state.allJoinedModules,
                        canSelectInfiniteGlobal = canSelectInfiniteGlobal,
                        onGetSourceModules = actions.onGetSourceModules,
                        onGetExploreKinds = actions.onGetExploreKinds,
                        onToggleModule = actions.onToggleModule,
                        onJoinModule = actions.onJoinModule,
                        onReorderModules = actions.onReorderModules,
                        onEditModule = { editingModule = it },
                        onRequestDeleteModule = { deleteConfirmId = it },
                        onAddDialogPrefill = { addDialogPrefill = it },
                        onShowAddKindGroupDialog = { showAddKindGroupDialog = true },
                        browseTab = browseTab,
                        onBrowseTabChange = { browseTab = it },
                        browseModuleType = browseModuleType,
                        onBrowseModuleTypeChange = { browseModuleType = it },
                        selectedKindTitles = selectedKindTitles,
                        onSelectedKindTitlesChange = { selectedKindTitles = it },
                    )
                }

                showCustomSetAddModules -> {
                    CustomSetAddModulesPage(
                        setUrl = selectingSetUrl!!,
                        allJoinedModules = state.allJoinedModules,
                        sourceNames = state.sourceNames,
                        onToggleModuleToSet = { module, inCurrentSet, isBlocked ->
                            if (inCurrentSet) {
                                val instanceId = state.allJoinedModules
                                    .find {
                                        it.customSetId == HomepageViewModel.customSetIdFromUrl(
                                            selectingSetUrl!!
                                        ) && it.sourceUrl == module.sourceUrl &&
                                                it.moduleKey == module.moduleKey
                                    }?.id
                                if (instanceId != null) {
                                    actions.onDeleteModule(instanceId)
                                }
                            } else if (!isBlocked) {
                                actions.onAssignModuleToCustomSet(
                                    module.id,
                                    HomepageViewModel.customSetIdFromUrl(selectingSetUrl!!)
                                )
                            }
                        },
                    )
                }

                isBrowsing -> {
                    BrowseSourcesPage(
                        browseSources = filteredBrowseSources,
                        getSourceModules = actions.onGetSourceModules,
                        onSelectSource = {
                            browsingSourceUrl = it
                            browsingDetail = true
                        },
                    )
                }

                setUrl != null && HomepageViewModel.isCustomSetUrl(setUrl) -> {
                    SetDetailPage(
                        setUrl = setUrl,
                        allJoinedModules = state.allJoinedModules,
                        onToggleModule = actions.onToggleModule,
                        onReorderModules = actions.onReorderModules,
                        onEditModule = { editingModule = it },
                        onRequestDeleteModule = { deleteConfirmId = it },
                        onBrowseSourceModules = {
                            val setId = HomepageViewModel.customSetIdFromUrl(setUrl)
                            browsingSourceUrl = setId.removePrefix("src_")
                            browsingDetail = true
                        },
                        onAddModules = {
                            showCustomSetAddModules = true
                        },
                        onAddHtmlModule = {
                            htmlAddDialog = HtmlAddDialogData(
                                HomepageViewModel.customSetIdFromUrl(setUrl)
                            )
                        },
                    )
                }

                else -> {
                    SetListPage(
                        sets = state.sets,
                        onToggleSet = actions.onToggleSet,
                        onReorderSets = actions.onReorderSets,
                        onSelectSet = { selectingSetUrl = it },
                        onRenameSet = { renameSetId = it },
                        onDeleteSet = { deleteSetConfirmId = it },
                        onCreateSet = { showCreateSetDialog = true },
                        onBrowseSources = { showSourceBrowser = true },
                        onAddHtmlModule = {
                            val set = state.sets.firstOrNull { it.isSelected }
                                ?: state.sets.firstOrNull()
                            htmlAddDialog = HtmlAddDialogData(
                                set?.sourceUrl?.let { HomepageViewModel.customSetIdFromUrl(it) }
                            )
                        },
                    )
                }
            }
        }

        var tempName by remember { mutableStateOf("") }
        AppAlertDialog(
            data = renameSetId,
            onDismissRequest = { renameSetId = null },
            title = stringResource(R.string.homepage_rename_custom_set),
            content = { setId ->
                val currentName =
                    remember(setId) { state.sets.find { it.sourceUrl == setId }?.sourceName ?: "" }
                LaunchedEffect(setId) { tempName = currentName }
                AppTextField(
                    value = tempName,
                    onValueChange = { tempName = it },
                    label = stringResource(R.string.homepage_name_label),
                    modifier = Modifier.fillMaxWidth()
                )
            },
            onConfirm = { setId ->
                if (tempName.isNotBlank()) actions.onRenameCustomSet(
                    HomepageViewModel.customSetIdFromUrl(setId),
                    tempName
                )
                renameSetId = null
            },
            confirmText = stringResource(R.string.dialog_confirm),
            dismissText = stringResource(R.string.dialog_cancel),
            onDismiss = { renameSetId = null }
        )

        AppAlertDialog(
            data = if (showCreateSetDialog) Unit else null,
            onDismissRequest = { showCreateSetDialog = false },
            title = stringResource(R.string.homepage_new_custom_set_title),
            content = {
                LaunchedEffect(Unit) { tempName = "" }
                AppTextField(
                    value = tempName,
                    onValueChange = { tempName = it },
                    label = stringResource(R.string.homepage_name_label),
                    modifier = Modifier.fillMaxWidth()
                )
            },
            onConfirm = {
                if (tempName.isNotBlank()) actions.onCreateCustomSet(tempName)
                showCreateSetDialog = false
            },
            confirmText = stringResource(R.string.dialog_confirm),
            dismissText = stringResource(R.string.dialog_cancel),
            onDismiss = { showCreateSetDialog = false }
        )

        AppAlertDialog(
            data = deleteSetConfirmId,
            onDismissRequest = { deleteSetConfirmId = null },
            title = stringResource(R.string.homepage_delete_custom_set),
            text = stringResource(R.string.homepage_delete_custom_set_confirm),
            onConfirm = { setId ->
                actions.onDeleteCustomSet(HomepageViewModel.customSetIdFromUrl(setId))
                deleteSetConfirmId = null
            },
            confirmText = stringResource(R.string.delete),
            dismissText = stringResource(R.string.dialog_cancel),
            onDismiss = { deleteSetConfirmId = null }
        )

        AppAlertDialog(
            data = deleteConfirmId,
            onDismissRequest = { deleteConfirmId = null },
            title = stringResource(R.string.homepage_remove_module),
            text = stringResource(R.string.homepage_remove_module_confirm),
            onConfirm = { id ->
                actions.onDeleteModule(id)
                deleteConfirmId = null
            },
            confirmText = stringResource(R.string.remove),
            dismissText = stringResource(R.string.dialog_cancel),
            onDismiss = { deleteConfirmId = null }
        )

        AddCustomModuleDialog(
            data = addDialogPrefill,
            sourceUrl = browsingSourceUrl ?: "",
            targetSetId = effectiveTargetSetId ?: "",
            prefillTitle = addDialogPrefill?.title ?: "",
            prefillUrl = addDialogPrefill?.url ?: "",
            prefillType = addDialogPrefill?.type ?: "card",
            canSelectInfinite = canSelectInfiniteGlobal,
            onDismissRequest = { addDialogPrefill = null },
            onConfirm = { def ->
                actions.onAddCustomModule(browsingSourceUrl!!, effectiveTargetSetId, def)
                addDialogPrefill = null
            }
        )

        AddCustomModuleDialog(
            data = editingModule,
            sourceUrl = editingModule?.sourceUrl ?: "",
            targetSetId = editingModule?.customSetId ?: "",
            prefillTitle = editingModule?.title ?: "",
            prefillUrl = editingModule?.url ?: "",
            prefillType = editingModule?.type ?: "card",
            prefillArgs = editingModule?.args ?: "",
            prefillLayoutConfig = editingModule?.layoutConfig ?: "",
            canSelectInfinite = canSelectInfiniteGlobal || (editingModule?.id != null && editingModule?.id == infiniteModuleIdInTargetSet),
            onDismissRequest = { editingModule = null },
            onConfirm = { def ->
                actions.onUpdateModule(editingModule!!.id, def)
                editingModule = null
            }
        )

        AddCustomModuleDialog(
            data = htmlAddDialog,
            sourceUrl = "",
            targetSetId = htmlAddDialog?.targetSetId ?: "",
            prefillTitle = "",
            prefillUrl = "",
            prefillType = HomepageModuleType.CustomHtml.key,
            canSelectInfinite = true,
            onDismissRequest = { htmlAddDialog = null },
            onConfirm = { def ->
                actions.onAddHtmlModule(htmlAddDialog?.targetSetId, def)
                htmlAddDialog = null
            }
        )

        var titleState by remember { mutableStateOf("") }
        AppAlertDialog(
            data = if (showAddKindGroupDialog) Unit else null,
            onDismissRequest = { showAddKindGroupDialog = false },
            title = if (browseModuleType == HomepageModuleType.ButtonGroup.key) {
                stringResource(R.string.homepage_add_button_group)
            } else {
                stringResource(R.string.homepage_add_module)
            },
            content = {
                val quickActionsLabel = stringResource(R.string.homepage_quick_actions)
                LaunchedEffect(browseModuleType, selectedKindTitles) {
                    tempKindGroupTitle =
                        if (browseModuleType == HomepageModuleType.ButtonGroup.key) {
                            quickActionsLabel
                        } else {
                            selectedKindTitles.firstOrNull()
                                ?: HomepageModuleType.fromKey(browseModuleType).title
                        }
                }
                AppTextField(
                    value = tempKindGroupTitle,
                    onValueChange = { tempKindGroupTitle = it },
                    label = stringResource(R.string.homepage_module_title_label),
                    modifier = Modifier.fillMaxWidth()
                )
            },
            onConfirm = {
                if (browseModuleType == HomepageModuleType.ButtonGroup.key) {
                    actions.onAddButtonGroupFromKinds(
                        browsingSourceUrl!!,
                        effectiveTargetSetId,
                        tempKindGroupTitle,
                        selectedKindTitles.toList()
                    )
                } else {
                    actions.onAddRankingFromKinds(
                        browsingSourceUrl!!,
                        effectiveTargetSetId,
                        tempKindGroupTitle,
                        browseModuleType,
                        selectedKindTitles.toList()
                    )
                }
                selectedKindTitles = emptySet()
                showAddKindGroupDialog = false
            },
            confirmText = stringResource(R.string.dialog_confirm),
            dismissText = stringResource(R.string.dialog_cancel),
            onDismiss = { showAddKindGroupDialog = false }
        )

        AppAlertDialog(
            data = customSetTitleEdit,
            onDismissRequest = { customSetTitleEdit = null },
            title = stringResource(R.string.homepage_custom_title),
            content = { (_, title) ->
                LaunchedEffect(title) { titleState = title }
                AppTextField(
                    value = titleState,
                    onValueChange = { titleState = it },
                    label = stringResource(R.string.homepage_title_label),
                    modifier = Modifier.fillMaxWidth()
                )
            },
            onConfirm = { (id, _) ->
                actions.onSetCustomSetTitle(id, titleState.takeIf { it.isNotBlank() })
                customSetTitleEdit = null
            },
            confirmText = stringResource(R.string.dialog_confirm),
            dismissText = stringResource(R.string.dialog_cancel),
            onDismiss = { customSetTitleEdit = null }
        )
    }
}
