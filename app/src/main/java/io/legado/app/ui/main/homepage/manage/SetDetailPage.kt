package io.legado.app.ui.main.homepage.manage

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.domain.model.HomepageModuleType
import io.legado.app.ui.main.homepage.HomepageModuleManageUi
import io.legado.app.ui.main.homepage.HomepageViewModel
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.components.button.SecondaryButton
import io.legado.app.ui.widget.components.button.series.SmallPlainButton
import io.legado.app.ui.widget.components.card.ReorderableSelectionItem
import io.legado.app.ui.widget.components.card.SelectionItemCard
import io.legado.app.ui.widget.components.divider.PillDivider
import io.legado.app.ui.widget.components.text.AppText
import io.legado.app.utils.move
import kotlinx.collections.immutable.ImmutableList
import sh.calvin.reorderable.rememberReorderableLazyListState

@Composable
fun SetDetailPage(
    setUrl: String,
    allJoinedModules: ImmutableList<HomepageModuleManageUi>,
    onToggleModule: (String, Boolean) -> Unit,
    onReorderModules: (List<String>) -> Unit,
    onEditModule: (HomepageModuleManageUi) -> Unit,
    onRequestDeleteModule: (String) -> Unit,
    onBrowseSourceModules: () -> Unit,
    onAddModules: () -> Unit,
    onAddHtmlModule: () -> Unit,
) {
    val setId = HomepageViewModel.customSetIdFromUrl(setUrl)
    val modules = remember(setId, allJoinedModules) {
        allJoinedModules.filter { it.customSetId == setId }.distinctBy { it.id }
    }

    val standardModules = remember(modules) {
        modules.filter { !HomepageViewModel.isInfinite(it.type, it.layoutConfig) }
    }
    val infiniteModules = remember(modules) {
        modules.filter { HomepageViewModel.isInfinite(it.type, it.layoutConfig) }
    }

    if (modules.isEmpty()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            AppText(stringResource(R.string.homepage_no_modules))
            SecondaryButton(
                text = stringResource(R.string.homepage_browse_to_add),
                onClick = {
                    if (setId.startsWith("src_")) onBrowseSourceModules()
                    else onAddModules()
                }
            )
            SecondaryButton(
                text = stringResource(R.string.homepage_add_custom_html),
                onClick = onAddHtmlModule
            )
        }
    } else {
        var listData by remember(setUrl, standardModules) {
            mutableStateOf(standardModules)
        }
        val listState = rememberLazyListState()
        val reorderableState = rememberReorderableLazyListState(listState) { from, to ->
            listData = listData.toMutableList().apply {
                if (isEmpty()) return@apply
                val fromIndex = (from.index - 1).coerceIn(0, lastIndex)
                val toIndex = (to.index - 1).coerceIn(0, lastIndex)
                if (fromIndex in indices && toIndex in indices) {
                    move(fromIndex, toIndex)
                }
            }
        }

        LaunchedEffect(standardModules) {
            if (!reorderableState.isAnyItemDragging) listData = standardModules
        }
        LaunchedEffect(reorderableState.isAnyItemDragging) {
            if (!reorderableState.isAnyItemDragging) {
                val orderedIds =
                    (listData.map { it.id } + infiniteModules.map { it.id }).distinct()
                if (orderedIds != modules.map { it.id }) onReorderModules(orderedIds)
            }
        }

        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (listData.isNotEmpty()) {
                item(key = "header_std_detail") {
                    AppText(
                        text = stringResource(R.string.homepage_standard_module),
                        style = LegadoTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                    )
                }
                items(listData, key = { it.id }) { module ->
                    ReorderableSelectionItem(
                        state = reorderableState,
                        key = module.id,
                        reorderIndex = listData.indexOf(module),
                        reorderItemCount = listData.size,
                        onMoveItem = { from, to ->
                            listData = listData.toMutableList().apply { move(from, to) }
                            onReorderModules(
                                (listData.map { it.id } + infiniteModules.map { it.id }).distinct()
                            )
                        },
                        title = module.title,
                        subtitle = HomepageModuleType.fromKey(module.type).title,
                        isEnabled = module.isVisible,
                        containerColor = LegadoTheme.colorScheme.onSheetContent,
                        onEnabledChange = { enabled ->
                            onToggleModule(module.id, enabled)
                            listData = listData.map {
                                if (it.id == module.id) it.copy(isVisible = enabled) else it
                            }
                        },
                        trailingAction = {
                            SmallPlainButton(
                                onClick = { onEditModule(module) },
                                icon = Icons.Default.Edit,
                                contentDescription = stringResource(R.string.edit)
                            )
                            SmallPlainButton(
                                onClick = { onRequestDeleteModule(module.id) },
                                icon = Icons.Default.Delete,
                                contentDescription = stringResource(R.string.delete)
                            )
                        }
                    )
                }
            }

            if (infiniteModules.isNotEmpty()) {
                item(key = "header_inf_detail") {
                    PillDivider()
                    AppText(
                        text = stringResource(R.string.homepage_infinite_module_slot),
                        style = LegadoTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                    )
                }
                items(infiniteModules, key = { it.id }) { module ->
                    val isEffective = infiniteModules.firstOrNull() == module
                    SelectionItemCard(
                        title = module.title,
                        subtitle = HomepageModuleType.fromKey(module.type).title,
                        isEnabled = module.isVisible,
                        containerColor = if (isEffective) LegadoTheme.colorScheme.surfaceContainerHigh else LegadoTheme.colorScheme.onSheetContent,
                        onEnabledChange = { onToggleModule(module.id, it) },
                        trailingAction = {
                            SmallPlainButton(
                                onClick = { onEditModule(module) },
                                icon = Icons.Default.Edit,
                                contentDescription = stringResource(R.string.edit)
                            )
                            SmallPlainButton(
                                onClick = { onRequestDeleteModule(module.id) },
                                icon = Icons.Default.Delete,
                                contentDescription = stringResource(R.string.delete)
                            )
                        }
                    )
                }
            }

            item(key = "browse_from_set") {
                SecondaryButton(
                    text = stringResource(R.string.homepage_browse_source_modules),
                    onClick = {
                        if (setId.startsWith("src_")) onBrowseSourceModules()
                        else onAddModules()
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }
            item(key = "add_custom_html_from_set") {
                SecondaryButton(
                    text = stringResource(R.string.homepage_add_custom_html),
                    onClick = onAddHtmlModule,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}
